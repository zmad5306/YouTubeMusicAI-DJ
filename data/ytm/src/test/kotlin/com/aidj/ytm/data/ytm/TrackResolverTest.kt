package com.aidj.ytm.data.ytm

import com.aidj.ytm.core.model.AudioStreamInfo
import com.aidj.ytm.core.model.CandidateTrack
import com.aidj.ytm.core.model.Track
import com.aidj.ytm.core.model.YtmPlaylist
import kotlinx.coroutines.test.runTest
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class TrackResolverTest {

    private class FakeYtmClient(
        private val searchMap: Map<String, List<Track>>,
        private val radioTracks: List<Track> = emptyList(),
    ) : YouTubeMusicClient {
        override suspend fun searchSongs(query: String, limit: Int): List<Track> =
            searchMap.entries.firstOrNull { query.contains(it.key, ignoreCase = true) }?.value ?: emptyList()

        override suspend fun getLikedSongs(limit: Int): List<Track> = emptyList()
        override suspend fun getListeningHistory(limit: Int): List<Track> = emptyList()
        override suspend fun getUserPlaylists(limit: Int): List<YtmPlaylist> = emptyList()
        override suspend fun getPlaylistTracks(playlistId: String, limit: Int): List<Track> = emptyList()
        override suspend fun getWatchRadioNext(videoId: String, limit: Int): List<Track> = radioTracks
        override suspend fun resolveAudioStream(videoId: String, preferLowBitrate: Boolean): AudioStreamInfo =
            AudioStreamInfo(videoId, "https://example.invalid/$videoId")
        override suspend fun isTrackLiked(videoId: String): Boolean? = null
        override suspend fun setLikeStatus(videoId: String, liked: Boolean): Boolean = true
        override suspend fun isAuthenticated(): Boolean = true
    }

    @Test
    fun filtersKaraokeLongLoopsCooldownArtistsAndDuplicates() = runTest {
        val fake = FakeYtmClient(
            searchMap = mapOf(
                "Reptilia" to listOf(
                    Track("bad1", "Reptilia (Karaoke Version)", "The Strokes", durationMs = 215_000L),
                    Track("bad2", "Reptilia 1 Hour Loop", "The Strokes", durationMs = 3_600_000L),
                    Track("good1", "Reptilia", "The Strokes", durationMs = 219_000L),
                ),
                "Yellow" to listOf(
                    Track("cool1", "Yellow", "Coldplay", durationMs = 266_000L),
                ),
                "Float On" to listOf(
                    Track("dup1", "Float On", "Modest Mouse", durationMs = 208_000L),
                ),
                "Take Me Out" to listOf(
                    Track("good2", "Take Me Out", "Franz Ferdinand", durationMs = 237_000L),
                ),
            ),
        )

        val resolver = TrackResolver(fake)
        val resolved = resolver.resolveCandidates(
            candidates = listOf(
                CandidateTrack("Reptilia", "The Strokes", "Driving opener"),
                CandidateTrack("Yellow", "Coldplay", "Should be blocked by cooldown"),
                CandidateTrack("Float On", "Modest Mouse", "Already played"),
                CandidateTrack("Take Me Out", "Franz Ferdinand", "Great follow-up"),
            ),
            excludeVideoIds = setOf("dup1"),
            cooldownArtists = setOf("Coldplay"),
            maxTracks = 5,
        )

        assertEquals(2, resolved.size)
        assertEquals(listOf("good1", "good2"), resolved.map { it.track.videoId })
    }

    @Test
    fun watchRadioFallbackHonorsExclusionsAndCooldowns() = runTest {
        val fake = FakeYtmClient(
            searchMap = emptyMap(),
            radioTracks = listOf(
                Track("r1", "Song One", "Skipped Artist", durationMs = 200_000L),
                Track("r2", "Song Two (Slowed + Reverb)", "Good Artist", durationMs = 210_000L),
                Track("r3", "Song Three", "Good Artist", durationMs = 215_000L),
            ),
        )

        val resolver = TrackResolver(fake)
        val result = resolver.resolveWatchRadioFallback(
            seedVideoId = "seed0",
            excludeVideoIds = emptySet(),
            cooldownArtists = setOf("Skipped Artist"),
            maxTracks = 3,
        )

        assertEquals(1, result.size)
        assertEquals("r3", result.first().track.videoId)
        assertTrue(result.first().confidence > 0.5)
    }
}
