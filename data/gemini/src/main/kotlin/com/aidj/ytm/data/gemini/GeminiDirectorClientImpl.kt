package com.aidj.ytm.data.gemini

import com.aidj.ytm.core.model.DjDirective
import com.aidj.ytm.core.model.DjDirectorResponse
import io.ktor.client.HttpClient
import io.ktor.client.request.header
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.contentType
import io.ktor.http.isSuccess
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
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

@Singleton
class GeminiDirectorClientImpl @Inject constructor(
    @Named("geminiHttpClient") private val httpClient: HttpClient,
) : GeminiDirectorClient {

    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    override suspend fun curate(
        request: DirectorRequest,
        apiKey: String,
        modelId: String,
    ): DjDirectorResponse {
        require(apiKey.isNotBlank()) { "Gemini API key is required" }

        val url = "$BASE_URL/models/$modelId:generateContent"
        val payload = buildGenerateRequestPayload(request)

        val response = httpClient.post(url) {
            header("x-goog-api-key", apiKey)
            contentType(ContentType.Application.Json)
            setBody(payload.toString())
        }

        val rawBody = response.bodyAsText()
        if (!response.status.isSuccess()) {
            throw IllegalStateException("Gemini Director HTTP ${response.status.value}: ${rawBody.take(300)}")
        }

        val textContent = extractFirstCandidateText(rawBody)
            ?: throw IllegalStateException("Gemini Director returned no text candidate")

        return parseDirectorResponse(textContent)
    }

    override suspend fun testConnection(apiKey: String, modelId: String): Boolean {
        if (apiKey.isBlank()) return false
        val url = "$BASE_URL/models/$modelId:generateContent"
        val body = buildJsonObject {
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put(
                                "parts",
                                buildJsonArray {
                                    add(buildJsonObject { put("text", "Reply with OK") })
                                },
                            )
                        },
                    )
                },
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put("maxOutputTokens", 8)
                },
            )
        }
        return runCatching {
            val response = httpClient.post(url) {
                header("x-goog-api-key", apiKey)
                contentType(ContentType.Application.Json)
                setBody(body.toString())
            }
            response.status.isSuccess()
        }.getOrDefault(false)
    }

    internal fun buildPromptText(request: DirectorRequest): String = buildString {
        appendLine("DIRECTIVE: ${request.directive.name}")
        appendLine("STATION_SEED: ${request.stationPrompt}")

        request.currentVibe?.let { vibe ->
            appendLine(
                "CURRENT_VIBE: summary=${vibe.summary}; energy=${vibe.energy}/10; " +
                    "tempo=${vibe.tempoFeel}; genres=${vibe.genres.joinToString(",")}; " +
                    "era=${vibe.era}; vocals=${vibe.vocalDensity}",
            )
        }

        if (request.recentOutcomes.isNotEmpty()) {
            appendLine("RECENT_LISTENING_HISTORY:")
            request.recentOutcomes.takeLast(8).forEach { outcome ->
                val pct = (outcome.listenRatio * 100).toInt()
                val likeTag = if (outcome.explicitLike) " [LIKED]" else ""
                val replayTag = if (outcome.seekBackCount > 0) " [REPLAYEDx${outcome.seekBackCount}]" else ""
                appendLine("- ${outcome.artist} - ${outcome.title} | listened=${pct}% | end=${outcome.endReason}$likeTag$replayTag")
            }
        }

        if (request.cooldownArtists.isNotEmpty()) {
            appendLine("COOLDOWN_AVOID_ARTISTS (DO NOT PICK): ${request.cooldownArtists.joinToString(", ")}")
        }

        request.tasteSnapshot?.let { taste ->
            if (taste.topArtists.isNotEmpty()) {
                appendLine("USER_YTM_TOP_ARTISTS: ${taste.topArtists.take(15).joinToString(", ")}")
            }
            if (taste.likedTracks.isNotEmpty()) {
                val sample = taste.likedTracks.take(12).joinToString("; ") { "${it.artist} - ${it.title}" }
                appendLine("USER_YTM_LIKED_SAMPLE: $sample")
            }
        }

        request.textSteeringPrompt?.takeIf { it.isNotBlank() }?.let { prompt ->
            appendLine("USER_STEERING_REQUEST: \"$prompt\"")
        }

        if (request.audioSteeringBytes != null) {
            appendLine("USER_VOICE_AUDIO_ATTACHED: Listen carefully to the attached voice request from the driver, respond naturally in djLine, set replaceCurrentTrack=true if they want an immediate change (or false if they said 'after this song'), and pick matching tracks.")
        }

        appendLine()
        appendLine(directiveInstructions(request.directive))
        appendLine("Return 8 to 10 real, well-known studio tracks available on YouTube Music (avoid karaoke, 1-hour loops, or remixes unless asked). Never repeat recently played tracks or cooldown artists.")
    }

    private fun directiveInstructions(directive: DjDirective): String = when (directive) {
        DjDirective.SEED_STATION ->
            "Kick off this radio station with a cohesive opening vibe and a crisp 1-2 sentence DJ welcome."
        DjDirective.CONTINUE_GROOVE ->
            "The listener is JAMMING OUT and loving this lane. Stay tightly on course — preserve the energy, groove, and feel without abrupt surprises. Keep djLine ultra-brief."
        DjDirective.DRIFT_NUDGE ->
            "The listener skipped a track or two. Keep the broad mood, but subtly adjust sub-genre, tempo, or artist familiarity to win them back."
        DjDirective.PIVOT_DIRECTION ->
            "The listener skipped multiple tracks in a row and wants a DIFFERENT direction! Shift at least TWO musical dimensions (e.g. genre + energy or era + mood) into a fresh lane that still appeals to their broader YTM taste. Acknowledge the course change playfully in djLine (1-2 short sentences) and set replaceCurrentTrack=true."
        DjDirective.VOICE_STEER ->
            "Follow the listener's explicit steering request closely. Confirm what you're queuing up in a snappy 1-2 sentence djLine."
    }

    private fun buildGenerateRequestPayload(request: DirectorRequest): JsonObject {
        val parts = buildJsonArray {
            add(buildJsonObject { put("text", buildPromptText(request)) })
            request.audioSteeringBytes?.let { bytes ->
                add(
                    buildJsonObject {
                        put(
                            "inlineData",
                            buildJsonObject {
                                put("mimeType", request.audioMimeType)
                                put("data", Base64.getEncoder().encodeToString(bytes))
                            },
                        )
                    },
                )
            }
        }

        val temperature = when (request.directive) {
            DjDirective.CONTINUE_GROOVE -> 0.55
            DjDirective.SEED_STATION -> 0.75
            DjDirective.VOICE_STEER -> 0.70
            DjDirective.DRIFT_NUDGE -> 0.85
            DjDirective.PIVOT_DIRECTION -> 1.0
        }

        return buildJsonObject {
            put(
                "systemInstruction",
                buildJsonObject {
                    put(
                        "parts",
                        buildJsonArray {
                            add(
                                buildJsonObject {
                                    put(
                                        "text",
                                        "${request.persona.systemPromptStyle}\n" +
                                            "You curate an interactive YouTube Music AI radio station for a driver on Android Auto. " +
                                            "Always output valid JSON matching the requested schema. " +
                                            "Keep djLine spoken-word ready (no markdown, no emojis, under 35 words) and set djDeliveryStyle to match the persona (${request.persona.ttsStyleDirective}).",
                                    )
                                },
                            )
                        },
                    )
                },
            )
            put(
                "contents",
                buildJsonArray {
                    add(
                        buildJsonObject {
                            put("role", "user")
                            put("parts", parts)
                        },
                    )
                },
            )
            put(
                "generationConfig",
                buildJsonObject {
                    put("temperature", temperature)
                    put("responseMimeType", "application/json")
                    put("responseSchema", DIRECTOR_RESPONSE_SCHEMA)
                },
            )
        }
    }

    internal fun extractFirstCandidateText(rawResponseJson: String): String? {
        val root = json.parseToJsonElement(rawResponseJson).jsonObject
        val candidates = root["candidates"]?.jsonArray ?: return null
        val first = candidates.firstOrNull()?.jsonObject ?: return null
        val parts = first["content"]?.jsonObject?.get("parts")?.jsonArray ?: return null
        return parts.firstOrNull()?.jsonObject?.get("text")?.jsonPrimitive?.content
    }

    internal fun parseDirectorResponse(rawText: String): DjDirectorResponse {
        val cleaned = rawText
            .trim()
            .removePrefix("```json")
            .removePrefix("```")
            .removeSuffix("```")
            .trim()
        return json.decodeFromString(DjDirectorResponse.serializer(), cleaned)
    }

    private companion object {
        const val BASE_URL = "https://generativelanguage.googleapis.com/v1beta"

        val DIRECTOR_RESPONSE_SCHEMA: JsonObject = buildJsonObject {
            put("type", "OBJECT")
            put(
                "properties",
                buildJsonObject {
                    put(
                        "vibeProfile",
                        buildJsonObject {
                            put("type", "OBJECT")
                            put(
                                "properties",
                                buildJsonObject {
                                    put("summary", buildJsonObject { put("type", "STRING") })
                                    put("energy", buildJsonObject { put("type", "INTEGER") })
                                    put("tempoFeel", buildJsonObject { put("type", "STRING") })
                                    put(
                                        "genres",
                                        buildJsonObject {
                                            put("type", "ARRAY")
                                            put("items", buildJsonObject { put("type", "STRING") })
                                        },
                                    )
                                    put("era", buildJsonObject { put("type", "STRING") })
                                    put("vocalDensity", buildJsonObject { put("type", "STRING") })
                                    put("explorationLevel", buildJsonObject { put("type", "NUMBER") })
                                },
                            )
                            put(
                                "required",
                                JsonArray(
                                    listOf(
                                        "summary",
                                        "energy",
                                        "tempoFeel",
                                        "genres",
                                        "era",
                                        "vocalDensity",
                                        "explorationLevel",
                                    ).map(::JsonPrimitive),
                                ),
                            )
                        },
                    )
                    put("djLine", buildJsonObject { put("type", "STRING") })
                    put("djDeliveryStyle", buildJsonObject { put("type", "STRING") })
                    put("replaceCurrentTrack", buildJsonObject { put("type", "BOOLEAN") })
                    put(
                        "candidateTracks",
                        buildJsonObject {
                            put("type", "ARRAY")
                            put(
                                "items",
                                buildJsonObject {
                                    put("type", "OBJECT")
                                    put(
                                        "properties",
                                        buildJsonObject {
                                            put("title", buildJsonObject { put("type", "STRING") })
                                            put("artist", buildJsonObject { put("type", "STRING") })
                                            put("reason", buildJsonObject { put("type", "STRING") })
                                        },
                                    )
                                    put(
                                        "required",
                                        JsonArray(listOf("title", "artist", "reason").map(::JsonPrimitive)),
                                    )
                                },
                            )
                        },
                    )
                },
            )
            put(
                "required",
                JsonArray(
                    listOf(
                        "vibeProfile",
                        "djLine",
                        "djDeliveryStyle",
                        "replaceCurrentTrack",
                        "candidateTracks",
                    ).map(::JsonPrimitive),
                ),
            )
        }
    }
}
