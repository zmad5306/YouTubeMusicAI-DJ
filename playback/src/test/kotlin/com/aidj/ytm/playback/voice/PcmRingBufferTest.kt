package com.aidj.ytm.playback.voice

import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Test

class PcmRingBufferTest {

    private fun shorts(vararg v: Int) = ShortArray(v.size) { v[it].toShort() }

    @Test
    fun copyFromReturnsSamplesFromAbsoluteIndex() {
        val ring = PcmRingBuffer(8)
        ring.write(shorts(1, 2, 3, 4, 5), 5)
        assertArrayEquals(shorts(3, 4, 5), ring.copyFrom(2))
    }

    @Test
    fun copyFromClampsToOldestRetainedSampleAfterWrap() {
        val ring = PcmRingBuffer(4)
        ring.write(shorts(1, 2, 3, 4, 5, 6), 6)
        // Only the last 4 samples (3..6) are still buffered
        assertArrayEquals(shorts(3, 4, 5, 6), ring.copyFrom(0))
        assertArrayEquals(shorts(5, 6), ring.copyFrom(4))
    }

    @Test
    fun clearForgetsHistoryButKeepsIndexMonotonic() {
        val ring = PcmRingBuffer(4)
        ring.write(shorts(1, 2, 3), 3)
        val before = ring.totalWritten
        ring.clear()
        ring.write(shorts(9, 8), 2)
        assertEquals(before + 4 + 2, ring.totalWritten)
        assertArrayEquals(shorts(9, 8), ring.copyFrom(ring.totalWritten - 2))
    }

    @Test
    fun copyFromFutureIndexIsEmpty() {
        val ring = PcmRingBuffer(4)
        ring.write(shorts(1, 2), 2)
        assertEquals(0, ring.copyFrom(10).size)
    }
}
