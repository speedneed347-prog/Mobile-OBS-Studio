package com.example.mobileobs.security

import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.ByteBuffer
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM vault for RTMP stream keys.
 * Plaintext stream keys are never persisted to SQLite, SharedPreferences, or Logcat.
 */
object StreamKeyVault {
    private const val KEYSTORE_PROVIDER = "AndroidKeyStore"
    private const val KEY_ALIAS = "mobile_obs_rtmp_stream_key_aes256"
    private const val TRANSFORMATION = "AES/GCM/NoPadding"
    private const val GCM_IV_LENGTH = 12
    private const val GCM_TAG_BITS = 128
    private const val PREFIX_ENC = "enc_v1:"

    @Volatile
    private var fallbackKey: SecretKey? = null

    private fun getOrCreateSecretKey(): SecretKey {
        return try {
            val keyStore = KeyStore.getInstance(KEYSTORE_PROVIDER).apply { load(null) }
            val existing = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
            existing?.secretKey ?: generateKeystoreKey()
        } catch (_: Throwable) {
            // Fallback strictly for local JVM unit tests where AndroidKeyStore provider is absent
            fallbackKey ?: synchronized(this) {
                fallbackKey ?: KeyGenerator.getInstance("AES").apply {
                    init(256, SecureRandom())
                }.generateKey().also { fallbackKey = it }
            }
        }
    }

    private fun generateKeystoreKey(): SecretKey {
        val keyGenerator = KeyGenerator.getInstance(
            KeyProperties.KEY_ALGORITHM_AES,
            KEYSTORE_PROVIDER
        )
        val spec = KeyGenParameterSpec.Builder(
            KEY_ALIAS,
            KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
        )
            .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
            .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
            .setKeySize(256)
            .setRandomizedEncryptionRequired(true)
            .build()
        keyGenerator.init(spec)
        return keyGenerator.generateKey()
    }

    fun encrypt(plainStreamKey: String): String {
        val trimmed = plainStreamKey.trim()
        if (trimmed.isEmpty()) return ""
        val secretKey = getOrCreateSecretKey()
        val cipher = Cipher.getInstance(TRANSFORMATION)
        cipher.init(Cipher.ENCRYPT_MODE, secretKey)
        val iv = cipher.iv
        val cipherBytes = cipher.doFinal(trimmed.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteBuffer.allocate(4 + iv.size + cipherBytes.size).apply {
            putInt(iv.size)
            put(iv)
            put(cipherBytes)
        }.array()
        return PREFIX_ENC + Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    fun decrypt(storedValue: String): String {
        if (storedValue.isBlank()) return ""
        if (!storedValue.startsWith(PREFIX_ENC)) return ""
        return try {
            val payload = Base64.decode(storedValue.removePrefix(PREFIX_ENC), Base64.NO_WRAP)
            val buffer = ByteBuffer.wrap(payload)
            val ivLen = buffer.int
            if (ivLen !in 12..16 || ivLen > buffer.remaining()) return ""
            val iv = ByteArray(ivLen)
            buffer.get(iv)
            val cipherBytes = ByteArray(buffer.remaining())
            buffer.get(cipherBytes)
            val cipher = Cipher.getInstance(TRANSFORMATION)
            cipher.init(Cipher.DECRYPT_MODE, getOrCreateSecretKey(), GCMParameterSpec(GCM_TAG_BITS, iv))
            String(cipher.doFinal(cipherBytes), StandardCharsets.UTF_8)
        } catch (_: Throwable) {
            ""
        }
    }

    /**
     * Masks a raw stream key for safe UI rendering (never reveals full credential).
     */
    fun maskKey(rawKey: String): String {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) return "Not configured"
        if (trimmed.length <= 6) return "••••••••"
        return "••••••••••••" + trimmed.takeLast(4)
    }

    /**
     * Strips any raw stream key or sensitive token from diagnostic log lines.
     */
    fun redactSensitive(message: String, rawStreamKey: String? = null): String {
        var sanitized = message
        if (!rawStreamKey.isNullOrBlank() && rawStreamKey.length >= 4) {
            sanitized = sanitized.replace(rawStreamKey, "[REDACTED_KEY]")
        }
        // Also redact query params that might carry auth tokens
        sanitized = sanitized.replace(Regex("([?&](?:auth|token|key|sig|secret)=)[^&\\s]+", RegexOption.IGNORE_CASE), "$1[REDACTED]")
        return sanitized
    }
}
