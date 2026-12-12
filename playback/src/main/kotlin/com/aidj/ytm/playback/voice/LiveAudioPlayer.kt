package com.aidj.ytm.playback.voice

import android.media.AudioAttributes
import android.media.AudioFormat
import android.media.AudioTrack
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.withContext
import javax.inject.Inject

/**
 * Streams Gemini Live's 24 kHz PCM16 reply audio straight to the car speakers.
 * Uses USAGE_MEDIA so it plays over the same A2DP route as the music (no call-quality switch).
 */
class LiveAudioPlayer @Inject constructor() {
    private var track: AudioTrack? = null
    private var sampleRate: Int = DEFAULT_RATE
    private var framesWritten: Long = 0L

    @Synchronized
    fun write(pcm: ByteArray, rateHz: Int) {
        if (pcm.isEmpty()) return
        val t = ensureTrack(rateHz)
        var offset = 0
        while (offset < pcm.size) {
            val n = t.write(pcm, offset, pcm.size - offset)
            if (n <= 0) break
            offset += n
        }
        framesWritten += pcm.size / 2
    }

    /** Suspends until queued audio has finished playing (or [timeoutMs] elapses). */
    suspend fun drain(timeoutMs: Long = 15_000L) = withContext(Dispatchers.IO) {
        val start = System.currentTimeMillis()
        while (System.currentTimeMillis() - start < timeoutMs) {
            val t = synchronized(this@LiveAudioPlayer) { track } ?: return@withContext
            val played = runCatching { t.playbackHeadPosition.toLong() and 0xFFFFFFFFL }.getOrDefault(framesWritten)
            if (played >= framesWritten) return@withContext
            delay(40)
        }
    }

    /** Immediately stops speech (barge-in / interruption) and drops anything queued. */
    @Synchronized
    fun flush() {
        track?.let {
            quietly { it.pause() }
            quietly { it.flush() }
        }
        release()
    }

    @Synchronized
    fun release() {
        track?.let {
            quietly { it.stop() }
            quietly { it.release() }
        }
        track = null
        framesWritten = 0L
    }

    private fun ensureTrack(rateHz: Int): AudioTrack {
        val existing = track
        if (existing != null && sampleRate == rateHz) return existing
        existing?.let { quietly { it.release() } }
        sampleRate = rateHz
        framesWritten = 0L
        val minBuf = AudioTrack.getMinBufferSize(rateHz, AudioFormat.CHANNEL_OUT_MONO, AudioFormat.ENCODING_PCM_16BIT)
        val t = AudioTrack.Builder()
            .setAudioAttributes(
                AudioAttributes.Builder()
                    .setUsage(AudioAttributes.USAGE_MEDIA)
                    .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                    .build(),
            )
            .setAudioFormat(
                AudioFormat.Builder()
                    .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                    .setSampleRate(rateHz)
                    .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                    .build(),
            )
            .setBufferSizeInBytes((minBuf * 4).coerceAtLeast(rateHz)) // >= 0.5 s of audio
            .setTransferMode(AudioTrack.MODE_STREAM)
            .build()
        t.play()
        track = t
        return t
    }

    private companion object {
        const val DEFAULT_RATE = 24_000
    }
}
