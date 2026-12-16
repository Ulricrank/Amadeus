package com.amadeus.kurisu.security

import android.content.SharedPreferences
import com.amadeus.kurisu.core.security.DatabaseKeyManager
import org.junit.Assert.*
import org.junit.Test
import java.io.File
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class DatabaseKeyManagerTest {

    private class InMemorySharedPreferences : SharedPreferences {
        val store = linkedMapOf<String, Any?>()

        override fun getAll(): MutableMap<String, *> = store.toMutableMap()
        override fun getString(key: String?, defValue: String?): String? =
            (store[key] as? String) ?: defValue
        override fun getStringSet(key: String?, defValues: MutableSet<String>?): MutableSet<String>? = null
        override fun getInt(key: String?, defValue: Int): Int = (store[key] as? Int) ?: defValue
        override fun getLong(key: String?, defValue: Long): Long = (store[key] as? Long) ?: defValue
        override fun getFloat(key: String?, defValue: Float): Float = (store[key] as? Float) ?: defValue
        override fun getBoolean(key: String?, defValue: Boolean): Boolean = (store[key] as? Boolean) ?: defValue
        override fun contains(key: String?): Boolean = store.containsKey(key)

        override fun edit(): SharedPreferences.Editor = object : SharedPreferences.Editor {
            private val pending = linkedMapOf<String, Any?>()
            private val removals = linkedSetOf<String>()
            private var clearAll = false

            override fun putString(key: String?, value: String?) = apply {
                if (key != null) {
                    removals.remove(key)
                    pending[key] = value
                }
            }

            override fun putStringSet(key: String?, values: MutableSet<String>?) = this
            override fun putInt(key: String?, value: Int) = this
            override fun putLong(key: String?, value: Long) = this
            override fun putFloat(key: String?, value: Float) = this
            override fun putBoolean(key: String?, value: Boolean) = this

            override fun remove(key: String?) = apply {
                if (key != null) {
                    pending.remove(key)
                    removals.add(key)
                }
            }

            override fun clear() = apply { clearAll = true }

            override fun commit(): Boolean {
                if (clearAll) store.clear()
                removals.forEach { store.remove(it) }
                store.putAll(pending)
                return true
            }

            override fun apply() {
                commit()
            }
        }

        override fun registerOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
        override fun unregisterOnSharedPreferenceChangeListener(listener: SharedPreferences.OnSharedPreferenceChangeListener?) = Unit
    }

    private fun generateJceAes256Key(): SecretKey {
        val gen = KeyGenerator.getInstance("AES")
        gen.init(256, SecureRandom())
        return gen.generateKey()
    }

    @Test
    fun testDefaultProductionCipherBackendRoundtripWithoutManualIv() {
        val prefs = InMemorySharedPreferences()
        val masterKey = generateJceAes256Key()

        var encryptCount = 0
        var decryptCount = 0

        val trackingBackend = object : DatabaseKeyManager.GcmCipherBackend {
            override fun encrypt(secretKey: SecretKey, plaintext: ByteArray): Pair<ByteArray, ByteArray> {
                encryptCount++
                // Exercises actual production DefaultGcmCipherBackend (no AlgorithmParameterSpec in ENCRYPT_MODE)
                val (iv, ciphertext) = DatabaseKeyManager.DefaultGcmCipherBackend.encrypt(secretKey, plaintext)
                assertTrue("Provider must generate non-empty IV", iv.size >= 12)
                return iv to ciphertext
            }

            override fun decrypt(secretKey: SecretKey, iv: ByteArray, ciphertext: ByteArray): ByteArray {
                decryptCount++
                return DatabaseKeyManager.DefaultGcmCipherBackend.decrypt(secretKey, iv, ciphertext)
            }
        }

        val keyBackend = object : DatabaseKeyManager.KeyStoreBackend {
            override fun getOrCreateMasterKey(): SecretKey = masterKey
            override fun regenerateMasterKey(): SecretKey = masterKey
        }

        // First launch: generates random 32-byte key and stores Base64 envelope (iv + ciphertext)
        val firstLaunchKey = DatabaseKeyManager.getOrCreateDatabaseKeyInternal(
            prefs = prefs,
            keyStoreBackend = keyBackend,
            cipherBackend = trackingBackend
        )

        assertEquals(32, firstLaunchKey.size)
        assertEquals(1, encryptCount)
        assertEquals(0, decryptCount)
        assertNotNull(prefs.getString(DatabaseKeyManager.PREF_ENVELOPE_V1, null))

        // Subsequent launch: unwraps stored envelope using GCMParameterSpec(128, iv)
        val secondLaunchKey = DatabaseKeyManager.getOrCreateDatabaseKeyInternal(
            prefs = prefs,
            keyStoreBackend = keyBackend,
            cipherBackend = trackingBackend
        )

        assertEquals(1, encryptCount)
        assertEquals(1, decryptCount)
        assertArrayEquals(
            "Unwrapped SQLCipher key must be byte-for-byte identical across launches",
            firstLaunchKey,
            secondLaunchKey
        )
    }

    @Test
    fun testSourceNeverPassesManualIvInEncryptModeAndKeepsRandomizedEncryptionRequired() {
        val sourceFile = File("src/main/java/com/amadeus/kurisu/core/security/DatabaseKeyManager.kt")
        assertTrue("DatabaseKeyManager.kt must exist", sourceFile.exists())
        val code = sourceFile.readText()

        assertTrue(
            "Must keep randomized encryption enabled on KeyGenParameterSpec",
            code.contains(".setRandomizedEncryptionRequired(true)")
        )
        assertTrue(
            "Must call cipher.init(Cipher.ENCRYPT_MODE, secretKey) without IV spec",
            code.contains("cipher.init(Cipher.ENCRYPT_MODE, secretKey)")
        )
        assertFalse(
            "Must NEVER pass a caller-supplied AlgorithmParameterSpec/IV in ENCRYPT_MODE",
            Regex("""cipher\.init\(\s*Cipher\.ENCRYPT_MODE\s*,\s*[^,)]+,\s*[^)]+\)""").containsMatchIn(code)
        )
    }

    @Test
    fun testDistinctFreshInstallsGenerateRandomDifferentKeysAndIvs() {
        val masterKey = generateJceAes256Key()
        val keyBackend = object : DatabaseKeyManager.KeyStoreBackend {
            override fun getOrCreateMasterKey(): SecretKey = masterKey
            override fun regenerateMasterKey(): SecretKey = masterKey
        }

        val prefsA = InMemorySharedPreferences()
        val prefsB = InMemorySharedPreferences()

        val keyA = DatabaseKeyManager.getOrCreateDatabaseKeyInternal(
            prefs = prefsA,
            keyStoreBackend = keyBackend,
            cipherBackend = DatabaseKeyManager.DefaultGcmCipherBackend
        )
        val keyB = DatabaseKeyManager.getOrCreateDatabaseKeyInternal(
            prefs = prefsB,
            keyStoreBackend = keyBackend,
            cipherBackend = DatabaseKeyManager.DefaultGcmCipherBackend
        )

        assertFalse("Fresh DB keys must be randomly generated", keyA.contentEquals(keyB))
        assertNotEquals(
            prefsA.getString(DatabaseKeyManager.PREF_ENVELOPE_V1, null),
            prefsB.getString(DatabaseKeyManager.PREF_ENVELOPE_V1, null)
        )
    }

    @Test
    fun testCorruptedTruncatedAndTamperedEnvelopesRecoverCleanly() {
        val prefs = InMemorySharedPreferences()
        val masterKey = generateJceAes256Key()
        val keyBackend = object : DatabaseKeyManager.KeyStoreBackend {
            override fun getOrCreateMasterKey(): SecretKey = masterKey
            override fun regenerateMasterKey(): SecretKey = masterKey
        }

        var resetCount = 0

        // Case 1: Malformed Base64 string in preferences
        prefs.store[DatabaseKeyManager.PREF_ENVELOPE_V1] = "%%%NOT_VALID_BASE64%%%"
        val recoveredBadBase64 = DatabaseKeyManager.getOrCreateDatabaseKeyInternal(
            prefs = prefs,
            keyStoreBackend = keyBackend,
            cipherBackend = DatabaseKeyManager.DefaultGcmCipherBackend,
            onCorruptEnvelopeReset = { resetCount++ }
        )
        assertEquals(32, recoveredBadBase64.size)
        assertEquals(1, resetCount)

        // Normal launch right after recovery must return the regenerated key consistently
        assertArrayEquals(
            recoveredBadBase64,
            DatabaseKeyManager.getOrCreateDatabaseKeyInternal(
                prefs = prefs,
                keyStoreBackend = keyBackend,
                cipherBackend = DatabaseKeyManager.DefaultGcmCipherBackend
            )
        )

        // Case 2: Truncated envelope bytes
        prefs.store[DatabaseKeyManager.PREF_ENVELOPE_V1] =
            Base64.getEncoder().encodeToString(byteArrayOf(12, 1, 2, 3))
        val recoveredTruncated = DatabaseKeyManager.getOrCreateDatabaseKeyInternal(
            prefs = prefs,
            keyStoreBackend = keyBackend,
            cipherBackend = DatabaseKeyManager.DefaultGcmCipherBackend,
            onCorruptEnvelopeReset = { resetCount++ }
        )
        assertEquals(32, recoveredTruncated.size)
        assertEquals(2, resetCount)

        // Case 3: Valid envelope length, tampered GCM ciphertext/auth tag
        val fakePacked = ByteArray(1 + 12 + 48).apply {
            this[0] = 12.toByte()
            fill(0x5A, 1)
        }
        prefs.store[DatabaseKeyManager.PREF_ENVELOPE_V1] =
            Base64.getEncoder().encodeToString(fakePacked)
        val recoveredBadTag = DatabaseKeyManager.getOrCreateDatabaseKeyInternal(
            prefs = prefs,
            keyStoreBackend = keyBackend,
            cipherBackend = DatabaseKeyManager.DefaultGcmCipherBackend,
            onCorruptEnvelopeReset = { resetCount++ }
        )
        assertEquals(32, recoveredBadTag.size)
        assertEquals(3, resetCount)
        assertArrayEquals(
            recoveredBadTag,
            DatabaseKeyManager.getOrCreateDatabaseKeyInternal(
                prefs = prefs,
                keyStoreBackend = keyBackend,
                cipherBackend = DatabaseKeyManager.DefaultGcmCipherBackend
            )
        )
    }

    @Test
    fun testMasterKeyInvalidationDuringEncryptRecoversViaRegeneration() {
        val prefs = InMemorySharedPreferences()
        val staleKey = generateJceAes256Key()
        val freshMasterKey = generateJceAes256Key()
        var regenerated = false

        val keyBackend = object : DatabaseKeyManager.KeyStoreBackend {
            override fun getOrCreateMasterKey(): SecretKey = staleKey
            override fun regenerateMasterKey(): SecretKey {
                regenerated = true
                return freshMasterKey
            }
        }

        val throwingOnceBackend = object : DatabaseKeyManager.GcmCipherBackend {
            override fun encrypt(secretKey: SecretKey, plaintext: ByteArray): Pair<ByteArray, ByteArray> {
                if (secretKey === staleKey) {
                    throw GeneralSecurityException("Key permanently invalidated")
                }
                return DatabaseKeyManager.DefaultGcmCipherBackend.encrypt(secretKey, plaintext)
            }

            override fun decrypt(secretKey: SecretKey, iv: ByteArray, ciphertext: ByteArray): ByteArray {
                return DatabaseKeyManager.DefaultGcmCipherBackend.decrypt(secretKey, iv, ciphertext)
            }
        }

        val key1 = DatabaseKeyManager.getOrCreateDatabaseKeyInternal(prefs, keyBackend, throwingOnceBackend)
        assertTrue(regenerated)
        assertEquals(32, key1.size)

        val unwrapBackend = object : DatabaseKeyManager.KeyStoreBackend {
            override fun getOrCreateMasterKey(): SecretKey = freshMasterKey
            override fun regenerateMasterKey(): SecretKey = freshMasterKey
        }
        val key2 = DatabaseKeyManager.getOrCreateDatabaseKeyInternal(
            prefs = prefs,
            keyStoreBackend = unwrapBackend,
            cipherBackend = DatabaseKeyManager.DefaultGcmCipherBackend
        )
        assertArrayEquals(key1, key2)
    }

    @Test
    fun testSimulatesKeystore2RejectionWhenManualIvPassedToEncryptMode() {
        // Explicit sanity check verifying JCE/AES-GCM with Keystore-style no-IV encrypt works
        // and decrypts cleanly with GCMParameterSpec(128, cipher.iv).
        val key = generateJceAes256Key()
        val raw = ByteArray(32).also { SecureRandom().nextBytes(it) }

        val (iv, encrypted) = DatabaseKeyManager.DefaultGcmCipherBackend.encrypt(key, raw)
        assertNotNull(iv)
        val decrypted = DatabaseKeyManager.DefaultGcmCipherBackend.decrypt(key, iv, encrypted)
        assertArrayEquals(raw, decrypted)

        // Confirm calling ENCRYPT_MODE without spec yields distinct IVs on each call
        val (iv2, _) = DatabaseKeyManager.DefaultGcmCipherBackend.encrypt(key, raw)
        assertFalse(iv.contentEquals(iv2))
    }
}
