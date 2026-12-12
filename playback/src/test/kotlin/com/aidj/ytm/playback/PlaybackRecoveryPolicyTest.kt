package com.aidj.ytm.playback

import com.aidj.ytm.playback.PlaybackRecoveryPolicy.Decision
import org.junit.Assert.assertEquals
import org.junit.Test

class PlaybackRecoveryPolicyTest {
    private val policy = PlaybackRecoveryPolicy()

    @Test
    fun retriesTheSameTrackOnlyOnce() {
        assertEquals(Decision.RETRY, policy.onFailure("song"))
        assertEquals(Decision.SKIP, policy.onFailure("song"))
    }

    @Test
    fun stopsAfterThreeUnavailableSongsInsteadOfCycling() {
        repeat(3) { index ->
            val song = "song-$index"
            assertEquals(Decision.RETRY, policy.onFailure(song))
            val expected = if (index == 2) Decision.STOP else Decision.SKIP
            assertEquals(expected, policy.onFailure(song))
        }
        assertEquals(Decision.STOP, policy.onFailure("fourth"))
    }

    @Test
    fun brokenAnnouncementsDoNotRetryOrCountAsUnavailableSongs() {
        repeat(5) { assertEquals(Decision.SKIP, policy.onFailure(null)) }
        assertEquals(Decision.RETRY, policy.onFailure("song"))
        assertEquals(Decision.SKIP, policy.onFailure("song"))
    }

    @Test
    fun resetAllowsAFreshAttempt() {
        repeat(3) { index ->
            val song = "song-$index"
            policy.onFailure(song)
            policy.onFailure(song)
        }
        policy.reset()

        assertEquals(Decision.RETRY, policy.onFailure("song-0"))
        assertEquals(Decision.SKIP, policy.onFailure("song-0"))
    }
}
