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
import android.os.Build
import androidx.core.content.ContextCompat
import com.aidj.ytm.core.model.MicSourcePreference
import com.aidj.ytm.data.gemini.PcmToWav
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.withContext
import java.io.ByteArrayOutputStream
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.PI
import kotlin.math.abs
import kotlin.math.sin
import kotlin.math.sqrt

sealed interface VoiceCaptureResult {
    data class Success(
        val wavBytes: ByteArray,
        val pcmBytes: ByteArray,
        val durationMs: Long,
    ) : VoiceCaptureResult

    data class PermissionDenied(val message: String) : VoiceCaptureResult
    data class CaptureFailed(val message: String) : VoiceCaptureResult

    /** The OS handed us pure digital silence: background mic access was blocked (Drive Mode off). */
    data class MicBlocked(val message: String) : VoiceCaptureResult
    data object EmptySpeech : VoiceCaptureResult
}

/**
 * Captures conversational voice steering prompts from the car Bluetooth mic or phone mic
 * with lightweight RMS Voice Activity Detection (auto-stops after ~1.5s of silence).
 *
 * Android only delivers real microphone audio to a backgrounded app while a
 * microphone-type foreground service is running (see [DriveModeService]); otherwise the
 * recorder silently returns zeros, which is reported as [VoiceCaptureResult.MicBlocked].
 */
@Singleton
class VoiceCaptureManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val manualStopRequested = AtomicBoolean(false)
    private val activelyCapturing = AtomicBoolean(false)

    private val _micLevel = MutableStateFlow(0f)

    /** Normalised 0..1 input level while capturing (for the Drive screen meter). */
    val micLevel: StateFlow<Float> = _micLevel.asStateFlow()

    val isCapturing: Boolean
        get() = activelyCapturing.get()

    fun requestStopEarly() {
        manualStopRequested.set(true)
    }

    fun hasMicPermission(): Boolean = ContextCompat.checkSelfPermission(
        context,
        Manifest.permission.RECORD_AUDIO,
    ) == PackageManager.PERMISSION_GRANTED

    suspend fun captureVoicePrompt(
        micSource: MicSourcePreference,
        maxDurationMs: Long = MAX_CAPTURE_MS,
        playStartChime: Boolean = true,
    ): VoiceCaptureResult = withContext(Dispatchers.IO) {
        if (!hasMicPermission()) {
            return@withContext VoiceCaptureResult.PermissionDenied(MSG_NO_PERMISSION)
        }

        if (!activelyCapturing.compareAndSet(false, true)) {
            manualStopRequested.set(true)
            return@withContext VoiceCaptureResult.EmptySpeech
        }
        manualStopRequested.set(false)

        val audioManager = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        var scoDeviceEnabled = false

        try {
            val preferredInput = resolvePreferredMicDevice(audioManager, micSource)
            val isBluetoothInput = preferredInput != null && preferredInput.type != AudioDeviceInfo.TYPE_BUILTIN_MIC
            if (isBluetoothInput && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    scoDeviceEnabled = audioManager?.setCommunicationDevice(preferredInput) == true
                } catch (_: Exception) {
                }
                if (scoDeviceEnabled) {
                    // Give the car's hands-free link time to switch to the SCO/LE route
                    delay(SCO_SETTLE_MS)
                }
            }

            if (playStartChime) playToneChime(frequencyHz = 880.0, durationMs = 110)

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
                return@withContext VoiceCaptureResult.MicBlocked(MSG_MIC_BLOCKED)
            }

            if (recorder.state != AudioRecord.STATE_INITIALIZED) {
                recorder.release()
                return@withContext VoiceCaptureResult.CaptureFailed(MSG_OPEN_FAILED)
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
            var anyNonZeroSample = false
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
                        if (sample != 0) anyNonZeroSample = true
                        pcmOut.write(sample and 0xFF)
                        pcmOut.write((sample shr 8) and 0xFF)
                    }

                    val rms = computeRms(shortChunk, read)
                    _micLevel.value = (rms / LEVEL_FULL_SCALE_RMS).toFloat().coerceIn(0f, 1f)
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
                    } else if (!anyNonZeroSample && elapsed >= ZERO_PROBE_MS) {
                        // A live microphone always has some noise floor; exact zeros mean it is muted by policy.
                        break
                    }
                }
            } finally {
                try {
                    recorder.stop()
                } catch (_: Exception) {
                }
                recorder.release()
                _micLevel.value = 0f
            }

            val pcmBytes = pcmOut.toByteArray()
            if (!anyNonZeroSample && pcmBytes.isNotEmpty() && !manualStopRequested.get()) {
                return@withContext VoiceCaptureResult.MicBlocked(MSG_MIC_BLOCKED)
            }

            playToneChime(frequencyHz = 660.0, durationMs = 95)

            if (!heardSpeech || pcmBytes.size < SAMPLE_RATE_HZ) {
                VoiceCaptureResult.EmptySpeech
            } else {
                val wav = PcmToWav.wrapPcm16Mono(pcmBytes, SAMPLE_RATE_HZ)
                val capturedMs = (pcmBytes.size / 2L) * 1_000L / SAMPLE_RATE_HZ
                VoiceCaptureResult.Success(wavBytes = wav, pcmBytes = pcmBytes, durationMs = capturedMs)
            }
        } catch (e: Exception) {
            VoiceCaptureResult.CaptureFailed(
                "Voice capture failed (${e.message ?: "unknown error"}). Open AI DJ and tap Drive Mode, then try again.",
            )
        } finally {
            if (scoDeviceEnabled && Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
                try {
                    audioManager?.clearCommunicationDevice()
                } catch (_: Exception) {
                }
            }
            activelyCapturing.set(false)
            manualStopRequested.set(false)
        }
    }

    /** Short "ready" chime used when the wake word fires and capture continues from the wake engine. */
    fun playReadyChime() = playToneChime(frequencyHz = 880.0, durationMs = 110)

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
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                }
            MicSourcePreference.AUTO ->
                inputs.firstOrNull {
                    it.type == AudioDeviceInfo.TYPE_BLUETOOTH_SCO ||
                        (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && it.type == AudioDeviceInfo.TYPE_BLE_HEADSET)
                } ?: inputs.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
        }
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

    companion object {
        const val SAMPLE_RATE_HZ = 16_000
        private const val FRAME_SAMPLES = 1_600 // 100ms chunks
        const val SPEECH_RMS_THRESHOLD = 450.0
        private const val LEVEL_FULL_SCALE_RMS = 4_000.0
        private const val SILENCE_TIMEOUT_MS = 1_500L
        private const val MIN_SPEECH_MS = 900L
        private const val NO_SPEECH_TIMEOUT_MS = 5_500L
        private const val ZERO_PROBE_MS = 1_200L
        private const val MAX_CAPTURE_MS = 12_000L
        private const val SCO_SETTLE_MS = 400L

        const val MSG_NO_PERMISSION =
            "Microphone permission is needed. Open AI DJ on your phone once and allow the microphone."
        const val MSG_MIC_BLOCKED =
            "I can't hear you yet. Open AI DJ and tap Drive Mode, or use the Drive Mode widget, then try again."
        const val MSG_OPEN_FAILED =
            "I couldn't open the microphone. Check Drive Mode is on and try again."

        fun computeRms(samples: ShortArray, count: Int): Double {
            if (count <= 0) return 0.0
            var sumSq = 0.0
            for (i in 0 until count) {
                val v = samples[i].toDouble()
                sumSq += v * v
            }
            return sqrt(sumSq / count.toDouble())
        }

        fun peak(samples: ShortArray, count: Int): Int {
            var p = 0
            for (i in 0 until count) p = maxOf(p, abs(samples[i].toInt()))
            return p
        }
    }
}
