package com.aidj.ytm.data.gemini

import com.aidj.ytm.core.model.DjDirective
import com.aidj.ytm.core.model.DjDirectorResponse
import com.aidj.ytm.core.model.DjPersonaPreset
import com.aidj.ytm.core.model.TasteSnapshot
import com.aidj.ytm.core.model.TrackOutcome
import com.aidj.ytm.core.model.VibeProfile

data class DirectorRequest(
    val directive: DjDirective,
    val persona: DjPersonaPreset,
    val currentVibe: VibeProfile?,
    val stationPrompt: String,
    val recentOutcomes: List<TrackOutcome> = emptyList(),
    val cooldownArtists: List<String> = emptyList(),
    val tasteSnapshot: TasteSnapshot? = null,
    val textSteeringPrompt: String? = null,
    val audioSteeringBytes: ByteArray? = null,
    val audioMimeType: String = "audio/wav",
)

interface GeminiDirectorClient {
    suspend fun curate(request: DirectorRequest, apiKey: String, modelId: String): DjDirectorResponse
    suspend fun testConnection(apiKey: String, modelId: String): Boolean
}

interface GeminiTtsClient {
    suspend fun synthesizeToWav(
        text: String,
        styleDirective: String,
        voiceName: String,
        apiKey: String,
        modelId: String,
    ): ByteArray
}
