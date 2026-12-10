package com.aidj.ytm.engine.dj

import com.aidj.ytm.core.model.DjDirective
import com.aidj.ytm.core.model.DjTalkFrequency
import com.aidj.ytm.core.model.SessionMoodState
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Decides whether a spoken AI DJ clip should be synthesized and interleaved before the next track.
 * Keeps banter punchy and unobtrusive when the listener is LOCKED_IN jamming out.
 */
@Singleton
class DjScriptScheduler @Inject constructor() {

    private var tracksSinceLastDjBreak: Int = 0

    fun shouldSpeak(
        directive: DjDirective,
        moodState: SessionMoodState,
        djVoiceEnabled: Boolean,
        talkFrequency: DjTalkFrequency,
    ): Boolean {
        if (!djVoiceEnabled || talkFrequency == DjTalkFrequency.OFF) return false

        val mustSpeak = directive == DjDirective.SEED_STATION ||
            directive == DjDirective.PIVOT_DIRECTION ||
            directive == DjDirective.VOICE_STEER

        if (mustSpeak) return true

        val baseInterval = talkFrequency.tracksBetweenCheckIns
        val effectiveInterval = if (moodState == SessionMoodState.LOCKED_IN) {
            (baseInterval + 1).coerceAtLeast(baseInterval)
        } else {
            baseInterval
        }
        return tracksSinceLastDjBreak >= effectiveInterval
    }

    fun onMusicTrackPlayed() {
        tracksSinceLastDjBreak += 1
    }

    fun onDjBreakScheduled() {
        tracksSinceLastDjBreak = 0
    }

    fun reset() {
        tracksSinceLastDjBreak = 0
    }
}
