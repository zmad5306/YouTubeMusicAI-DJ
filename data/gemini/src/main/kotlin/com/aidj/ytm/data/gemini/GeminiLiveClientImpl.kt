package com.aidj.ytm.data.gemini

import io.ktor.client.HttpClient
import io.ktor.client.plugins.websocket.DefaultClientWebSocketSession
import io.ktor.client.plugins.websocket.webSocketSession
import io.ktor.client.request.header
import io.ktor.websocket.CloseReason
import io.ktor.websocket.Frame
import io.ktor.websocket.close
import io.ktor.websocket.readBytes
import io.ktor.websocket.readReason
import io.ktor.websocket.readText
import kotlinx.coroutines.CompletableDeferred
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.channels.ReceiveChannel
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeout
import kotlinx.serialization.json.JsonObject
import javax.inject.Inject
import javax.inject.Named
import javax.inject.Singleton

/**
 * Gemini Live client over raw WebSockets (v1beta `BidiGenerateContent`).
 * The injected [HttpClient] must have the Ktor `WebSockets` plugin installed.
 */
@Singleton
class GeminiLiveClientImpl @Inject constructor(
    @Named("geminiLiveHttpClient") private val httpClient: HttpClient,
) : GeminiLiveClient {

    override suspend fun connect(config: LiveSessionConfig, apiKey: String): GeminiLiveSession {
        require(apiKey.isNotBlank()) { "Gemini API key is required" }
        val ws = httpClient.webSocketSession(LIVE_URL) {
            header("x-goog-api-key", apiKey)
        }
        val session = KtorGeminiLiveSession(ws)
        try {
            session.sendJson(LiveProtocol.buildSetup(config))
            withTimeout(SETUP_TIMEOUT_MS) { session.awaitSetup() }
        } catch (t: Throwable) {
            session.close()
            throw t
        }
        return session
    }

    companion object {
        const val LIVE_URL =
            "wss://generativelanguage.googleapis.com/ws/google.ai.generativelanguage.v1beta.GenerativeService.BidiGenerateContent"
        const val SETUP_TIMEOUT_MS = 8_000L
    }
}

private class KtorGeminiLiveSession(
    private val ws: DefaultClientWebSocketSession,
) : GeminiLiveSession {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val sendMutex = Mutex()
    private val setupDone = CompletableDeferred<Unit>()
    private val channel = Channel<LiveEvent>(Channel.UNLIMITED)

    @Volatile
    private var open = true

    override val events: ReceiveChannel<LiveEvent> = channel
    override val isOpen: Boolean get() = open

    init {
        scope.launch {
            var closeCode: Short? = null
            var closeMessage: String? = null
            try {
                for (frame in ws.incoming) {
                    val text = when (frame) {
                        is Frame.Text -> frame.readText()
                        is Frame.Binary -> frame.readBytes().decodeToString()
                        is Frame.Close -> {
                            val reason = frame.readReason()
                            closeCode = reason?.code
                            closeMessage = reason?.message
                            null
                        }
                        else -> null
                    } ?: continue
                    LiveProtocol.parseServerMessage(text).forEach { event ->
                        if (event is LiveEvent.SetupComplete) setupDone.complete(Unit)
                        channel.trySend(event)
                    }
                }
                if (closeCode == null) {
                    val reason = runCatching { ws.closeReason.await() }.getOrNull()
                    closeCode = reason?.code
                    closeMessage = reason?.message
                }
            } catch (t: Throwable) {
                closeMessage = closeMessage ?: t.message
            } finally {
                open = false
                val err = IllegalStateException("Live session closed (${closeCode ?: "?"}): ${closeMessage.orEmpty().take(160)}")
                setupDone.completeExceptionally(err)
                channel.trySend(LiveEvent.Closed(closeCode, closeMessage))
                channel.close()
            }
        }
    }

    suspend fun awaitSetup() = setupDone.await()

    suspend fun sendJson(message: JsonObject) {
        sendMutex.withLock { ws.send(Frame.Text(message.toString())) }
    }

    override suspend fun sendRealtimeAudioTurn(pcm16kMono: ByteArray) {
        sendMutex.withLock {
            LiveProtocol.buildRealtimeAudioTurn(pcm16kMono).forEach { msg ->
                ws.send(Frame.Text(msg.toString()))
            }
        }
    }

    override suspend fun sendClientContentAudioTurn(pcm16kMono: ByteArray) {
        sendJson(LiveProtocol.buildClientContentAudioTurn(pcm16kMono))
    }

    override suspend fun sendText(text: String) {
        sendJson(LiveProtocol.buildClientText(text))
    }

    override suspend fun sendToolResponses(responses: List<LiveToolResponse>) {
        if (responses.isEmpty()) return
        sendJson(LiveProtocol.buildToolResponse(responses))
    }

    override suspend fun close() {
        if (open) {
            try {
                ws.close(CloseReason(CloseReason.Codes.NORMAL, "client done"))
            } catch (_: Exception) {
                // Socket already gone
            }
        }
        open = false
        scope.cancel()
        channel.close()
    }
}
