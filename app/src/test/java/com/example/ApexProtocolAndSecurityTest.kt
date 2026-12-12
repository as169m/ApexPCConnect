package com.example

import com.example.core.protocol.DecodeResult
import com.example.core.protocol.MessageType
import com.example.core.protocol.PairingInvitation
import com.example.core.protocol.ProtocolCodec
import com.example.core.protocol.ProtocolEnvelope
import com.example.core.protocol.ProtocolErrorCode
import com.example.core.protocol.ReplayGuard
import com.example.core.protocol.SasVerifier
import com.example.core.security.AllowlistedCommand
import com.example.core.security.ClipboardSecurityGuard
import com.example.core.security.DeveloperExclusionFilter
import com.example.core.security.DeviceIdentityManager
import com.example.core.security.PathSafetyValidator
import com.example.engine.transport.ControlFrameCodec
import com.example.engine.transport.SecureControlTransport
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.ByteArrayInputStream
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.File
import java.net.ServerSocket
import java.util.Base64

@RunWith(RobolectricTestRunner::class)
@Config(sdk = [36])
class ApexProtocolAndSecurityTest {

    @Test
    fun `envelope roundtrip preserves fields and rejects unsupported version`() {
        val envelope = ProtocolEnvelope(
            messageType = MessageType.REQUEST,
            sourceDeviceId = "android-11111111",
            targetDeviceId = "windows-22222222",
            capability = "system.metrics.read",
            payload = mapOf("metrics" to listOf("cpu", "memory"))
        )
        val encoded = ProtocolCodec.encode(envelope)
        val decoded = ProtocolCodec.decode(encoded)
        assertTrue(decoded is DecodeResult.Valid)
        val valid = (decoded as DecodeResult.Valid).envelope
        assertEquals(envelope.messageId, valid.messageId)
        assertEquals("system.metrics.read", valid.capability)

        val badVersion = """{"protocolVersion":99,"messageId":"12345678","messageType":"ping","sourceDeviceId":"android-11111111","timestamp":1}"""
            .toByteArray(Charsets.UTF_8)
        val invalid = ProtocolCodec.decode(badVersion)
        assertTrue(invalid is DecodeResult.Invalid)
        assertEquals(ProtocolErrorCode.ERR_UNSUPPORTED_VERSION, (invalid as DecodeResult.Invalid).errorCode)
    }

    @Test
    fun `sas verification code is deterministic and symmetric across peers`() {
        val codeAndroid = SasVerifier.deriveVerificationCode(
            initiatorDeviceId = "android-11111111-2222-4333-8444-555555555555",
            responderDeviceId = "windows-aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee",
            initiatorFingerprint = "11:22:33:44:55:66:77:88:99:AA:BB:CC:DD:EE:FF:00",
            responderFingerprint = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99",
            inviteNonce = "test-nonce-2026-apex"
        )
        val codeWindows = SasVerifier.deriveVerificationCode(
            initiatorDeviceId = "windows-aaaaaaaa-bbbb-4ccc-8ddd-eeeeeeeeeeee",
            responderDeviceId = "android-11111111-2222-4333-8444-555555555555",
            initiatorFingerprint = "aa:bb:cc:dd:ee:ff:00:11:22:33:44:55:66:77:88:99",
            responderFingerprint = "11:22:33:44:55:66:77:88:99:aa:bb:cc:dd:ee:ff:00",
            inviteNonce = "test-nonce-2026-apex"
        )
        assertEquals(codeAndroid, codeWindows)
        assertTrue(Regex("^\\d{3}-\\d{3}$").matches(codeAndroid))
    }

    @Test
    fun `replay guard blocks duplicate nonces stale timestamps and pairing floods`() {
        val guard = ReplayGuard()
        val now = 1_796_985_000_000L
        assertTrue(guard.validateFreshness("peer-1", "nonce-abcdefgh", now, now))
        assertFalse(guard.validateFreshness("peer-1", "nonce-abcdefgh", now, now + 1000))
        assertFalse(guard.validateFreshness("peer-1", "nonce-fresh999", now - 400_000L, now))

        repeat(5) {
            assertTrue(guard.recordPairingAttemptAllowed("attacker-peer", now))
        }
        assertFalse(guard.recordPairingAttemptAllowed("attacker-peer", now))
    }

    @Test
    fun `path safety validator blocks traversal absolute paths and reserved windows names`() {
        val unsafe = listOf(
            "../secret.env",
            "..\\Windows\\System32\\cmd.exe",
            "/etc/passwd",
            "C:\\Users\\Admin\\evil.bat",
            "folder/../../escape.txt",
            "CON.txt",
            "NUL",
            "valid/\u0000null.txt"
        )
        unsafe.forEach { path ->
            assertFalse("Expected unsafe path to be rejected: $path", PathSafetyValidator.isSafeRelativePath(path))
        }

        val safe = listOf("report.pdf", "projects/AttendanceApp/README.md", "photos/2026/IMG_001.jpg")
        val baseDir = File(System.getProperty("java.io.tmpdir"), "apex_confinement_test")
        safe.forEach { path ->
            assertTrue("Expected safe path: $path", PathSafetyValidator.isSafeRelativePath(path))
            val resolved = PathSafetyValidator.resolveConfinedFile(baseDir, path)
            assertNotNull(resolved)
        }
        assertNull(PathSafetyValidator.resolveConfinedFile(baseDir, "../outside.txt"))
    }

    @Test
    fun `clipboard security guard detects secrets and allows ordinary content`() {
        assertTrue(ClipboardSecurityGuard.inspect("Your verification OTP is 482910").isSensitive)
        assertTrue(ClipboardSecurityGuard.inspect("-----BEGIN OPENSSH PRIVATE KEY-----\nabc").isSensitive)
        assertTrue(ClipboardSecurityGuard.inspect("ghp_1234567890abcdef1234567890abcdef1234").isSensitive)
        assertFalse(ClipboardSecurityGuard.inspect("https://developer.android.com/jetpack").isSensitive)
        assertTrue(ClipboardSecurityGuard.isSafeHttpUri("https://192.168.1.10:3000"))
        assertFalse(ClipboardSecurityGuard.isSafeHttpUri("javascript:alert(1)"))
    }

    @Test
    fun `developer filter excludes generated artifacts and credentials and commands stay allowlisted`() {
        assertTrue(DeveloperExclusionFilter.shouldExcludeByDefault("app/node_modules/pkg/index.js"))
        assertTrue(DeveloperExclusionFilter.shouldExcludeByDefault("backend/.env"))
        assertTrue(DeveloperExclusionFilter.shouldExcludeByDefault("certs/server.key"))
        assertFalse(DeveloperExclusionFilter.shouldExcludeByDefault("src/MainActivity.kt"))

        assertTrue(AllowlistedCommand.isAllowlisted("pc.status"))
        assertFalse(AllowlistedCommand.isAllowlisted("cmd.exe /c del *"))
        assertFalse(AllowlistedCommand.isAllowlisted("powershell -enc ..."))
    }

    @Test
    fun `pairing invitation expires cleanly and streaming sha256 hashes reliably`() {
        val expired = PairingInvitation(
            deviceId = "windows-12345678",
            displayName = "DevPC",
            platform = "WINDOWS",
            host = "192.168.1.50",
            fingerprint = "AA:BB:CC:DD:EE:FF:00:11:22:33:44:55:66:77:88:99",
            expiresAt = 1_000L
        )
        assertTrue(expired.isExpired(nowMs = 2_000L))
        val parsed = PairingInvitation.parse(expired.toJsonString())
        assertNotNull(parsed)

        val hash = DeviceIdentityManager.computeStreamingSha256(
            ByteArrayInputStream("apex-connect-v1".toByteArray(Charsets.UTF_8))
        )
        assertEquals(64, hash.length)
    }

    @Test
    fun `pinned ecdsa tcp handshake authenticates valid peer and rejects mismatched fingerprint`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val androidIdentity = DeviceIdentityManager("test_android")
        val windowsIdentity = DeviceIdentityManager("test_windows")
        val windowsFp = windowsIdentity.computeFingerprint()
        val transport = SecureControlTransport(androidIdentity, scope)

        ServerSocket(0).use { server ->
            val port = server.localPort
            val serverJob = launch(Dispatchers.IO) {
                server.accept().use { client ->
                    val input = DataInputStream(client.getInputStream())
                    val out = DataOutputStream(client.getOutputStream())
                    val req = ControlFrameCodec.readEnvelope(input) as DecodeResult.Valid
                    val nonce = req.envelope.nonce!!
                    val pubB64 = Base64.getEncoder().encodeToString(windowsIdentity.getOrCreateKeyPair().public.encoded)
                    val sigB64 = Base64.getEncoder().encodeToString(
                        windowsIdentity.signPayload("windows-peer-1|$nonce".toByteArray(Charsets.UTF_8))
                    )
                    ControlFrameCodec.writeEnvelope(
                        out,
                        ProtocolEnvelope(
                            messageType = MessageType.HELLO,
                            correlationId = req.envelope.messageId,
                            sourceDeviceId = "windows-peer-1",
                            targetDeviceId = req.envelope.sourceDeviceId,
                            status = "success",
                            payload = mapOf(
                                "displayName" to "Workstation-Win11",
                                "publicKey" to pubB64,
                                "fingerprint" to windowsFp,
                                "signature" to sigB64
                            )
                        )
                    )
                }
            }

            val ok = transport.connectToPinnedPeer(
                localDeviceId = "android-peer-1",
                localDisplayName = "OnePlus Nord CE 2",
                peerDeviceId = "windows-peer-1",
                peerDisplayName = "Workstation-Win11",
                peerHost = "127.0.0.1",
                peerPort = port,
                expectedFingerprint = windowsFp
            )
            serverJob.join()
            assertTrue("Expected pinned ECDSA handshake to succeed", ok.isSuccess)
            transport.disconnect()
        }

        // Now verify mismatched pinned fingerprint is strictly rejected
        ServerSocket(0).use { server ->
            val port = server.localPort
            val serverJob = launch(Dispatchers.IO) {
                server.accept().use { client ->
                    val input = DataInputStream(client.getInputStream())
                    val out = DataOutputStream(client.getOutputStream())
                    val req = ControlFrameCodec.readEnvelope(input) as DecodeResult.Valid
                    val nonce = req.envelope.nonce!!
                    val pubB64 = Base64.getEncoder().encodeToString(windowsIdentity.getOrCreateKeyPair().public.encoded)
                    val sigB64 = Base64.getEncoder().encodeToString(
                        windowsIdentity.signPayload("windows-peer-1|$nonce".toByteArray(Charsets.UTF_8))
                    )
                    ControlFrameCodec.writeEnvelope(
                        out,
                        ProtocolEnvelope(
                            messageType = MessageType.HELLO,
                            correlationId = req.envelope.messageId,
                            sourceDeviceId = "windows-peer-1",
                            targetDeviceId = req.envelope.sourceDeviceId,
                            status = "success",
                            payload = mapOf(
                                "publicKey" to pubB64,
                                "fingerprint" to windowsFp,
                                "signature" to sigB64
                            )
                        )
                    )
                }
            }

            val rejected = transport.connectToPinnedPeer(
                localDeviceId = "android-peer-1",
                localDisplayName = "OnePlus Nord CE 2",
                peerDeviceId = "windows-peer-1",
                peerDisplayName = "Workstation-Win11",
                peerHost = "127.0.0.1",
                peerPort = port,
                expectedFingerprint = "00:00:00:00:00:00:00:00:00:00:00:00:00:00:00:00"
            )
            serverJob.join()
            assertTrue("Expected mismatched fingerprint to be rejected", rejected.isFailure)
        }
    }

    @Test
    fun `live pairing handshake exchanges signed ecdsa keys derives matching sas and confirms cleanly`() = runBlocking {
        val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
        val androidIdentity = DeviceIdentityManager("pair_android")
        val windowsIdentity = DeviceIdentityManager("pair_windows")
        val windowsFp = windowsIdentity.computeFingerprint()
        val transport = SecureControlTransport(androidIdentity, scope)
        val inviteNonce = "live-invite-nonce-2026"

        ServerSocket(0).use { server ->
            val port = server.localPort
            val serverJob = launch(Dispatchers.IO) {
                // 1. Handle PAIR_REQUEST
                server.accept().use { client ->
                    val input = DataInputStream(client.getInputStream())
                    val out = DataOutputStream(client.getOutputStream())
                    val req = ControlFrameCodec.readEnvelope(input) as DecodeResult.Valid
                    assertEquals(MessageType.PAIR_REQUEST, req.envelope.messageType)
                    val nonce = req.envelope.nonce!!
                    val pubB64 = Base64.getEncoder().encodeToString(windowsIdentity.getOrCreateKeyPair().public.encoded)
                    val sigB64 = Base64.getEncoder().encodeToString(
                        windowsIdentity.signPayload("windows-live-1|$nonce".toByteArray(Charsets.UTF_8))
                    )
                    ControlFrameCodec.writeEnvelope(
                        out,
                        ProtocolEnvelope(
                            messageType = MessageType.PAIR_CHALLENGE,
                            correlationId = req.envelope.messageId,
                            sourceDeviceId = "windows-live-1",
                            targetDeviceId = req.envelope.sourceDeviceId,
                            status = "success",
                            payload = mapOf(
                                "displayName" to "My-Windows-PC",
                                "platform" to "WINDOWS",
                                "publicKey" to pubB64,
                                "fingerprint" to windowsFp,
                                "inviteNonce" to inviteNonce,
                                "signature" to sigB64
                            )
                        )
                    )
                }

                // 2. Handle PAIR_CONFIRM
                server.accept().use { client ->
                    val input = DataInputStream(client.getInputStream())
                    val out = DataOutputStream(client.getOutputStream())
                    val confirm = ControlFrameCodec.readEnvelope(input) as DecodeResult.Valid
                    assertEquals(MessageType.PAIR_CONFIRM, confirm.envelope.messageType)
                    ControlFrameCodec.writeEnvelope(
                        out,
                        ProtocolEnvelope(
                            messageType = MessageType.PAIR_CONFIRM,
                            correlationId = confirm.envelope.messageId,
                            sourceDeviceId = "windows-live-1",
                            targetDeviceId = confirm.envelope.sourceDeviceId,
                            status = "success"
                        )
                    )
                }
            }

            // Simulate discovering Windows with only a 23-char prefix -> live handshake upgrades to verified full fingerprint!
            val offerRes = transport.probePeerIdentityAndRequestPairing(
                localDeviceId = "android-live-1",
                localDisplayName = "OnePlus Nord CE 2",
                peerHost = "127.0.0.1",
                peerPort = port,
                inviteNonce = inviteNonce,
                expectedFingerprint = windowsFp.take(23)
            )
            assertTrue("Expected live pairing probe to succeed", offerRes.isSuccess)
            val offer = offerRes.getOrThrow()
            assertEquals(windowsFp, offer.verifiedFullFingerprint)

            val sas = SasVerifier.deriveVerificationCode(
                initiatorDeviceId = "android-live-1",
                responderDeviceId = offer.peerDeviceId,
                initiatorFingerprint = androidIdentity.computeFingerprint(),
                responderFingerprint = offer.verifiedFullFingerprint,
                inviteNonce = offer.inviteNonce
            )

            val confirmRes = transport.sendPairingConfirmation(
                localDeviceId = "android-live-1",
                localDisplayName = "OnePlus Nord CE 2",
                peerDeviceId = offer.peerDeviceId,
                peerHost = "127.0.0.1",
                peerPort = port,
                inviteNonce = offer.inviteNonce,
                sasCode = sas
            )
            serverJob.join()
            assertTrue("Expected pairing confirmation to succeed", confirmRes.isSuccess)
            assertEquals("success", confirmRes.getOrThrow())
        }
    }
}
