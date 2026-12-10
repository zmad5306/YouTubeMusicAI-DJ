package com.aidj.ytm.data.gemini

import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.put
import java.util.Base64
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Calls Gemini TTS (`gemini-3.8-flash-lite-tts` / `gemini-3.8-flash-tts`) via `v1beta`
 * using structured `speech_metadata` (`speaker` + `style`) so delivery directions are never read aloud.
 */
@Singleton
class GeminiTtsClientImpl @Inject constructor(
    @Named("geminiHttpClient") private val httpClient: HttpClient,
) : GeminiTtsClient {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    override suspend fun synthesizeToWav(
        text: String,
        styleDirective: String,
        voiceName: String,
        apiKey: String,
        modelId: String,
    ): ByteArray {
        require(apiKey.isNotBlank()) { "Gemini API key is required for TTS" }
        require(text.isNotBlank()) { "TTS text must not be blank" }

        val url = "$BASE_URL/models/$modelId:generateContent"
        val payload = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "parts",
                                buildJsonArray {
                                    add(
                                        buildJsonObject {
                                            put("text", text.trim())
                                            if (styleDirective.isNotBlank()) {
                                                put(
                                                    "speech_metadata",
                                                    buildJsonObject {
                                                        put("speaker", "DJ")
                                                        put("style", styleDirective.trim())
                                                    },
                                                )
                                            }
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put(
                        "responseModalities",
                        buildJsonArray { add(kotlinx.serialization.json.JsonPrimitive("AUDIO")) },
                    )
                    put(
                        "speechConfig",
                        buildJsonObject {
                            put(
                                "voiceConfig",
                                buildJsonObject {
                                    put(
                                        "prebuiltVoiceConfig",
                                        buildJsonObject {
                                            put("voiceName", voiceName.ifBlank { "Charon" })
                                        },
                                    )
                                },
                            )
                        },
                    )
                },
            )
        }

        val response = httpClient.post(url) {
            header("x-goog-api-key", apiKey)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }

        val rawBody = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw IllegalStateException("Gemini TTS HTTP ${response.status.value}: ${rawBody.take(300)}")
        }

        val root = json.parseToJsonElement(rawBody).jsonObject
        val parts = root["candidates"]?.jsonArray?.firstOrNull()
            ?.jsonObject?.get("content")?.jsonObject?.get("parts")?.jsonArray
            ?: throw IllegalStateException("Gemini TTS returned no audio parts")

        val inlineData = parts.firstNotNullOfOrNull { it.jsonObject["inlineData"]?.jsonObject }
            ?: throw IllegalStateException("Gemini TTS candidate missing inlineData")

        val mimeType = inlineData["mimeType"]?.jsonPrimitive?.content.orEmpty()
        val encoded = inlineData["data"]?.jsonPrimitive?.content
            ?: throw IllegalStateException("Gemini TTS inlineData missing base64 audio")

        val rawAudioBytes = Base64.getDecoder().decode(encoded)
        return if (mimeType.contains("wav", ignoreCase = true)) {
            rawAudioBytes
        } else {
            val sampleRate = PcmToWav.parseSampleRate(mimeType, defaultRate = 24_000)
            PcmToWav.wrapPcm16Mono(rawAudioBytes, sampleRate)
        }
    }

    private companion object {
        const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"
    }
}
