package com.aidj.ytm.playback

import android.content.Context
import android.os.SystemClock
import android.util.Log
import androidx.annotation.OptIn
import androidx.core.net.toUri
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.DefaultDataSource
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.ResolvingDataSource
import androidx.media3.datasource.TransferListener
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

    private data class StreamKey(val videoId: String, val lowBitrate: Boolean)

    private val cache = ConcurrentHashMap<StreamKey, CachedEntry>()
    private val lowBitrateTracks = ConcurrentHashMap.newKeySet<String>()

    suspend fun getOrResolve(videoId: String): AudioStreamInfo {
        val now = System.currentTimeMillis()
        val key = StreamKey(videoId, videoId in lowBitrateTracks)
        val cached = cache[key]
        if (cached != null && isFresh(cached, now)) {
            return cached.info
        }
        val resolved = ytmClient.resolveAudioStream(videoId, preferLowBitrate = key.lowBitrate)
        cache[key] = CachedEntry(resolved, now)
        return resolved
    }

    fun preferLowerBitrate(videoId: String) {
        lowBitrateTracks.add(videoId)
        invalidate(videoId)
    }

    fun invalidate(videoId: String) {
        cache.remove(StreamKey(videoId, lowBitrate = false))
        cache.remove(StreamKey(videoId, lowBitrate = true))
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
        .setTransferListener(AudioTransferDiagnostics())
    val upstreamFactory = DefaultDataSource.Factory(context) {
        RangedAudioDataSource(httpFactory.createDataSource())
    }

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
            .setHttpRequestHeaders(streamInfo.requestHeaders.filterKeys { !it.equals("Range", ignoreCase = true) })
            .setCustomData(streamInfo.contentLengthBytes?.takeIf { it > 0 }?.let(::AudioRangePlan))
            .build()
    }
}

/** Reports stream delivery without logging URLs, identifying metadata, or request headers. */
@OptIn(UnstableApi::class)
private class AudioTransferDiagnostics : TransferListener {
    private data class Sample(var startedMs: Long, var bytes: Long = 0)

    private val samples = ConcurrentHashMap<DataSource, Sample>()

    override fun onTransferInitializing(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) = Unit

    override fun onTransferStart(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        if (!isNetwork) return
        samples[source] = Sample(SystemClock.elapsedRealtime())
        val responseCode = (source as? HttpDataSource)?.responseCode
        Log.d(TAG, "open status=$responseCode position=${dataSpec.position} length=${dataSpec.length}")
    }

    override fun onBytesTransferred(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean, bytesTransferred: Int) {
        val sample = samples[source] ?: return
        sample.bytes += bytesTransferred
        val now = SystemClock.elapsedRealtime()
        val elapsed = now - sample.startedMs
        if (elapsed >= SAMPLE_INTERVAL_MS) {
            Log.d(TAG, "received ${sample.bytes} bytes in ${elapsed}ms (${sample.bytes * 8 / elapsed} kbps)")
            sample.startedMs = now
            sample.bytes = 0
        }
    }

    override fun onTransferEnd(source: DataSource, dataSpec: DataSpec, isNetwork: Boolean) {
        val sample = samples.remove(source) ?: return
        if (sample.bytes == 0L) return
        val elapsed = (SystemClock.elapsedRealtime() - sample.startedMs).coerceAtLeast(1L)
        Log.d(TAG, "closed after receiving ${sample.bytes} bytes in ${elapsed}ms")
    }

    private companion object {
        const val TAG = "YtmTransfer"
        const val SAMPLE_INTERVAL_MS = 5_000L
    }
}
