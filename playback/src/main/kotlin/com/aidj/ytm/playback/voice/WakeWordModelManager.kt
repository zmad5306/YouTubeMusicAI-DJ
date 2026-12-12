package com.aidj.ytm.playback.voice

import android.content.Context
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.util.concurrent.TimeUnit
import java.util.zip.ZipInputStream
import javax.inject.Inject
import javax.inject.Singleton

sealed interface WakeModelState {
    data object NotDownloaded : WakeModelState
    data class Downloading(val progress: Float) : WakeModelState
    data object Unpacking : WakeModelState
    data object Ready : WakeModelState
    data class Failed(val message: String) : WakeModelState
}

/**
 * Manages the offline Vosk speech model used for the "Hey DJ" wake word and instant commands.
 *
 * The model (~40 MB) is downloaded once over HTTPS, unpacked into app-private storage and then
 * used fully offline: no audio ever leaves the phone for wake-word detection.
 */
@Singleton
class WakeWordModelManager @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val mutex = Mutex()
    private val http by lazy {
        OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS)
            .readTimeout(60, TimeUnit.SECONDS)
            .build()
    }

    private val modelRoot: File get() = File(context.filesDir, "vosk")
    val modelDir: File get() = File(modelRoot, MODEL_NAME)

    private val _state = MutableStateFlow<WakeModelState>(
        if (isModelPresent()) WakeModelState.Ready else WakeModelState.NotDownloaded,
    )
    val state: StateFlow<WakeModelState> = _state.asStateFlow()

    fun isModelPresent(): Boolean = File(modelDir, "am/final.mdl").isFile && File(modelDir, "conf/model.conf").isFile

    /** Downloads + unpacks the model if needed. Returns true when the model is ready. */
    suspend fun ensureModel(): Boolean = mutex.withLock {
        if (isModelPresent()) {
            _state.value = WakeModelState.Ready
            return@withLock true
        }
        withContext(Dispatchers.IO) {
            val tmpZip = File(context.cacheDir, "$MODEL_NAME.zip.part")
            try {
                _state.value = WakeModelState.Downloading(0f)
                download(tmpZip)
                _state.value = WakeModelState.Unpacking
                val staging = File(modelRoot, "staging").apply { deleteRecursively(); mkdirs() }
                unzip(tmpZip, staging)
                val unpacked = File(staging, MODEL_NAME)
                if (!File(unpacked, "am/final.mdl").isFile) throw IOException("Model archive is missing am/final.mdl")
                modelDir.deleteRecursively()
                if (!unpacked.renameTo(modelDir)) throw IOException("Couldn't move model into place")
                staging.deleteRecursively()
                _state.value = WakeModelState.Ready
                true
            } catch (e: Exception) {
                _state.value = WakeModelState.Failed(e.message ?: "Download failed")
                false
            } finally {
                tmpZip.delete()
            }
        }
    }

    fun deleteModel() {
        modelRoot.deleteRecursively()
        _state.value = WakeModelState.NotDownloaded
    }

    private fun download(target: File) {
        val request = Request.Builder().url(MODEL_URL).build()
        http.newCall(request).execute().use { response ->
            if (!response.isSuccessful) throw IOException("HTTP ${response.code}")
            val body = response.body
            val total = body.contentLength().takeIf { it > 0 } ?: MODEL_SIZE_BYTES
            var read = 0L
            var lastReported = 0f
            body.byteStream().use { input ->
                target.outputStream().use { out ->
                    val buf = ByteArray(64 * 1024)
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        out.write(buf, 0, n)
                        read += n
                        val progress = (read.toFloat() / total).coerceIn(0f, 1f)
                        if (progress - lastReported >= 0.01f) {
                            lastReported = progress
                            _state.value = WakeModelState.Downloading(progress)
                        }
                    }
                }
            }
        }
    }

    private fun unzip(zip: File, destDir: File) {
        val canonicalDest = destDir.canonicalPath + File.separator
        ZipInputStream(zip.inputStream().buffered()).use { zis ->
            while (true) {
                val entry = zis.nextEntry ?: break
                val out = File(destDir, entry.name)
                // Guard against zip-slip
                if (!out.canonicalPath.startsWith(canonicalDest)) throw IOException("Bad zip entry ${entry.name}")
                if (entry.isDirectory) {
                    out.mkdirs()
                } else {
                    out.parentFile?.mkdirs()
                    out.outputStream().use { zis.copyTo(it) }
                }
                zis.closeEntry()
            }
        }
    }

    companion object {
        const val MODEL_NAME = "vosk-model-small-en-us-0.15"
        const val MODEL_URL = "https://alphacephei.com/vosk/models/$MODEL_NAME.zip"
        const val MODEL_SIZE_BYTES = 41_205_931L
    }
}
