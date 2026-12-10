package com.aidj.ytm.playback

/** Bounds stream retries until a user starts a new queue or a song plays through. */
internal class PlaybackRecoveryPolicy {
    enum class Decision { RETRY, SKIP, STOP }

    private val retriedTracks = mutableSetOf<String>()
    private var consecutiveUnavailableTracks = 0

    fun onFailure(videoId: String?): Decision {
        if (consecutiveUnavailableTracks >= MAX_UNAVAILABLE_TRACKS) return Decision.STOP
        // Local DJ clips should never be retried or consume the failed-song budget.
        if (videoId == null) return Decision.SKIP
        if (retriedTracks.add(videoId)) return Decision.RETRY

        consecutiveUnavailableTracks += 1
        return if (consecutiveUnavailableTracks >= MAX_UNAVAILABLE_TRACKS) Decision.STOP else Decision.SKIP
    }

    fun reset() {
        retriedTracks.clear()
        consecutiveUnavailableTracks = 0
    }

    private companion object {
        const val MAX_UNAVAILABLE_TRACKS = 3
    }
}
