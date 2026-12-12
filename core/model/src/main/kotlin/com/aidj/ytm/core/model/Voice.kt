package com.aidj.ytm.core.model

/**
 * What the steering-wheel / Bluetooth / Android Auto "previous" (⏮) button does.
 * Remapping ⏮ to Talk to DJ gives a physical, screen-free voice trigger that doesn't
 * depend on Google Assistant / Gemini routing to this sideloaded app.
 */
enum class PreviousButtonAction(val displayName: String) {
    TALK_TO_DJ("Talk to DJ"),
    RESTART_TRACK("Restart track"),
    PREVIOUS_TRACK("Previous track"),
}

/** How the ⏮ press should be handled given the current policy and voice state. */
enum class PreviousButtonDecision {
    START_VOICE_TURN,
    SUBMIT_VOICE_TURN,
    RESTART_TRACK,
    PASS_THROUGH,
}

object PreviousButtonPolicy {
    fun decide(action: PreviousButtonAction, isListening: Boolean): PreviousButtonDecision = when {
        // While the mic is open ⏮ always means "I'm done talking", regardless of policy.
        isListening -> PreviousButtonDecision.SUBMIT_VOICE_TURN
        action == PreviousButtonAction.TALK_TO_DJ -> PreviousButtonDecision.START_VOICE_TURN
        action == PreviousButtonAction.RESTART_TRACK -> PreviousButtonDecision.RESTART_TRACK
        else -> PreviousButtonDecision.PASS_THROUGH
    }
}

/**
 * Wake-word confidence thresholds. Higher sensitivity = triggers more easily
 * (more false positives with loud music); lower = needs a clearer "Hey DJ".
 */
enum class WakeWordSensitivity(val displayName: String, val minConfidence: Double) {
    HIGH("High", 0.55),
    MEDIUM("Medium", 0.72),
    LOW("Low (loud cabin)", 0.86),
}

/** Where a voice turn was triggered from (used for telemetry + UX copy). */
enum class VoiceTriggerSource {
    CAR_BUTTON,
    PREVIOUS_BUTTON,
    WAKE_WORD,
    NOTIFICATION,
    PHONE_APP,
}

/**
 * A concrete action the DJ can take on the listener's behalf. Produced by the offline
 * quick-command parser ("Hey DJ, skip") and by Gemini Live function calls.
 */
sealed interface DjVoiceAction {
    data class Steer(val request: String, val changeNow: Boolean = true) : DjVoiceAction
    data class PlaySong(val query: String) : DjVoiceAction
    data object Skip : DjVoiceAction
    data object Love : DjVoiceAction
    data object Dislike : DjVoiceAction
    data object SwitchDirection : DjVoiceAction
    data object Pause : DjVoiceAction
    data object Resume : DjVoiceAction
    data object WhatsPlaying : DjVoiceAction
    data class StartStation(val name: String) : DjVoiceAction
    data class SaveStation(val name: String?) : DjVoiceAction
    data class SetDjVoice(val enabled: Boolean) : DjVoiceAction
    data class SetTalkFrequency(val frequency: DjTalkFrequency) : DjVoiceAction
    data class Unknown(val name: String) : DjVoiceAction
}

/** Result of executing a [DjVoiceAction], reported back to Gemini Live as a tool response. */
data class DjVoiceActionResult(
    val ok: Boolean,
    val message: String,
    val details: Map<String, String> = emptyMap(),
)
