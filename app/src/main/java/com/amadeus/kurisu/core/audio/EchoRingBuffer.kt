package com.amadeus.kurisu.core.audio

/**
 * Circular ring buffer holding exactly 90 seconds of mono 16kHz 16-bit PCM audio.
 *
 * Memory footprint:
 *   16,000 samples/sec * 90s * 2 bytes/sample = 2,880,000 bytes (~2.75 MiB),
 *   strictly respecting the < 3 MB RAM constraint in standby/background.
 */
class EchoRingBuffer(
    val sampleRate: Int = SAMPLE_RATE,
    val durationSeconds: Int = DURATION_SECONDS
) {
    companion object {
        const val SAMPLE_RATE = 16_000
        const val DURATION_SECONDS = 90
        const val CAPACITY_SAMPLES = SAMPLE_RATE * DURATION_SECONDS // 1,440,000 samples
        const val MAX_RAM_BYTES = 3L * 1024L * 1024L // 3 MB strict limit
    }

    val capacitySamples: Int = sampleRate * durationSeconds
    private val buffer = ShortArray(capacitySamples)
    private var writeIndex = 0
    private var wrapped = false

    @Synchronized
    fun write(samples: ShortArray, count: Int = samples.size) {
        val validCount = count.coerceIn(0, samples.size)
        if (validCount == 0) return

        // If caller pushes more samples than the ring capacity, keep only the latest tail
        val srcOffset = if (validCount > capacitySamples) validCount - capacitySamples else 0
        val toWrite = minOf(validCount, capacitySamples)

        val firstChunk = minOf(toWrite, capacitySamples - writeIndex)
        System.arraycopy(samples, srcOffset, buffer, writeIndex, firstChunk)

        val remaining = toWrite - firstChunk
        if (remaining > 0) {
            System.arraycopy(samples, srcOffset + firstChunk, buffer, 0, remaining)
        }

        val nextPos = writeIndex + toWrite
        if (nextPos >= capacitySamples) {
            wrapped = true
        }
        writeIndex = nextPos % capacitySamples
    }

    /**
     * Thread-safe snapshot preserving chronological time order from oldest to newest.
     */
    @Synchronized
    fun snapshotAsShortArray(): ShortArray {
        if (!wrapped) {
            return buffer.copyOfRange(0, writeIndex)
        }
        val out = ShortArray(capacitySamples)
        val tailLen = capacitySamples - writeIndex
        System.arraycopy(buffer, writeIndex, out, 0, tailLen)
        if (writeIndex > 0) {
            System.arraycopy(buffer, 0, out, tailLen, writeIndex)
        }
        return out
    }

    /**
     * Thread-safe normalized float [-1f..1f] snapshot for Silero VAD & Whisper.cpp.
     */
    fun snapshotAsFloatArray(): FloatArray {
        val pcm16 = snapshotAsShortArray()
        val floats = FloatArray(pcm16.size)
        for (i in pcm16.indices) {
            floats[i] = pcm16[i] / 32768.0f
        }
        return floats
    }

    @Synchronized
    fun getBufferedSampleCount(): Int = if (wrapped) capacitySamples else writeIndex

    @Synchronized
    fun getBufferedDurationSeconds(): Float = getBufferedSampleCount().toFloat() / sampleRate.toFloat()

    fun getAllocatedBytes(): Long = buffer.size.toLong() * 2L

    @Synchronized
    fun isFull(): Boolean = wrapped

    @Synchronized
    fun clear() {
        buffer.fill(0)
        writeIndex = 0
        wrapped = false
    }
}
