package com.aidj.ytm.core.model

import org.junit.Assert.assertEquals
import org.junit.Test

class PreviousButtonPolicyTest {

    @Test
    fun `talk to dj policy starts a voice turn`() {
        assertEquals(
            PreviousButtonDecision.START_VOICE_TURN,
            PreviousButtonPolicy.decide(PreviousButtonAction.TALK_TO_DJ, isListening = false),
        )
    }

    @Test
    fun `pressing previous while listening always submits`() {
        PreviousButtonAction.entries.forEach { action ->
            assertEquals(
                PreviousButtonDecision.SUBMIT_VOICE_TURN,
                PreviousButtonPolicy.decide(action, isListening = true),
            )
        }
    }

    @Test
    fun `other policies restart or pass through`() {
        assertEquals(
            PreviousButtonDecision.RESTART_TRACK,
            PreviousButtonPolicy.decide(PreviousButtonAction.RESTART_TRACK, isListening = false),
        )
        assertEquals(
            PreviousButtonDecision.PASS_THROUGH,
            PreviousButtonPolicy.decide(PreviousButtonAction.PREVIOUS_TRACK, isListening = false),
        )
    }

    @Test
    fun `driving first defaults`() {
        val defaults = AppSettings()
        assertEquals(PreviousButtonAction.TALK_TO_DJ, defaults.previousButtonAction)
        assertEquals(true, defaults.wakeWordEnabled)
        assertEquals(true, defaults.liveVoiceEnabled)
        assertEquals(AppSettings.DEFAULT_LIVE_MODEL, defaults.geminiLiveModel)
    }
}
