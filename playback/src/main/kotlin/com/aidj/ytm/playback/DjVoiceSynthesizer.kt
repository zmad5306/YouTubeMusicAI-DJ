package com.aidj.ytm.playback

import android.content.Context
import android.os.Bundle
import android.speech.tts.TextToSpeech
import android.speech.tts.UtteranceProgressListener
import com.aidj.ytm.core.datastore.SecureCredentialsStore
import com.aidj.ytm.core.datastore.SettingsRepository
import com.aidj.ytm.data.gemini.GeminiTtsClient
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.suspendCancellableCoroutine
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeoutOrNull
import java.io.File
import java.util.Locale
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.coroutines.resume
import kotlin.time.Duration.Companion.seconds

@Singleton
class DjAudioCache @Inject constructor(
    @ApplicationContext context: Context,
) {
    private val cacheDir: File = File(context.cacheDir, "dj_clips").apply { mkdirs() }

    fun allocateClipFile(prefix: String = "dj"): File {
        evictIfNeeded()
        return File(cacheDir, "${prefix}_${System.currentTimeMillis()}_${UUID.randomUUID().toString().take(8)}.wav")
    }

    fun writeWav(bytes: ByteArray, prefix: String = "dj"): File {
        val file = allocateClipFile(prefix)
        file.writeBytes(bytes)
        return file
    }

    fun deleteClip(path: String) {
        try {
            File(path).delete()
        } catch (_: Exception) {
        }
    }

    fun evictIfNeeded() {
        val files = cacheDir.listFiles()?.sortedBy { it.lastModified() } ?: return
        var totalBytes = files.sumOf { it.length() }
        for (file in files) {
            if (totalBytes <= MAX_CACHE_BYTES) break
            val len = file.length()
            if (file.delete()) {
                totalBytes -= len
            }
        }
    }

    private companion object {
        const val MAX_CACHE_BYTES = 25L * 1024L * 1024L // 25 MB bounded cache
    }
}

/**
 * Synthesizes spoken AI DJ clips using Gemini TTS with automatic fallback to Android's
 * on-device [TextToSpeech] engine if offline, rate-limited, or API key is missing.
 */
@Singleton
class DjVoiceSynthesizer @Inject constructor(
    @ApplicationContext private val context: Context,
    private val geminiTtsClient: GeminiTtsClient,
    private val credentialsStore: SecureCredentialsStore,
    private val settingsRepository: SettingsRepository,
    private val audioCache: DjAudioCache,
) {
    suspend fun synthesizeToFile(
        script: String,
        styleDirective: String? = null,
    ): File? = withContext(Dispatchers.IO) {
        val cleanText = script.trim()
        if (cleanText.isBlank()) return@withContext null

        val settings = settingsRepository.currentSettings()
        val apiKey = credentialsStore.getGeminiApiKey()
        val effectiveStyle = styleDirective?.takeIf { it.isNotBlank() }
            ?: settings.djPersona.ttsStyleDirective

        if (!apiKey.isNullOrBlank()) {
            val geminiWav = withTimeoutOrNull(GEMINI_TTS_TIMEOUT) {
                runCatching {
                    geminiTtsClient.synthesizeToWav(
                        text = cleanText,
                        styleDirective = effectiveStyle,
                        voiceName = settings.ttsVoiceName,
                        apiKey = apiKey,
                        modelId = settings.geminiTtsModel,
                    )
                }.getOrNull()
            }
            if (geminiWav != null && geminiWav.size > 44) {
                return@withContext audioCache.writeWav(geminiWav, prefix = "gemini_dj")
            }
        }

        // Offline / error fallback: Android on-device TextToSpeech -> WAV file
        synthesizeWithAndroidTts(cleanText)
    }

    private suspend fun synthesizeWithAndroidTts(text: String): File? =
        withTimeoutOrNull(ANDROID_TTS_TIMEOUT) {
            suspendCancellableCoroutine { cont ->
                val outFile = audioCache.allocateClipFile(prefix = "local_dj")
                val utteranceId = UUID.randomUUID().toString()
                var ttsRef: TextToSpeech? = null

                fun cleanup() {
                    try {
                        ttsRef?.stop()
                        ttsRef?.shutdown()
                    } catch (_: Exception) {
                    }
                    ttsRef = null
                }

                cont.invokeOnCancellation { cleanup() }

                ttsRef = TextToSpeech(context) { status ->
                    val tts = ttsRef
                    if (status != TextToSpeech.SUCCESS || tts == null) {
                        cleanup()
                        if (cont.isActive) cont.resume(null)
                        return@TextToSpeech
                    }
                    tts.language = Locale.US
                    tts.setSpeechRate(1.04f)
                    tts.setOnUtteranceProgressListener(
                        object : UtteranceProgressListener() {
                            override fun onStart(id: String?) = Unit

                            override fun onDone(id: String?) {
                                if (id == utteranceId) {
                                    cleanup()
                                    if (cont.isActive) {
                                        cont.resume(outFile.takeIf { it.exists() && it.length() > 44 })
                                    }
                                }
                            }

                            @Deprecated("Deprecated in Java")
                            override fun onError(id: String?) {
                                if (id == utteranceId) {
                                    cleanup()
                                    if (cont.isActive) cont.resume(null)
                                }
                            }

                            override fun onError(id: String?, errorCode: Int) {
                                if (id == utteranceId) {
                                    cleanup()
                                    if (cont.isActive) cont.resume(null)
                                }
                            }
                        },
                    )
                    val res = tts.synthesizeToFile(text, Bundle(), outFile, utteranceId)
                    if (res != TextToSpeech.SUCCESS) {
                        cleanup()
                        if (cont.isActive) cont.resume(null)
                    }
                }
            }
        }

    private companion object {
        val GEMINI_TTS_TIMEOUT = 12.seconds
        val ANDROID_TTS_TIMEOUT = 8.seconds
    }
}
