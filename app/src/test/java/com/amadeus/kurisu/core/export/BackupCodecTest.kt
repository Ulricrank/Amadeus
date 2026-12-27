package com.amadeus.kurisu.core.export

import org.junit.Assert.*
import org.junit.Test

class BackupCodecTest {
    @Test fun roundTripAndRefuseInvalidArchives() {
        val password = "test-only-password".toCharArray()
        val source = "È già domani? 明日".toByteArray()
        val bytes = BackupCodec.seal(source, password)
        assertArrayEquals(source, BackupCodec.open(bytes, password))
        assertTrue(runCatching { BackupCodec.open(bytes, "another-password".toCharArray()) }.isFailure)
        assertTrue(runCatching { BackupCodec.open(bytes.copyOf(20), password) }.isFailure)
        bytes[bytes.lastIndex] = (bytes.last().toInt() xor 1).toByte()
        assertTrue(runCatching { BackupCodec.open(bytes, password) }.isFailure)
    }
}
