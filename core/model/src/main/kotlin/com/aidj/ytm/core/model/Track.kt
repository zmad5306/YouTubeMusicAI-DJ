package com.aidj.ytm.core.model

import kotlinx.serialization.Serializable

@Serializable
data class Track(
    val videoId: String,
    val title: String,
    val artist: String,
    val album: String? = null,
    val durationMs: Long = 0L,
    val artworkUrl: String? = null,
    val isExplicit: Boolean = false,
)

/**
 * Resolved audio stream for playback.
 * Overrides [toString] so signed URLs and sensitive headers are never leaked into logs.
 */
data class AudioStreamInfo(
    val videoId: String,
    val url: String,
    val mimeType: String? = null,
    val bitrateBps: Int? = null,
    val durationMs: Long? = null,
    val expiresAtEpochMs: Long? = null,
    val requestHeaders: Map<String, String> = emptyMap(),
    val contentLengthBytes: Long? = null,
) {
    override fun toString(): String =
        "AudioStreamInfo(videoId=$videoId, mimeType=$mimeType, bitrateBps=$bitrateBps, url=<REDACTED>)"
}

@Serializable
data class YtmPlaylist(
    val playlistId: String,
    val title: String,
    val subtitle: String? = null,
    val artworkUrl: String? = null,
    val trackCount: Int? = null,
)

sealed interface QueueItem {
    val id: String

    data class Music(
        override val id: String,
        val track: Track,
        val reason: String? = null,
    ) : QueueItem

    data class DjBreak(
        override val id: String,
        val script: String,
        val audioFilePath: String,
        val title: String = "AI DJ",
        val subtitle: String = "Transition",
    ) : QueueItem
}
