package com.aidj.ytm.core.model

import kotlinx.serialization.Serializable

@Serializable
data class VibeProfile(
    val summary: String,
    val energy: Int = 5,
    val tempoFeel: String = "medium",
    val genres: List<String> = emptyList(),
    val era: String = "mixed",
    val vocalDensity: String = "balanced",
    val explorationLevel: Double = 0.4,
)

enum class SessionMoodState {
    EXPLORING,
    LOCKED_IN,
    DRIFTING,
    PIVOTING,
    VOICE_STEERED,
}

enum class DjDirective {
    SEED_STATION,
    CONTINUE_GROOVE,
    DRIFT_NUDGE,
    PIVOT_DIRECTION,
    VOICE_STEER,
}

enum class DjPersonaPreset(
    val displayName: String,
    val description: String,
    val systemPromptStyle: String,
    val ttsStyleDirective: String,
    val defaultVoice: String,
) {
    LATE_NIGHT_FM(
        displayName = "Late-Night FM",
        description = "Warm, smooth, unhurried radio host with laid-back charm",
        systemPromptStyle = "You are a warm, smooth late-night FM radio host. Keep transitions concise (1-2 sentences), velvety, and conversational.",
        ttsStyleDirective = "Speak warmly like a relaxed late-night FM radio DJ with smooth pacing and calm confidence.",
        defaultVoice = "Charon",
    ),
    ROAD_TRIP_HYPE(
        displayName = "Road-Trip Hype",
        description = "Upbeat, energetic drive-time DJ keeping the momentum high",
        systemPromptStyle = "You are an upbeat, high-energy drive-time radio DJ. Keep intros punchy (1-2 short sentences), fun, and engaging without being cheesy.",
        ttsStyleDirective = "Speak with upbeat, enthusiastic drive-time radio DJ energy and crisp, lively pacing.",
        defaultVoice = "Puck",
    ),
    MUSIC_NERD(
        displayName = "Music Nerd",
        description = "Curator who drops quick, genuinely interesting track or artist trivia",
        systemPromptStyle = "You are a sharp, knowledgeable music-curator DJ. Drop one fascinating, accurate tidbit about the artist, production, or musical connection in 1-2 tight sentences.",
        ttsStyleDirective = "Speak like an enthusiastic, sharp indie-radio music curator with natural conversational warmth.",
        defaultVoice = "Kore",
    ),
}

enum class DjTalkFrequency(val displayName: String, val tracksBetweenCheckIns: Int) {
    CHATTY("Chatty", 2),
    BALANCED("Balanced", 4),
    MINIMAL("Minimal", 6),
    OFF("Off (Music Only)", Int.MAX_VALUE),
}

enum class MicSourcePreference(val displayName: String) {
    AUTO("Auto (Car Bluetooth / Phone)"),
    BLUETOOTH_SCO("Car Bluetooth Mic (SCO)"),
    PHONE_MIC("Phone Microphone"),
}
