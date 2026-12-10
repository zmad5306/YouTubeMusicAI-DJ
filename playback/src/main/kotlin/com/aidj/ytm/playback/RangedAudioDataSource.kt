package com.aidj.ytm.playback

import android.net.Uri
import androidx.annotation.OptIn
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.HttpDataSource
import androidx.media3.datasource.TransferListener
import java.io.EOFException
import java.io.IOException

internal data class AudioRangePlan(val contentLength: Long) {
    fun bytesAvailable(position: Long): Long = (contentLength - position).coerceAtLeast(0)

    fun accepts(header: String?, position: Long, length: Long): Boolean {
        val match = header?.let(CONTENT_RANGE::matchEntire) ?: return false
        val (start, end, total) = match.destructured
        return start.toLongOrNull() == position &&
            end.toLongOrNull() == position + length - 1 &&
            total.toLongOrNull() == contentLength
    }

    private companion object {
        val CONTENT_RANGE = Regex("""bytes (\d+)-(\d+)/(\d+)""", RegexOption.IGNORE_CASE)
    }
}

/**
 * Presents one continuous input to the extractor while fetching bounded HTTP ranges.
 * Only applies to resolved audio with a known size. Files and ordinary requests are delegated.
 */
@OptIn(UnstableApi::class)
internal class RangedAudioDataSource(private val upstream: HttpDataSource) : DataSource {
    override fun addTransferListener(transferListener: TransferListener) = upstream.addTransferListener(transferListener)

    override fun getUri(): Uri? = upstream.uri

    override fun getResponseHeaders(): Map<String, List<String>> = upstream.responseHeaders

    private var request: DataSpec? = null
    private var remaining = 0L
    private var windowRemaining = 0L
    private var offset = 0L

    override fun open(dataSpec: DataSpec): Long {
        val plan = dataSpec.customData as? AudioRangePlan
        if (plan == null || dataSpec.httpMethod != DataSpec.HTTP_METHOD_GET) return upstream.open(dataSpec)

        val available = plan.bytesAvailable(dataSpec.position)
        if (available == 0L) return upstream.open(dataSpec)
        remaining = if (dataSpec.length == C.LENGTH_UNSET.toLong()) available else minOf(available, dataSpec.length)
        if (remaining <= CHUNK_BYTES) return upstream.open(dataSpec)

        request = dataSpec
        if (!openWindow(dataSpec, plan, offset = 0)) {
            close()
            return upstream.open(dataSpec)
        }
        return if (dataSpec.length == C.LENGTH_UNSET.toLong()) remaining else dataSpec.length
    }

    private fun openWindow(dataSpec: DataSpec, plan: AudioRangePlan, offset: Long): Boolean {
        val length = minOf(CHUNK_BYTES, remaining)
        val window = dataSpec.subrange(offset, length)
        try {
            upstream.open(window)
        } catch (error: HttpDataSource.InvalidResponseCodeException) {
            if (offset == 0L && error.responseCode in listOf(400, 416, 501)) return false
            throw error
        }
        val contentRange = upstream.responseHeaders.entries
            .firstOrNull { it.key.equals("Content-Range", ignoreCase = true) }
            ?.value?.firstOrNull()
        if (upstream.responseCode != 206 || !plan.accepts(contentRange, window.position, length)) return false
        windowRemaining = length
        return true
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        val spec = request ?: return upstream.read(buffer, offset, length)
        if (length == 0) return 0
        if (remaining == 0L) return C.RESULT_END_OF_INPUT
        if (windowRemaining == 0L) {
            upstream.close()
            if (!openWindow(spec, spec.customData as AudioRangePlan, this.offset)) {
                throw IOException("Audio server did not honor a subsequent byte range")
            }
        }
        val read = upstream.read(buffer, offset, minOf(length.toLong(), windowRemaining).toInt())
        if (read == C.RESULT_END_OF_INPUT) throw EOFException("Audio byte range ended early")
        this.offset += read
        remaining -= read
        windowRemaining -= read
        return read
    }

    override fun close() {
        try {
            upstream.close()
        } finally {
            request = null
            remaining = 0L
            windowRemaining = 0L
            offset = 0L
        }
    }

    private companion object {
        const val CHUNK_BYTES = 128L * 1024
    }
}
