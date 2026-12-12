package com.aidj.ytm.data.gemini

import kotlinx.coroutines.channels.ReceiveChannel

/** JSON-schema-ish parameter for a Live function declaration. */
data class LiveToolParam(
    val name: String,
    val type: Type,
    val description: String,
    val required: Boolean = false,
    val enumValues: List<String> = emptyList(),
) {
    enum class Type { STRING, BOOLEAN, INTEGER }
}

data class LiveToolDeclaration(
    val name: String,
    val description: String,
    val params: List<LiveToolParam> = emptyList(),
)

data class LiveSessionConfig(
    val modelId: String,
    val systemInstruction: String,
    val voiceName: String,
    val tools: List<LiveToolDeclaration> = emptyList(),
    val enableTranscription: Boolean = true,
)

/** A function call requested by the model. Arg values are flattened to strings. */
data class LiveFunctionCall(
    val id: String,
    val name: String,
    val args: Map<String, String> = emptyMap(),
)

data class LiveToolResponse(
    val id: String,
    val name: String,
    val ok: Boolean,
    val message: String,
    val details: Map<String, String> = emptyMap(),
)

/** Events decoded from `BidiGenerateContentServerMessage`s. */
sealed interface LiveEvent {
    data object SetupComplete : LiveEvent
    /** Raw 16-bit little-endian mono PCM at [sampleRateHz] (24 kHz for Live native audio). */
    class AudioChunk(val pcm: ByteArray, val sampleRateHz: Int) : LiveEvent
    data class Text(val text: String) : LiveEvent
    data class InputTranscript(val text: String) : LiveEvent
    data class OutputTranscript(val text: String) : LiveEvent
    data class ToolCall(val calls: List<LiveFunctionCall>) : LiveEvent
    data class ToolCallCancellation(val ids: List<String>) : LiveEvent
    data object Interrupted : LiveEvent
    data object GenerationComplete : LiveEvent
    data object TurnComplete : LiveEvent
    data class GoAway(val timeLeft: String?) : LiveEvent
    data class Closed(val code: Short?, val reason: String?) : LiveEvent
}

/** One open Gemini Live WebSocket session (`BidiGenerateContent`). */
interface GeminiLiveSession {
    val events: ReceiveChannel<LiveEvent>
    val isOpen: Boolean

    /** Sends one spoken turn using manual activity signals (activityStart → audio → activityEnd). */
    suspend fun sendRealtimeAudioTurn(pcm16kMono: ByteArray)

    /** Sends one spoken turn as `clientContent` inline audio. Used as a retry path. */
    suspend fun sendClientContentAudioTurn(pcm16kMono: ByteArray)

    suspend fun sendText(text: String)
    suspend fun sendToolResponses(responses: List<LiveToolResponse>)
    suspend fun close()
}

interface GeminiLiveClient {
    /** Opens a session and waits for `setupComplete` (throws on failure / timeout). */
    suspend fun connect(config: LiveSessionConfig, apiKey: String): GeminiLiveSession
}
