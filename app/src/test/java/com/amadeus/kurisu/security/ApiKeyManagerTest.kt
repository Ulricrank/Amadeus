package com.amadeus.kurisu.security

import android.content.SharedPreferences
import com.amadeus.kurisu.core.security.ApiKeyManager
import org.junit.Assert.*
import org.junit.Test
import java.security.GeneralSecurityException
import java.security.SecureRandom
import java.util.Base64
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey

class ApiKeyManagerTest {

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
            override fun apply() { commit() }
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
    fun testEnvelopeEncryptDecryptRoundtripMaskAndClear() {
        val prefs = InMemorySharedPreferences()
        val masterKey = generateJceAes256Key()
        val ksBackend = object : ApiKeyManager.KeyStoreBackend {
            override fun getOrCreateMasterKey(): SecretKey = masterKey
            override fun regenerateMasterKey(): SecretKey = masterKey
        }

        val manager = ApiKeyManager.createForTest(prefs, ksBackend)
        assertFalse(manager.hasApiKey())
        assertNull(manager.getApiKey())
        assertEquals("", manager.getMaskedPreview())

        val sampleSecret = "TestSample_AlphaBeta_987654_KeyValue"
        manager.saveApiKey("  $sampleSecret  ")

        assertTrue(manager.hasApiKey())
        assertEquals(sampleSecret, manager.getApiKey())
        assertEquals("Test••••alue", manager.getMaskedPreview())

        // Verify persisted envelope is ciphertext, not plaintext
        val storedRaw = prefs.getString(ApiKeyManager.PREF_API_KEY_ENVELOPE, null)
        assertNotNull(storedRaw)
        assertFalse(storedRaw!!.contains(sampleSecret))

        // Verify fresh random IV on second save
        manager.saveApiKey(sampleSecret)
        val storedRawSecond = prefs.getString(ApiKeyManager.PREF_API_KEY_ENVELOPE, null)
        assertNotEquals("Randomized IV must produce unique envelopes", storedRaw, storedRawSecond)
        assertEquals(sampleSecret, manager.getApiKey())

        manager.clearApiKey()
        assertFalse(manager.hasApiKey())
        assertNull(manager.getApiKey())
    }

    @Test
    fun testCorruptEnvelopeClearsCleanlyWithoutCrash() {
        val prefs = InMemorySharedPreferences()
        val masterKey = generateJceAes256Key()
        val ksBackend = object : ApiKeyManager.KeyStoreBackend {
            override fun getOrCreateMasterKey(): SecretKey = masterKey
            override fun regenerateMasterKey(): SecretKey = masterKey
        }
        val manager = ApiKeyManager.createForTest(prefs, ksBackend)

        prefs.edit().putString(
            ApiKeyManager.PREF_API_KEY_ENVELOPE,
            Base64.getEncoder().encodeToString("corrupt_envelope_bytes_1234567890".toByteArray())
        ).commit()

        assertNull(manager.getApiKey())
        assertFalse(manager.hasApiKey())
        assertFalse(prefs.contains(ApiKeyManager.PREF_API_KEY_ENVELOPE))
    }

    @Test
    fun testRegeneratesMasterKeyIfFirstEncryptThrows() {
        val prefs = InMemorySharedPreferences()
        var currentKey = generateJceAes256Key()
        var regens = 0
        var firstAttempt = true

        val ksBackend = object : ApiKeyManager.KeyStoreBackend {
            override fun getOrCreateMasterKey(): SecretKey = currentKey
            override fun regenerateMasterKey(): SecretKey {
                regens++
                currentKey = generateJceAes256Key()
                return currentKey
            }
        }
        val flakyCipher = object : ApiKeyManager.GcmCipherBackend {
            override fun encrypt(secretKey: SecretKey, plaintext: ByteArray): Pair<ByteArray, ByteArray> {
                if (firstAttempt) {
                    firstAttempt = false
                    throw GeneralSecurityException("Simulated invalidated Keystore2 key")
                }
                return ApiKeyManager.DefaultGcmCipherBackend.encrypt(secretKey, plaintext)
            }

            override fun decrypt(secretKey: SecretKey, iv: ByteArray, ciphertext: ByteArray): ByteArray =
                ApiKeyManager.DefaultGcmCipherBackend.decrypt(secretKey, iv, ciphertext)
        }

        val manager = ApiKeyManager.createForTest(prefs, ksBackend, flakyCipher)
        manager.saveApiKey("RecoverableSecretToken_2026")

        assertEquals(1, regens)
        assertEquals("RecoverableSecretToken_2026", manager.getApiKey())
    }
}
