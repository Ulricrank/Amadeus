package com.amadeus.kurisu.core.security

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Log
import java.security.KeyStore
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Manages the SQLCipher 32-byte database encryption key using Android Keystore
 * AES-256-GCM Envelope Encryption.
 *
 * Security & Keystore2 compliance:
 * - Master key lives inside AndroidKeyStore with `setRandomizedEncryptionRequired(true)`.
 * - First launch generates a cryptographically random 32-byte DB key via [SecureRandom],
 *   encrypts it via `cipher.init(Cipher.ENCRYPT_MODE, masterKey)` WITHOUT passing any
 *   caller-supplied IV / AlgorithmParameterSpec (allowing Keystore2 to generate a random IV),
 *   then atomically persists `Base64([ivLen] + iv + ciphertext)` in private SharedPreferences (`MODE_PRIVATE`).
 * - Subsequent launches read `iv + ciphertext` and decrypt via `GCMParameterSpec(128, iv)`.
 */
object DatabaseKeyManager {

    private const val TAG = "DatabaseKeyManager"
    private const val KEY_ALIAS = "amadeus_db_key"
    private const val ANDROID_KEYSTORE = "AndroidKeyStore"
    private const val AES_GCM_NO_PADDING = "AES/GCM/NoPadding"
    private const val GCM_TAG_LENGTH_BITS = 128
    private const val DB_KEY_LENGTH_BYTES = 32
    private const val MIN_GCM_IV_BYTES = 12
    private const val MAX_GCM_IV_BYTES = 32

    internal const val PREFS_NAME = "amadeus_secure_keystore_prefs"
    internal const val PREF_ENVELOPE_V1 = "db_key_envelope_v1"
    private const val DB_FILE_NAME = "amadeus_secure.db"

    internal interface KeyStoreBackend {
        fun getOrCreateMasterKey(): SecretKey
        fun regenerateMasterKey(): SecretKey
    }

    internal interface GcmCipherBackend {
        /**
         * Initializes cipher in ENCRYPT_MODE WITHOUT passing any manual IV / AlgorithmParameterSpec,
         * delegating random IV generation strictly to AndroidKeyStore / JCE provider.
         * Returns `(iv, ciphertext)`.
         */
        fun encrypt(secretKey: SecretKey, plaintext: ByteArray): Pair<ByteArray, ByteArray>

        /**
         * Initializes cipher in DECRYPT_MODE with the stored [iv] via [GCMParameterSpec].
         */
        fun decrypt(secretKey: SecretKey, iv: ByteArray, ciphertext: ByteArray): ByteArray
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
            // CRITICAL: Never pass AlgorithmParameterSpec / IV in ENCRYPT_MODE under AndroidKeyStore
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

    /**
     * Returns the persistent 32-byte SQLCipher key, unwrapping the encrypted envelope
     * from private [SharedPreferences] (`MODE_PRIVATE`) via AndroidKeyStore, or generating
     * and enveloping a new random 32-byte key on first launch or corruption recovery.
     */
    @Synchronized
    fun getOrCreateDatabaseKey(context: Context): ByteArray {
        val appContext = context.applicationContext ?: context
        val prefs = appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        return getOrCreateDatabaseKeyInternal(
            prefs = prefs,
            keyStoreBackend = AndroidKeyStoreBackend,
            cipherBackend = DefaultGcmCipherBackend,
            onCorruptEnvelopeReset = {
                // If an unreadable encrypted DB file existed alongside a corrupted envelope,
                // reset the DB file cleanly so SQLCipher recreates instead of crashing on open.
                runCatching { appContext.deleteDatabase(DB_FILE_NAME) }
            }
        )
    }

    internal fun getOrCreateDatabaseKeyInternal(
        prefs: SharedPreferences,
        keyStoreBackend: KeyStoreBackend,
        cipherBackend: GcmCipherBackend,
        secureRandom: SecureRandom = SecureRandom(),
        onCorruptEnvelopeReset: () -> Unit = {}
    ): ByteArray {
        val storedEnvelope = prefs.getString(PREF_ENVELOPE_V1, null)
        val hasStoredEnvelope = !storedEnvelope.isNullOrBlank()

        var masterKey = keyStoreBackend.getOrCreateMasterKey()

        if (hasStoredEnvelope) {
            try {
                val packed = Base64.getDecoder().decode(storedEnvelope)
                val decodedPair = unpackEnvelope(packed)
                if (decodedPair != null) {
                    val (iv, ciphertext) = decodedPair
                    val unwrapped = cipherBackend.decrypt(masterKey, iv, ciphertext)
                    if (unwrapped.size == DB_KEY_LENGTH_BYTES) {
                        return unwrapped
                    }
                    Log.w(TAG, "Decrypted DB key length mismatch (${unwrapped.size}); regenerating cleanly")
                } else {
                    Log.w(TAG, "Corrupted DB key envelope header/length; regenerating cleanly")
                }
            } catch (e: Exception) {
                Log.w(TAG, "Failed to unwrap stored DB key envelope (${e.javaClass.simpleName}); regenerating cleanly")
            }

            prefs.edit().remove(PREF_ENVELOPE_V1).commit()
            onCorruptEnvelopeReset()
        }

        // First launch or recovery: generate fresh random 32-byte key and wrap via Keystore
        val freshDbKey = ByteArray(DB_KEY_LENGTH_BYTES).also { secureRandom.nextBytes(it) }

        val (generatedIv, encryptedKey) = try {
            cipherBackend.encrypt(masterKey, freshDbKey)
        } catch (e: Exception) {
            Log.w(TAG, "Encrypt failed with existing master key (${e.javaClass.simpleName}); regenerating Keystore alias")
            masterKey = keyStoreBackend.regenerateMasterKey()
            cipherBackend.encrypt(masterKey, freshDbKey)
        }

        val packed = packEnvelope(generatedIv, encryptedKey)
        val encoded = Base64.getEncoder().encodeToString(packed)

        prefs.edit()
            .putString(PREF_ENVELOPE_V1, encoded)
            .commit()

        return freshDbKey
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
        if (packed.size < 1 + MIN_GCM_IV_BYTES + DB_KEY_LENGTH_BYTES) return null
        val ivLen = packed[0].toInt() and 0xFF
        if (ivLen !in MIN_GCM_IV_BYTES..MAX_GCM_IV_BYTES) return null
        val cipherOffset = 1 + ivLen
        if (packed.size <= cipherOffset + DB_KEY_LENGTH_BYTES) return null
        val iv = packed.copyOfRange(1, cipherOffset)
        val ciphertext = packed.copyOfRange(cipherOffset, packed.size)
        return iv to ciphertext
    }
}
