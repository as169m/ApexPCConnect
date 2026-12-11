package com.example.core.protocol

import org.json.JSONException
import org.json.JSONObject
import java.security.MessageDigest
import java.security.SecureRandom
import java.util.Base64
import java.util.UUID
import java.util.concurrent.ConcurrentHashMap
import kotlin.math.abs

object ProtocolConstants {
    const val PROTOCOL_VERSION = 1
    const val SERVICE_TYPE = "_apexconnect._tcp."
    const val SERVICE_TYPE_NO_DOT = "_apexconnect._tcp"
    const val DEFAULT_CONTROL_PORT = 51420
    const val DEFAULT_TRANSFER_PORT = 51421
    const val DEFAULT_DISCOVERY_UDP_PORT = 51422
    const val MAX_CONTROL_FRAME_BYTES = 1_048_576 // 1 MiB
    const val PAIRING_INVITATION_TTL_MS = 180_000L // 3 minutes
    const val REPLAY_WINDOW_MS = 300_000L // ±5 minutes
    const val NONCE_CACHE_TTL_MS = 600_000L // 10 minutes
    const val DEFAULT_CHUNK_SIZE = 262_144 // 256 KiB
    const val HEARTBEAT_INTERVAL_MS = 15_000L
    const val IDLE_TIMEOUT_MS = 45_000L
}

enum class MessageType(val wireValue: String) {
    HELLO("hello"),
    PAIR_REQUEST("pair_request"),
    PAIR_CHALLENGE("pair_challenge"),
    PAIR_CONFIRM("pair_confirm"),
    PAIR_REJECT("pair_reject"),
    REQUEST("request"),
    RESPONSE("response"),
    EVENT("event"),
    PING("ping"),
    PONG("pong"),
    EMERGENCY_STOP("emergency_stop");

    companion object {
        fun fromWire(value: String): MessageType? =
            entries.firstOrNull { it.wireValue.equals(value, ignoreCase = true) }
    }
}

enum class ProtocolErrorCode(val wireCode: String) {
    ERR_UNSUPPORTED_VERSION("ERR_UNSUPPORTED_VERSION"),
    ERR_INVALID_ENVELOPE("ERR_INVALID_ENVELOPE"),
    ERR_UNTRUSTED_PEER("ERR_UNTRUSTED_PEER"),
    ERR_IDENTITY_MISMATCH("ERR_IDENTITY_MISMATCH"),
    ERR_CAPABILITY_DENIED("ERR_CAPABILITY_DENIED"),
    ERR_REPLAY_DETECTED("ERR_REPLAY_DETECTED"),
    ERR_PAIRING_EXPIRED("ERR_PAIRING_EXPIRED"),
    ERR_RATE_LIMITED("ERR_RATE_LIMITED"),
    ERR_INVALID_PATH("ERR_INVALID_PATH"),
    ERR_CHECKSUM_MISMATCH("ERR_CHECKSUM_MISMATCH"),
    ERR_EMERGENCY_STOP("ERR_EMERGENCY_STOP"),
    ERR_PAYLOAD_TOO_LARGE("ERR_PAYLOAD_TOO_LARGE"),
    ERR_COMMAND_NOT_ALLOWLISTED("ERR_COMMAND_NOT_ALLOWLISTED")
}

data class ProtocolEnvelope(
    val protocolVersion: Int = ProtocolConstants.PROTOCOL_VERSION,
    val messageId: String = UUID.randomUUID().toString(),
    val correlationId: String? = null,
    val messageType: MessageType,
    val sourceDeviceId: String,
    val targetDeviceId: String? = null,
    val capability: String? = null,
    val timestamp: Long = System.currentTimeMillis(),
    val nonce: String? = generateNonce(),
    val status: String? = null,
    val errorCode: String? = null,
    val errorMessage: String? = null,
    val payload: Map<String, Any?> = emptyMap()
) {
    companion object {
        private val secureRandom = SecureRandom()

        fun generateNonce(): String {
            val bytes = ByteArray(16)
            secureRandom.nextBytes(bytes)
            return Base64.getUrlEncoder().withoutPadding().encodeToString(bytes)
        }
    }
}

sealed class DecodeResult {
    data class Valid(val envelope: ProtocolEnvelope) : DecodeResult()
    data class Invalid(val errorCode: ProtocolErrorCode, val reason: String) : DecodeResult()
}

object ProtocolCodec {
    private val capabilityRegex = Regex("^[a-z]+(\\.[a-z_]+)+$")

    fun encode(envelope: ProtocolEnvelope): ByteArray {
        val json = JSONObject().apply {
            put("protocolVersion", envelope.protocolVersion)
            put("messageId", envelope.messageId)
            if (envelope.correlationId != null) put("correlationId", envelope.correlationId)
            put("messageType", envelope.messageType.wireValue)
            put("sourceDeviceId", envelope.sourceDeviceId)
            if (envelope.targetDeviceId != null) put("targetDeviceId", envelope.targetDeviceId)
            if (envelope.capability != null) put("capability", envelope.capability)
            put("timestamp", envelope.timestamp)
            if (envelope.nonce != null) put("nonce", envelope.nonce)
            if (envelope.status != null) put("status", envelope.status)
            if (envelope.errorCode != null) put("errorCode", envelope.errorCode)
            if (envelope.errorMessage != null) put("errorMessage", envelope.errorMessage)
            put("payload", mapToJsonObject(envelope.payload))
        }
        val bytes = json.toString().toByteArray(Charsets.UTF_8)
        require(bytes.size <= ProtocolConstants.MAX_CONTROL_FRAME_BYTES) {
            "Encoded frame exceeds ${ProtocolConstants.MAX_CONTROL_FRAME_BYTES} bytes"
        }
        return bytes
    }

    fun decode(bytes: ByteArray): DecodeResult {
        if (bytes.size > ProtocolConstants.MAX_CONTROL_FRAME_BYTES) {
            return DecodeResult.Invalid(
                ProtocolErrorCode.ERR_PAYLOAD_TOO_LARGE,
                "Frame size ${bytes.size} exceeds limit"
            )
        }
        return try {
            val root = JSONObject(String(bytes, Charsets.UTF_8))
            val version = root.optInt("protocolVersion", -1)
            if (version != ProtocolConstants.PROTOCOL_VERSION) {
                return DecodeResult.Invalid(
                    ProtocolErrorCode.ERR_UNSUPPORTED_VERSION,
                    "Unsupported protocolVersion=$version"
                )
            }
            val messageId = root.optString("messageId", "")
            val sourceDeviceId = root.optString("sourceDeviceId", "")
            val messageTypeWire = root.optString("messageType", "")
            val messageType = MessageType.fromWire(messageTypeWire)
            if (messageId.length < 8 || sourceDeviceId.length < 8 || messageType == null) {
                return DecodeResult.Invalid(
                    ProtocolErrorCode.ERR_INVALID_ENVELOPE,
                    "Missing or malformed required envelope fields"
                )
            }
            val capability = root.optStringOrNull("capability")
            if (capability != null && !capabilityRegex.matches(capability)) {
                return DecodeResult.Invalid(
                    ProtocolErrorCode.ERR_INVALID_ENVELOPE,
                    "Invalid capability identifier syntax"
                )
            }
            val payloadObj = root.optJSONObject("payload") ?: JSONObject()
            DecodeResult.Valid(
                ProtocolEnvelope(
                    protocolVersion = version,
                    messageId = messageId,
                    correlationId = root.optStringOrNull("correlationId"),
                    messageType = messageType,
                    sourceDeviceId = sourceDeviceId,
                    targetDeviceId = root.optStringOrNull("targetDeviceId"),
                    capability = capability,
                    timestamp = root.optLong("timestamp", 0L),
                    nonce = root.optStringOrNull("nonce"),
                    status = root.optStringOrNull("status"),
                    errorCode = root.optStringOrNull("errorCode"),
                    errorMessage = root.optStringOrNull("errorMessage"),
                    payload = jsonObjectToMap(payloadObj)
                )
            )
        } catch (e: JSONException) {
            DecodeResult.Invalid(
                ProtocolErrorCode.ERR_INVALID_ENVELOPE,
                "Malformed JSON envelope: ${e.message}"
            )
        }
    }

    private fun JSONObject.optStringOrNull(key: String): String? =
        if (!has(key) || isNull(key)) null else optString(key).takeIf { it.isNotEmpty() }

    private fun mapToJsonObject(map: Map<String, Any?>): JSONObject {
        val obj = JSONObject()
        for ((k, v) in map) {
            when (v) {
                null -> obj.put(k, JSONObject.NULL)
                is Map<*, *> -> {
                    @Suppress("UNCHECKED_CAST")
                    obj.put(k, mapToJsonObject(v as Map<String, Any?>))
                }
                is List<*> -> obj.put(k, org.json.JSONArray(v))
                else -> obj.put(k, v)
            }
        }
        return obj
    }

    private fun jsonObjectToMap(obj: JSONObject): Map<String, Any?> {
        val result = linkedMapOf<String, Any?>()
        val keys = obj.keys()
        while (keys.hasNext()) {
            val key = keys.next()
            val value = obj.get(key)
            result[key] = when (value) {
                JSONObject.NULL -> null
                is JSONObject -> jsonObjectToMap(value)
                is org.json.JSONArray -> (0 until value.length()).map { value.get(it) }
                else -> value
            }
        }
        return result
    }
}

data class PairingInvitation(
    val version: Int = ProtocolConstants.PROTOCOL_VERSION,
    val deviceId: String,
    val displayName: String,
    val platform: String,
    val host: String,
    val port: Int = ProtocolConstants.DEFAULT_CONTROL_PORT,
    val fingerprint: String,
    val inviteNonce: String = ProtocolEnvelope.generateNonce(),
    val expiresAt: Long = System.currentTimeMillis() + ProtocolConstants.PAIRING_INVITATION_TTL_MS
) {
    fun isExpired(nowMs: Long = System.currentTimeMillis()): Boolean = nowMs > expiresAt

    fun toJsonString(): String = JSONObject().apply {
        put("v", version)
        put("deviceId", deviceId)
        put("displayName", displayName)
        put("platform", platform)
        put("host", host)
        put("port", port)
        put("fingerprint", fingerprint)
        put("inviteNonce", inviteNonce)
        put("expiresAt", expiresAt)
    }.toString()

    companion object {
        fun parse(raw: String): PairingInvitation? {
            return try {
                val trimmed = raw.trim()
                val json = JSONObject(trimmed)
                val v = json.optInt("v", 1)
                if (v != ProtocolConstants.PROTOCOL_VERSION) return null
                val deviceId = json.optString("deviceId", "")
                val displayName = json.optString("displayName", "")
                val platform = json.optString("platform", "WINDOWS")
                val host = json.optString("host", "")
                val port = json.optInt("port", ProtocolConstants.DEFAULT_CONTROL_PORT)
                val fingerprint = json.optString("fingerprint", "")
                val inviteNonce = json.optString("inviteNonce", "")
                val expiresAt = json.optLong("expiresAt", 0L)
                if (deviceId.length < 8 || host.isBlank() || fingerprint.length < 16 || inviteNonce.length < 8 || port !in 1..65535) {
                    return null
                }
                PairingInvitation(
                    version = v,
                    deviceId = deviceId,
                    displayName = displayName.ifBlank { "Unnamed Device" },
                    platform = platform,
                    host = host,
                    port = port,
                    fingerprint = fingerprint.uppercase(),
                    inviteNonce = inviteNonce,
                    expiresAt = expiresAt
                )
            } catch (_: Exception) {
                null
            }
        }
    }
}

/**
 * Deterministic cross-platform Short Authentication String (SAS) verifier.
 * Matches Windows C# Apex.Connect.Protocol.SasVerifier bit-for-bit.
 * Never used as an encryption key — strictly for human out-of-band verification.
 */
object SasVerifier {
    fun buildCanonicalTranscript(
        initiatorDeviceId: String,
        responderDeviceId: String,
        initiatorFingerprint: String,
        responderFingerprint: String,
        inviteNonce: String
    ): String {
        val sortedIds = listOf(initiatorDeviceId.trim(), responderDeviceId.trim()).sorted()
        val sortedFps = listOf(
            initiatorFingerprint.trim().uppercase(),
            responderFingerprint.trim().uppercase()
        ).sorted()
        return "APEX-CONNECT-PAIR-V1|${sortedIds[0]}|${sortedIds[1]}|${sortedFps[0]}|${sortedFps[1]}|${inviteNonce.trim()}"
    }

    fun deriveVerificationCode(
        initiatorDeviceId: String,
        responderDeviceId: String,
        initiatorFingerprint: String,
        responderFingerprint: String,
        inviteNonce: String
    ): String {
        val transcript = buildCanonicalTranscript(
            initiatorDeviceId,
            responderDeviceId,
            initiatorFingerprint,
            responderFingerprint,
            inviteNonce
        )
        val digest = MessageDigest.getInstance("SHA-256")
            .digest(transcript.toByteArray(Charsets.UTF_8))
        val value = (
            ((digest[0].toInt() and 0x7F) shl 24) or
                ((digest[1].toInt() and 0xFF) shl 16) or
                ((digest[2].toInt() and 0xFF) shl 8) or
                (digest[3].toInt() and 0xFF)
            ) % 1_000_000
        val padded = value.toString().padStart(6, '0')
        return "${padded.substring(0, 3)}-${padded.substring(3, 6)}"
    }
}

/**
 * Sliding-window replay protection + pairing attempt rate limiter.
 */
class ReplayGuard(
    private val windowMs: Long = ProtocolConstants.REPLAY_WINDOW_MS,
    private val cacheTtlMs: Long = ProtocolConstants.NONCE_CACHE_TTL_MS
) {
    private val seenNonces = ConcurrentHashMap<String, Long>()
    private val failedPairAttempts = ConcurrentHashMap<String, MutableList<Long>>()

    fun validateFreshness(peerId: String, nonce: String?, timestampMs: Long, nowMs: Long = System.currentTimeMillis()): Boolean {
        if (nonce.isNullOrBlank() || nonce.length < 8) return false
        if (abs(nowMs - timestampMs) > windowMs) return false
        pruneExpired(nowMs)
        val key = "$peerId:$nonce"
        val existing = seenNonces.putIfAbsent(key, nowMs)
        return existing == null
    }

    fun recordPairingAttemptAllowed(peerKey: String, nowMs: Long = System.currentTimeMillis(), maxAttempts: Int = 5): Boolean {
        val attempts = failedPairAttempts.computeIfAbsent(peerKey) { mutableListOf() }
        synchronized(attempts) {
            attempts.removeAll { nowMs - it > windowMs }
            if (attempts.size >= maxAttempts) return false
            attempts.add(nowMs)
            return true
        }
    }

    private fun pruneExpired(nowMs: Long) {
        val iterator = seenNonces.entries.iterator()
        while (iterator.hasNext()) {
            val entry = iterator.next()
            if (nowMs - entry.value > cacheTtlMs) {
                iterator.remove()
            }
        }
    }
}
