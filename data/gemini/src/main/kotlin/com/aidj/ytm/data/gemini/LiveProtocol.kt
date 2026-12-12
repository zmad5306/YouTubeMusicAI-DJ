package com.aidj.ytm.data.gemini

import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonNull
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.add
import kotlinx.serialization.json.addJsonObject
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonArray
import kotlinx.serialization.json.putJsonObject
import java.util.Base64

/**
 * Pure encoder/decoder for the Gemini Live WebSocket protocol
 * (`BidiGenerateContentClientMessage` / `BidiGenerateContentServerMessage`).
 * Kept free of networking so it can be unit tested on the JVM.
 */
object LiveProtocol {
    const val INPUT_SAMPLE_RATE_HZ = 16_000
    const val DEFAULT_OUTPUT_SAMPLE_RATE_HZ = 24_000
    const val INPUT_MIME_TYPE = "audio/pcm;rate=16000"

    /** 100 ms of 16 kHz 16-bit mono audio per realtime chunk. */
    const val REALTIME_CHUNK_BYTES = 3_200

    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    fun buildSetup(config: LiveSessionConfig): JsonObject = buildJsonObject {
        putJsonObject("setup") {
            put("model", if (config.modelId.startsWith("models/")) config.modelId else "models/${config.modelId}")
            putJsonObject("generationConfig") {
                putJsonArray("responseModalities") { add("AUDIO") }
                putJsonObject("speechConfig") {
                    putJsonObject("voiceConfig") {
                        putJsonObject("prebuiltVoiceConfig") { put("voiceName", config.voiceName) }
                    }
                }
            }
            putJsonObject("systemInstruction") {
                putJsonArray("parts") { addJsonObject { put("text", config.systemInstruction) } }
            }
            if (config.tools.isNotEmpty()) {
                putJsonArray("tools") {
                    addJsonObject {
                        putJsonArray("functionDeclarations") {
                            config.tools.forEach { add(buildFunctionDeclaration(it)) }
                        }
                    }
                }
            }
            putJsonObject("realtimeInputConfig") {
                // We do our own client-side VAD (and wake word), so turns are explicit.
                putJsonObject("automaticActivityDetection") { put("disabled", true) }
            }
            if (config.enableTranscription) {
                putJsonObject("inputAudioTranscription") {}
                putJsonObject("outputAudioTranscription") {}
            }
            putJsonObject("contextWindowCompression") { putJsonObject("slidingWindow") {} }
        }
    }

    fun buildFunctionDeclaration(tool: LiveToolDeclaration): JsonObject = buildJsonObject {
        put("name", tool.name)
        put("description", tool.description)
        if (tool.params.isNotEmpty()) {
            putJsonObject("parameters") {
                put("type", "OBJECT")
                putJsonObject("properties") {
                    tool.params.forEach { p ->
                        putJsonObject(p.name) {
                            put("type", p.type.name)
                            put("description", p.description)
                            if (p.enumValues.isNotEmpty()) {
                                putJsonArray("enum") { p.enumValues.forEach { add(it) } }
                            }
                        }
                    }
                }
                val required = tool.params.filter { it.required }
                if (required.isNotEmpty()) {
                    putJsonArray("required") { required.forEach { add(it.name) } }
                }
            }
        }
    }

    fun buildActivityStart(): JsonObject = buildJsonObject {
        putJsonObject("realtimeInput") { putJsonObject("activityStart") {} }
    }

    fun buildActivityEnd(): JsonObject = buildJsonObject {
        putJsonObject("realtimeInput") { putJsonObject("activityEnd") {} }
    }

    fun buildRealtimeAudioChunk(pcm: ByteArray, offset: Int = 0, length: Int = pcm.size): JsonObject = buildJsonObject {
        putJsonObject("realtimeInput") {
            putJsonObject("audio") {
                put("mimeType", INPUT_MIME_TYPE)
                put("data", Base64.getEncoder().encodeToString(pcm.copyOfRange(offset, offset + length)))
            }
        }
    }

    /** Splits a spoken turn into the realtime message sequence. */
    fun buildRealtimeAudioTurn(pcm: ByteArray, chunkBytes: Int = REALTIME_CHUNK_BYTES): List<JsonObject> = buildList {
        add(buildActivityStart())
        var offset = 0
        while (offset < pcm.size) {
            val len = minOf(chunkBytes, pcm.size - offset)
            add(buildRealtimeAudioChunk(pcm, offset, len))
            offset += len
        }
        add(buildActivityEnd())
    }

    fun buildClientContentAudioTurn(pcm: ByteArray): JsonObject = buildJsonObject {
        putJsonObject("clientContent") {
            putJsonArray("turns") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") {
                        addJsonObject {
                            putJsonObject("inlineData") {
                                put("mimeType", INPUT_MIME_TYPE)
                                put("data", Base64.getEncoder().encodeToString(pcm))
                            }
                        }
                    }
                }
            }
            put("turnComplete", true)
        }
    }

    fun buildClientText(text: String, turnComplete: Boolean = true): JsonObject = buildJsonObject {
        putJsonObject("clientContent") {
            putJsonArray("turns") {
                addJsonObject {
                    put("role", "user")
                    putJsonArray("parts") { addJsonObject { put("text", text) } }
                }
            }
            put("turnComplete", turnComplete)
        }
    }

    fun buildToolResponse(responses: List<LiveToolResponse>): JsonObject = buildJsonObject {
        putJsonObject("toolResponse") {
            putJsonArray("functionResponses") {
                responses.forEach { r ->
                    addJsonObject {
                        put("id", r.id)
                        put("name", r.name)
                        putJsonObject("response") {
                            put("ok", r.ok)
                            put("message", r.message)
                            r.details.forEach { (k, v) -> put(k, v) }
                        }
                    }
                }
            }
        }
    }

    /** Decodes one server message into zero or more ordered [LiveEvent]s. */
    fun parseServerMessage(raw: String): List<LiveEvent> {
        val root = runCatching { json.parseToJsonElement(raw).jsonObject }.getOrNull() ?: return emptyList()
        val events = mutableListOf<LiveEvent>()

        if (root.containsKey("setupComplete")) events += LiveEvent.SetupComplete

        root.obj("serverContent")?.let { content ->
            content.obj("inputTranscription")?.str("text")?.takeIf { it.isNotBlank() }?.let {
                events += LiveEvent.InputTranscript(it)
            }
            content.obj("modelTurn")?.arr("parts")?.forEach { partEl ->
                val part = partEl as? JsonObject ?: return@forEach
                part.obj("inlineData")?.let { inline ->
                    val mime = inline.str("mimeType").orEmpty()
                    val data = inline.str("data")
                    if (data != null && mime.startsWith("audio/")) {
                        val bytes = runCatching { Base64.getDecoder().decode(data) }.getOrNull()
                        if (bytes != null && bytes.isNotEmpty()) {
                            events += LiveEvent.AudioChunk(bytes, parseSampleRate(mime))
                        }
                    }
                }
                val isThought = part.bool("thought") == true
                part.str("text")?.takeIf { it.isNotBlank() && !isThought }?.let { events += LiveEvent.Text(it) }
            }
            content.obj("outputTranscription")?.str("text")?.takeIf { it.isNotBlank() }?.let {
                events += LiveEvent.OutputTranscript(it)
            }
            if (content.bool("interrupted") == true) events += LiveEvent.Interrupted
            if (content.bool("generationComplete") == true) events += LiveEvent.GenerationComplete
            if (content.bool("turnComplete") == true) events += LiveEvent.TurnComplete
        }

        root.obj("toolCall")?.arr("functionCalls")?.let { calls ->
            val parsed = calls.mapNotNull { el ->
                val call = el as? JsonObject ?: return@mapNotNull null
                val name = call.str("name") ?: return@mapNotNull null
                LiveFunctionCall(
                    id = call.str("id") ?: name,
                    name = name,
                    args = call.obj("args")?.let(::flattenArgs) ?: emptyMap(),
                )
            }
            if (parsed.isNotEmpty()) events += LiveEvent.ToolCall(parsed)
        }

        root.obj("toolCallCancellation")?.arr("ids")?.let { ids ->
            events += LiveEvent.ToolCallCancellation(ids.mapNotNull { (it as? JsonPrimitive)?.contentOrNull })
        }

        root.obj("goAway")?.let { events += LiveEvent.GoAway(it.str("timeLeft")) }

        return events
    }

    internal fun parseSampleRate(mime: String): Int =
        Regex("rate=(\\d+)").find(mime)?.groupValues?.get(1)?.toIntOrNull() ?: DEFAULT_OUTPUT_SAMPLE_RATE_HZ

    private fun flattenArgs(args: JsonObject): Map<String, String> = args.mapNotNull { (k, v) ->
        when (v) {
            is JsonNull -> null
            is JsonPrimitive -> k to v.content
            else -> k to v.toString()
        }
    }.toMap()

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arr(key: String): JsonArray? = this[key] as? JsonArray
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.bool(key: String): Boolean? = (this[key] as? JsonPrimitive)?.booleanOrNull
}
