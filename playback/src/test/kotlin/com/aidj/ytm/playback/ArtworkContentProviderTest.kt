package com.aidj.ytm.playback

import org.junit.Assert.assertEquals
import org.junit.Test

class ArtworkContentProviderTest {

    @Test
    fun upgradeYtmArtworkUrl_upgradesLowResThumbnailsTo544() {
        val raw = "https://lh3.googleusercontent.com/abc123=w120-h120-l90-rj"
        assertEquals(
            "https://lh3.googleusercontent.com/abc123=w544-h544-l90-rj",
            ArtworkContentProvider.upgradeYtmArtworkUrl(raw),
        )
    }

    @Test
    fun upgradeYtmArtworkUrl_upgradesSquareSizeSuffix() {
        val raw = "https://yt3.ggpht.com/xyz789=s120-c-k-c0x00ffffff-no-rj"
        assertEquals(
            "https://yt3.ggpht.com/xyz789=w544-h544-l90-rj",
            ArtworkContentProvider.upgradeYtmArtworkUrl(raw),
        )
    }

    @Test
    fun upgradeYtmArtworkUrl_leavesNonGoogleHostsUntouched() {
        val raw = "https://i.ytimg.com/vi/dQw4w9WgXcQ/hqdefault.jpg"
        assertEquals(raw, ArtworkContentProvider.upgradeYtmArtworkUrl(raw))
    }

    @Test
    fun cardKeyForStation_mapsBuiltInAndSavedStations() {
        assertEquals(
            ArtworkContentProvider.CARD_DRIVE_ENERGY,
            ArtworkContentProvider.cardKeyForStation("station_drive_energy"),
        )
        assertEquals(
            "saved_custom_123",
            ArtworkContentProvider.cardKeyForStation("custom_123", isPersonalSaved = true),
        )
    }

    @Test
    fun cardKeyForPivot_mapsAllBuiltInPivots() {
        assertEquals(
            ArtworkContentProvider.CARD_PIVOT_CHILL,
            ArtworkContentProvider.cardKeyForPivot("pivot_chill_out"),
        )
        assertEquals(
            ArtworkContentProvider.CARD_PIVOT_CURVEBALL,
            ArtworkContentProvider.cardKeyForPivot("unknown_pivot"),
        )
    }
}
