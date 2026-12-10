package com.aidj.ytm.engine.dj

import com.aidj.ytm.core.model.DjDirective
import com.aidj.ytm.core.model.SessionMoodState
import com.aidj.ytm.core.model.TrackEndReason
import com.aidj.ytm.core.model.TrackOutcome
import com.aidj.ytm.core.model.VibeProfile
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Deterministic real-time behavioral state machine evaluating listener engagement.
 *
 * - Jamming out (consecutive full listens / likes / replays) -> LOCKED_IN (stay the course).
 * - Mild skips -> DRIFTING (subtle nudge on upcoming tail).
 * - Multiple skips in a row -> PIVOTING (cooldown skipped artists, flush queue, pivot direction).
 */
@Singleton
class SessionMoodTracker @Inject constructor() : MoodTracker {

    private data class ScoredEntry(
        val outcome: TrackOutcome,
        val score: Double,
        val isHardSkip: Boolean,
        val isAnySkip: Boolean,
        val isFullListenOrPositive: Boolean,
    )

    private val window = ArrayDeque<ScoredEntry>()
    private val cooldownSet = linkedSetOf<String>()

    override var currentState: SessionMoodState = SessionMoodState.EXPLORING
        private set

    override var activeVibe: VibeProfile? = null
        private set

    override val activeCooldownArtists: Set<String>
        get() = cooldownSet.toSet()

    private var consecutiveHardSkips: Int = 0
    private var consecutiveFullListens: Int = 0

    fun scoreOutcome(outcome: TrackOutcome): Double {
        if (outcome.explicitLike) return 1.0
        if (outcome.endReason == TrackEndReason.REPLAYED || outcome.seekBackCount > 0) return 0.9

        return when (outcome.endReason) {
            TrackEndReason.REPLAYED -> 0.9
            TrackEndReason.COMPLETED -> 0.6
            TrackEndReason.SKIPPED_NEXT -> {
                val ratio = outcome.listenRatio
                when {
                    outcome.listenedMs < HARD_SKIP_MS || ratio < HARD_SKIP_RATIO -> -0.8
                    ratio < SOFT_SKIP_RATIO -> -0.4
                    else -> 0.0 // Late skip (>= 50% listened) stays neutral
                }
            }
            TrackEndReason.REPLACED_BY_VOICE,
            TrackEndReason.REPLACED_BY_PIVOT,
            TrackEndReason.ERROR,
            -> 0.0
        }
    }

    override fun recordOutcome(outcome: TrackOutcome): MoodEvaluation {
        if (
            outcome.endReason == TrackEndReason.REPLACED_BY_VOICE ||
            outcome.endReason == TrackEndReason.REPLACED_BY_PIVOT ||
            outcome.endReason == TrackEndReason.ERROR
        ) {
            return buildEvaluation(recommendedDirective = null)
        }

        val score = scoreOutcome(outcome)
        val isHardSkip = outcome.endReason == TrackEndReason.SKIPPED_NEXT && score <= -0.8
        val isAnySkip = outcome.endReason == TrackEndReason.SKIPPED_NEXT && score < 0.0
        val isPositive = score >= 0.6

        if (isHardSkip) {
            consecutiveHardSkips += 1
            consecutiveFullListens = 0
        } else if (isAnySkip) {
            consecutiveFullListens = 0
        } else if (isPositive) {
            consecutiveFullListens += 1
            consecutiveHardSkips = 0
        }

        window.addLast(
            ScoredEntry(
                outcome = outcome,
                score = score,
                isHardSkip = isHardSkip,
                isAnySkip = isAnySkip,
                isFullListenOrPositive = isPositive,
            ),
        )
        while (window.size > WINDOW_SIZE) {
            window.removeFirst()
        }

        val rollingScore = computeRollingScore()
        val skipsInLast4 = window.takeLast(4).count { it.isAnySkip }

        val shouldPivot = consecutiveHardSkips >= 2 ||
            skipsInLast4 >= 3 ||
            (window.size >= 2 && rollingScore <= -0.6)

        val shouldLockIn = (consecutiveFullListens >= 2 || outcome.explicitLike || outcome.seekBackCount > 0) &&
            rollingScore >= 0.5

        val recommendedDirective: DjDirective? = when {
            shouldPivot -> {
                currentState = SessionMoodState.PIVOTING
                window.filter { it.score < 0.0 }
                    .map { it.outcome.artist.trim() }
                    .filter { it.isNotBlank() }
                    .forEach { cooldownSet.add(it) }
                consecutiveHardSkips = 0
                consecutiveFullListens = 0
                window.clear()
                DjDirective.PIVOT_DIRECTION
            }
            shouldLockIn -> {
                currentState = SessionMoodState.LOCKED_IN
                DjDirective.CONTINUE_GROOVE
            }
            isAnySkip || rollingScore < 0.0 -> {
                currentState = SessionMoodState.DRIFTING
                DjDirective.DRIFT_NUDGE
            }
            else -> {
                if (currentState == SessionMoodState.PIVOTING || currentState == SessionMoodState.VOICE_STEERED) {
                    currentState = SessionMoodState.EXPLORING
                }
                null
            }
        }

        return buildEvaluation(recommendedDirective)
    }

    override fun onVoiceSteeringApplied(newVibe: VibeProfile): MoodEvaluation {
        activeVibe = newVibe
        currentState = SessionMoodState.VOICE_STEERED
        consecutiveHardSkips = 0
        consecutiveFullListens = 0
        window.clear()
        return buildEvaluation(recommendedDirective = DjDirective.VOICE_STEER)
    }

    override fun onExplicitPivotRequested(): MoodEvaluation {
        currentState = SessionMoodState.PIVOTING
        window.map { it.outcome.artist.trim() }
            .filter { it.isNotBlank() }
            .forEach { cooldownSet.add(it) }
        consecutiveHardSkips = 0
        consecutiveFullListens = 0
        window.clear()
        return buildEvaluation(recommendedDirective = DjDirective.PIVOT_DIRECTION)
    }

    fun updateActiveVibe(vibe: VibeProfile) {
        activeVibe = vibe
        if (currentState == SessionMoodState.PIVOTING) {
            currentState = SessionMoodState.EXPLORING
        }
    }

    override fun reset(initialVibe: VibeProfile?) {
        activeVibe = initialVibe
        currentState = SessionMoodState.EXPLORING
        consecutiveHardSkips = 0
        consecutiveFullListens = 0
        window.clear()
        cooldownSet.clear()
    }

    private fun computeRollingScore(): Double {
        if (window.isEmpty()) return 0.0
        return window.sumOf { it.score } / window.size.toDouble()
    }

    private fun buildEvaluation(recommendedDirective: DjDirective?): MoodEvaluation =
        MoodEvaluation(
            state = currentState,
            rollingScore = computeRollingScore(),
            consecutiveHardSkips = consecutiveHardSkips,
            consecutiveFullListens = consecutiveFullListens,
            recommendedDirective = recommendedDirective,
            cooldownArtists = cooldownSet.toSet(),
        )

    private companion object {
        const val WINDOW_SIZE = 5
        const val HARD_SKIP_MS = 15_000L
        const val HARD_SKIP_RATIO = 0.15
        const val SOFT_SKIP_RATIO = 0.50
    }
}
