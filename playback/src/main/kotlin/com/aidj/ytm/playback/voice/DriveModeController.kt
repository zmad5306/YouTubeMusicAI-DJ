package com.aidj.ytm.playback.voice

import android.content.Context
import android.content.Intent
import androidx.core.content.ContextCompat
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import javax.inject.Inject
import javax.inject.Singleton

/** What the voice system is doing right now; drives the car now-playing text and the Drive screen. */
sealed interface VoiceTurnState {
    data object Idle : VoiceTurnState
    data object Listening : VoiceTurnState
    data object Thinking : VoiceTurnState
    data class Speaking(val text: String) : VoiceTurnState
}

data class DriveModeUiState(
    val active: Boolean = false,
    val lastError: String? = null,
)

/**
 * Single source of truth for Drive Mode (the microphone foreground service that lets the
 * app hear you while the phone is locked / Android Auto is in front).
 */
@Singleton
class DriveModeController @Inject constructor(
    @ApplicationContext private val context: Context,
) {
    private val _state = MutableStateFlow(DriveModeUiState())
    val state: StateFlow<DriveModeUiState> = _state.asStateFlow()

    val isActive: Boolean get() = _state.value.active

    /**
     * Starts Drive Mode. Must be called while the app is visible, from a widget / notification
     * PendingIntent, or a launcher shortcut. Android blocks starting a microphone FGS otherwise.
     */
    fun start() {
        val intent = Intent(context, DriveModeService::class.java).setAction(DriveModeService.ACTION_START)
        runCatching { ContextCompat.startForegroundService(context, intent) }
            .onFailure { e -> reportError("Couldn't start Drive Mode: ${e.message}") }
    }

    fun stop() {
        val intent = Intent(context, DriveModeService::class.java).setAction(DriveModeService.ACTION_STOP)
        runCatching { context.startService(intent) }
            .onFailure { markStopped() }
    }

    internal fun markStarted() = _state.update { it.copy(active = true, lastError = null) }

    internal fun markStopped() = _state.update { it.copy(active = false) }

    internal fun reportError(message: String) = _state.update { it.copy(active = false, lastError = message) }
}
