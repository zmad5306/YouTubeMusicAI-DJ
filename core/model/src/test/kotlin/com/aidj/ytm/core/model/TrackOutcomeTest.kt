package com.aidj.ytm.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class TrackOutcomeTest {

    @Test
    fun listenRatioCalculatesProportionCorrectly() {
        val outcome = TrackOutcome(
            videoId = "abc",
            title = "Song",
            artist = "Artist",
            durationMs = 200_000L,
            listenedMs = 170_000L,
            endReason = TrackEndReason.COMPLETED,
            timestampEpochMs = 1_000L,
        )
        assertEquals(0.85, outcome.listenRatio, 0.001)
    }

    @Test
    fun listenRatioHandlesZeroDurationSafely() {
        val outcome = TrackOutcome(
            videoId = "abc",
            title = "Song",
            artist = "Artist",
            durationMs = 0L,
            listenedMs = 30_000L,
            endReason = TrackEndReason.SKIPPED_NEXT,
            timestampEpochMs = 1_000L,
        )
        assertEquals(0.0, outcome.listenRatio, 0.001)
    }
}
