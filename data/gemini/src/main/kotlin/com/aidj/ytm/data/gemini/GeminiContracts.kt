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
) {
    override fun equals(other: Any?): Boolean {
        if (this === other) return true
        if (other !is DirectorRequest) return false
        return directive == other.directive &&
            persona == other.persona &&
            currentVibe == other.currentVibe &&
            stationPrompt == other.stationPrompt &&
            recentOutcomes == other.recentOutcomes &&
            cooldownArtists == other.cooldownArtists &&
            tasteSnapshot == other.tasteSnapshot &&
            textSteeringPrompt == other.textSteeringPrompt &&
            audioSteeringBytes.contentEquals(other.audioSteeringBytes) &&
            audioMimeType == other.audioMimeType
    }

    override fun hashCode(): Int {
        var result = directive.hashCode()
        result = 31 * result + persona.hashCode()
        result = 31 * result + (currentVibe?.hashCode() ?: 0)
        result = 31 * result + stationPrompt.hashCode()
        result = 31 * result + recentOutcomes.hashCode()
        result = 31 * result + cooldownArtists.hashCode()
        result = 31 * result + (tasteSnapshot?.hashCode() ?: 0)
        result = 31 * result + (textSteeringPrompt?.hashCode() ?: 0)
        result = 31 * result + (audioSteeringBytes?.contentHashCode() ?: 0)
        result = 31 * result + audioMimeType.hashCode()
        return result
    }
}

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
