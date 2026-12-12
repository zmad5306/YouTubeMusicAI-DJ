package com.aidj.ytm.playback

import android.content.Context
import android.net.Uri
import android.os.Bundle
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.session.MediaConstants
import com.aidj.ytm.core.model.QueueItem
import com.aidj.ytm.core.model.Track
import java.io.File

object MediaItemMapper {
    const val SCHEME_YTM = "ytm"
    const val EXTRA_IS_DJ_BREAK = "com.aidj.ytm.extra.IS_DJ_BREAK"
    const val EXTRA_VIDEO_ID = "com.aidj.ytm.extra.VIDEO_ID"
    const val EXTRA_DURATION_MS = "com.aidj.ytm.extra.DURATION_MS"
    const val EXTRA_DJ_SCRIPT = "com.aidj.ytm.extra.DJ_SCRIPT"
    const val EXTRA_DJ_CLIP_PATH = "com.aidj.ytm.extra.DJ_CLIP_PATH"
    const val EXTRA_ORIGINAL_ARTWORK_URL = "com.aidj.ytm.extra.ORIGINAL_ARTWORK_URL"
    const val EXTRA_IS_EXPLICIT_TRACK = "com.aidj.ytm.extra.IS_EXPLICIT_TRACK"

    @OptIn(UnstableApi::class)
    fun fromTrack(track: Track, reason: String? = null, context: Context? = null): MediaItem {
        val upgradedArtUrl = track.artworkUrl?.let { ArtworkContentProvider.upgradeYtmArtworkUrl(it) }
        val extras = Bundle().apply {
            putBoolean(EXTRA_IS_DJ_BREAK, false)
            putString(EXTRA_VIDEO_ID, track.videoId)
            putLong(EXTRA_DURATION_MS, track.durationMs)
            putBoolean(EXTRA_IS_EXPLICIT_TRACK, track.isExplicit)
            if (!upgradedArtUrl.isNullOrBlank()) {
                putString(EXTRA_ORIGINAL_ARTWORK_URL, upgradedArtUrl)
            }
            if (track.isExplicit) {
                putLong(
                    MediaConstants.EXTRAS_KEY_IS_EXPLICIT,
                    MediaConstants.EXTRAS_VALUE_ATTRIBUTE_PRESENT,
                )
            }
        }

        val resolvedArtworkUri: Uri? = if (context != null) {
            ArtworkContentProvider.remoteUri(
                context = context,
                remoteUrl = upgradedArtUrl,
                fallbackCardKey = ArtworkContentProvider.CARD_DEFAULT_TRACK,
            )
        } else {
            upgradedArtUrl?.toUri()
        }

        val metadataBuilder = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .setSubtitle(reason ?: track.artist)
            .setArtworkUri(resolvedArtworkUri)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setExtras(extras)

        if (track.durationMs > 0L) {
            metadataBuilder.setDurationMs(track.durationMs)
        }

        return MediaItem.Builder()
            .setMediaId(track.videoId)
            .setUri("$SCHEME_YTM://${track.videoId}".toUri())
            .setMediaMetadata(metadataBuilder.build())
            .build()
    }

    fun fromDjBreak(djBreak: QueueItem.DjBreak, artworkUri: Uri? = null): MediaItem {
        val extras = Bundle().apply {
            putBoolean(EXTRA_IS_DJ_BREAK, true)
            putString(EXTRA_DJ_SCRIPT, djBreak.script)
            putString(EXTRA_DJ_CLIP_PATH, djBreak.audioFilePath)
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(djBreak.title)
            .setArtist(djBreak.subtitle)
            .setSubtitle(djBreak.script)
            .setArtworkUri(artworkUri)
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
            .setExtras(extras)
            .build()

        return MediaItem.Builder()
            .setMediaId(djBreak.id)
            .setUri(Uri.fromFile(File(djBreak.audioFilePath)))
            .setMediaMetadata(metadata)
            .build()
    }

    fun isDjBreak(item: MediaItem?): Boolean =
        item?.mediaMetadata?.extras?.getBoolean(EXTRA_IS_DJ_BREAK, false) == true

    fun isExplicit(item: MediaItem?): Boolean =
        item?.mediaMetadata?.extras?.getBoolean(EXTRA_IS_EXPLICIT_TRACK, false) == true

    fun djClipPath(item: MediaItem?): String? =
        item?.mediaMetadata?.extras?.getString(EXTRA_DJ_CLIP_PATH)

    fun videoId(item: MediaItem?): String? =
        item?.mediaMetadata?.extras?.getString(EXTRA_VIDEO_ID)
            ?: item?.mediaId?.takeIf { !isDjBreak(item) }

    fun displayArtworkUriString(item: MediaItem?): String? =
        item?.mediaMetadata?.extras?.getString(EXTRA_ORIGINAL_ARTWORK_URL)
            ?: item?.mediaMetadata?.artworkUri?.toString()
}
