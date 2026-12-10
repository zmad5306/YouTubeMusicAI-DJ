package com.aidj.ytm.playback

/** Tracks one buffering episode using a monotonic clock and the player's buffered media position. */
internal class StreamBufferingWatchdog {
    private var startedAtMs: Long? = null
    private var lastProgressAtMs: Long = 0L
    private var furthestBufferedMs: Long = Long.MIN_VALUE

    fun timedOut(nowMs: Long, bufferedPositionMs: Long): Boolean {
        val startedAt = startedAtMs ?: nowMs.also {
            startedAtMs = it
            lastProgressAtMs = it
        }
        if (bufferedPositionMs > furthestBufferedMs) {
            furthestBufferedMs = bufferedPositionMs
            lastProgressAtMs = nowMs
        }
        return nowMs - lastProgressAtMs >= NO_PROGRESS_TIMEOUT_MS ||
            nowMs - startedAt >= MAX_BUFFERING_WAIT_MS
    }

    fun reset() {
        startedAtMs = null
        lastProgressAtMs = 0L
        furthestBufferedMs = Long.MIN_VALUE
    }

    private companion object {
        const val NO_PROGRESS_TIMEOUT_MS = 12_000L
        const val MAX_BUFFERING_WAIT_MS = 25_000L
    }
}
