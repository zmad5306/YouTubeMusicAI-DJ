package com.aidj.ytm.playback

import android.app.SearchManager
import android.provider.MediaStore
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class MediaSearchQueryTest {

    @Test
    fun resolveMediaSearchQuery_prefersNonBlankSearchQuery() {
        val extras = mapOf(MediaStore.EXTRA_MEDIA_GENRE to "nu metal")
        val resolved = AiDjMediaLibraryService.resolveMediaSearchQuery(
            searchQuery = "  90s grunge  ",
            mediaId = "",
            extraLookup = extras::get,
        )
        assertEquals("90s grunge", resolved)
    }

    @Test
    fun resolveMediaSearchQuery_fallsBackToMediaStoreExtrasWhenSearchQueryBlank() {
        val extras = mapOf(
            MediaStore.EXTRA_MEDIA_ARTIST to "Deftones",
            MediaStore.EXTRA_MEDIA_GENRE to "  nu metal  ",
        )
        val resolved = AiDjMediaLibraryService.resolveMediaSearchQuery(
            searchQuery = "   ",
            mediaId = "",
            extraLookup = extras::get,
        )
        assertEquals("nu metal", resolved)
    }

    @Test
    fun resolveMediaSearchQuery_preservesEmptyQueryWhenSearchQueryAndExtrasEmpty() {
        val resolved = AiDjMediaLibraryService.resolveMediaSearchQuery(
            searchQuery = "",
            mediaId = "",
            extraLookup = { null },
        )
        assertEquals("", resolved)
    }

    @Test
    fun resolveMediaSearchQuery_extractsExtrasWhenSearchQueryNullAndMediaIdBlank() {
        val extras = mapOf(SearchManager.QUERY to "late night synthwave")
        val resolved = AiDjMediaLibraryService.resolveMediaSearchQuery(
            searchQuery = null,
            mediaId = "",
            extraLookup = extras::get,
        )
        assertEquals("late night synthwave", resolved)
    }

    @Test
    fun resolveMediaSearchQuery_extractsVoiceSteerPrefix() {
        val resolved = AiDjMediaLibraryService.resolveMediaSearchQuery(
            searchQuery = null,
            mediaId = "${AiDjMediaLibraryService.PREFIX_VOICE_STEER}more upbeat funk",
            extraLookup = { null },
        )
        assertEquals("more upbeat funk", resolved)
    }

    @Test
    fun resolveMediaSearchQuery_ignoresExtrasForNonSearchMediaIds() {
        val extras = mapOf(MediaStore.EXTRA_MEDIA_ARTIST to "Linkin Park")
        val resolved = AiDjMediaLibraryService.resolveMediaSearchQuery(
            searchQuery = null,
            mediaId = "${AiDjMediaLibraryService.PREFIX_STATION}drive_energy",
            extraLookup = extras::get,
        )
        assertNull(resolved)
    }
}
