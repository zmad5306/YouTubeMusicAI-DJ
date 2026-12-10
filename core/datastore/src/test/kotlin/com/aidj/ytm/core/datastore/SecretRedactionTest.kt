package com.aidj.ytm.core.datastore

import com.aidj.ytm.core.model.AudioStreamInfo
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SecretRedactionTest {

    @Test
    fun ytmCredentialsToStringRedactsCookieAndSapisid() {
        val secretCookie = "SID=abc123; SAPISID=super_secret_token_xyz; HSID=def456"
        val creds = YtmCredentials(
            cookie = secretCookie,
            visitorData = "secret_visitor_data",
            accountName = "Test User",
        )

        val rendered = creds.toString()
        assertTrue(creds.isSignedIn)
        assertFalse(rendered.contains("super_secret_token_xyz"))
        assertFalse(rendered.contains("abc123"))
        assertTrue(rendered.contains("<REDACTED>"))
    }

    @Test
    fun audioStreamInfoToStringRedactsSignedUrl() {
        val stream = AudioStreamInfo(
            videoId = "dQw4w9WgXcQ",
            url = "https://rr1---sn.googlevideo.com/videoplayback?sig=VERY_SECRET_SIG",
            mimeType = "audio/webm",
            bitrateBps = 160_000,
        )

        val rendered = stream.toString()
        assertFalse(rendered.contains("VERY_SECRET_SIG"))
        assertFalse(rendered.contains("googlevideo.com"))
        assertTrue(rendered.contains("<REDACTED>"))
    }
}
