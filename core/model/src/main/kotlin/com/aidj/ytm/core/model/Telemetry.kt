package com.aidj.ytm.core.model

import kotlinx.serialization.Serializable

enum class TrackEndReason {
    COMPLETED,
    SKIPPED_NEXT,
    REPLAYED,
    REPLACED_BY_VOICE,
    REPLACED_BY_PIVOT,
    ERROR,
}

@Serializable
data class TrackOutcome(
    val videoId: String,
    val title: String,
    val artist: String,
    val durationMs: Long,
    val listenedMs: Long,
    val seekBackCount: Int = 0,
    val explicitLike: Boolean = false,
    val endReason: TrackEndReason,
    val timestampEpochMs: Long,
) {
    val listenRatio: Double
        get() = if (durationMs > 0L) (listenedMs.toDouble() / durationMs.toDouble()).coerceIn(0.0, 1.5) else 0.0
}

@Serializable
data class StationPreset(
    val id: String,
    val title: String,
    val subtitle: String,
    val seedPrompt: String,
    val isPersonalSeed: Boolean = false,
)

@Serializable
data class QuickVibePivot(
    val id: String,
    val title: String,
    val subtitle: String,
    val steeringPrompt: String,
)

@Serializable
data class CandidateTrack(
    val title: String,
    val artist: String,
    val reason: String = "",
)

@Serializable
data class DjDirectorResponse(
    val vibeProfile: VibeProfile,
    val djLine: String = "",
    val djDeliveryStyle: String = "",
    val replaceCurrentTrack: Boolean = false,
    val candidateTracks: List<CandidateTrack> = emptyList(),
)

@Serializable
data class TasteSnapshot(
    val likedTracks: List<Track> = emptyList(),
    val recentHistory: List<Track> = emptyList(),
    val topArtists: List<String> = emptyList(),
    val updatedAtEpochMs: Long = 0L,
)

data class AppSettings(
    val geminiDirectorModel: String = DEFAULT_DIRECTOR_MODEL,
    val geminiTtsModel: String = DEFAULT_TTS_MODEL,
    val djPersona: DjPersonaPreset = DjPersonaPreset.LATE_NIGHT_FM,
    val djTalkFrequency: DjTalkFrequency = DjTalkFrequency.BALANCED,
    val djVoiceEnabled: Boolean = true,
    val syncLikesToYtm: Boolean = true,
    val micSource: MicSourcePreference = MicSourcePreference.AUTO,
    val ttsVoiceName: String = DjPersonaPreset.LATE_NIGHT_FM.defaultVoice,
    val previousButtonAction: PreviousButtonAction = PreviousButtonAction.TALK_TO_DJ,
    val wakeWordEnabled: Boolean = true,
    val wakeWordSensitivity: WakeWordSensitivity = WakeWordSensitivity.MEDIUM,
    val liveVoiceEnabled: Boolean = true,
    val geminiLiveModel: String = DEFAULT_LIVE_MODEL,
) {
    companion object {
        const val DEFAULT_DIRECTOR_MODEL = "gemini-3.8-flash"
        const val DEFAULT_TTS_MODEL = "gemini-3.8-flash-lite-tts"
        const val DEFAULT_LIVE_MODEL = "gemini-4-live"
        val SUGGESTED_LIVE_MODELS = listOf(
            "gemini-4-live",
            "gemini-3.8-live",
            "gemini-3.1-flash-live-preview",
        )
    }
}
