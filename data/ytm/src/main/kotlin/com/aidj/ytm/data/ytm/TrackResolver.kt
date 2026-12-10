package com.aidj.ytm.data.ytm

import com.aidj.ytm.core.model.CandidateTrack
import com.aidj.ytm.core.model.Track
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import javax.inject.Inject
import javax.inject.Singleton

data class ResolvedTrack(
    val track: Track,
    val reason: String? = null,
    val confidence: Double = 1.0,
)

@Singleton
class TrackResolver @Inject constructor(
    private val ytmClient: YouTubeMusicClient,
) {
    suspend fun resolveCandidates(
        candidates: List<CandidateTrack>,
        excludeVideoIds: Set<String> = emptySet(),
        cooldownArtists: Set<String> = emptySet(),
        maxTracks: Int = 5,
        allowNonStudio: Boolean = false,
    ): List<ResolvedTrack> = coroutineScope {
        val normalizedCooldown = cooldownArtists.map { normalize(it) }.filter { it.isNotBlank() }

        val perCandidateMatches = candidates.map { candidate ->
            async {
                val query = "${candidate.artist} ${candidate.title}".trim()
                val results = runCatching { ytmClient.searchSongs(query, limit = 5) }
                    .getOrDefault(emptyList())
                pickBestMatch(
                    candidate = candidate,
                    results = results,
                    excludeVideoIds = excludeVideoIds,
                    normalizedCooldownArtists = normalizedCooldown,
                    allowNonStudio = allowNonStudio,
                )
            }
        }.awaitAll().filterNotNull()

        val seenIds = excludeVideoIds.toMutableSet()
        val seenArtistTitles = mutableSetOf<String>()
        val selected = mutableListOf<ResolvedTrack>()

        for (resolved in perCandidateMatches) {
            if (selected.size >= maxTracks) break
            val key = "${normalize(resolved.track.artist)}|${normalize(resolved.track.title)}"
            if (seenIds.add(resolved.track.videoId) && seenArtistTitles.add(key)) {
                selected.add(resolved)
            }
        }
        selected
    }

    suspend fun resolveWatchRadioFallback(
        seedVideoId: String,
        excludeVideoIds: Set<String> = emptySet(),
        cooldownArtists: Set<String> = emptySet(),
        maxTracks: Int = 5,
    ): List<ResolvedTrack> {
        val normalizedCooldown = cooldownArtists.map { normalize(it) }.filter { it.isNotBlank() }
        val radioTracks = runCatching { ytmClient.getWatchRadioNext(seedVideoId, limit = maxTracks * 3) }
            .getOrDefault(emptyList())

        return radioTracks
            .asSequence()
            .filter { it.videoId !in excludeVideoIds }
            .filter { track -> !matchesCooldown(track.artist, normalizedCooldown) }
            .filter { track -> passesQualityFilter(track, requestedTitle = "", allowNonStudio = false) }
            .distinctBy { it.videoId }
            .take(maxTracks)
            .map { ResolvedTrack(track = it, reason = "YouTube Music Radio match", confidence = 0.85) }
            .toList()
    }

    internal fun pickBestMatch(
        candidate: CandidateTrack,
        results: List<Track>,
        excludeVideoIds: Set<String>,
        normalizedCooldownArtists: List<String>,
        allowNonStudio: Boolean,
    ): ResolvedTrack? {
        return results
            .asSequence()
            .filter { it.videoId !in excludeVideoIds }
            .filter { !matchesCooldown(it.artist, normalizedCooldownArtists) }
            .filter { passesQualityFilter(it, candidate.title, allowNonStudio) }
            .map { track ->
                val score = scoreMatch(candidate, track)
                ResolvedTrack(track = track, reason = candidate.reason.ifBlank { null }, confidence = score)
            }
            .filter { it.confidence >= MIN_MATCH_CONFIDENCE }
            .maxByOrNull { it.confidence }
    }

    private fun passesQualityFilter(
        track: Track,
        requestedTitle: String,
        allowNonStudio: Boolean,
    ): Boolean {
        if (allowNonStudio) return true
        if (track.durationMs > 0L && (track.durationMs < MIN_DURATION_MS || track.durationMs > MAX_DURATION_MS)) {
            return false
        }
        val lowerTitle = track.title.lowercase()
        val lowerRequested = requestedTitle.lowercase()
        return BLOCKED_TITLE_MARKERS.none { marker ->
            lowerTitle.contains(marker) && !lowerRequested.contains(marker)
        }
    }

    private fun matchesCooldown(artist: String, normalizedCooldown: List<String>): Boolean {
        if (normalizedCooldown.isEmpty()) return false
        val normArtist = normalize(artist)
        return normalizedCooldown.any { blocked ->
            normArtist.contains(blocked) || blocked.contains(normArtist)
        }
    }

    private fun scoreMatch(candidate: CandidateTrack, track: Track): Double {
        val titleScore = tokenOverlap(candidate.title, track.title)
        val artistScore = tokenOverlap(candidate.artist, track.artist)
        return (titleScore * 0.6) + (artistScore * 0.4)
    }

    private fun tokenOverlap(expected: String, actual: String): Double {
        val expTokens = normalize(expected).split(" ").filter { it.isNotBlank() }.toSet()
        val actTokens = normalize(actual).split(" ").filter { it.isNotBlank() }.toSet()
        if (expTokens.isEmpty() || actTokens.isEmpty()) return 0.0
        val overlap = expTokens.intersect(actTokens).size.toDouble()
        return overlap / expTokens.size.toDouble()
    }

    private fun normalize(text: String): String =
        text.lowercase()
            .replace(Regex("\\([^)]*\\)|\\[[^]]*]"), " ")
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()

    private companion object {
        const val MIN_DURATION_MS = 90_000L
        const val MAX_DURATION_MS = 600_000L
        const val MIN_MATCH_CONFIDENCE = 0.45

        val BLOCKED_TITLE_MARKERS = listOf(
            "karaoke",
            "1 hour",
            "10 hour",
            "slowed",
            "reverb",
            "nightcore",
            "podcast",
            "reaction",
            "tutorial",
            "8d audio",
            "sped up",
        )
    }
}
