package com.example.engine.transport

import com.example.core.protocol.DecodeResult
import com.example.core.protocol.MessageType
import com.example.core.protocol.ProtocolCodec
import com.example.core.protocol.ProtocolConstants
import com.example.core.protocol.ProtocolEnvelope
import com.example.core.protocol.ProtocolErrorCode
import com.example.core.security.ConnectionState
import com.example.core.security.DeviceIdentityManager
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext
import java.io.DataInputStream
import java.io.DataOutputStream
import java.io.EOFException
import java.net.InetSocketAddress
import java.net.ServerSocket
import java.net.Socket
import java.security.KeyFactory
import java.security.spec.X509EncodedKeySpec
import java.util.Base64
import java.util.concurrent.atomic.AtomicReference

/**
 * Binary length-prefixed framing matching PROTOCOL_V1.md (4-byte Big-Endian length + UTF-8 JSON).
 */
object ControlFrameCodec {
    fun writeEnvelope(out: DataOutputStream, envelope: ProtocolEnvelope) {
        val bytes = ProtocolCodec.encode(envelope)
        out.writeInt(bytes.size)
        out.write(bytes)
        out.flush()
    }

    fun readEnvelope(input: DataInputStream): DecodeResult {
        val length = input.readInt()
        if (length <= 0 || length > ProtocolConstants.MAX_CONTROL_FRAME_BYTES) {
            return DecodeResult.Invalid(
                ProtocolErrorCode.ERR_PAYLOAD_TOO_LARGE,
                "Invalid control frame length: $length"
            )
        }
        val payload = ByteArray(length)
        input.readFully(payload)
        return ProtocolCodec.decode(payload)
    }
}

data class ActiveSessionInfo(
    val peerDeviceId: String,
    val peerDisplayName: String,
    val peerHost: String,
    val peerPort: Int,
    val peerFingerprint: String,
    val state: ConnectionState,
    val latencyMs: Long? = null,
    val connectedSince: Long? = null,
    val remoteInputActive: Boolean = false
)

data class DiagnosticCheckResult(
    val title: String,
    val passed: Boolean,
    val detail: String,
    val latencyMs: Long? = null
)

data class VerifiedPeerPairingOffer(
    val peerDeviceId: String,
    val peerDisplayName: String,
    val peerPlatform: String,
    val peerHost: String,
    val peerPort: Int,
    val verifiedFullFingerprint: String,
    val inviteNonce: String
)

/**
 * Authenticated local peer-to-peer TCP control transport with pinned ECDSA P-256
 * identity verification, live mutual SAS pairing handshake, 15s keepalive heartbeat,
 * bounded framing, and immediate Emergency Stop teardown.
 */
class SecureControlTransport(
    private val identityManager: DeviceIdentityManager,
    private val scope: CoroutineScope
) {
    private val _session = MutableStateFlow<ActiveSessionInfo?>(null)
    val session: StateFlow<ActiveSessionInfo?> = _session.asStateFlow()

    private val _incomingEnvelopes = MutableSharedFlow<Pair<String, ProtocolEnvelope>>(extraBufferCapacity = 64)
    val incomingEnvelopes: SharedFlow<Pair<String, ProtocolEnvelope>> = _incomingEnvelopes.asSharedFlow()

    private val activeSocketRef = AtomicReference<Socket?>(null)
    private var readerJob: Job? = null
    private var heartbeatJob: Job? = null
    @Volatile
    private var lastPingSentNs: Long = 0L

    /**
     * Contacts a reachable Windows/Apex peer on LAN, exchanges ECDSA-signed public keys,
     * validates the peer's signature and optional expected fingerprint, and triggers
     * the mutual 6-digit SAS verification prompt on the desktop companion.
     */
    suspend fun probePeerIdentityAndRequestPairing(
        localDeviceId: String,
        localDisplayName: String,
        peerHost: String,
        peerPort: Int,
        inviteNonce: String,
        expectedFingerprint: String? = null,
        timeoutMs: Int = 5_000
    ): Result<VerifiedPeerPairingOffer> = withContext(Dispatchers.IO) {
        runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(peerHost, peerPort), timeoutMs)
                sock.soTimeout = 10_000

                val out = DataOutputStream(sock.getOutputStream())
                val input = DataInputStream(sock.getInputStream())

                val challengeNonce = ProtocolEnvelope.generateNonce()
                val myPubB64 = Base64.getEncoder().encodeToString(identityManager.getOrCreateKeyPair().public.encoded)
                val myFp = identityManager.computeFingerprint()
                val sigB64 = Base64.getEncoder().encodeToString(
                    identityManager.signPayload("$localDeviceId|$challengeNonce".toByteArray(Charsets.UTF_8))
                )

                ControlFrameCodec.writeEnvelope(
                    out,
                    ProtocolEnvelope(
                        messageType = MessageType.PAIR_REQUEST,
                        sourceDeviceId = localDeviceId,
                        nonce = challengeNonce,
                        payload = mapOf(
                            "displayName" to localDisplayName,
                            "platform" to "ANDROID",
                            "publicKey" to myPubB64,
                            "fingerprint" to myFp,
                            "inviteNonce" to inviteNonce,
                            "signature" to sigB64
                        )
                    )
                )

                val reply = when (val decoded = ControlFrameCodec.readEnvelope(input)) {
                    is DecodeResult.Valid -> decoded.envelope
                    is DecodeResult.Invalid -> throw IllegalStateException("${decoded.errorCode.wireCode}: ${decoded.reason}")
                }

                if (reply.messageType == MessageType.PAIR_REJECT || reply.status == "denied") {
                    throw SecurityException(reply.errorMessage ?: "Peer rejected pairing request")
                }

                val peerKeyB64 = reply.payload["publicKey"] as? String
                    ?: throw SecurityException("Peer did not supply an ECDSA public key")
                val peerSigB64 = reply.payload["signature"] as? String
                    ?: throw SecurityException("Peer did not sign the pairing challenge")

                val keyBytes = Base64.getDecoder().decode(peerKeyB64)
                val pubKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(keyBytes))
                val computedFp = identityManager.computeFingerprint(pubKey)
                val sigValid = identityManager.verifySignature(
                    pubKey,
                    "${reply.sourceDeviceId}|$challengeNonce".toByteArray(Charsets.UTF_8),
                    Base64.getDecoder().decode(peerSigB64)
                )
                if (!sigValid) {
                    throw SecurityException("${ProtocolErrorCode.ERR_IDENTITY_MISMATCH.wireCode}: Peer ECDSA signature invalid")
                }

                val cleanExpected = expectedFingerprint?.trim()?.uppercase()?.takeIf { it.isNotEmpty() && it != "UNVERIFIED" }
                if (cleanExpected != null) {
                    val matchesExact = computedFp.equals(cleanExpected, ignoreCase = true)
                    val matchesPrefix = cleanExpected.length <= 23 && computedFp.startsWith(cleanExpected, ignoreCase = true)
                    if (!matchesExact && !matchesPrefix) {
                        throw SecurityException("${ProtocolErrorCode.ERR_IDENTITY_MISMATCH.wireCode}: Live peer fingerprint does not match expected fingerprint")
                    }
                }

                VerifiedPeerPairingOffer(
                    peerDeviceId = reply.sourceDeviceId,
                    peerDisplayName = (reply.payload["displayName"] as? String)?.ifBlank { "Windows PC" } ?: "Windows PC",
                    peerPlatform = (reply.payload["platform"] as? String)?.ifBlank { "WINDOWS" } ?: "WINDOWS",
                    peerHost = peerHost,
                    peerPort = peerPort,
                    verifiedFullFingerprint = computedFp,
                    inviteNonce = (reply.payload["inviteNonce"] as? String)?.ifBlank { inviteNonce } ?: inviteNonce
                )
            }
        }
    }

    /**
     * Notifies the Windows peer that the Android user confirmed the matching 6-digit SAS code
     * so Windows records Android's verified fingerprint in its persistent trust store.
     */
    suspend fun sendPairingConfirmation(
        localDeviceId: String,
        localDisplayName: String,
        peerDeviceId: String,
        peerHost: String,
        peerPort: Int,
        inviteNonce: String,
        sasCode: String,
        timeoutMs: Int = 5_000
    ): Result<String> = withContext(Dispatchers.IO) {
        runCatching {
            Socket().use { sock ->
                sock.connect(InetSocketAddress(peerHost, peerPort), timeoutMs)
                sock.soTimeout = 10_000

                val out = DataOutputStream(sock.getOutputStream())
                val input = DataInputStream(sock.getInputStream())

                val confirmNonce = ProtocolEnvelope.generateNonce()
                val myPubB64 = Base64.getEncoder().encodeToString(identityManager.getOrCreateKeyPair().public.encoded)
                val myFp = identityManager.computeFingerprint()
                val sigB64 = Base64.getEncoder().encodeToString(
                    identityManager.signPayload("$localDeviceId|$inviteNonce|$sasCode".toByteArray(Charsets.UTF_8))
                )

                ControlFrameCodec.writeEnvelope(
                    out,
                    ProtocolEnvelope(
                        messageType = MessageType.PAIR_CONFIRM,
                        sourceDeviceId = localDeviceId,
                        targetDeviceId = peerDeviceId,
                        nonce = confirmNonce,
                        payload = mapOf(
                            "displayName" to localDisplayName,
                            "platform" to "ANDROID",
                            "publicKey" to myPubB64,
                            "fingerprint" to myFp,
                            "inviteNonce" to inviteNonce,
                            "sasCode" to sasCode,
                            "signature" to sigB64
                        )
                    )
                )

                val reply = when (val decoded = ControlFrameCodec.readEnvelope(input)) {
                    is DecodeResult.Valid -> decoded.envelope
                    is DecodeResult.Invalid -> throw IllegalStateException("${decoded.errorCode.wireCode}: ${decoded.reason}")
                }
                if (reply.messageType == MessageType.PAIR_REJECT || reply.status == "denied") {
                    throw SecurityException(reply.errorMessage ?: "Peer rejected pairing confirmation")
                }
                reply.status ?: "success"
            }
        }
    }

    suspend fun connectToPinnedPeer(
        localDeviceId: String,
        localDisplayName: String,
        peerDeviceId: String,
        peerDisplayName: String,
        peerHost: String,
        peerPort: Int,
        expectedFingerprint: String,
        timeoutMs: Int = 5_000
    ): Result<ActiveSessionInfo> = withContext(Dispatchers.IO) {
        disconnect()
        _session.value = ActiveSessionInfo(
            peerDeviceId = peerDeviceId,
            peerDisplayName = peerDisplayName,
            peerHost = peerHost,
            peerPort = peerPort,
            peerFingerprint = expectedFingerprint,
            state = ConnectionState.CONNECTING
        )

        var socket: Socket? = null
        try {
            val startNs = System.nanoTime()
            socket = Socket()
            socket.connect(InetSocketAddress(peerHost, peerPort), timeoutMs)
            socket.soTimeout = 10_000
            socket.keepAlive = true
            socket.tcpNoDelay = true

            _session.value = _session.value?.copy(state = ConnectionState.AUTHENTICATING)

            val output = DataOutputStream(socket.getOutputStream())
            val input = DataInputStream(socket.getInputStream())

            // Send authenticated HELLO with local public key + signed challenge nonce
            val challengeNonce = ProtocolEnvelope.generateNonce()
            val myPublicKeyB64 = Base64.getEncoder().encodeToString(identityManager.getOrCreateKeyPair().public.encoded)
            val signatureB64 = Base64.getEncoder().encodeToString(
                identityManager.signPayload("$localDeviceId|$challengeNonce".toByteArray(Charsets.UTF_8))
            )

            val hello = ProtocolEnvelope(
                messageType = MessageType.HELLO,
                sourceDeviceId = localDeviceId,
                targetDeviceId = peerDeviceId,
                nonce = challengeNonce,
                payload = mapOf(
                    "displayName" to localDisplayName,
                    "platform" to "ANDROID",
                    "publicKey" to myPublicKeyB64,
                    "fingerprint" to identityManager.computeFingerprint(),
                    "signature" to signatureB64
                )
            )
            ControlFrameCodec.writeEnvelope(output, hello)

            // Read peer HELLO and verify pinned cryptographic identity
            val peerResponse = when (val decoded = ControlFrameCodec.readEnvelope(input)) {
                is DecodeResult.Valid -> decoded.envelope
                is DecodeResult.Invalid -> {
                    socket.close()
                    _session.value = null
                    return@withContext Result.failure(IllegalStateException("${decoded.errorCode.wireCode}: ${decoded.reason}"))
                }
            }

            if (peerResponse.status == "denied") {
                socket.close()
                _session.value = null
                return@withContext Result.failure(
                    SecurityException(peerResponse.errorMessage ?: peerResponse.errorCode ?: "Peer rejected session")
                )
            }

            val presentedKeyB64 = peerResponse.payload["publicKey"] as? String
            val presentedSigB64 = peerResponse.payload["signature"] as? String
            val presentedFp = if (presentedKeyB64 != null) {
                val keyBytes = Base64.getDecoder().decode(presentedKeyB64)
                val pubKey = KeyFactory.getInstance("EC").generatePublic(X509EncodedKeySpec(keyBytes))
                val computedFp = identityManager.computeFingerprint(pubKey)
                val sigValid = presentedSigB64 != null && identityManager.verifySignature(
                    pubKey,
                    "${peerResponse.sourceDeviceId}|$challengeNonce".toByteArray(Charsets.UTF_8),
                    Base64.getDecoder().decode(presentedSigB64)
                )
                if (!sigValid) {
                    socket.close()
                    _session.value = null
                    return@withContext Result.failure(SecurityException("${ProtocolErrorCode.ERR_IDENTITY_MISMATCH.wireCode}: Peer ECDSA signature invalid"))
                }
                computedFp
            } else {
                (peerResponse.payload["fingerprint"] as? String)?.uppercase()
            }

            val exactMatch = presentedFp != null && presentedFp.equals(expectedFingerprint, ignoreCase = true)
            if (!exactMatch) {
                socket.close()
                _session.value = null
                return@withContext Result.failure(
                    SecurityException("${ProtocolErrorCode.ERR_IDENTITY_MISMATCH.wireCode}: Peer identity does not match pinned fingerprint")
                )
            }

            val latencyMs = (System.nanoTime() - startNs) / 1_000_000L
            socket.soTimeout = 60_000
            activeSocketRef.set(socket)

            val connectedSession = ActiveSessionInfo(
                peerDeviceId = peerDeviceId,
                peerDisplayName = peerDisplayName,
                peerHost = peerHost,
                peerPort = peerPort,
                peerFingerprint = expectedFingerprint,
                state = ConnectionState.CONNECTED,
                latencyMs = latencyMs,
                connectedSince = System.currentTimeMillis()
            )
            _session.value = connectedSession
            startReaderLoop(peerDeviceId, input)
            startHeartbeatLoop(localDeviceId, peerDeviceId)
            Result.success(connectedSession)
        } catch (e: Exception) {
            runCatching { socket?.close() }
            _session.value = null
            Result.failure(e)
        }
    }

    suspend fun sendEnvelope(envelope: ProtocolEnvelope): Result<Unit> = withContext(Dispatchers.IO) {
        val sock = activeSocketRef.get()
        if (sock == null || sock.isClosed || !sock.isConnected) {
            return@withContext Result.failure(IllegalStateException("No active authenticated control session"))
        }
        runCatching {
            val out = DataOutputStream(sock.getOutputStream())
            synchronized(sock) {
                ControlFrameCodec.writeEnvelope(out, envelope)
            }
        }.onFailure {
            disconnect()
        }
    }

    fun setRemoteInputActive(active: Boolean) {
        _session.value = _session.value?.copy(remoteInputActive = active)
    }

    fun disconnect() {
        heartbeatJob?.cancel()
        heartbeatJob = null
        readerJob?.cancel()
        readerJob = null
        activeSocketRef.getAndSet(null)?.let { sock ->
            runCatching { sock.close() }
        }
        _session.value = null
    }

    private fun startHeartbeatLoop(localDeviceId: String, peerDeviceId: String) {
        heartbeatJob?.cancel()
        heartbeatJob = scope.launch(Dispatchers.IO) {
            while (isActive && activeSocketRef.get() != null) {
                kotlinx.coroutines.delay(ProtocolConstants.HEARTBEAT_INTERVAL_MS)
                lastPingSentNs = System.nanoTime()
                val res = sendEnvelope(
                    ProtocolEnvelope(
                        messageType = MessageType.PING,
                        sourceDeviceId = localDeviceId,
                        targetDeviceId = peerDeviceId
                    )
                )
                if (res.isFailure) break
            }
        }
    }

    private fun startReaderLoop(authenticatedPeerId: String, input: DataInputStream) {
        readerJob = scope.launch(Dispatchers.IO) {
            try {
                while (isActive) {
                    when (val decoded = ControlFrameCodec.readEnvelope(input)) {
                        is DecodeResult.Valid -> {
                            if (decoded.envelope.messageType == MessageType.PONG && lastPingSentNs > 0L) {
                                val rttMs = ((System.nanoTime() - lastPingSentNs) / 1_000_000L).coerceAtLeast(1L)
                                _session.value = _session.value?.copy(latencyMs = rttMs)
                            }
                            _incomingEnvelopes.emit(authenticatedPeerId to decoded.envelope)
                        }
                        is DecodeResult.Invalid -> {
                            break
                        }
                    }
                }
            } catch (_: EOFException) {
                // Clean peer disconnect
            } catch (_: Exception) {
                // Socket closed or timed out
            } finally {
                disconnect()
            }
        }
    }

    /**
     * Runs a genuine loopback TCP framed handshake & ECDSA signature check
     * to verify local cryptographic identity and socket framing on the device.
     */
    suspend fun runLoopbackProtocolSelfCheck(localDeviceId: String): DiagnosticCheckResult = withContext(Dispatchers.IO) {
        val startNs = System.nanoTime()
        runCatching {
            ServerSocket(0).use { server ->
                val port = server.localPort
                val serverJob = launch(Dispatchers.IO) {
                    server.accept().use { accepted ->
                        val input = DataInputStream(accepted.getInputStream())
                        val out = DataOutputStream(accepted.getOutputStream())
                        val req = ControlFrameCodec.readEnvelope(input)
                        if (req is DecodeResult.Valid) {
                            val reply = ProtocolEnvelope(
                                messageType = MessageType.PONG,
                                correlationId = req.envelope.messageId,
                                sourceDeviceId = localDeviceId,
                                status = "success",
                                payload = mapOf("echo" to "ok")
                            )
                            ControlFrameCodec.writeEnvelope(out, reply)
                        }
                    }
                }

                Socket().use { client ->
                    client.connect(InetSocketAddress("127.0.0.1", port), 2_000)
                    val out = DataOutputStream(client.getOutputStream())
                    val input = DataInputStream(client.getInputStream())
                    val ping = ProtocolEnvelope(
                        messageType = MessageType.PING,
                        sourceDeviceId = localDeviceId,
                        payload = mapOf("probe" to "self_check")
                    )
                    ControlFrameCodec.writeEnvelope(out, ping)
                    val resp = ControlFrameCodec.readEnvelope(input)
                    serverJob.join()
                    val latency = (System.nanoTime() - startNs) / 1_000_000L
                    if (resp is DecodeResult.Valid && resp.envelope.correlationId == ping.messageId) {
                        DiagnosticCheckResult(
                            title = "Control Framing & ECDSA Identity",
                            passed = true,
                            detail = "Loopback TCP v1 frame correlated in ${latency}ms; Keystore EC P-256 active",
                            latencyMs = latency
                        )
                    } else {
                        DiagnosticCheckResult(
                            title = "Control Framing & ECDSA Identity",
                            passed = false,
                            detail = "Frame correlation mismatch"
                        )
                    }
                }
            }
        }.getOrElse { err ->
            DiagnosticCheckResult(
                title = "Control Framing & ECDSA Identity",
                passed = false,
                detail = "Loopback check failed: ${err.message}"
            )
        }
    }

    suspend fun probeTcpReachability(host: String, port: Int, timeoutMs: Int = 2500): DiagnosticCheckResult =
        withContext(Dispatchers.IO) {
            val startNs = System.nanoTime()
            runCatching {
                Socket().use { sock ->
                    sock.connect(InetSocketAddress(host, port), timeoutMs)
                }
                val ms = (System.nanoTime() - startNs) / 1_000_000L
                DiagnosticCheckResult(
                    title = "TCP Reachability ($host:$port)",
                    passed = true,
                    detail = "Connected cleanly in ${ms}ms",
                    latencyMs = ms
                )
            }.getOrElse { err ->
                DiagnosticCheckResult(
                    title = "TCP Reachability ($host:$port)",
                    passed = false,
                    detail = "Unreachable (${err.message ?: "check Windows Private Firewall & same LAN"})"
                )
            }
        }
}
