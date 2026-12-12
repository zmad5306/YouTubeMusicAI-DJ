package com.aidj.ytm.playback.voice

import android.content.Context
import android.media.AudioAttributes
import android.media.MediaPlayer
import android.net.ConnectivityManager
import com.aidj.ytm.core.datastore.SecureCredentialsStore
import com.aidj.ytm.core.datastore.SettingsRepository
import com.aidj.ytm.core.model.AppSettings
import com.aidj.ytm.core.model.DjVoiceAction
import com.aidj.ytm.core.model.DjVoiceActionResult
import com.aidj.ytm.core.model.VoiceTriggerSource
import com.aidj.ytm.data.gemini.DjVoiceTools
import com.aidj.ytm.data.gemini.GeminiLiveClient
import com.aidj.ytm.data.gemini.GeminiLiveSession
import com.aidj.ytm.data.gemini.LiveEvent
import com.aidj.ytm.data.gemini.LivePromptBuilder
import com.aidj.ytm.data.gemini.LiveSessionConfig
import com.aidj.ytm.data.gemini.LiveToolResponse
import com.aidj.ytm.data.gemini.PcmToWav
import com.aidj.ytm.playback.AiDjOrchestrator
import com.aidj.ytm.playback.DjVoiceSynthesizer
import com.aidj.ytm.playback.VoiceCaptureManager
import com.aidj.ytm.playback.VoiceCaptureResult
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Deferred
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.NonCancellable
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.distinctUntilChanged
import kotlinx.coroutines.flow.map
import kotlinx.coroutines.launch
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.concurrent.atomic.AtomicBoolean
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume

/**
 * Owns every hands-free voice interaction:
 *
 * trigger (car ⏮ / Talk to DJ / "Hey DJ" / notification / phone)
 *   → pause wake listener + hold music
 *   → (connect Gemini Live in parallel) capture speech
 *   → Gemini Live turn with tool calls (retry as clientContent, then fall back to Director + TTS)
 *   → resume music / wake listener.
 */
@Singleton
class VoiceTurnCoordinator @Inject constructor(
    @ApplicationContext private val context: Context,
    private val orchestrator: AiDjOrchestrator,
    private val capture: VoiceCaptureManager,
    private val wakeEngine: WakeWordEngine,
    private val wakeModel: WakeWordModelManager,
    private val liveClient: GeminiLiveClient,
    private val credentials: SecureCredentialsStore,
    private val settingsRepository: SettingsRepository,
    private val driveMode: DriveModeController,
    private val voiceSynthesizer: DjVoiceSynthesizer,
    private val audioPlayer: LiveAudioPlayer,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.Default)
    private val turnActive = AtomicBoolean(false)

    private val _turnState = MutableStateFlow<VoiceTurnState>(VoiceTurnState.Idle)
    val turnState: StateFlow<VoiceTurnState> = _turnState.asStateFlow()

    val wakeStatus get() = wakeEngine.status
    val micLevel get() = capture.micLevel

    private var turnJob: Job? = null
    private var wakeCollectJob: Job? = null
    private var settingsJob: Job? = null

    private var cachedSession: GeminiLiveSession? = null
    private var cachedSessionModel: String? = null
    private var sessionLastUsedMs: Long = 0L
    private var idleCloseJob: Job? = null

    /** True while the mic is open for a request (used by the ⏮ policy: a second press submits). */
    val isListening: Boolean get() = _turnState.value == VoiceTurnState.Listening

    // ---------------------------------------------------------------------------------------
    // Triggers
    // ---------------------------------------------------------------------------------------

    /** Car "Talk to DJ" button, ⏮, notification action or phone UI. A press while listening submits. */
    fun onTalkTrigger(source: VoiceTriggerSource) {
        if (turnActive.get()) {
            when (_turnState.value) {
                VoiceTurnState.Listening -> capture.requestStopEarly()
                is VoiceTurnState.Speaking -> {
                    // Barge-in: cut the DJ off and listen again.
                    audioPlayer.flush()
                    val previous = turnJob
                    scope.launch {
                        previous?.cancelAndJoinSafely()
                        startTurn(source, prefilledPcm = null)
                    }
                }
                else -> Unit
            }
            return
        }
        startTurn(source, prefilledPcm = null)
    }

    /** Submits the in-progress capture early (second ⏮ press). */
    fun submitListening() {
        if (isListening) capture.requestStopEarly()
    }

    private fun startTurn(source: VoiceTriggerSource, prefilledPcm: ByteArray?) {
        if (!turnActive.compareAndSet(false, true)) return
        turnJob = scope.launch {
            try {
                runTurn(source, prefilledPcm)
            } finally {
                withContext(NonCancellable) {
                    audioPlayer.release()
                    orchestrator.endVoiceHold()
                    setState(VoiceTurnState.Idle)
                    orchestrator.updateVoiceStatus(isListening = false, isThinking = false, banner = null)
                    wakeEngine.resume()
                    turnActive.set(false)
                }
            }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Drive Mode lifecycle (called by DriveModeService)
    // ---------------------------------------------------------------------------------------

    fun onDriveModeStarted() {
        wakeCollectJob?.cancel()
        wakeCollectJob = scope.launch {
            wakeEngine.events.collect { event ->
                when (event) {
                    is WakeEvent.Command -> runQuickCommand(event.action, event.phrase)
                    WakeEvent.WakeOnly -> startTurn(VoiceTriggerSource.WAKE_WORD, prefilledPcm = null)
                    is WakeEvent.Request -> startTurn(VoiceTriggerSource.WAKE_WORD, prefilledPcm = event.pcm16k)
                }
            }
        }
        settingsJob?.cancel()
        settingsJob = scope.launch {
            settingsRepository.settings
                .map { it.wakeWordEnabled to it.wakeWordSensitivity }
                .distinctUntilChanged()
                .collect { (enabled, sensitivity) ->
                    wakeEngine.setSensitivity(sensitivity)
                    if (enabled) ensureWakeListening() else wakeEngine.stop()
                }
        }
    }

    fun onDriveModeStopped() {
        wakeCollectJob?.cancel()
        settingsJob?.cancel()
        wakeEngine.stop()
        scope.launch { closeCachedSession() }
    }

    private suspend fun ensureWakeListening() {
        if (!wakeModel.isModelPresent()) {
            // Auto-fetch the offline model only on unmetered networks (it's ~40 MB).
            val cm = context.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager
            if (cm != null && !cm.isActiveNetworkMetered) wakeModel.ensureModel()
        }
        if (wakeModel.isModelPresent() && driveMode.isActive) wakeEngine.start()
    }

    // ---------------------------------------------------------------------------------------
    // Offline instant commands ("Hey DJ, skip")
    // ---------------------------------------------------------------------------------------

    private fun runQuickCommand(action: DjVoiceAction, phrase: String) {
        if (turnActive.get()) return
        scope.launch {
            orchestrator.recordTranscript("You", "Hey DJ, $phrase")
            val result = orchestrator.executeVoiceAction(action, allowDjBreak = true)
            when (action) {
                DjVoiceAction.WhatsPlaying -> speakOverPausedMusic(result.message)
                DjVoiceAction.Love, is DjVoiceAction.SetDjVoice -> withContext(Dispatchers.IO) { capture.playReadyChime() }
                else -> Unit
            }
            orchestrator.updateVoiceStatus(isListening = false, isThinking = false, banner = result.message)
        }
    }

    // ---------------------------------------------------------------------------------------
    // Full voice turn
    // ---------------------------------------------------------------------------------------

    private suspend fun runTurn(source: VoiceTriggerSource, prefilledPcm: ByteArray?) {
        wakeEngine.pause()
        orchestrator.beginVoiceHold()
        val settings = settingsRepository.currentSettings()
        val apiKey = credentials.getGeminiApiKey()?.takeIf { it.isNotBlank() }

        // Connect to Gemini Live while the driver is still talking (hides connection latency).
        val sessionDeferred: Deferred<GeminiLiveSession?>? = if (settings.liveVoiceEnabled && apiKey != null) {
            scope.async { obtainSession(settings, apiKey) }
        } else {
            null
        }

        val pcm: ByteArray
        val durationMs: Long
        if (prefilledPcm != null && prefilledPcm.size >= MIN_PREFILLED_BYTES) {
            pcm = prefilledPcm
            durationMs = pcm.size / 32L
        } else {
            setState(VoiceTurnState.Listening)
            orchestrator.updateVoiceStatus(isListening = true, isThinking = false, banner = "Listening… (${source.label()})")
            when (val result = capture.captureVoicePrompt(settings.micSource)) {
                is VoiceCaptureResult.Success -> {
                    pcm = result.pcmBytes
                    durationMs = result.durationMs
                }
                VoiceCaptureResult.EmptySpeech -> {
                    orchestrator.updateVoiceStatus(false, false, "Didn't catch anything. Music's back on.")
                    return
                }
                is VoiceCaptureResult.MicBlocked -> {
                    speakOverPausedMusic(result.message)
                    return
                }
                is VoiceCaptureResult.PermissionDenied -> {
                    speakOverPausedMusic(result.message)
                    return
                }
                is VoiceCaptureResult.CaptureFailed -> {
                    speakOverPausedMusic(result.message)
                    return
                }
            }
        }

        setState(VoiceTurnState.Thinking)
        orchestrator.updateVoiceStatus(isListening = false, isThinking = true, banner = "Thinking…")

        if (apiKey == null) {
            speakOverPausedMusic("Add your Gemini API key in the AI DJ app so I can understand requests.")
            return
        }

        val session = sessionDeferred?.let { deferred ->
            withTimeoutOrNull(SESSION_WAIT_MS) { deferred.await() } ?: run {
                deferred.cancel()
                null
            }
        }
        val handledByLive = session != null && runCatching { runLiveConversation(session, pcm, settings) }
            .onFailure { if (it is CancellationException) throw it }
            .getOrDefault(false)

        if (!handledByLive) {
            if (session != null) closeCachedSession()
            orchestrator.updateVoiceStatus(false, true, "Thinking… (classic DJ)")
            withTimeoutOrNull(FALLBACK_TIMEOUT_MS) {
                orchestrator.steerWithVoiceAudio(PcmToWav.wrapPcm16Mono(pcm, VoiceCaptureManager.SAMPLE_RATE_HZ), durationMs)
            }
        } else {
            scheduleIdleClose()
        }
    }

    private suspend fun runLiveConversation(
        session: GeminiLiveSession,
        firstPcm: ByteArray,
        settings: AppSettings,
    ): Boolean {
        var pcm = firstPcm
        var followUps = 0
        var anyTurnHandled = false
        while (true) {
            val outcome = runLiveTurn(session, pcm)
            if (outcome == null) return anyTurnHandled
            anyTurnHandled = true
            sessionLastUsedMs = System.currentTimeMillis()
            if (outcome.endsWithQuestion && followUps < MAX_FOLLOW_UPS && session.isOpen) {
                followUps++
                setState(VoiceTurnState.Listening)
                orchestrator.updateVoiceStatus(isListening = true, isThinking = false, banner = "Listening…")
                val next = capture.captureVoicePrompt(settings.micSource)
                if (next !is VoiceCaptureResult.Success) return true
                pcm = next.pcmBytes
                setState(VoiceTurnState.Thinking)
                orchestrator.updateVoiceStatus(isListening = false, isThinking = true, banner = "Thinking…")
                continue
            }
            return true
        }
    }

    private class LiveTurnOutcome(val reply: String) {
        val endsWithQuestion: Boolean get() = reply.trim().endsWith("?")
    }

    /** Runs one request/response exchange. Returns null if the model never answered. */
    private suspend fun runLiveTurn(session: GeminiLiveSession, pcm: ByteArray): LiveTurnOutcome? {
        // Drop anything left over from an earlier turn on a reused session
        while (true) {
            if (!session.events.tryReceive().isSuccess) break
        }

        session.sendRealtimeAudioTurn(pcm)
        var retriedAsClientContent = false
        var gotResponse = false
        var awaitingPostToolContent = false
        val reply = StringBuilder()
        val heard = StringBuilder()
        var deadline = now() + FIRST_RESPONSE_TIMEOUT_MS

        loop@ while (true) {
            val remaining = deadline - now()
            if (remaining <= 0) {
                if (!gotResponse && !retriedAsClientContent && session.isOpen) {
                    // Some Live models occasionally ignore realtimeInput; resend the same audio as clientContent.
                    retriedAsClientContent = true
                    session.sendClientContentAudioTurn(pcm)
                    deadline = now() + RETRY_RESPONSE_TIMEOUT_MS
                    continue
                }
                if (!gotResponse) return null
                break
            }
            val event = withTimeoutOrNull(remaining) {
                session.events.receiveCatching().getOrNull() ?: LiveEvent.Closed(null, "channel closed")
            } ?: continue

            when (event) {
                is LiveEvent.AudioChunk -> {
                    gotResponse = true
                    awaitingPostToolContent = false
                    if (_turnState.value !is VoiceTurnState.Speaking) setState(VoiceTurnState.Speaking(reply.toString()))
                    withContext(Dispatchers.IO) { audioPlayer.write(event.pcm, event.sampleRateHz) }
                    deadline = now() + STREAM_IDLE_TIMEOUT_MS
                }
                is LiveEvent.OutputTranscript -> {
                    gotResponse = true
                    awaitingPostToolContent = false
                    reply.append(event.text)
                    setState(VoiceTurnState.Speaking(reply.toString().trim()))
                    orchestrator.updateVoiceStatus(false, false, "DJ: ${reply.toString().trim().take(80)}")
                    deadline = now() + STREAM_IDLE_TIMEOUT_MS
                }
                is LiveEvent.Text -> {
                    gotResponse = true
                    reply.append(event.text)
                    deadline = now() + STREAM_IDLE_TIMEOUT_MS
                }
                is LiveEvent.InputTranscript -> {
                    heard.append(event.text)
                    orchestrator.updateVoiceStatus(false, true, "You: ${heard.toString().trim().take(80)}")
                    deadline = maxOf(deadline, now() + STREAM_IDLE_TIMEOUT_MS)
                }
                is LiveEvent.ToolCall -> {
                    gotResponse = true
                    val responses = event.calls.map { call ->
                        val result = runCatching {
                            orchestrator.executeVoiceAction(DjVoiceTools.toAction(call), allowDjBreak = false)
                        }.getOrElse { DjVoiceActionResult(false, "Failed: ${it.message}") }
                        LiveToolResponse(call.id, call.name, result.ok, result.message, result.details)
                    }
                    session.sendToolResponses(responses)
                    awaitingPostToolContent = true
                    deadline = now() + POST_TOOL_TIMEOUT_MS
                }
                is LiveEvent.ToolCallCancellation -> Unit
                LiveEvent.Interrupted -> audioPlayer.flush()
                LiveEvent.GenerationComplete -> deadline = minOf(deadline, now() + STREAM_IDLE_TIMEOUT_MS)
                LiveEvent.TurnComplete -> {
                    if (awaitingPostToolContent) {
                        deadline = now() + POST_TOOL_TIMEOUT_MS
                        continue@loop
                    }
                    if (gotResponse) break@loop
                }
                is LiveEvent.GoAway -> idleCloseJob?.cancel()
                is LiveEvent.Closed -> {
                    if (!gotResponse) return null
                    break@loop
                }
                LiveEvent.SetupComplete -> Unit
            }
        }

        audioPlayer.drain()
        val heardText = heard.toString().trim()
        val replyText = reply.toString().trim()
        if (heardText.isNotBlank()) orchestrator.recordTranscript("You", heardText)
        if (replyText.isNotBlank()) orchestrator.recordTranscript("AI DJ", replyText)
        return LiveTurnOutcome(replyText)
    }

    // ---------------------------------------------------------------------------------------
    // Gemini Live session management
    // ---------------------------------------------------------------------------------------

    private suspend fun obtainSession(settings: AppSettings, apiKey: String): GeminiLiveSession? {
        val cached = cachedSession
        val fresh = System.currentTimeMillis() - sessionLastUsedMs < SESSION_REUSE_MS
        if (cached != null && cached.isOpen && fresh && cachedSessionModel == settings.geminiLiveModel) {
            idleCloseJob?.cancel()
            return cached
        }
        closeCachedSession()
        val config = LiveSessionConfig(
            modelId = settings.geminiLiveModel,
            systemInstruction = LivePromptBuilder.buildSystemInstruction(orchestrator.liveDjContext()),
            voiceName = settings.ttsVoiceName,
            tools = DjVoiceTools.declarations,
        )
        return runCatching { liveClient.connect(config, apiKey) }
            .onSuccess {
                cachedSession = it
                cachedSessionModel = settings.geminiLiveModel
                sessionLastUsedMs = System.currentTimeMillis()
            }
            .onFailure { err ->
                if (err is CancellationException) throw err
                orchestrator.updateVoiceStatus(false, true, "Live DJ unavailable (${err.message?.take(50)}); using classic DJ")
            }
            .getOrNull()
    }

    private fun scheduleIdleClose() {
        idleCloseJob?.cancel()
        idleCloseJob = scope.launch {
            delay(SESSION_REUSE_MS)
            closeCachedSession()
        }
    }

    private suspend fun closeCachedSession() {
        val s = cachedSession
        cachedSession = null
        cachedSessionModel = null
        if (s != null) quietly { s.close() }
    }

    /**
     * Quick self-test for Setup: connects with the configured model, asks for a one-line reply and
     * reports the latency. Doesn't touch playback.
     */
    suspend fun testLiveVoice(): String {
        val settings = settingsRepository.currentSettings()
        val apiKey = credentials.getGeminiApiKey()?.takeIf { it.isNotBlank() } ?: return "Add a Gemini API key first."
        val started = System.currentTimeMillis()
        val session = try {
            liveClient.connect(
                LiveSessionConfig(
                    modelId = settings.geminiLiveModel,
                    systemInstruction = "You are a friendly radio DJ. Reply in one short sentence.",
                    voiceName = settings.ttsVoiceName,
                ),
                apiKey,
            )
        } catch (e: Exception) {
            if (e is CancellationException) throw e
            return "Couldn't connect to ${settings.geminiLiveModel}: ${e.message?.take(120)}"
        }
        val connectedMs = System.currentTimeMillis() - started
        return try {
            session.sendText("Say hello to the driver in one short sentence.")
            val firstAudioAt: Long? = withTimeoutOrNull(10_000L) {
                var at: Long? = null
                while (at == null) {
                    val ev = session.events.receiveCatching().getOrNull() ?: break
                    if (ev is LiveEvent.AudioChunk) {
                        audioPlayer.write(ev.pcm, ev.sampleRateHz)
                        at = System.currentTimeMillis()
                    } else if (ev is LiveEvent.Closed) {
                        break
                    }
                }
                at
            }
            if (firstAudioAt == null) {
                "Connected in ${connectedMs} ms, but no audio reply. Try another Live model."
            } else {
                // Play the rest of the greeting
                withTimeoutOrNull(6_000L) {
                    while (true) {
                        val ev = session.events.receiveCatching().getOrNull() ?: break
                        if (ev is LiveEvent.AudioChunk) audioPlayer.write(ev.pcm, ev.sampleRateHz)
                        if (ev is LiveEvent.TurnComplete || ev is LiveEvent.Closed) break
                    }
                }
                audioPlayer.drain()
                "OK: ${settings.geminiLiveModel} connected in ${connectedMs} ms, first audio after ${firstAudioAt - started} ms."
            }
        } finally {
            audioPlayer.release()
            quietly { session.close() }
        }
    }

    // ---------------------------------------------------------------------------------------
    // Helpers
    // ---------------------------------------------------------------------------------------

    /** Speaks a short message with the music paused, then restores whatever was playing. */
    private suspend fun speakOverPausedMusic(message: String) {
        orchestrator.updateVoiceStatus(isListening = false, isThinking = false, banner = message)
        setState(VoiceTurnState.Speaking(message))
        val held = !orchestrator.isVoiceHoldActive
        if (held) orchestrator.beginVoiceHold()
        try {
            val clip = voiceSynthesizer.synthesizeToFile(message)
            if (clip != null) playClip(clip)
        } finally {
            if (held) orchestrator.endVoiceHold()
        }
    }

    private suspend fun playClip(file: File) = withContext(Dispatchers.Main) {
        suspendCancellableCoroutine { cont ->
            val mp = MediaPlayer()
            fun finish() {
                quietly { mp.release() }
                if (cont.isActive) cont.resume(Unit)
            }
            try {
                mp.setAudioAttributes(
                    AudioAttributes.Builder()
                        .setUsage(AudioAttributes.USAGE_MEDIA)
                        .setContentType(AudioAttributes.CONTENT_TYPE_SPEECH)
                        .build(),
                )
                mp.setDataSource(file.absolutePath)
                mp.setOnCompletionListener { finish() }
                mp.setOnErrorListener { _, _, _ -> finish(); true }
                mp.prepare()
                mp.start()
            } catch (_: Exception) {
                finish()
            }
            cont.invokeOnCancellation { quietly { mp.release() } }
        }
        quietly { file.delete() }
    }

    private fun setState(state: VoiceTurnState) {
        _turnState.value = state
    }

    private suspend fun Job.cancelAndJoinSafely() {
        cancel()
        quietly { join() }
    }

    private fun VoiceTriggerSource.label(): String = when (this) {
        VoiceTriggerSource.CAR_BUTTON -> "car button"
        VoiceTriggerSource.PREVIOUS_BUTTON -> "⏮ button"
        VoiceTriggerSource.WAKE_WORD -> "Hey DJ"
        VoiceTriggerSource.NOTIFICATION -> "notification"
        VoiceTriggerSource.PHONE_APP -> "phone"
    }

    private fun now() = System.currentTimeMillis()

    private companion object {
        const val MIN_PREFILLED_BYTES = 16_000 // 0.5 s of 16 kHz PCM16
        const val SESSION_WAIT_MS = 6_000L
        const val FIRST_RESPONSE_TIMEOUT_MS = 4_000L
        const val RETRY_RESPONSE_TIMEOUT_MS = 5_000L
        const val STREAM_IDLE_TIMEOUT_MS = 6_000L
        const val POST_TOOL_TIMEOUT_MS = 8_000L
        const val FALLBACK_TIMEOUT_MS = 25_000L
        const val SESSION_REUSE_MS = 90_000L
        const val MAX_FOLLOW_UPS = 2
    }
}
