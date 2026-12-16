package com.amadeus.kurisu.audio

import com.amadeus.kurisu.core.audio.EchoRingBuffer
import org.junit.Assert.*
import org.junit.Test

class EchoRingBufferTest {

    @Test
    fun testBufferRamAllocationIsStrictlyUnder3MB() {
        val ring = EchoRingBuffer()
        assertEquals(16_000, ring.sampleRate)
        assertEquals(90, ring.durationSeconds)
        assertEquals(1_440_000, ring.capacitySamples)

        // 1,440,000 samples * 2 bytes = 2,880,000 bytes (~2.75 MiB < 3 MiB)
        assertEquals(2_880_000L, ring.getAllocatedBytes())
        assertTrue(
            "EchoRingBuffer must stay strictly < 3 MB in standby RAM",
            ring.getAllocatedBytes() < EchoRingBuffer.MAX_RAM_BYTES
        )
    }

    @Test
    fun testLinearWriteAndFloatNormalizationBeforeWrap() {
        val ring = EchoRingBuffer(sampleRate = 100, durationSeconds = 1) // 100 samples capacity
        val input = ShortArray(40) { i -> ((i + 1) * 100).toShort() }
        ring.write(input)

        assertFalse(ring.isFull())
        assertEquals(40, ring.getBufferedSampleCount())
        assertEquals(0.4f, ring.getBufferedDurationSeconds(), 0.01f)

        val snap = ring.snapshotAsShortArray()
        assertArrayEquals(input, snap)

        val floats = ring.snapshotAsFloatArray()
        assertEquals(40, floats.size)
        assertEquals(100f / 32768f, floats[0], 1e-5f)
        assertEquals(4000f / 32768f, floats[39], 1e-5f)
    }

    @Test
    fun testCircularWrapAroundPreservesChronologicalOrder() {
        val ring = EchoRingBuffer(sampleRate = 10, durationSeconds = 1) // capacity = 10
        // Write 6, then 6, then 3 => total 15 written; latest 10 must be 5..14
        ring.write(ShortArray(6) { i -> i.toShort() })
        ring.write(ShortArray(6) { i -> (6 + i).toShort() })
        ring.write(ShortArray(3) { i -> (12 + i).toShort() })

        assertTrue(ring.isFull())
        assertEquals(10, ring.getBufferedSampleCount())

        val expected = ShortArray(10) { i -> (5 + i).toShort() }
        assertArrayEquals(expected, ring.snapshotAsShortArray())
    }

    @Test
    fun testOversizedWriteKeepsExactLatestTail() {
        val ring = EchoRingBuffer(sampleRate = 8, durationSeconds = 1) // capacity = 8
        val huge = ShortArray(25) { i -> (i + 100).toShort() }
        ring.write(huge)

        assertTrue(ring.isFull())
        val expected = ShortArray(8) { i -> (17 + i + 100).toShort() }
        assertArrayEquals(expected, ring.snapshotAsShortArray())
    }

    @Test
    fun testClearResetsState() {
        val ring = EchoRingBuffer(sampleRate = 10, durationSeconds = 1)
        ring.write(ShortArray(15) { 42 })
        assertTrue(ring.isFull())

        ring.clear()
        assertFalse(ring.isFull())
        assertEquals(0, ring.getBufferedSampleCount())
        assertEquals(0, ring.snapshotAsShortArray().size)
    }
}
