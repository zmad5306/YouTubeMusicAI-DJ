package com.aidj.ytm.data.ytm

import com.aidj.ytm.core.model.AudioStreamInfo
import com.aidj.ytm.core.model.Track
import com.aidj.ytm.core.model.YtmPlaylist

/**
 * Swappable boundary over YouTube Music's private InnerTube APIs.
 * Keeps all extraction and protocol details isolated inside :data:ytm.
 */
interface YouTubeMusicClient {
    suspend fun searchSongs(query: String, limit: Int = 10): List<Track>
    suspend fun getLikedSongs(limit: Int = 50): List<Track>
    suspend fun getListeningHistory(limit: Int = 50): List<Track>
    suspend fun getUserPlaylists(limit: Int = 30): List<YtmPlaylist>
    suspend fun getPlaylistTracks(playlistId: String, limit: Int = 50): List<Track>
    suspend fun getWatchRadioNext(videoId: String, limit: Int = 20): List<Track>
    suspend fun resolveAudioStream(videoId: String, preferLowBitrate: Boolean = false): AudioStreamInfo
    suspend fun isTrackLiked(videoId: String): Boolean?
    suspend fun setLikeStatus(videoId: String, liked: Boolean): Boolean
    suspend fun isAuthenticated(): Boolean
}
