package com.aidj.ytm.ui

import android.content.ComponentName
import android.content.Context
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import androidx.media3.session.MediaController
import androidx.media3.session.SessionToken
import com.aidj.ytm.core.database.SavedStationDao
import com.aidj.ytm.core.database.SavedStationEntity
import com.aidj.ytm.core.datastore.SecureCredentialsStore
import com.aidj.ytm.core.datastore.SettingsRepository
import com.aidj.ytm.core.datastore.YtmCredentials
import com.aidj.ytm.core.model.AppSettings
import com.aidj.ytm.core.model.DjPersonaPreset
import com.aidj.ytm.core.model.DjTalkFrequency
import com.aidj.ytm.core.model.MicSourcePreference
import com.aidj.ytm.core.model.PreviousButtonAction
import com.aidj.ytm.core.model.VoiceTriggerSource
import com.aidj.ytm.core.model.WakeWordSensitivity
import com.aidj.ytm.core.model.QuickVibePivot
import com.aidj.ytm.core.model.StationPreset
import com.aidj.ytm.core.model.Track
import com.aidj.ytm.core.model.YtmPlaylist
import com.aidj.ytm.data.gemini.GeminiDirectorClient
import com.aidj.ytm.data.ytm.YouTubeMusicClient
import com.aidj.ytm.playback.AiDjLiveState
import com.aidj.ytm.playback.AiDjMediaLibraryService
import com.aidj.ytm.playback.AiDjOrchestrator
import com.aidj.ytm.playback.voice.DriveModeController
import com.aidj.ytm.playback.voice.DriveModeUiState
import com.aidj.ytm.playback.voice.VoiceTurnCoordinator
import com.aidj.ytm.playback.voice.VoiceTurnState
import com.aidj.ytm.playback.voice.WakeListenerStatus
import com.aidj.ytm.playback.voice.WakeModelState
import com.aidj.ytm.playback.voice.WakeWordModelManager
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.guava.await
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import javax.inject.Inject

data class PlaybackProgress(
    val positionMs: Long = 0L,
    val durationMs: Long = 0L,
) {
    val fraction: Float
        get() = if (durationMs > 0L) (positionMs.toFloat() / durationMs.toFloat()).coerceIn(0f, 1f) else 0f
}

data class CompanionAuxState(
    val isServiceConnected: Boolean = false,
    val searchResults: List<Track> = emptyList(),
    val userPlaylists: List<YtmPlaylist> = emptyList(),
    val isSearching: Boolean = false,
    val geminiTestResult: String? = null,
    val liveTestResult: String? = null,
    val feedbackMessage: String? = null,
)

@HiltViewModel
class MainViewModel @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val credentialsStore: SecureCredentialsStore,
    private val settingsRepository: SettingsRepository,
    private val ytmClient: YouTubeMusicClient,
    private val geminiDirector: GeminiDirectorClient,
    private val orchestrator: AiDjOrchestrator,
    savedStationDao: SavedStationDao,
    private val voiceCoordinator: VoiceTurnCoordinator,
    private val driveModeController: DriveModeController,
    private val wakeModelManager: WakeWordModelManager,
) : ViewModel() {

    val hasGeminiKey: StateFlow<Boolean> = credentialsStore.hasGeminiApiKey
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), false)

    val ytmCredentials: StateFlow<YtmCredentials?> = credentialsStore.ytmCredentials
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), null)

    val settings: StateFlow<AppSettings> = settingsRepository.settings
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), AppSettings())

    val savedStations: StateFlow<List<SavedStationEntity>> = savedStationDao.observeAll()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val liveState: StateFlow<AiDjLiveState> = orchestrator.liveState

    val driveMode: StateFlow<DriveModeUiState> = driveModeController.state
    val voiceTurn: StateFlow<VoiceTurnState> = voiceCoordinator.turnState
    val wakeStatus: StateFlow<WakeListenerStatus> = voiceCoordinator.wakeStatus
    val wakeModelState: StateFlow<WakeModelState> = wakeModelManager.state
    val micLevel: StateFlow<Float> = voiceCoordinator.micLevel

    private val _auxState = MutableStateFlow(CompanionAuxState())
    val auxState: StateFlow<CompanionAuxState> = _auxState.asStateFlow()

    private val _playbackProgress = MutableStateFlow(PlaybackProgress())
    val playbackProgress: StateFlow<PlaybackProgress> = _playbackProgress.asStateFlow()

    private var mediaController: MediaController? = null
    private var pendingPlaybackSearch: String? = null

    init {
        connectToPlaybackService()
        startProgressPolling()
        refreshUserPlaylists()
    }

    private fun startProgressPolling() {
        viewModelScope.launch {
            while (isActive) {
                val c = mediaController
                if (c != null) {
                    val duration = c.duration.takeIf { it > 0L } ?: 0L
                    val position = c.currentPosition.coerceAtLeast(0L)
                    _playbackProgress.value = PlaybackProgress(positionMs = position, durationMs = duration)
                }
                delay(500L)
            }
        }
    }

    private fun connectToPlaybackService() {
        viewModelScope.launch {
            runCatching {
                val token = SessionToken(
                    appContext,
                    ComponentName(appContext, AiDjMediaLibraryService::class.java),
                )
                MediaController.Builder(appContext, token).buildAsync().await()
            }.onSuccess { controller ->
                mediaController = controller
                _auxState.update { it.copy(isServiceConnected = true) }
                pendingPlaybackSearch?.let(orchestrator::playFromSearch)
                pendingPlaybackSearch = null
            }.onFailure { err ->
                _auxState.update {
                    it.copy(feedbackMessage = "Playback service error: ${err.message}")
                }
            }
        }
    }

    // --- Station & Playback Controls ---

    fun startStation(preset: StationPreset) = orchestrator.startStation(preset)

    fun startSavedStation(saved: SavedStationEntity) {
        orchestrator.startStation(
            StationPreset(
                id = saved.id,
                title = saved.title,
                subtitle = saved.subtitle,
                seedPrompt = saved.seedPrompt,
                isPersonalSeed = true,
            ),
        )
    }

    fun deleteSavedStation(id: String) = orchestrator.deleteSavedStation(id)

    fun startLikedSongsRadio() = orchestrator.startFromLikedSongs()

    fun startPlaylistRadio(playlist: YtmPlaylist) =
        orchestrator.startFromYtmPlaylist(playlist.playlistId, playlist.title)

    fun applyQuickPivot(pivot: QuickVibePivot) = orchestrator.applyQuickPivot(pivot)

    fun triggerManualPivot() = orchestrator.triggerManualPivot()

    fun loveCurrentTrack() = orchestrator.loveCurrentTrack()

    fun toggleDjVoice() = orchestrator.toggleDjVoice()

    fun talkToDj() = voiceCoordinator.onTalkTrigger(VoiceTriggerSource.PHONE_APP)

    // --- Drive Mode & hands-free voice ---

    fun startDriveMode() = driveModeController.start()

    fun stopDriveMode() = driveModeController.stop()

    fun downloadWakeModel() {
        viewModelScope.launch {
            if (!wakeModelManager.ensureModel()) {
                _auxState.update { it.copy(feedbackMessage = "Wake-word model download failed. Check your connection.") }
            } else if (driveModeController.isActive) {
                // Restart Drive Mode listeners so the freshly downloaded model is used
                voiceCoordinator.onDriveModeStarted()
            }
        }
    }

    fun deleteWakeModel() = wakeModelManager.deleteModel()

    fun setMicSource(source: MicSourcePreference) {
        viewModelScope.launch { settingsRepository.setMicSource(source) }
    }

    fun setPreviousButtonAction(action: PreviousButtonAction) {
        viewModelScope.launch { settingsRepository.setPreviousButtonAction(action) }
    }

    fun setWakeWordEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setWakeWordEnabled(enabled) }
    }

    fun setWakeWordSensitivity(sensitivity: WakeWordSensitivity) {
        viewModelScope.launch { settingsRepository.setWakeWordSensitivity(sensitivity) }
    }

    fun setLiveVoiceEnabled(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setLiveVoiceEnabled(enabled) }
    }

    fun setLiveModel(modelId: String) {
        val clean = modelId.trim()
        if (clean.isBlank()) return
        viewModelScope.launch {
            settingsRepository.setLiveModel(clean)
            _auxState.update { it.copy(feedbackMessage = "Live DJ model set to $clean.", liveTestResult = null) }
        }
    }

    fun testLiveVoice() {
        viewModelScope.launch {
            _auxState.update { it.copy(liveTestResult = "Connecting to Gemini Live…") }
            val result = runCatching { voiceCoordinator.testLiveVoice() }.getOrElse { "Live test failed: ${it.message}" }
            _auxState.update { it.copy(liveTestResult = result) }
        }
    }

    fun steerWithText(prompt: String) = orchestrator.steerWithText(prompt)

    fun playFromSearch(query: String) {
        if (mediaController == null) {
            pendingPlaybackSearch = query
        } else {
            orchestrator.playFromSearch(query)
        }
    }

    fun saveCurrentVibeAsStation() = orchestrator.saveCurrentVibeAsStation()

    fun playTrack(track: Track) = orchestrator.playSingleTrackImmediately(track)

    fun togglePlayPause() {
        val controller = mediaController ?: return
        if (controller.playWhenReady) controller.pause() else controller.play()
    }

    /** Phone UI ⏮ always means "previous" (the car's ⏮ may be mapped to Talk to DJ). */
    fun skipPrevious() = orchestrator.seekToPreviousDirect()

    fun skipNext() {
        mediaController?.seekToNext()
    }

    fun seekTo(positionMs: Long) {
        val controller = mediaController ?: return
        val clamped = positionMs.coerceAtLeast(0L)
        controller.seekTo(clamped)
        _playbackProgress.update { it.copy(positionMs = clamped) }
    }

    // --- YTM & Gemini Account / Settings ---

    fun saveGeminiApiKey(key: String) {
        viewModelScope.launch {
            credentialsStore.setGeminiApiKey(key)
            _auxState.update {
                it.copy(
                    feedbackMessage = "Gemini API key encrypted & saved.",
                    geminiTestResult = null,
                )
            }
        }
    }

    fun testGeminiConnection() {
        viewModelScope.launch {
            _auxState.update { it.copy(geminiTestResult = "Testing Gemini API...") }
            val key = credentialsStore.getGeminiApiKey()
            val model = settingsRepository.currentSettings().geminiDirectorModel
            if (key.isNullOrBlank()) {
                _auxState.update { it.copy(geminiTestResult = "Enter and save your Gemini API key first.") }
                return@launch
            }
            val ok = geminiDirector.testConnection(key, model)
            _auxState.update {
                it.copy(
                    geminiTestResult = if (ok) {
                        "Connected to Gemini ($model)!"
                    } else {
                        "Connection failed — double-check API key and model ID ($model)."
                    },
                )
            }
        }
    }

    fun onYtmCookiesCaptured(cookieHeader: String) {
        viewModelScope.launch {
            credentialsStore.setYtmCredentials(YtmCredentials(cookie = cookieHeader))
            _auxState.update { it.copy(feedbackMessage = "Connected to YouTube Music.") }
            refreshUserPlaylists()
        }
    }

    fun signOutYtm() {
        viewModelScope.launch {
            credentialsStore.clearYtmCredentials()
            _auxState.update {
                it.copy(
                    userPlaylists = emptyList(),
                    feedbackMessage = "Signed out of YouTube Music.",
                )
            }
        }
    }

    fun refreshUserPlaylists() {
        viewModelScope.launch {
            val playlists = runCatching { ytmClient.getUserPlaylists(limit = 20) }.getOrDefault(emptyList())
            _auxState.update { it.copy(userPlaylists = playlists) }
        }
    }

    fun searchYtm(query: String) {
        if (query.isBlank()) return
        viewModelScope.launch {
            _auxState.update { it.copy(isSearching = true, feedbackMessage = null) }
            runCatching { ytmClient.searchSongs(query.trim(), limit = 10) }
                .onSuccess { tracks ->
                    _auxState.update {
                        it.copy(
                            isSearching = false,
                            searchResults = tracks,
                            feedbackMessage = if (tracks.isEmpty()) "No songs found." else null,
                        )
                    }
                }
                .onFailure { err ->
                    _auxState.update {
                        it.copy(isSearching = false, feedbackMessage = "YTM search failed: ${err.message}")
                    }
                }
        }
    }

    fun selectPersona(preset: DjPersonaPreset) {
        viewModelScope.launch { settingsRepository.setDjPersona(preset) }
    }

    fun selectTalkFrequency(freq: DjTalkFrequency) {
        viewModelScope.launch { settingsRepository.setDjTalkFrequency(freq) }
    }

    fun setSyncLikesToYtm(enabled: Boolean) {
        viewModelScope.launch { settingsRepository.setSyncLikesToYtm(enabled) }
    }

    fun updateModels(directorModel: String, ttsModel: String) {
        viewModelScope.launch {
            settingsRepository.setDirectorModel(directorModel)
            settingsRepository.setTtsModel(ttsModel)
            _auxState.update { it.copy(feedbackMessage = "Updated Gemini models.") }
        }
    }

    override fun onCleared() {
        mediaController?.release()
        mediaController = null
    }
}
