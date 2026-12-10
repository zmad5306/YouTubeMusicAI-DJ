package com.aidj.ytm.playback

import android.content.Context
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.okhttp.OkHttpDataSource
import com.aidj.ytm.core.model.AudioStreamInfo
import com.aidj.ytm.data.ytm.YouTubeMusicClient
import kotlinx.coroutines.runBlocking
import okhttp3.OkHttpClient
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Resolves `ytm://<videoId>` URIs lazily on ExoPlayer's loader thread into fresh signed HTTPS
 * stream URLs, while passing local `file://` DJ clips through untouched.
 */
@Singleton
@OptIn(UnstableApi::class)
class YtmStreamUrlCache @Inject constructor(
    private val ytmClient: YouTubeMusicClient,
) {
    private data class CachedEntry(
        val info: AudioStreamInfo,
        val cachedAtMs: Long,
    )

    private val cache = ConcurrentHashMap<String, CachedEntry>()

    suspend fun getOrResolve(videoId: String): AudioStreamInfo {
        val now = System.currentTimeMillis()
        val cached = cache[videoId]
        if (cached != null && isFresh(cached, now)) {
            return cached.info
        }
        val resolved = ytmClient.resolveAudioStream(videoId)
        cache[videoId] = CachedEntry(resolved, now)
        return resolved
    }

    fun invalidate(videoId: String) {
        cache.remove(videoId)
    }

    private fun isFresh(entry: CachedEntry, nowMs: Long): Boolean {
        val explicitExpiry = entry.info.expiresAtEpochMs
        if (explicitExpiry != null) {
            return nowMs + EXPIRY_SAFETY_MARGIN_MS < explicitExpiry
        }
        return nowMs - entry.cachedAtMs < DEFAULT_TTL_MS
    }

    private companion object {
        const val DEFAULT_TTL_MS = 45 * 60 * 1_000L
        const val EXPIRY_SAFETY_MARGIN_MS = 5 * 60 * 1_000L
    }
}

@OptIn(UnstableApi::class)
fun createYtmResolvingDataSourceFactory(
    context: Context,
    @Named("ytmOkHttpClient") okHttpClient: OkHttpClient,
    streamCache: YtmStreamUrlCache,
): DataSource.Factory {
    val httpFactory = OkHttpDataSource.Factory(okHttpClient)
    val upstreamFactory = DefaultDataSource.Factory(context, httpFactory)

    return ResolvingDataSource.Factory(upstreamFactory) { dataSpec: DataSpec ->
        if (dataSpec.uri.scheme != MediaItemMapper.SCHEME_YTM) {
            return@Factory dataSpec
        }
        val videoId = dataSpec.uri.host?.takeIf { it.isNotBlank() }
            ?: dataSpec.uri.schemeSpecificPart.removePrefix("//")
        if (videoId.isBlank()) {
            throw IOException("Missing videoId in ytm URI")
        }
        val streamInfo = try {
            runBlocking { streamCache.getOrResolve(videoId) }
        } catch (e: Exception) {
            streamCache.invalidate(videoId)
            throw IOException("Failed to resolve YouTube Music audio stream for $videoId", e)
        }
        dataSpec.buildUpon()
            .setUri(streamInfo.url.toUri())
            .setHttpRequestHeaders(streamInfo.requestHeaders)
            .build()
    }
}
