package com.aidj.ytm.engine.dj

import com.aidj.ytm.core.model.DjDirective
import com.aidj.ytm.core.model.SessionMoodState
import com.aidj.ytm.core.model.TrackOutcome
import com.aidj.ytm.core.model.VibeProfile

data class MoodEvaluation(
    val state: SessionMoodState,
    val rollingScore: Double,
    val consecutiveHardSkips: Int,
    val consecutiveFullListens: Int,
    val recommendedDirective: DjDirective?,
    val cooldownArtists: Set<String>,
)

interface MoodTracker {
    val currentState: SessionMoodState
    val activeVibe: VibeProfile?
    val activeCooldownArtists: Set<String>
    fun recordOutcome(outcome: TrackOutcome): MoodEvaluation
    fun onVoiceSteeringApplied(newVibe: VibeProfile): MoodEvaluation
    fun onExplicitPivotRequested(): MoodEvaluation
    fun reset(initialVibe: VibeProfile? = null)
}
