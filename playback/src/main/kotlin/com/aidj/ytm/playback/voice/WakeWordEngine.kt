package com.aidj.ytm.playback.voice

import android.annotation.SuppressLint
import android.content.Context
import android.media.AudioDeviceInfo
import android.media.AudioFormat
import android.media.AudioManager
import android.media.AudioRecord
import android.media.MediaRecorder
import android.media.audiofx.AcousticEchoCanceler
import android.media.audiofx.NoiseSuppressor
import com.aidj.ytm.core.model.DjVoiceAction
import com.aidj.ytm.core.model.WakeWordSensitivity
import com.aidj.ytm.engine.dj.QuickVoiceCommandParser
import com.aidj.ytm.engine.dj.RecognizedWord
import com.aidj.ytm.engine.dj.WakeParse
import com.aidj.ytm.playback.VoiceCaptureManager
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.currentCoroutineContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableSharedFlow
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharedFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asSharedFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.buildJsonArray
import kotlinx.serialization.json.doubleOrNull
import kotlinx.serialization.json.jsonObject
import org.vosk.LibVosk
import org.vosk.LogLevel
import org.vosk.Model
import org.vosk.Recognizer
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

/** Events produced by the always-on offline listener. */
sealed interface WakeEvent {
    /** "Hey DJ, skip": an instant command handled without any network call. */
    data class Command(val action: DjVoiceAction, val phrase: String) : WakeEvent

    /** Just "Hey DJ": open a full voice turn. */
    data object WakeOnly : WakeEvent

    /** "Hey DJ, play some 90s hip hop": the request audio (16 kHz PCM16 mono) to forward to Gemini. */
    class Request(val pcm16k: ByteArray) : WakeEvent
}

sealed interface WakeListenerStatus {
    data object Off : WakeListenerStatus
    data object Starting : WakeListenerStatus
    data object Listening : WakeListenerStatus
    data object Paused : WakeListenerStatus
    data object ModelMissing : WakeListenerStatus
    data object MicBlocked : WakeListenerStatus
    data class Error(val message: String) : WakeListenerStatus
}

/**
 * Always-on, fully offline "Hey DJ" listener built on Vosk with a constrained grammar
 * (wake phrase + instant commands + `[unk]`). It always uses the phone's built-in mic so it
 * never opens a Bluetooth SCO link (which would drop car audio to call quality).
 *
 * Runs only while Drive Mode's microphone foreground service is active.
 */
@Singleton
class WakeWordEngine @Inject constructor(
    @ApplicationContext private val context: Context,
    private val modelManager: WakeWordModelManager,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val json = Json { ignoreUnknownKeys = true }
    private val pauseCount = AtomicInteger(0)

    private var loopJob: Job? = null
    private var model: Model? = null

    @Volatile
    private var sensitivity: WakeWordSensitivity = WakeWordSensitivity.MEDIUM

    private val _status = MutableStateFlow<WakeListenerStatus>(WakeListenerStatus.Off)
    val status: StateFlow<WakeListenerStatus> = _status.asStateFlow()

    private val _events = MutableSharedFlow<WakeEvent>(extraBufferCapacity = 4)
    val events: SharedFlow<WakeEvent> = _events.asSharedFlow()

    val isRunning: Boolean get() = loopJob?.isActive == true

    fun setSensitivity(value: WakeWordSensitivity) {
        sensitivity = value
    }

    fun start() {
        if (loopJob?.isActive == true) return
        _status.value = WakeListenerStatus.Starting
        loopJob = scope.launch { runLoop() }
    }

    fun stop() {
        loopJob?.cancel()
        loopJob = null
        _status.value = WakeListenerStatus.Off
    }

    /** Releases the mic (e.g. during a voice turn). Calls nest; each must be paired with [resume]. */
    fun pause() {
        pauseCount.incrementAndGet()
    }

    fun resume() {
        if (pauseCount.decrementAndGet() < 0) pauseCount.set(0)
    }

    private suspend fun runLoop() {
        if (!modelManager.isModelPresent()) {
            _status.value = WakeListenerStatus.ModelMissing
            return
        }
        val loadedModel = try {
            model ?: run {
                quietly { LibVosk.setLogLevel(LogLevel.WARNINGS) }
                Model(modelManager.modelDir.absolutePath).also { model = it }
            }
        } catch (e: Throwable) {
            _status.value = WakeListenerStatus.Error("Couldn't load wake-word model: ${e.message}")
            return
        }

        val grammar = buildJsonArray {
            QuickVoiceCommandParser.grammarPhrases.forEach { add(JsonPrimitive(it)) }
        }.toString()

        val recognizer = try {
            Recognizer(loadedModel, SAMPLE_RATE.toFloat(), grammar).apply { setWords(true) }
        } catch (e: Throwable) {
            _status.value = WakeListenerStatus.Error("Couldn't start wake-word recognizer: ${e.message}")
            return
        }

        val ring = PcmRingBuffer(SAMPLE_RATE * RING_SECONDS)
        val frame = ShortArray(FRAME_SAMPLES)
        var recorder: AudioRecord? = null
        var effects: List<AutoCloseable> = emptyList()
        var fedSamplesSinceReset = 0L
        var zeroMs = 0L

        try {
            while (currentCoroutineContext().isActive) {
                if (pauseCount.get() > 0) {
                    if (recorder != null) {
                        effects.forEach { quietly { it.close() } }
                        effects = emptyList()
                        releaseRecorder(recorder)
                        recorder = null
                        recognizer.reset()
                        fedSamplesSinceReset = 0L
                        ring.clear()
                    }
                    _status.value = WakeListenerStatus.Paused
                    delay(120)
                    continue
                }

                if (recorder == null) {
                    recorder = openRecorder()
                    if (recorder == null) {
                        _status.value = WakeListenerStatus.MicBlocked
                        delay(2_000)
                        continue
                    }
                    effects = attachEffects(recorder.audioSessionId)
                    zeroMs = 0L
                    _status.value = WakeListenerStatus.Listening
                }

                val read = recorder.read(frame, 0, frame.size)
                if (read <= 0) {
                    delay(20)
                    continue
                }

                // Detect a policy-silenced mic (all zeros) so the UI can tell the driver.
                if (VoiceCaptureManager.peak(frame, read) == 0) {
                    zeroMs += read * 1_000L / SAMPLE_RATE
                    if (zeroMs > 3_000L) _status.value = WakeListenerStatus.MicBlocked
                } else if (zeroMs != 0L) {
                    zeroMs = 0L
                    _status.value = WakeListenerStatus.Listening
                }

                ring.write(frame, read)
                val isFinal = recognizer.acceptWaveForm(frame, read)
                fedSamplesSinceReset += read
                if (!isFinal) continue

                val words = parseWords(recognizer.result)
                val event = when (val parsed = QuickVoiceCommandParser.parse(words.map { it.first }, sensitivity.minConfidence)) {
                    WakeParse.NotWake -> null
                    WakeParse.WakeOnly -> WakeEvent.WakeOnly
                    is WakeParse.Command -> WakeEvent.Command(parsed.action, parsed.phrase)
                    is WakeParse.Request -> {
                        val wakeEndSec = words.getOrNull(parsed.wakeEndIndex - 1)?.second ?: 0.0
                        val startAbs = ring.totalWritten - fedSamplesSinceReset + (wakeEndSec * SAMPLE_RATE).toLong()
                        val head = ring.copyFrom(startAbs)
                        val tail = captureContinuation(recorder)
                        WakeEvent.Request(pcm16kBytes(head + tail))
                    }
                }
                if (event != null) {
                    _events.tryEmit(event)
                    recognizer.reset()
                    fedSamplesSinceReset = 0L
                    ring.clear()
                }
            }
        } catch (e: CancellationException) {
            throw e
        } catch (e: Throwable) {
            _status.value = WakeListenerStatus.Error(e.message ?: "Wake listener stopped")
        } finally {
            effects.forEach { quietly { it.close() } }
            recorder?.let { releaseRecorder(it) }
            quietly { recognizer.close() }
            if (_status.value !is WakeListenerStatus.Error) _status.value = WakeListenerStatus.Off
        }
    }

    /** If the driver is still talking after the recognizer's endpoint, keep recording until they stop. */
    private fun captureContinuation(recorder: AudioRecord): ShortArray {
        val out = ArrayList<Short>(SAMPLE_RATE * 2)
        val frame = ShortArray(FRAME_SAMPLES)
        var elapsed = 0L
        var silenceMs = 0L
        var heardMore = false
        while (elapsed < CONTINUATION_MAX_MS) {
            val read = recorder.read(frame, 0, frame.size)
            if (read <= 0) break
            val ms = read * 1_000L / SAMPLE_RATE
            elapsed += ms
            for (i in 0 until read) out.add(frame[i])
            if (VoiceCaptureManager.computeRms(frame, read) >= VoiceCaptureManager.SPEECH_RMS_THRESHOLD) {
                heardMore = true
                silenceMs = 0L
            } else {
                silenceMs += ms
                if (!heardMore && elapsed >= CONTINUATION_PROBE_MS) break
                if (heardMore && silenceMs >= CONTINUATION_SILENCE_MS) break
            }
        }
        return if (heardMore) out.toShortArray() else ShortArray(0)
    }

    /** Returns (word, endSeconds) pairs from a Vosk result JSON. */
    private fun parseWords(resultJson: String): List<Pair<RecognizedWord, Double>> {
        val root = runCatching { json.parseToJsonElement(resultJson).jsonObject }.getOrNull() ?: return emptyList()
        val arr = root["result"] as? JsonArray
        if (arr != null) {
            return arr.mapNotNull { el ->
                val o = el as? JsonObject ?: return@mapNotNull null
                val word = (o["word"] as? JsonPrimitive)?.content ?: return@mapNotNull null
                val conf = (o["conf"] as? JsonPrimitive)?.doubleOrNull ?: 1.0
                val end = (o["end"] as? JsonPrimitive)?.doubleOrNull ?: 0.0
                RecognizedWord(word, conf) to end
            }
        }
        val text = (root["text"] as? JsonPrimitive)?.content.orEmpty()
        return text.split(' ').filter { it.isNotBlank() }.map { RecognizedWord(it, 1.0) to 0.0 }
    }

    @SuppressLint("MissingPermission")
    private fun openRecorder(): AudioRecord? {
        val minBuf = AudioRecord.getMinBufferSize(
            SAMPLE_RATE,
            AudioFormat.CHANNEL_IN_MONO,
            AudioFormat.ENCODING_PCM_16BIT,
        ).coerceAtLeast(FRAME_SAMPLES * 2)
        val rec = try {
            AudioRecord(
                MediaRecorder.AudioSource.VOICE_RECOGNITION,
                SAMPLE_RATE,
                AudioFormat.CHANNEL_IN_MONO,
                AudioFormat.ENCODING_PCM_16BIT,
                minBuf * 4,
            )
        } catch (_: Exception) {
            return null
        }
        if (rec.state != AudioRecord.STATE_INITIALIZED) {
            rec.release()
            return null
        }
        // Built-in mic only: never route the wake listener through Bluetooth SCO.
        val am = context.getSystemService(Context.AUDIO_SERVICE) as? AudioManager
        am?.getDevices(AudioManager.GET_DEVICES_INPUTS)
            ?.firstOrNull { it.type == AudioDeviceInfo.TYPE_BUILTIN_MIC }
            ?.let { quietly { rec.preferredDevice = it } }
        return try {
            rec.startRecording()
            if (rec.recordingState != AudioRecord.RECORDSTATE_RECORDING) {
                rec.release()
                null
            } else {
                rec
            }
        } catch (_: Exception) {
            rec.release()
            null
        }
    }

    private fun attachEffects(sessionId: Int): List<AutoCloseable> = buildList {
        if (AcousticEchoCanceler.isAvailable()) {
            runCatching { AcousticEchoCanceler.create(sessionId)?.apply { enabled = true } }
                .getOrNull()?.let { fx -> add(AutoCloseable { fx.release() }) }
        }
        if (NoiseSuppressor.isAvailable()) {
            runCatching { NoiseSuppressor.create(sessionId)?.apply { enabled = true } }
                .getOrNull()?.let { fx -> add(AutoCloseable { fx.release() }) }
        }
    }

    private fun releaseRecorder(rec: AudioRecord) {
        quietly { rec.stop() }
        quietly { rec.release() }
    }

    private fun pcm16kBytes(samples: ShortArray): ByteArray {
        val out = ByteArray(samples.size * 2)
        for (i in samples.indices) {
            val s = samples[i].toInt()
            out[i * 2] = (s and 0xFF).toByte()
            out[i * 2 + 1] = ((s shr 8) and 0xFF).toByte()
        }
        return out
    }

    private companion object {
        const val SAMPLE_RATE = 16_000
        const val FRAME_SAMPLES = 1_600 // 100 ms
        const val RING_SECONDS = 8
        const val CONTINUATION_PROBE_MS = 700L
        const val CONTINUATION_SILENCE_MS = 1_000L
        const val CONTINUATION_MAX_MS = 8_000L
    }
}

/** Fixed-size ring buffer of PCM samples addressed by absolute sample index. */
internal class PcmRingBuffer(private val capacity: Int) {
    private val data = ShortArray(capacity)
    var totalWritten: Long = 0L
        private set

    fun write(samples: ShortArray, count: Int) {
        for (i in 0 until count) {
            data[((totalWritten + i) % capacity).toInt()] = samples[i]
        }
        totalWritten += count
    }

    /** Copies samples from absolute index [startAbs] (clamped to what is still buffered) to the newest sample. */
    fun copyFrom(startAbs: Long): ShortArray {
        val oldest = (totalWritten - capacity).coerceAtLeast(0L)
        val start = startAbs.coerceIn(oldest, totalWritten)
        val len = (totalWritten - start).toInt()
        return ShortArray(len) { i -> data[((start + i) % capacity).toInt()] }
    }

    fun clear() {
        // Keep the absolute counter monotonic; just forget the history.
        totalWritten += capacity
    }
}
