package com.aidj.ytm.playback

import android.Manifest
import android.content.Context
import android.content.pm.PackageManager
import android.media.AudioAttributes
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.AudioTrack
import android.media.MediaRecorder
import androidx.core.content.ContextCompat
import com.aidj.ytm.core.model.MicSourcePreference
import com.aidj.ytm.data.gemini.PcmToWav
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.sin
import kotlin.math.sqrt

sealed interface VoiceCaptureResult {
    data class Success(val wavBytes: ByteArray, val durationMs: Long) : VoiceCaptureResult {
        override fun equals(other: Any?): Boolean {
            if (this === other) return true
            return other is Success &&
                durationMs == other.durationMs &&
                wavBytes.contentEquals(other.wavBytes)
        }

        override fun hashCode(): Int {
            var result = wavBytes.contentHashCode()
            result = 31 * result + durationMs.hashCode()
            return result
        }
    }
    data class PermissionDenied(val message: String) : VoiceCaptureResult
    data class CaptureFailed(val message: String) : VoiceCaptureResult
    data object EmptySpeech : VoiceCaptureResult
}

/**
 * Captures conversational voice steering prompts from the car Bluetooth mic or phone mic
 * with lightweight RMS Voice Activity Detection (auto-stops after ~1.5s of silence).
 */
@Singleton
class VoiceCaptureManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val manualStopRequested = AtomicBoolean(false)
    private val activelyCapturing = AtomicBoolean(false)

    val isCapturing: Boolean
        get() = activelyCapturing.get()

    fun requestStopEarly() {
        manualStopRequested.set(true)
    }

    suspend fun captureVoicePrompt(
        micSource: MicSourcePreference,
        maxDurationMs: Long = MAX_CAPTURE_MS,
    ): VoiceCaptureResult = withContext(Dispatchers.IO) {
        if (ContextCompat.checkSelfPermission(
                context,
                Manifest.permission.RECORD_AUDIO,
            ) != PackageManager.PERMISSION_GRANTED
        ) {
            return@withContext VoiceCaptureResult.PermissionDenied(
                "Microphone permission is needed for Talk to DJ. Open the phone app to grant it, or say 'Hey Google, play ... on AI DJ'.",
            )
        }

        if (!activelyCapturing.compareAndSet(false, true)) {
            manualStopRequested.set(true)
            return@withContext VoiceCaptureResult.EmptySpeech
        }
        manualStopRequested.set(false)

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        var scoDeviceEnabled = false

        try {
            playToneChime(frequencyHz = 880.0, durationMs = 110)

            val preferredInput = resolvePreferredMicDevice(audioManager, micSource)
            if (preferredInput != null) {
                try {
                    audioManager?.setCommunicationDevice(preferredInput)
                    scoDeviceEnabled = true
                } catch (_: Exception) {
                }
            }

            val minBuf = AudioRecord.getMinBufferSize(
                SAMPLE_RATE_HZ,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
            ).coerceAtLeast(SAMPLE_RATE_HZ / 2)

            val audioSource = if (micSource == MicSourcePreference.PHONE_MIC) {
                MediaRecorder.AudioSource.MIC
            } else {
                MediaRecorder.AudioSource.VOICE_RECOGNITION
            }

            val recorder = try {
                AudioRecord(
                    audioSource,
                    SAMPLE_RATE_HZ,
                    AudioFormat.CHANNEL_IN_MONO,
                    AudioFormat.ENCODING_PCM_16BIT,
                    minBuf * 2,
                )
            } catch (_: SecurityException) {
                return@withContext VoiceCaptureResult.PermissionDenied(
                    "Microphone capture was blocked by system policy. Try saying 'Hey Google, play ... on AI DJ'.",
                )
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return@withContext VoiceCaptureResult.CaptureFailed(
                    "Couldn't open the car or phone microphone. Try 'Hey Google, play ... on AI DJ'.",
                )
            }

            if (preferredInput != null) {
                try {
                    recorder.preferredDevice = preferredInput
                } catch (_: Exception) {
                }
            }

            val pcmOut = ByteArrayOutputStream(SAMPLE_RATE_HZ * 2 * 4)
            val shortChunk = ShortArray(FRAME_SAMPLES)
            var heardSpeech = false
            var silenceDurationMs = 0L
            val startMs = System.currentTimeMillis()

            try {
                recorder.startRecording()
                while (isActive && !manualStopRequested.get()) {
                    val elapsed = System.currentTimeMillis() - startMs
                    if (elapsed >= maxDurationMs) break

                    val read = recorder.read(shortChunk, 0, shortChunk.size)
                    if (read <= 0) {
                        if (elapsed > 2_000L && !heardSpeech) break
                        continue
                    }

                    // Append little-endian 16-bit PCM bytes
                    for (i in 0 until read) {
                        val sample = shortChunk[i].toInt()
                        pcmOut.write(sample and 0xFF)
                        pcmOut.write((sample shr 8) and 0xFF)
                    }

                    val rms = computeRms(shortChunk, read)
                    val frameMs = (read * 1_000L) / SAMPLE_RATE_HZ
                    if (rms >= SPEECH_RMS_THRESHOLD) {
                        heardSpeech = true
                        silenceDurationMs = 0L
                    } else if (heardSpeech) {
                        silenceDurationMs += frameMs
                        if (silenceDurationMs >= SILENCE_TIMEOUT_MS && elapsed >= MIN_SPEECH_MS) {
                            break
                        }
                    } else if (elapsed >= NO_SPEECH_TIMEOUT_MS) {
                        break
                    }
                }
            } finally {
                try {
                    recorder.stop()
                } catch (_: Exception) {
                }
                recorder.release()
            }

            playToneChime(frequencyHz = 660.0, durationMs = 95)

            val pcmBytes = pcmOut.toByteArray()
            if (!heardSpeech || pcmBytes.size < SAMPLE_RATE_HZ) {
                VoiceCaptureResult.EmptySpeech
            } else {
                val wav = PcmToWav.wrapPcm16Mono(pcmBytes, SAMPLE_RATE_HZ)
                val capturedMs = (pcmBytes.size / 2L) * 1_000L / SAMPLE_RATE_HZ
                VoiceCaptureResult.Success(wavBytes = wav, durationMs = capturedMs)
            }
        } catch (e: Exception) {
            VoiceCaptureResult.CaptureFailed(
                "Voice capture failed (${e.message ?: "unknown error"}). Try 'Hey Google, play ... on AI DJ'.",
            )
        } finally {
            if (scoDeviceEnabled) {
                try {
                    audioManager?.clearCommunicationDevice()
                } catch (_: Exception) {
                }
            }
            activelyCapturing.set(false)
            manualStopRequested.set(false)
        }
    }

    private fun resolvePreferredMicDevice(
        audioManager: AudioManager?,
        preference: MicSourcePreference,
    ): AudioDeviceInfo? {
        if (audioManager == null) return null
        val inputs = audioManager.getDevices(AudioManager.GET_DEVICES_INPUTS)
        return when (preference) {
            MicSourcePreference.PHONE_MIC ->
                inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            MicSourcePreference.BLUETOOTH_SCO ->
                inputs.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                }
            MicSourcePreference.AUTO ->
                inputs.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        it.type == AudioDeviceInfo.TYPE_BLE_HEADSET
                } ?: inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        }
    }

    private fun computeRms(samples: ShortArray, count: Int): Double {
        if (count <= 0) return 0.0
        var sumSq = 0.0
        for (i in 0 until count) {
            val v = samples[i].toDouble()
            sumSq += v * v
        }
        return sqrt(sumSq / count.toDouble())
    }

    private fun playToneChime(frequencyHz: Double, durationMs: Int) {
        try {
            val sampleRate = 24_000
            val count = (sampleRate * durationMs) / 1_000
            val samples = ShortArray(count)
            for (i in 0 until count) {
                val env = when {
                    i < count / 8 -> i.toDouble() / (count / 8.0)
                    i > count * 7 / 8 -> (count - i).toDouble() / (count / 8.0)
                    else -> 1.0
                }
                val angle = 2.0 * PI * i * frequencyHz / sampleRate
                samples[i] = (sin(angle) * env * 9_000.0).toInt().toShort()
            }
            val track = AudioTrack.Builder()
                .setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_ASSISTANCE_SONIFICATION)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SONIFICATION)
                        .build(),
                )
                .setAudioFormat(
                    AudioFormat.Builder()
                        .setEncoding(AudioFormat.ENCODING_PCM_16BIT)
                        .setSampleRate(sampleRate)
                        .setChannelMask(AudioFormat.CHANNEL_OUT_MONO)
                        .build(),
                )
                .setBufferSizeInBytes(samples.size * 2)
                .setTransferMode(AudioTrack.MODE_STATIC)
                .build()
            track.write(samples, 0, samples.size)
            track.play()
            Thread.sleep(durationMs.toLong() + 30L)
            track.stop()
            track.release()
        } catch (_: Exception) {
        }
    }

    private companion object {
        const val SAMPLE_RATE_HZ = 16_000
        const val FRAME_SAMPLES = 1_600 // 100ms chunks
        const val SPEECH_RMS_THRESHOLD = 450.0
        const val SILENCE_TIMEOUT_MS = 1_500L
        const val MIN_SPEECH_MS = 900L
        const val NO_SPEECH_TIMEOUT_MS = 5_500L
        const val MAX_CAPTURE_MS = 12_000L
    }
}
