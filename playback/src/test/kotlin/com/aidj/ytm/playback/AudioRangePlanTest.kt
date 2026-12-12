package com.aidj.ytm.playback

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AudioRangePlanTest {
    private val plan = AudioRangePlan(contentLength = 300_000)

    @Test
    fun validatesExactPartialResponseAtASeekOffset() {
        assertTrue(plan.accepts("bytes 131072-262143/300000", position = 131_072, length = 131_072))
        assertFalse(plan.accepts("bytes 0-131071/300000", position = 131_072, length = 131_072))
    }

    @Test
    fun validatesShortFinalRangeAndRejectsUnknownOrWrongLength() {
        assertTrue(plan.accepts("bytes 262144-299999/300000", position = 262_144, length = 37_856))
        assertFalse(plan.accepts("bytes 262144-299999/*", position = 262_144, length = 37_856))
        assertFalse(plan.accepts("bytes 262144-299999/300001", position = 262_144, length = 37_856))
        assertFalse(plan.accepts(null, position = 262_144, length = 37_856))
    }

    @Test
    fun computesAvailableBytesAfterSeekAndEndOfFile() {
        assertEquals(37_856L, plan.bytesAvailable(262_144))
        assertEquals(0L, plan.bytesAvailable(300_000))
        assertEquals(0L, plan.bytesAvailable(310_000))
    }
}
