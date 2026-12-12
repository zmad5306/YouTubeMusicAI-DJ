package com.aidj.ytm.data.gemini

import com.aidj.ytm.core.model.DjPersonaPreset
import com.aidj.ytm.core.model.DjTalkFrequency
import com.aidj.ytm.core.model.DjVoiceAction
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.boolean
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test
import java.util.Base64

class LiveProtocolTest {

    private val config = LiveSessionConfig(
        modelId = "gemini-4-live",
        systemInstruction = "Be a DJ",
        voiceName = "Puck",
        tools = DjVoiceTools.declarations,
    )

    @Test
    fun `setup message has model, audio modality, voice, tools and manual activity`() {
        val setup = LiveProtocol.buildSetup(config)["setup"]!!.jsonObject
        assertEquals("models/gemini-4-live", setup["model"]!!.jsonPrimitive.content)

        val gen = setup["generationConfig"]!!.jsonObject
        assertEquals("AUDIO", gen["responseModalities"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals(
            "Puck",
            gen["speechConfig"]!!.jsonObject["voiceConfig"]!!.jsonObject["prebuiltVoiceConfig"]!!
                .jsonObject["voiceName"]!!.jsonPrimitive.content,
        )

        assertTrue(
            setup["realtimeInputConfig"]!!.jsonObject["automaticActivityDetection"]!!
                .jsonObject["disabled"]!!.jsonPrimitive.boolean,
        )
        assertTrue(setup.containsKey("inputAudioTranscription"))
        assertTrue(setup.containsKey("outputAudioTranscription"))

        val decls = setup["tools"]!!.jsonArray[0].jsonObject["functionDeclarations"]!!.jsonArray
        assertEquals(DjVoiceTools.declarations.size, decls.size)
        val steer = decls.first { it.jsonObject["name"]!!.jsonPrimitive.content == DjVoiceTools.STEER_MUSIC }.jsonObject
        val params = steer["parameters"]!!.jsonObject
        assertEquals("OBJECT", params["type"]!!.jsonPrimitive.content)
        assertEquals("request", params["required"]!!.jsonArray[0].jsonPrimitive.content)
        assertEquals(
            "BOOLEAN",
            params["properties"]!!.jsonObject["change_now"]!!.jsonObject["type"]!!.jsonPrimitive.content,
        )
        // Parameterless tools must not send an empty parameters object.
        val skip = decls.first { it.jsonObject["name"]!!.jsonPrimitive.content == DjVoiceTools.SKIP_TRACK }.jsonObject
        assertTrue(!skip.containsKey("parameters"))
    }

    @Test
    fun `model prefix is not duplicated`() {
        val setup = LiveProtocol.buildSetup(config.copy(modelId = "models/gemini-3.8-live"))["setup"]!!.jsonObject
        assertEquals("models/gemini-3.8-live", setup["model"]!!.jsonPrimitive.content)
    }

    @Test
    fun `realtime audio turn is framed with activity signals and 100ms chunks`() {
        val pcm = ByteArray(LiveProtocol.REALTIME_CHUNK_BYTES * 2 + 10) { (it % 251).toByte() }
        val msgs = LiveProtocol.buildRealtimeAudioTurn(pcm)
        assertEquals(5, msgs.size)
        assertTrue(msgs.first()["realtimeInput"]!!.jsonObject.containsKey("activityStart"))
        assertTrue(msgs.last()["realtimeInput"]!!.jsonObject.containsKey("activityEnd"))

        val reassembled = msgs.drop(1).dropLast(1).flatMap { msg ->
            val audio = msg["realtimeInput"]!!.jsonObject["audio"]!!.jsonObject
            assertEquals("audio/pcm;rate=16000", audio["mimeType"]!!.jsonPrimitive.content)
            Base64.getDecoder().decode(audio["data"]!!.jsonPrimitive.content).toList()
        }.toByteArray()
        assertArrayEquals(pcm, reassembled)
    }

    @Test
    fun `client content audio turn completes the turn`() {
        val msg = LiveProtocol.buildClientContentAudioTurn(byteArrayOf(1, 2, 3, 4))["clientContent"]!!.jsonObject
        assertTrue(msg["turnComplete"]!!.jsonPrimitive.boolean)
        val inline = msg["turns"]!!.jsonArray[0].jsonObject["parts"]!!.jsonArray[0].jsonObject["inlineData"]!!.jsonObject
        assertEquals("audio/pcm;rate=16000", inline["mimeType"]!!.jsonPrimitive.content)
    }

    @Test
    fun `tool response echoes id and name`() {
        val msg = LiveProtocol.buildToolResponse(
            listOf(LiveToolResponse("call-1", "skip_track", ok = true, message = "Skipped", details = mapOf("title" to "X"))),
        )
        val resp = msg["toolResponse"]!!.jsonObject["functionResponses"]!!.jsonArray[0].jsonObject
        assertEquals("call-1", resp["id"]!!.jsonPrimitive.content)
        assertEquals("skip_track", resp["name"]!!.jsonPrimitive.content)
        assertEquals("X", resp["response"]!!.jsonObject["title"]!!.jsonPrimitive.content)
    }

    @Test
    fun `parses audio, transcripts and turn completion in order`() {
        val audio = Base64.getEncoder().encodeToString(byteArrayOf(9, 8, 7, 6))
        val raw = """
            {"serverContent":{
              "inputTranscription":{"text":"play some jazz"},
              "modelTurn":{"parts":[{"inlineData":{"mimeType":"audio/pcm;rate=24000","data":"$audio"}}]},
              "outputTranscription":{"text":"Jazz coming up"},
              "generationComplete":true,
              "turnComplete":true}}
        """.trimIndent()
        val events = LiveProtocol.parseServerMessage(raw)
        assertEquals(LiveEvent.InputTranscript("play some jazz"), events[0])
        val chunk = events[1] as LiveEvent.AudioChunk
        assertEquals(24_000, chunk.sampleRateHz)
        assertArrayEquals(byteArrayOf(9, 8, 7, 6), chunk.pcm)
        assertEquals(LiveEvent.OutputTranscript("Jazz coming up"), events[2])
        assertEquals(LiveEvent.GenerationComplete, events[3])
        assertEquals(LiveEvent.TurnComplete, events[4])
    }

    @Test
    fun `parses tool calls with flattened args`() {
        val raw = """{"toolCall":{"functionCalls":[
            {"id":"a1","name":"steer_music","args":{"request":"90s hip hop","change_now":false}},
            {"id":"a2","name":"skip_track"}]}}"""
        val call = LiveProtocol.parseServerMessage(raw).single() as LiveEvent.ToolCall
        assertEquals(2, call.calls.size)
        assertEquals("90s hip hop", call.calls[0].args["request"])
        assertEquals("false", call.calls[0].args["change_now"])
        assertEquals(DjVoiceAction.Steer("90s hip hop", changeNow = false), DjVoiceTools.toAction(call.calls[0]))
        assertEquals(DjVoiceAction.Skip, DjVoiceTools.toAction(call.calls[1]))
    }

    @Test
    fun `parses setup complete, go away, interruption and cancellation`() {
        assertEquals(listOf(LiveEvent.SetupComplete), LiveProtocol.parseServerMessage("""{"setupComplete":{}}"""))
        assertEquals(listOf(LiveEvent.GoAway("10s")), LiveProtocol.parseServerMessage("""{"goAway":{"timeLeft":"10s"}}"""))
        assertEquals(
            listOf(LiveEvent.Interrupted),
            LiveProtocol.parseServerMessage("""{"serverContent":{"interrupted":true}}"""),
        )
        assertEquals(
            listOf(LiveEvent.ToolCallCancellation(listOf("a1"))),
            LiveProtocol.parseServerMessage("""{"toolCallCancellation":{"ids":["a1"]}}"""),
        )
        assertTrue(LiveProtocol.parseServerMessage("not json").isEmpty())
    }

    @Test
    fun `thought parts are not surfaced as text`() {
        val raw = """{"serverContent":{"modelTurn":{"parts":[{"text":"thinking...","thought":true},{"text":"Hi"}]}}}"""
        assertEquals(listOf(LiveEvent.Text("Hi")), LiveProtocol.parseServerMessage(raw))
    }

    @Test
    fun `tool mapping handles every declared tool and bad args`() {
        assertEquals(
            DjVoiceAction.SetTalkFrequency(DjTalkFrequency.MINIMAL),
            DjVoiceTools.toAction(LiveFunctionCall("1", DjVoiceTools.SET_TALK_FREQUENCY, mapOf("frequency" to "minimal"))),
        )
        assertEquals(
            DjVoiceAction.SetDjVoice(false),
            DjVoiceTools.toAction(LiveFunctionCall("1", DjVoiceTools.SET_DJ_VOICE, mapOf("enabled" to "false"))),
        )
        assertEquals(
            DjVoiceAction.SaveStation(null),
            DjVoiceTools.toAction(LiveFunctionCall("1", DjVoiceTools.SAVE_STATION)),
        )
        assertEquals(
            DjVoiceAction.Unknown(DjVoiceTools.PLAY_SONG),
            DjVoiceTools.toAction(LiveFunctionCall("1", DjVoiceTools.PLAY_SONG)),
        )
        DjVoiceTools.declarations.forEach { decl ->
            val args = decl.params.associate { p ->
                p.name to when (p.type) {
                    LiveToolParam.Type.BOOLEAN -> "true"
                    LiveToolParam.Type.INTEGER -> "1"
                    LiveToolParam.Type.STRING -> p.enumValues.firstOrNull() ?: "something"
                }
            }
            val action = DjVoiceTools.toAction(LiveFunctionCall("x", decl.name, args))
            assertTrue("${decl.name} unmapped", action !is DjVoiceAction.Unknown)
        }
    }

    @Test
    fun `system instruction is driving focused and includes context`() {
        val text = LivePromptBuilder.buildSystemInstruction(
            LiveDjContext(
                persona = DjPersonaPreset.ROAD_TRIP_HYPE,
                stationTitle = "Road Trip",
                vibe = null,
                nowPlayingTitle = "Song A",
                nowPlayingArtist = "Artist B",
                recentConversation = listOf("You" to "more energy"),
            ),
        )
        assertTrue(text.contains("DRIVING"))
        assertTrue(text.contains("Song A by Artist B"))
        assertTrue(text.contains("more energy"))
        // Round-trips as valid JSON string content inside the setup message
        val roundTrip = Json.parseToJsonElement(LiveProtocol.buildSetup(config.copy(systemInstruction = text)).toString())
        assertTrue(roundTrip.toString().isNotEmpty())
    }
}
