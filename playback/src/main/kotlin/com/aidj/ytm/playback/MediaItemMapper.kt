package com.aidj.ytm.playback

import android.net.Uri
import android.os.Bundle
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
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

    fun fromTrack(track: Track, reason: String? = null): MediaItem {
        val extras = Bundle().apply {
            putBoolean(EXTRA_IS_DJ_BREAK, false)
            putString(EXTRA_VIDEO_ID, track.videoId)
            putLong(EXTRA_DURATION_MS, track.durationMs)
        }
        val metadata = MediaMetadata.Builder()
            .setTitle(track.title)
            .setArtist(track.artist)
            .setAlbumTitle(track.album)
            .setSubtitle(reason ?: track.artist)
            .setArtworkUri(track.artworkUrl?.let(Uri::parse))
            .setIsBrowsable(false)
            .setIsPlayable(true)
            .setMediaType(MediaMetadata.MEDIA_TYPE_MUSIC)
            .setExtras(extras)
            .build()

        return MediaItem.Builder()
            .setMediaId(track.videoId)
            .setUri(Uri.parse("$SCHEME_YTM://${track.videoId}"))
            .setMediaMetadata(metadata)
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

    fun djClipPath(item: MediaItem?): String? =
        item?.mediaMetadata?.extras?.getString(EXTRA_DJ_CLIP_PATH)

    fun videoId(item: MediaItem?): String? =
        item?.mediaMetadata?.extras?.getString(EXTRA_VIDEO_ID)
            ?: item?.mediaId?.takeIf { !isDjBreak(item) }
}
