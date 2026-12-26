package com.amadeus.kurisu.core.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import dagger.hilt.android.qualifiers.ApplicationContext
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Encrypted BYOK storage for the user's Gemini API key using Android Keystore2
 * AES-256-GCM envelope encryption (strictly zero manual IV in ENCRYPT_MODE).
 *
 * Security invariants:
 * - Master key resides in AndroidKeyStore with `setRandomizedEncryptionRequired(true)`.
 * - Encryption calls `cipher.init(Cipher.ENCRYPT_MODE, secretKey)` without AlgorithmParameterSpec.
 * - Persists `Base64([ivLen] + iv + ciphertext)` in private SharedPreferences (`MODE_PRIVATE`).
 * - Decrypts with `GCMParameterSpec(128, iv)` and never logs plaintext or secret fragments.
 */
@Singleton
class ApiKeyManager private constructor(
    private val prefsProvider: () -> SharedPreferences,
    private val keyStoreBackend: KeyStoreBackend,
    private val cipherBackend: GcmCipherBackend
) {

    @Inject
    constructor(@ApplicationContext context: Context) : this(
        prefsProvider = {
            val appContext = context.applicationContext ?: context
            appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        },
        keyStoreBackend = AndroidKeyStoreBackend,
        cipherBackend = DefaultGcmCipherBackend
    )

    internal interface KeyStoreBackend {
        fun getOrCreateMasterKey(): SecretKey
        fun regenerateMasterKey(): SecretKey
    }

    internal interface GcmCipherBackend {
        fun encrypt(secretKey: SecretKey, plaintext: ByteArray): Pair<ByteArray, ByteArray>
        fun decrypt(secretKey: SecretKey, iv: ByteArray, ciphertext: ByteArray): ByteArray
    }

    companion object {
        private const val TAG = "ApiKeyManager"
        private const val KEY_ALIAS = "amadeus_gemini_api_key_master"
        private const val ANDROID_KEYSTORE = "AndroidKeyStore"
        private const val AES_GCM_NO_PADDING = "AES/GCM/NoPadding"
        private const val GCM_TAG_LENGTH_BITS = 128
        private const val MIN_GCM_IV_BYTES = 12
        private const val MAX_GCM_IV_BYTES = 32

        internal const val PREFS_NAME = "amadeus_gemini_byok_prefs"
        internal const val PREF_API_KEY_ENVELOPE = "gemini_api_key_envelope_v1"

        internal fun createForTest(
            prefs: SharedPreferences,
            keyStoreBackend: KeyStoreBackend,
            cipherBackend: GcmCipherBackend = DefaultGcmCipherBackend
        ): ApiKeyManager = ApiKeyManager(
            prefsProvider = { prefs },
            keyStoreBackend = keyStoreBackend,
            cipherBackend = cipherBackend
        )
    }

    object LogRedactor {
        private val SECRET_PATTERNS = listOf(
            Regex("""AIza[0-9A-Za-z\-_]{16,}"""),
            Regex("""AQ\.[0-9A-Za-z\-_.]{12,}"""),
            Regex("""sk-[A-Za-z0-9\-_]{20,}""")
        )
        private val HEADER_PATTERN = Regex("""(?i)(x-goog-api-key\s*[:=]\s*)\S+""")
        private val QUERY_KEY_PATTERN = Regex("""(?i)([?&]key=)[^&\s]+""")

        fun redact(raw: String): String {
            if (raw.isEmpty()) return raw
            var out = raw
            for (pattern in SECRET_PATTERNS) {
                out = pattern.replace(out, "[REDACTED_KEY]")
            }
            out = HEADER_PATTERN.replace(out) { "${it.groupValues[1]}[REDACTED_KEY]" }
            out = QUERY_KEY_PATTERN.replace(out) { "${it.groupValues[1]}[REDACTED_KEY]" }
            return out
        }
    }

    private object AndroidKeyStoreBackend : KeyStoreBackend {
        override fun getOrCreateMasterKey(): SecretKey {
            val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
            if (keyStore.containsAlias(KEY_ALIAS)) {
                val entry = keyStore.getEntry(KEY_ALIAS, null) as? KeyStore.SecretKeyEntry
                if (entry != null) {
                    return entry.secretKey
                }
            }
            return createMasterKey()
        }

        override fun regenerateMasterKey(): SecretKey {
            runCatching {
                val keyStore = KeyStore.getInstance(ANDROID_KEYSTORE).apply { load(null) }
                if (keyStore.containsAlias(KEY_ALIAS)) {
                    keyStore.deleteEntry(KEY_ALIAS)
                }
            }
            return createMasterKey()
        }

        private fun createMasterKey(): SecretKey {
            val keyGenerator = KeyGenerator.getInstance(
                KeyProperties.KEY_ALGORITHM_AES,
                ANDROID_KEYSTORE
            )
            val spec = KeyGenParameterSpec.Builder(
                KEY_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setKeySize(256)
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setRandomizedEncryptionRequired(true)
                .setUserAuthenticationRequired(false)
                .build()

            keyGenerator.init(spec)
            return keyGenerator.generateKey()
        }
    }

    internal object DefaultGcmCipherBackend : GcmCipherBackend {
        override fun encrypt(secretKey: SecretKey, plaintext: ByteArray): Pair<ByteArray, ByteArray> {
            val cipher = Cipher.getInstance(AES_GCM_NO_PADDING)
            // CRITICAL: Never pass AlgorithmParameterSpec / IV in ENCRYPT_MODE under Keystore2
            cipher.init(Cipher.ENCRYPT_MODE, secretKey)
            val iv = cipher.iv
                ?: throw IllegalStateException("Keystore cipher did not generate a random IV")
            val ciphertext = cipher.doFinal(plaintext)
            return iv to ciphertext
        }

        override fun decrypt(secretKey: SecretKey, iv: ByteArray, ciphertext: ByteArray): ByteArray {
            val cipher = Cipher.getInstance(AES_GCM_NO_PADDING)
            val spec = GCMParameterSpec(GCM_TAG_LENGTH_BITS, iv)
            cipher.init(Cipher.DECRYPT_MODE, secretKey, spec)
            return cipher.doFinal(ciphertext)
        }
    }

    @Synchronized
    fun saveApiKey(key: String) {
        val trimmed = key.trim()
        if (trimmed.isEmpty()) {
            clearApiKey()
            return
        }

        val plainBytes = trimmed.toByteArray(StandardCharsets.UTF_8)
        var masterKey = keyStoreBackend.getOrCreateMasterKey()

        val (iv, ciphertext) = try {
            cipherBackend.encrypt(masterKey, plainBytes)
        } catch (e: Exception) {
            Log.w(TAG, "Encrypt failed (${e.javaClass.simpleName}); regenerating Keystore master alias")
            masterKey = keyStoreBackend.regenerateMasterKey()
            cipherBackend.encrypt(masterKey, plainBytes)
        }

        val packed = packEnvelope(iv, ciphertext)
        val encoded = Base64.getEncoder().encodeToString(packed)
        prefsProvider().edit()
            .putString(PREF_API_KEY_ENVELOPE, encoded)
            .commit()
    }

    @Synchronized
    fun getApiKey(): String? {
        val prefs = prefsProvider()
        val stored = prefs.getString(PREF_API_KEY_ENVELOPE, null) ?: return null
        if (stored.isBlank()) return null

        return try {
            val packed = Base64.getDecoder().decode(stored)
            val (iv, ciphertext) = unpackEnvelope(packed) ?: run {
                clearApiKey()
                return null
            }
            val masterKey = keyStoreBackend.getOrCreateMasterKey()
            val plainBytes = cipherBackend.decrypt(masterKey, iv, ciphertext)
            val decoded = String(plainBytes, StandardCharsets.UTF_8).trim()
            decoded.takeIf { it.isNotEmpty() }
        } catch (e: Exception) {
            Log.w(TAG, "Stored API key envelope invalid (${e.javaClass.simpleName}); clearing cleanly")
            clearApiKey()
            null
        }
    }

    @Synchronized
    fun hasApiKey(): Boolean = getApiKey() != null

    @Synchronized
    fun clearApiKey() {
        prefsProvider().edit()
            .remove(PREF_API_KEY_ENVELOPE)
            .commit()
    }

    @Synchronized
    fun getMaskedPreview(): String {
        val key = getApiKey() ?: return ""
        return maskKey(key)
    }

    internal fun maskKey(rawKey: String): String {
        val trimmed = rawKey.trim()
        if (trimmed.isEmpty()) return ""
        if (trimmed.length <= 8) return "••••"
        return "${trimmed.take(4)}••••${trimmed.takeLast(4)}"
    }

    private fun packEnvelope(iv: ByteArray, ciphertext: ByteArray): ByteArray {
        require(iv.size in MIN_GCM_IV_BYTES..MAX_GCM_IV_BYTES) {
            "Unexpected GCM IV length: ${iv.size}"
        }
        val out = ByteArray(1 + iv.size + ciphertext.size)
        out[0] = iv.size.toByte()
        System.arraycopy(iv, 0, out, 1, iv.size)
        System.arraycopy(ciphertext, 0, out, 1 + iv.size, ciphertext.size)
        return out
    }

    private fun unpackEnvelope(packed: ByteArray): Pair<ByteArray, ByteArray>? {
        if (packed.size < 1 + MIN_GCM_IV_BYTES + 16) return null
        val ivLen = packed[0].toInt() and 0xFF
        if (ivLen !in MIN_GCM_IV_BYTES..MAX_GCM_IV_BYTES) return null
        val cipherOffset = 1 + ivLen
        if (packed.size <= cipherOffset) return null
        val iv = packed.copyOfRange(1, cipherOffset)
        val ciphertext = packed.copyOfRange(cipherOffset, packed.size)
        return iv to ciphertext
    }
}
