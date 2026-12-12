package com.aidj.ytm.data.ytm

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgressiveAudioHintsTest {
    @Test
    fun requestsOnlyAudioOurProgressiveDataSourceCanRead() {
        val hints = progressiveAudioHints()

        assertTrue(hints.allowProgressive)
        assertFalse(hints.wantVideo)
        assertFalse(hints.allowHls)
        assertFalse(hints.allowSabr)
        assertFalse(hints.allowBoundedRange)
    }
}
