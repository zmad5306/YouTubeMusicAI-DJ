package com.aidj.ytm.engine.dj

import com.aidj.ytm.core.model.DjDirective
import com.aidj.ytm.core.model.DjTalkFrequency
import com.aidj.ytm.core.model.SessionMoodState
import com.aidj.ytm.core.model.TrackEndReason
import com.aidj.ytm.core.model.TrackOutcome
import com.aidj.ytm.core.model.VibeProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class SessionMoodTrackerTest {

    private fun outcome(
        id: String,
        artist: String,
        durationMs: Long = 200_000L,
        listenedMs: Long = 200_000L,
        endReason: TrackEndReason = TrackEndReason.COMPLETED,
        seekBackCount: Int = 0,
        explicitLike: Boolean = false,
    ) = TrackOutcome(
        videoId = id,
        title = "Track $id",
        artist = artist,
        durationMs = durationMs,
        listenedMs = listenedMs,
        seekBackCount = seekBackCount,
        explicitLike = explicitLike,
        endReason = endReason,
        timestampEpochMs = 1_000L,
    )

    @Test
    fun twoConsecutiveHardSkipsTriggerPivotAndCooldownArtists() {
        val tracker = SessionMoodTracker()

        val first = tracker.recordOutcome(
            outcome("1", "Artist A", listenedMs = 8_000L, endReason = TrackEndReason.SKIPPED_NEXT),
        )
        assertEquals(SessionMoodState.DRIFTING, first.state)
        assertEquals(DjDirective.DRIFT_NUDGE, first.recommendedDirective)

        val second = tracker.recordOutcome(
            outcome("2", "Artist B", listenedMs = 10_000L, endReason = TrackEndReason.SKIPPED_NEXT),
        )
        assertEquals(SessionMoodState.PIVOTING, second.state)
        assertEquals(DjDirective.PIVOT_DIRECTION, second.recommendedDirective)
        assertTrue(second.cooldownArtists.contains("Artist A"))
        assertTrue(second.cooldownArtists.contains("Artist B"))
        assertEquals(second.cooldownArtists, tracker.activeCooldownArtists)

        tracker.reset()
        assertTrue(tracker.activeCooldownArtists.isEmpty())
    }

    @Test
    fun twoFullListensLockIntoCurrentVibe() {
        val tracker = SessionMoodTracker()

        tracker.recordOutcome(outcome("1", "Daft Punk", listenedMs = 190_000L))
        val second = tracker.recordOutcome(outcome("2", "Justice", listenedMs = 195_000L))

        assertEquals(SessionMoodState.LOCKED_IN, second.state)
        assertEquals(DjDirective.CONTINUE_GROOVE, second.recommendedDirective)
        assertTrue(second.rollingScore >= 0.5)
    }

    @Test
    fun lateSkipAtSeventyPercentRemainsNeutralAndDoesNotPivot() {
        val tracker = SessionMoodTracker()

        tracker.recordOutcome(outcome("1", "Tame Impala", listenedMs = 195_000L))
        val lateSkip = tracker.recordOutcome(
            outcome("2", "Khruangbin", durationMs = 200_000L, listenedMs = 140_000L, endReason = TrackEndReason.SKIPPED_NEXT),
        )

        assertEquals(0.0, tracker.scoreOutcome(outcome("2", "Khruangbin", listenedMs = 140_000L, endReason = TrackEndReason.SKIPPED_NEXT)), 0.001)
        assertTrue(lateSkip.state != SessionMoodState.PIVOTING)
        assertNull(lateSkip.recommendedDirective)
    }

    @Test
    fun voiceSteeringResetsNegativeMomentum() {
        val tracker = SessionMoodTracker()

        tracker.recordOutcome(outcome("1", "Bad Fit", listenedMs = 5_000L, endReason = TrackEndReason.SKIPPED_NEXT))
        val steered = tracker.onVoiceSteeringApplied(VibeProfile(summary = "90s grunge road trip", energy = 8))

        assertEquals(SessionMoodState.VOICE_STEERED, steered.state)
        assertEquals(0, steered.consecutiveHardSkips)
        assertEquals("90s grunge road trip", tracker.activeVibe?.summary)
    }

    @Test
    fun replayAndExplicitLikeImmediatelyBoostEngagement() {
        val tracker = SessionMoodTracker()
        val liked = tracker.recordOutcome(
            outcome("1", "Radiohead", listenedMs = 120_000L, explicitLike = true),
        )
        assertEquals(SessionMoodState.LOCKED_IN, liked.state)
        assertEquals(1.0, liked.rollingScore, 0.001)
    }

    @Test
    fun schedulerRespectsMuteAndAlwaysSpeaksOnPivot() {
        val scheduler = DjScriptScheduler()
        assertFalse(scheduler.shouldSpeak(DjDirective.PIVOT_DIRECTION, SessionMoodState.PIVOTING, djVoiceEnabled = false, DjTalkFrequency.BALANCED))
        assertTrue(scheduler.shouldSpeak(DjDirective.PIVOT_DIRECTION, SessionMoodState.PIVOTING, djVoiceEnabled = true, DjTalkFrequency.MINIMAL))
        assertFalse(scheduler.shouldSpeak(DjDirective.CONTINUE_GROOVE, SessionMoodState.LOCKED_IN, djVoiceEnabled = true, DjTalkFrequency.BALANCED))
        repeat(5) { scheduler.onMusicTrackPlayed() }
        assertTrue(scheduler.shouldSpeak(DjDirective.CONTINUE_GROOVE, SessionMoodState.LOCKED_IN, djVoiceEnabled = true, DjTalkFrequency.BALANCED))
    }
}
