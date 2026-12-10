package com.aidj.ytm.data.gemini

import com.aidj.ytm.core.model.DjDirective
import com.aidj.ytm.core.model.DjPersonaPreset
import io.ktor.client.HttpClient
import io.ktor.client.engine.mock.MockEngine
import io.ktor.client.engine.mock.respond
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.HttpStatusCode
import io.ktor.http.headersOf
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class GeminiClientsTest {

    @Test
    fun directorParsesStructuredJsonResponse() = runTest {
        val innerJson = """
            {
              "vibeProfile": {
                "summary": "Crisp 2000s alt-rock drive",
                "energy": 8,
                "tempoFeel": "driving",
                "genres": ["alt-rock", "indie rock"],
                "era": "2000s",
                "vocalDensity": "balanced",
                "explorationLevel": 0.5
              },
              "djLine": "Alright, shaking things up — switching gears into crisp 2000s alt-rock.",
              "djDeliveryStyle": "Upbeat radio host",
              "replaceCurrentTrack": true,
              "candidateTracks": [
                {"title": "Reptilia", "artist": "The Strokes", "reason": "High-energy guitar pivot"},
                {"title": "Float On", "artist": "Modest Mouse", "reason": "Driving upbeat groove"}
              ]
            }
        """.trimIndent().replace("\"", "\\\"").replace("\n", "")

        val envelope = """{"candidates":[{"content":{"parts":[{"text":"$innerJson"}]}}]}"""

        val mockClient = HttpClient(
            MockEngine { _ ->
                respond(
                    content = envelope,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            },
        )

        val director = GeminiDirectorClientImpl(mockClient)
        val result = director.curate(
            request = DirectorRequest(
                directive = DjDirective.PIVOT_DIRECTION,
                persona = DjPersonaPreset.ROAD_TRIP_HYPE,
                currentVibe = null,
                stationPrompt = "Drive Time Energy",
                cooldownArtists = listOf("Coldplay"),
            ),
            apiKey = "test-key",
            modelId = "gemini-3.8-flash",
        )

        assertEquals("Crisp 2000s alt-rock drive", result.vibeProfile.summary)
        assertEquals(8, result.vibeProfile.energy)
        assertTrue(result.replaceCurrentTrack)
        assertEquals(2, result.candidateTracks.size)
        assertEquals("The Strokes", result.candidateTracks.first().artist)
    }

    @Test
    fun ttsWrapsRawPcmIntoValidRiffWav() = runTest {
        val fakePcm = ByteArray(100) { it.toByte() }
        val encoded = Base64.getEncoder().encodeToString(fakePcm)
        val envelope = """
            {"candidates":[{"content":{"parts":[{"inlineData":{"mimeType":"audio/L16;codec=pcm;rate=24000","data":"$encoded"}}]}}]}
        """.trimIndent()

        val mockClient = HttpClient(
            MockEngine { _ ->
                respond(
                    content = envelope,
                    status = HttpStatusCode.OK,
                    headers = headersOf(HttpHeaders.ContentType, ContentType.Application.Json.toString()),
                )
            },
        )

        val tts = GeminiTtsClientImpl(mockClient)
        val wav = tts.synthesizeToWav(
            text = "Switching gears into alt rock.",
            styleDirective = "Warm FM host",
            voiceName = "Charon",
            apiKey = "test-key",
            modelId = "gemini-3.8-flash-lite-tts",
        )

        assertEquals(44 + fakePcm.size, wav.size)
        assertEquals("RIFF", String(wav, 0, 4, Charsets.US_ASCII))
        assertEquals("WAVE", String(wav, 8, 4, Charsets.US_ASCII))
    }
}
