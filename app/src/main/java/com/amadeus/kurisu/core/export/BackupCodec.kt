package com.amadeus.kurisu.core.export

import java.security.SecureRandom
import javax.crypto.Cipher
import javax.crypto.SecretKeyFactory
import javax.crypto.spec.GCMParameterSpec
import javax.crypto.spec.PBEKeySpec
import javax.crypto.spec.SecretKeySpec

internal object BackupCodec {
    private val format = "AMDK01".toByteArray()
    const val LIMIT = 8 * 1024 * 1024
    private val random = SecureRandom()

    private fun cipher(password: CharArray, salt: ByteArray, iv: ByteArray, mode: Int): Cipher {
        val spec = PBEKeySpec(password, salt, 600_000, 256)
        val raw = try {
            SecretKeyFactory.getInstance("PBKDF2WithHmacSHA256").generateSecret(spec).encoded
        } finally {
            spec.clearPassword()
        }
        try {
            return Cipher.getInstance("AES/GCM/NoPadding").apply {
                init(mode, SecretKeySpec(raw, "AES"), GCMParameterSpec(128, iv))
                updateAAD(format)
            }
        } finally {
            raw.fill(0)
        }
    }

    fun seal(data: ByteArray, password: CharArray): ByteArray {
        require(data.size <= LIMIT && password.size >= 12)
        val salt = ByteArray(16).also(random::nextBytes)
        val iv = ByteArray(12).also(random::nextBytes)
        return format + salt + iv + cipher(password, salt, iv, Cipher.ENCRYPT_MODE).doFinal(data)
    }

    fun open(bytes: ByteArray, password: CharArray): ByteArray {
        val offset = format.size + 28
        require(bytes.size in (offset + 16)..(LIMIT + offset + 16))
        require(bytes.copyOfRange(0, format.size).contentEquals(format))
        val salt = bytes.copyOfRange(format.size, offset - 12)
        val iv = bytes.copyOfRange(offset - 12, offset)
        return cipher(password, salt, iv, Cipher.DECRYPT_MODE).doFinal(bytes, offset, bytes.size - offset)
    }
}
