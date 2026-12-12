package com.aidj.ytm.engine.dj

import com.aidj.ytm.core.model.DjVoiceAction
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Test

class QuickVoiceCommandParserTest {

    @Test
    fun `plain wake phrase opens the mic`() {
        assertEquals(WakeParse.WakeOnly, QuickVoiceCommandParser.parse("hey dj"))
        assertEquals(WakeParse.WakeOnly, QuickVoiceCommandParser.parse("okay dj"))
    }

    @Test
    fun `no wake phrase is ignored`() {
        assertEquals(WakeParse.NotWake, QuickVoiceCommandParser.parse("[unk] skip [unk]"))
        assertEquals(WakeParse.NotWake, QuickVoiceCommandParser.parse("hey"))
        assertEquals(WakeParse.NotWake, QuickVoiceCommandParser.parse(""))
    }

    @Test
    fun `instant commands map to actions`() {
        assertEquals(DjVoiceAction.Skip, (QuickVoiceCommandParser.parse("hey dj skip") as WakeParse.Command).action)
        assertEquals(DjVoiceAction.Skip, (QuickVoiceCommandParser.parse("hey dj next song") as WakeParse.Command).action)
        assertEquals(DjVoiceAction.Love, (QuickVoiceCommandParser.parse("hey dj i love this") as WakeParse.Command).action)
        assertEquals(DjVoiceAction.SwitchDirection, (QuickVoiceCommandParser.parse("hey dj change it up") as WakeParse.Command).action)
        assertEquals(DjVoiceAction.Pause, (QuickVoiceCommandParser.parse("hey dj pause") as WakeParse.Command).action)
        assertEquals(DjVoiceAction.Resume, (QuickVoiceCommandParser.parse("hey dj play") as WakeParse.Command).action)
        assertEquals(DjVoiceAction.SetDjVoice(false), (QuickVoiceCommandParser.parse("hey dj mute") as WakeParse.Command).action)
        assertEquals(DjVoiceAction.Dislike, (QuickVoiceCommandParser.parse("hey dj i hate this") as WakeParse.Command).action)
        assertEquals(DjVoiceAction.WhatsPlaying, (QuickVoiceCommandParser.parse("hey dj what's playing") as WakeParse.Command).action)
    }

    @Test
    fun `wake phrase can appear after background noise`() {
        val parsed = QuickVoiceCommandParser.parse("[unk] hey dj skip")
        assertEquals(DjVoiceAction.Skip, (parsed as WakeParse.Command).action)
    }

    @Test
    fun `free form request after wake phrase needs gemini`() {
        val parsed = QuickVoiceCommandParser.parse("hey dj [unk] [unk]")
        assertTrue(parsed is WakeParse.Request)
        assertEquals(2, (parsed as WakeParse.Request).wakeEndIndex)

        // A command word followed by unknown speech is a request, not an instant command.
        assertTrue(QuickVoiceCommandParser.parse("hey dj play [unk]") is WakeParse.Request)
    }

    @Test
    fun `low confidence wake words are rejected`() {
        val words = listOf(
            RecognizedWord("hey", 0.4),
            RecognizedWord("dj", 0.5),
            RecognizedWord("skip", 0.99),
        )
        assertEquals(WakeParse.NotWake, QuickVoiceCommandParser.parse(words, minWakeConfidence = 0.72))
        val confident = words.map { it.copy(confidence = 0.95) }
        assertTrue(QuickVoiceCommandParser.parse(confident, minWakeConfidence = 0.72) is WakeParse.Command)
    }

    @Test
    fun `grammar covers every wake and command phrase`() {
        val grammar = QuickVoiceCommandParser.grammarPhrases
        assertTrue("hey dj" in grammar)
        assertTrue("hey dj skip" in grammar)
        assertTrue("hey dj ${QuickVoiceCommandParser.UNKNOWN_TOKEN}" in grammar)
        assertTrue(QuickVoiceCommandParser.UNKNOWN_TOKEN in grammar)
    }

    @Test
    fun `transcript command matching ignores punctuation and case`() {
        assertEquals(DjVoiceAction.Skip, QuickVoiceCommandParser.matchCommand("Skip this song!"))
        assertEquals(DjVoiceAction.Love, QuickVoiceCommandParser.matchCommand("I love this."))
        assertNull(QuickVoiceCommandParser.matchCommand("play some nineties hip hop"))
    }
}
