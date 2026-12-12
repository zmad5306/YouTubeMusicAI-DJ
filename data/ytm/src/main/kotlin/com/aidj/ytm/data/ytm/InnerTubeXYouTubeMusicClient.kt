package com.aidj.ytm.data.ytm

import android.util.Log
import com.aidj.ytm.core.datastore.SecureCredentialsStore
import com.aidj.ytm.core.model.AudioStreamInfo
import com.aidj.ytm.core.model.Track
import com.aidj.ytm.core.model.YtmPlaylist
import com.metrolist.innertubex.InnerTube
import com.metrolist.innertubex.InnerTubeLogger
import com.metrolist.innertubex.cipher.PlayerConfigRepository
import com.metrolist.innertubex.cipher.RemotePlayerConfigStore
import com.metrolist.innertubex.cipher.YouTubeCipherService
import com.metrolist.innertubex.extraction.AudioQuality
import com.metrolist.innertubex.extraction.ContentHints
import com.metrolist.innertubex.extraction.InnerTubeExtractor
import com.metrolist.innertubex.extraction.YtConfigParserImpl
import com.metrolist.innertubex.models.YouTubeClient
import com.metrolist.innertubex.pages.PlaylistItem
import com.metrolist.innertubex.pages.SearchFilter
import com.metrolist.innertubex.pages.SongItem
import com.metrolist.innertubex.pages.browsePage
import com.metrolist.innertubex.pages.playlistPage
import com.metrolist.innertubex.pages.searchPage
import com.metrolist.innertubex.pages.watchQueue
import dagger.Binds
import dagger.Module
import dagger.Provides
import dagger.hilt.InstallIn
import dagger.hilt.components.SingletonComponent
import io.ktor.client.HttpClient
import io.ktor.client.engine.okhttp.OkHttp
import io.ktor.client.plugins.compression.ContentEncoding
import io.ktor.client.plugins.contentnegotiation.ContentNegotiation
import io.ktor.client.statement.bodyAsText
import io.ktor.serialization.kotlinx.json.json
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.jsonObject
import okhttp3.OkHttpClient
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

internal fun progressiveAudioHints(): ContentHints =
    ContentHints(wantVideo = false).withStreamCapabilities(
        allowHls = false,
        allowSabr = false,
        allowBoundedRange = false,
        allowProgressive = true,
        allowWebmVideo = false,
    )

@Singleton
class InnerTubeXYouTubeMusicClient @Inject constructor(
    @Named("ytmHttpClient") private val httpClient: HttpClient,
    private val credentialsStore: SecureCredentialsStore,
) : YouTubeMusicClient {

    private data class CachedLikeStatus(
        val liked: Boolean,
        val fetchedAtMs: Long,
    )

    private val sessionMutex = Mutex()
    private var lastAppliedCookie: String? = null
    private val likeStatusCache = ConcurrentHashMap<String, CachedLikeStatus>()
    private val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
    }

    private val innerTube: InnerTube by lazy {
        InnerTube(
            httpClient = httpClient,
            logger = InnerTubeLogger.NONE,
        )
    }

    private val extractor: InnerTubeExtractor by lazy {
        val configStore = RemotePlayerConfigStore(
            httpClient = innerTube.httpClient,
            repository = PlayerConfigRepository.disabled(),
        )
        val cipher = YouTubeCipherService(innerTube.httpClient, configStore)
        InnerTubeExtractor(
            configParser = YtConfigParserImpl(
                innerTube.httpClient,
                innerTube,
                configStore,
                InnerTubeLogger.NONE,
                cipher,
            ),
            cipherService = cipher,
            innerTube = innerTube,
            logger = InnerTubeLogger.NONE,
        )
    }

    private suspend fun ensureSessionSynced() {
        val creds = credentialsStore.getYtmCredentials()
        val cookie = creds?.cookie?.takeIf { it.isNotBlank() }
        sessionMutex.withLock {
            if (cookie != lastAppliedCookie) {
                innerTube.replaceSession(
                    cookie = cookie,
                    visitorData = creds?.visitorData,
                    dataSyncId = null,
                    authUser = "0",
                    useLoginForBrowse = cookie != null,
                )
                likeStatusCache.clear()
                lastAppliedCookie = cookie
            }
        }
    }

    override suspend fun isAuthenticated(): Boolean {
        ensureSessionSynced()
        return innerTube.hasSapCookieAuth()
    }

    override suspend fun searchSongs(query: String, limit: Int): List<Track> =
        withContext(Dispatchers.IO) {
            ensureSessionSynced()
            val page = innerTube.searchPage(query = query, filter = SearchFilter.SONGS)
            page.items
                .filterIsInstance<SongItem>()
                .take(limit)
                .map { it.toDomainTrack() }
        }

    override suspend fun getLikedSongs(limit: Int): List<Track> =
        withContext(Dispatchers.IO) {
            ensureSessionSynced()
            if (!innerTube.hasSapCookieAuth()) return@withContext emptyList()
            val page = innerTube.playlistPage(LIKED_MUSIC_PLAYLIST_ID) ?: return@withContext emptyList()
            val now = System.currentTimeMillis()
            val tracks = page.items.items
                .filterIsInstance<SongItem>()
                .take(limit)
                .map { it.toDomainTrack() }
            tracks.forEach { track ->
                likeStatusCache[track.videoId] = CachedLikeStatus(liked = true, fetchedAtMs = now)
            }
            tracks
        }

    override suspend fun getListeningHistory(limit: Int): List<Track> =
        withContext(Dispatchers.IO) {
            ensureSessionSynced()
            if (!innerTube.hasSapCookieAuth()) return@withContext emptyList()
            val page = innerTube.browsePage(HISTORY_BROWSE_ID)
            page.sections
                .flatMap { it.items }
                .filterIsInstance<SongItem>()
                .distinctBy { it.id }
                .take(limit)
                .map { it.toDomainTrack() }
        }

    override suspend fun getUserPlaylists(limit: Int): List<YtmPlaylist> =
        withContext(Dispatchers.IO) {
            ensureSessionSynced()
            if (!innerTube.hasSapCookieAuth()) return@withContext emptyList()
            val page = innerTube.browsePage(LIKED_PLAYLISTS_BROWSE_ID)
            page.sections
                .flatMap { it.items }
                .filterIsInstance<PlaylistItem>()
                .distinctBy { it.playlistId }
                .take(limit)
                .map {
                    YtmPlaylist(
                        playlistId = it.playlistId,
                        title = it.title,
                        subtitle = it.subtitle ?: it.author?.name,
                        artworkUrl = it.thumbnail,
                    )
                }
        }

    override suspend fun getPlaylistTracks(playlistId: String, limit: Int): List<Track> =
        withContext(Dispatchers.IO) {
            ensureSessionSynced()
            val page = innerTube.playlistPage(playlistId) ?: return@withContext emptyList()
            page.items.items
                .filterIsInstance<SongItem>()
                .take(limit)
                .map { it.toDomainTrack() }
        }

    override suspend fun getWatchRadioNext(videoId: String, limit: Int): List<Track> =
        withContext(Dispatchers.IO) {
            ensureSessionSynced()
            val queue = innerTube.watchQueue(videoId = videoId)
            queue.items.items
                .filter { it.id != videoId }
                .distinctBy { it.id }
                .take(limit)
                .map { it.toDomainTrack() }
        }

    override suspend fun resolveAudioStream(videoId: String, preferLowBitrate: Boolean): AudioStreamInfo =
        withContext(Dispatchers.IO) {
            ensureSessionSynced()
            val extracted = extractor.extract(
                videoId = videoId,
                hints = progressiveAudioHints(),
                audioQuality = if (preferLowBitrate) AudioQuality.LOW else AudioQuality.HIGH,
            ) ?: error("No stream extracted for videoId=$videoId")
            check(extracted.sabrBootstrap == null && !extracted.requireBoundedRange) {
                "YouTube Music returned a stream that needs a different transport"
            }
            val url = extracted.audioUrl
            require(url.isNotBlank()) { "No playable audio URL extracted for videoId=$videoId" }
            Log.d(
                "YtmStream",
                "Progressive audio itag=${extracted.itag} bitrate=${extracted.bitrate} " +
                    "mime=${extracted.mimeType} rangeChunks=${extracted.useRangeChunks} lowBitrate=$preferLowBitrate",
            )
            AudioStreamInfo(
                videoId = videoId,
                url = url,
                mimeType = extracted.mimeType,
                bitrateBps = extracted.bitrate,
                expiresAtEpochMs = extracted.expiresAt?.toEpochMilliseconds(),
                requestHeaders = extracted.headers,
                contentLengthBytes = extracted.contentLengthBytes,
            )
        }

    override suspend fun isTrackLiked(videoId: String): Boolean? =
        withContext(Dispatchers.IO) {
            ensureSessionSynced()
            if (!innerTube.hasSapCookieAuth()) return@withContext null

            val now = System.currentTimeMillis()
            likeStatusCache[videoId]?.let { cached ->
                if (now - cached.fetchedAtMs < LIKE_STATUS_CACHE_TTL_MS) {
                    return@withContext cached.liked
                }
            }

            runCatching {
                val response = innerTube.next(
                    client = YouTubeClient.WEB_REMIX,
                    videoId = videoId,
                )
                val body = response.bodyAsText()
                val root = json.parseToJsonElement(body).jsonObject
                YtmLikeStatusParser.parseIsLiked(root, videoId)?.also { liked ->
                    likeStatusCache[videoId] = CachedLikeStatus(liked = liked, fetchedAtMs = now)
                }
            }.getOrNull()
        }

    override suspend fun setLikeStatus(videoId: String, liked: Boolean): Boolean =
        withContext(Dispatchers.IO) {
            ensureSessionSynced()
            if (!innerTube.hasSapCookieAuth()) return@withContext false
            runCatching {
                if (liked) {
                    innerTube.likeVideo(YouTubeClient.WEB_REMIX, videoId)
                } else {
                    innerTube.unlikeVideo(YouTubeClient.WEB_REMIX, videoId)
                }
                likeStatusCache[videoId] = CachedLikeStatus(
                    liked = liked,
                    fetchedAtMs = System.currentTimeMillis(),
                )
                true
            }.getOrDefault(false)
        }

    private fun SongItem.toDomainTrack(): Track = Track(
        videoId = id,
        title = title,
        artist = artists.joinToString(", ") { it.name }.ifBlank { "Unknown Artist" },
        album = album?.name,
        durationMs = (durationSeconds ?: 0) * 1_000L,
        artworkUrl = thumbnail,
        isExplicit = explicit,
    )

    private companion object {
        const val LIKED_MUSIC_PLAYLIST_ID = "LM"
        const val HISTORY_BROWSE_ID = "FEmusic_history"
        const val LIKED_PLAYLISTS_BROWSE_ID = "FEmusic_liked_playlists"
        const val LIKE_STATUS_CACHE_TTL_MS = 5 * 60 * 1_000L
    }
}

@Module
@InstallIn(SingletonComponent::class)
object YtmNetworkModule {
    @Provides
    @Singleton
    @Named("ytmOkHttpClient")
    fun provideYtmOkHttpClient(): OkHttpClient =
        OkHttpClient.Builder()
            .connectTimeout(15, TimeUnit.SECONDS)
            .readTimeout(25, TimeUnit.SECONDS)
            .followRedirects(true)
            .build()

    @Provides
    @Singleton
    @Named("ytmHttpClient")
    fun provideYtmKtorClient(
        @Named("ytmOkHttpClient") okHttpClient: OkHttpClient,
    ): HttpClient = HttpClient(OkHttp) {
        engine {
            preconfigured = okHttpClient
        }
        install(ContentNegotiation) {
            json(
                Json {
                    ignoreUnknownKeys = true
                    isLenient = true
                    explicitNulls = false
                },
            )
        }
        install(ContentEncoding) {
            gzip()
            deflate()
        }
    }
}

@Module
@InstallIn(SingletonComponent::class)
abstract class YtmBindingsModule {
    @Binds
    @Singleton
    abstract fun bindYouTubeMusicClient(
        impl: InnerTubeXYouTubeMusicClient,
    ): YouTubeMusicClient
}
