package com.example.core.security

import android.os.Build
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import java.io.InputStream
import java.security.KeyPair
import java.security.KeyPairGenerator
import java.security.KeyStore
import java.security.MessageDigest
import java.security.PublicKey
import java.security.Signature
import java.security.spec.ECGenParameterSpec

data class LocalDeviceIdentity(
    val deviceId: String,
    val displayName: String,
    val fingerprint: String,
    val publicKeyBase64: String,
    val hardwareBacked: Boolean,
    val platform: DevicePlatform = DevicePlatform.ANDROID,
    val createdAt: Long = System.currentTimeMillis()
)

/**
 * Generates and protects the persistent ECDSA P-256 device identity.
 * Uses AndroidKeyStore on device; falls back cleanly to standard JCA EC keypair in Robolectric/JVM tests.
 */
class DeviceIdentityManager(
    private val keyAlias: String = "apex_connect_device_identity_v1"
) {
    @Volatile
    private var cachedKeyPair: KeyPair? = null

    @Volatile
    private var hardwareBacked: Boolean = false

    fun getOrCreateKeyPair(): KeyPair {
        cachedKeyPair?.let { return it }
        synchronized(this) {
            cachedKeyPair?.let { return it }
            val loaded = loadOrGenerateInAndroidKeyStore() ?: generateFallbackEcKeyPair()
            cachedKeyPair = loaded
            return loaded
        }
    }

    fun isHardwareBacked(): Boolean = hardwareBacked

    fun computeFingerprint(publicKey: PublicKey = getOrCreateKeyPair().public): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(publicKey.encoded)
        return digest.joinToString(":") { "%02X".format(it) }
    }

    fun compactFingerprint(fullFingerprint: String): String {
        val pairs = fullFingerprint.split(":")
        return if (pairs.size > 16) pairs.take(16).joinToString(":") else fullFingerprint
    }

    fun signPayload(data: ByteArray): ByteArray {
        val signature = Signature.getInstance("SHA256withECDSA")
        signature.initSign(getOrCreateKeyPair().private)
        signature.update(data)
        return signature.sign()
    }

    fun verifySignature(publicKey: PublicKey, data: ByteArray, sigBytes: ByteArray): Boolean {
        return try {
            val signature = Signature.getInstance("SHA256withECDSA")
            signature.initVerify(publicKey)
            signature.update(data)
            signature.verify(sigBytes)
        } catch (_: Exception) {
            false
        }
    }

    private fun loadOrGenerateInAndroidKeyStore(): KeyPair? {
        return try {
            val ks = KeyStore.getInstance("AndroidKeyStore")
            ks.load(null)
            if (ks.containsAlias(keyAlias)) {
                val entry = ks.getEntry(keyAlias, null) as? KeyStore.PrivateKeyEntry
                if (entry != null) {
                    hardwareBacked = true
                    return KeyPair(entry.certificate.publicKey, entry.privateKey)
                }
            }
            val kpg = KeyPairGenerator.getInstance(KeyProperties.KEY_ALGORITHM_EC, "AndroidKeyStore")
            val spec = KeyGenParameterSpec.Builder(
                keyAlias,
                KeyProperties.PURPOSE_SIGN or KeyProperties.PURPOSE_VERIFY
            )
                .setAlgorithmParameterSpec(ECGenParameterSpec("secp256r1"))
                .setDigests(KeyProperties.DIGEST_SHA256)
                .build()
            kpg.initialize(spec)
            hardwareBacked = true
            kpg.generateKeyPair()
        } catch (_: Exception) {
            null
        }
    }

    private fun generateFallbackEcKeyPair(): KeyPair {
        val kpg = KeyPairGenerator.getInstance("EC")
        kpg.initialize(ECGenParameterSpec("secp256r1"))
        hardwareBacked = false
        return kpg.generateKeyPair()
    }

    companion object {
        fun defaultDeviceName(): String {
            val manufacturer = Build.MANUFACTURER?.trim().orEmpty()
            val model = Build.MODEL?.trim().orEmpty()
            return when {
                model.isBlank() -> "Android Device"
                model.startsWith(manufacturer, ignoreCase = true) -> model
                manufacturer.isBlank() -> model
                else -> "${manufacturer.replaceFirstChar { it.uppercase() }} $model"
            }
        }

        /**
         * Streaming SHA-256 file digest using a bounded 64 KiB buffer.
         */
        fun computeStreamingSha256(input: InputStream): String {
            val digest = MessageDigest.getInstance("SHA-256")
            val buffer = ByteArray(65_536)
            var bytesRead = input.read(buffer)
            while (bytesRead != -1) {
                if (bytesRead > 0) {
                    digest.update(buffer, 0, bytesRead)
                }
                bytesRead = input.read(buffer)
            }
            return digest.digest().joinToString("") { "%02x".format(it) }
        }
    }
}
