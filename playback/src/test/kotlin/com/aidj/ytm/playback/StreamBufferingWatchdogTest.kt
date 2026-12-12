package com.aidj.ytm.playback

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class StreamBufferingWatchdogTest {
    private val watchdog = StreamBufferingWatchdog()

    @Test
    fun timesOutWhenBufferStopsGrowing() {
        assertFalse(watchdog.timedOut(nowMs = 1_000, bufferedPositionMs = 0))
        assertFalse(watchdog.timedOut(nowMs = 6_000, bufferedPositionMs = 2_000))
        assertFalse(watchdog.timedOut(nowMs = 17_999, bufferedPositionMs = 2_000))
        assertTrue(watchdog.timedOut(nowMs = 18_000, bufferedPositionMs = 2_000))
    }

    @Test
    fun slowProgressCannotExtendBufferingIndefinitely() {
        assertFalse(watchdog.timedOut(nowMs = 0, bufferedPositionMs = 0))
        assertFalse(watchdog.timedOut(nowMs = 10_000, bufferedPositionMs = 100))
        assertFalse(watchdog.timedOut(nowMs = 20_000, bufferedPositionMs = 200))
        assertTrue(watchdog.timedOut(nowMs = 25_000, bufferedPositionMs = 300))
    }

    @Test
    fun pauseOrTrackChangeCanResetTheTimer() {
        watchdog.timedOut(nowMs = 0, bufferedPositionMs = 30_000)
        assertTrue(watchdog.timedOut(nowMs = 12_000, bufferedPositionMs = 30_000))
        watchdog.reset()

        assertFalse(watchdog.timedOut(nowMs = 30_000, bufferedPositionMs = 0))
        assertFalse(watchdog.timedOut(nowMs = 40_000, bufferedPositionMs = 1_000))
        assertTrue(watchdog.timedOut(nowMs = 52_000, bufferedPositionMs = 1_000))
    }
}
