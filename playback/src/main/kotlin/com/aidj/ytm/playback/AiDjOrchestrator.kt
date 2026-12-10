package com.aidj.ytm.playback

import android.content.Context
import android.net.Uri
import android.os.Handler
import android.os.Looper
import androidx.media3.common.MediaItem
import androidx.media3.common.PlaybackException
import androidx.media3.common.Player
import com.aidj.ytm.core.database.ListeningEventDao
import com.aidj.ytm.core.database.ListeningEventEntity
import com.aidj.ytm.core.database.SavedStationDao
import com.aidj.ytm.core.database.SavedStationEntity
import com.aidj.ytm.core.database.SessionCooldownDao
import com.aidj.ytm.core.database.SessionCooldownEntity
import com.aidj.ytm.core.database.TasteSnapshotDao
import com.aidj.ytm.core.database.TasteSnapshotEntity
import com.aidj.ytm.core.datastore.SecureCredentialsStore
import com.aidj.ytm.core.datastore.SettingsRepository
import com.aidj.ytm.core.model.BuiltInCatalog
import com.aidj.ytm.core.model.DjDirective
import com.aidj.ytm.core.model.DjDirectorResponse
import com.aidj.ytm.core.model.QueueItem
import com.aidj.ytm.core.model.QuickVibePivot
import com.aidj.ytm.core.model.SessionMoodState
import com.aidj.ytm.core.model.StationPreset
import com.aidj.ytm.core.model.TasteSnapshot
import com.aidj.ytm.core.model.Track
import com.aidj.ytm.core.model.TrackEndReason
import com.aidj.ytm.core.model.TrackOutcome
import com.aidj.ytm.core.model.VibeProfile
import com.aidj.ytm.data.gemini.DirectorRequest
import com.aidj.ytm.data.gemini.GeminiDirectorClient
import com.aidj.ytm.data.ytm.ResolvedTrack
import com.aidj.ytm.data.ytm.TrackResolver
import com.aidj.ytm.data.ytm.YouTubeMusicClient
import com.aidj.ytm.engine.dj.DjScriptScheduler
import com.aidj.ytm.engine.dj.SessionMoodTracker
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import java.util.UUID
import javax.inject.Inject
import javax.inject.Singleton

data class DjTranscriptEntry(
    val id: String = UUID.randomUUID().toString(),
    val speaker: String, // "AI DJ" or "You"
    val text: String,
    val timestampEpochMs: Long = System.currentTimeMillis(),
)

data class UpNextEntry(
    val mediaId: String,
    val title: String,
    val subtitle: String,
    val isDjBreak: Boolean,
    val artworkUrl: String? = null,
    val isExplicit: Boolean = false,
)

data class AiDjLiveState(
    val stationTitle: String = "My Personal AI DJ",
    val activeVibe: VibeProfile? = null,
    val moodState: SessionMoodState = SessionMoodState.EXPLORING,
    val rollingScore: Double = 0.0,
    val isListeningForVoice: Boolean = false,
    val isThinking: Boolean = false,
    val isPlaying: Boolean = false,
    val nowPlayingTitle: String? = null,
    val nowPlayingArtist: String? = null,
    val nowPlayingArtworkUrl: String? = null,
    val nowPlayingIsDjBreak: Boolean = false,
    val nowPlayingVideoId: String? = null,
    val isCurrentTrackLoved: Boolean = false,
    val djVoiceEnabled: Boolean = true,
    val upNext: List<UpNextEntry> = emptyList(),
    val transcript: List<DjTranscriptEntry> = emptyList(),
    val statusBanner: String? = null,
)

@Singleton
class AiDjOrchestrator @Inject constructor(
    @ApplicationContext private val appContext: Context,
    private val ytmClient: YouTubeMusicClient,
    private val streamUrlCache: YtmStreamUrlCache,
    private val trackResolver: TrackResolver,
    private val geminiDirector: GeminiDirectorClient,
    private val voiceSynthesizer: DjVoiceSynthesizer,
    private val voiceCaptureManager: VoiceCaptureManager,
    private val djAudioCache: DjAudioCache,
    private val moodTracker: SessionMoodTracker,
    private val scriptScheduler: DjScriptScheduler,
    private val credentialsStore: SecureCredentialsStore,
    private val settingsRepository: SettingsRepository,
    private val listeningEventDao: ListeningEventDao,
    private val savedStationDao: SavedStationDao,
    private val cooldownDao: SessionCooldownDao,
    private val tasteSnapshotDao: TasteSnapshotDao,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val mainHandler = Handler(Looper.getMainLooper())
    private val curationMutex = Mutex()
    private val json = Json { ignoreUnknownKeys = true }

    private val djArtworkUri: Uri by lazy {
        ArtworkContentProvider.cardUri(appContext, ArtworkContentProvider.CARD_DJ_BREAK)
    }

    private val _liveState = MutableStateFlow(AiDjLiveState())
    val liveState: StateFlow<AiDjLiveState> = _liveState.asStateFlow()

    @Volatile
    private var attachedPlayer: Player? = null

    @Volatile
    private var onCustomButtonsInvalidated: (() -> Unit)? = null

    @Volatile
    private var onBrowseChildrenChanged: ((parentId: String, itemCount: Int) -> Unit)? = null

    private var activeStationPrompt: String = BuiltInCatalog.defaultStations.first().seedPrompt
    private val recentSessionOutcomes = mutableListOf<TrackOutcome>()
    private val playedVideoIds = LinkedHashSet<String>()
    private val retriedVideoIds = mutableSetOf<String>()

    // Telemetry tracking for the currently playing item
    private var trackedVideoId: String? = null
    private var trackedDjClipPath: String? = null
    private var trackedTitle: String = ""
    private var trackedArtist: String = ""
    private var trackedDurationMs: Long = 0L
    private var trackedAccumulatedListenMs: Long = 0L
    private var trackedLastPlayStartedMs: Long? = null
    private var trackedSeekBacks: Int = 0
    private var trackedExplicitLike: Boolean = false
    private var trackedIsLikedInYtm: Boolean = false
    private var suppressNextTransitionTelemetry: Boolean = false

    private var prefetchJob: Job? = null
    private var likeStatusLookupJob: Job? = null

    init {
        scope.launch {
            settingsRepository.settings.collect { settings ->
                _liveState.update { it.copy(djVoiceEnabled = settings.djVoiceEnabled) }
                onCustomButtonsInvalidated?.invoke()
            }
        }
    }

    fun attachPlayer(
        player: Player,
        onButtonsChanged: () -> Unit,
        onBrowseChanged: (parentId: String, itemCount: Int) -> Unit = { _, _ -> },
    ) {
        attachedPlayer = player
        onCustomButtonsInvalidated = onButtonsChanged
        onBrowseChildrenChanged = onBrowseChanged
        player.addListener(playerListener)
        if (trackedVideoId == null && player.currentMediaItem != null) {
            beginTrackingItem(player.currentMediaItem, player.isPlaying)
        }
        syncPlayerUiState(player)
    }

    fun detachPlayer(player: Player) {
        player.removeListener(playerListener)
        if (attachedPlayer === player) {
            attachedPlayer = null
            onCustomButtonsInvalidated = null
            onBrowseChildrenChanged = null
        }
    }

    fun resumeOrStartDefaultStation() {
        val player = attachedPlayer
        if (player != null && player.mediaItemCount > 0) {
            mainHandler.post {
                player.prepare()
                player.play()
            }
            return
        }
        scope.launch {
            val latestSaved = runCatching { savedStationDao.getAll().firstOrNull() }.getOrNull()
            val preset = latestSaved?.let {
                StationPreset(
                    id = it.id,
                    title = it.title,
                    subtitle = it.subtitle,
                    seedPrompt = it.seedPrompt,
                    isPersonalSeed = true,
                )
            } ?: BuiltInCatalog.defaultStations.first()
            startStation(preset)
        }
    }

    fun startStation(preset: StationPreset) {
        scope.launch {
            activeStationPrompt = preset.seedPrompt
            moodTracker.reset()
            scriptScheduler.reset()
            recentSessionOutcomes.clear()
            cooldownDao.clearAll()

            _liveState.update {
                it.copy(
                    stationTitle = preset.title,
                    moodState = SessionMoodState.EXPLORING,
                    rollingScore = 0.0,
                    statusBanner = "Tuning ${preset.title}...",
                )
            }

            curateAndApply(
                directive = DjDirective.SEED_STATION,
                replaceQueue = true,
                textSteeringPrompt = null,
                audioBytes = null,
            )
        }
    }

    fun startFromLikedSongs() {
        scope.launch {
            activeStationPrompt =
                "Build a radio station anchored directly around the listener's YouTube Music Liked Songs with seamless transitions and great adjacent picks."
            moodTracker.reset()
            scriptScheduler.reset()
            recentSessionOutcomes.clear()
            _liveState.update {
                it.copy(
                    stationTitle = "Liked Songs AI Radio",
                    moodState = SessionMoodState.EXPLORING,
                    statusBanner = "Loading your Liked Songs...",
                )
            }
            curateAndApply(
                directive = DjDirective.SEED_STATION,
                replaceQueue = true,
            )
        }
    }

    fun startFromYtmPlaylist(playlistId: String, playlistTitle: String) {
        scope.launch {
            _liveState.update {
                it.copy(
                    stationTitle = "$playlistTitle Radio",
                    statusBanner = "Seeding from $playlistTitle...",
                )
            }
            val playlistTracks = runCatching { ytmClient.getPlaylistTracks(playlistId, limit = 15) }
                .getOrDefault(emptyList())
            val sampleText = playlistTracks.take(8)
                .joinToString("; ") { "${it.artist} - ${it.title}" }
            activeStationPrompt = if (sampleText.isNotBlank()) {
                "Seed an AI radio station matching the vibe of the playlist '$playlistTitle' (sample tracks: $sampleText)."
            } else {
                "Seed an AI radio station inspired by the playlist '$playlistTitle'."
            }
            moodTracker.reset()
            scriptScheduler.reset()
            curateAndApply(
                directive = DjDirective.SEED_STATION,
                replaceQueue = true,
            )
        }
    }

    fun applyQuickPivot(pivot: QuickVibePivot) {
        steerWithText(pivot.steeringPrompt, userLabel = pivot.title)
    }

    fun triggerManualPivot() {
        scope.launch {
            val eval = moodTracker.onExplicitPivotRequested()
            persistCooldowns(eval.cooldownArtists)
            _liveState.update {
                it.copy(
                    moodState = eval.state,
                    statusBanner = "Switching musical direction...",
                )
            }
            curateAndApply(
                directive = DjDirective.PIVOT_DIRECTION,
                replaceQueue = true,
            )
        }
    }

    fun loveCurrentTrack() {
        val videoId = trackedVideoId ?: _liveState.value.nowPlayingVideoId ?: return
        val alreadyLikedInYtm = trackedIsLikedInYtm
        likeStatusLookupJob?.cancel()
        likeStatusLookupJob = null
        trackedExplicitLike = true
        _liveState.update {
            it.copy(
                isCurrentTrackLoved = true,
                statusBanner = if (alreadyLikedInYtm) {
                    "Locked in — staying on this vibe! (Already liked in YouTube Music)"
                } else {
                    "Locked in — staying on this vibe!"
                },
            )
        }
        onCustomButtonsInvalidated?.invoke()

        scope.launch {
            val outcome = TrackOutcome(
                videoId = videoId,
                title = trackedTitle.ifBlank { _liveState.value.nowPlayingTitle.orEmpty() },
                artist = trackedArtist.ifBlank { _liveState.value.nowPlayingArtist.orEmpty() },
                durationMs = trackedDurationMs,
                listenedMs = computeCurrentListenedMs(),
                seekBackCount = trackedSeekBacks,
                explicitLike = true,
                endReason = TrackEndReason.COMPLETED,
                timestampEpochMs = System.currentTimeMillis(),
            )
            val eval = moodTracker.recordOutcome(outcome)
            _liveState.update {
                it.copy(
                    moodState = eval.state,
                    rollingScore = eval.rollingScore,
                )
            }
            persistOutcome(outcome, eval.rollingScore)

            val settings = settingsRepository.currentSettings()
            if (settings.syncLikesToYtm && !alreadyLikedInYtm) {
                val synced = runCatching { ytmClient.setLikeStatus(videoId, liked = true) }
                    .getOrDefault(false)
                if (synced) {
                    withContext(Dispatchers.Main) {
                        if (trackedVideoId == videoId) {
                            trackedIsLikedInYtm = true
                        }
                    }
                    _liveState.update {
                        it.copy(statusBanner = "Loved! Synced Thumbs-Up to YouTube Music & locked vibe.")
                    }
                }
            }
        }
    }

    fun toggleDjVoice() {
        scope.launch {
            val current = settingsRepository.currentSettings().djVoiceEnabled
            val next = !current
            settingsRepository.setDjVoiceEnabled(next)
            if (!next) {
                removePendingDjBreaksFromQueue()
            }
            _liveState.update {
                it.copy(
                    djVoiceEnabled = next,
                    statusBanner = if (next) "AI DJ voice enabled" else "AI DJ voice muted (smart radio still active)",
                )
            }
            onCustomButtonsInvalidated?.invoke()
        }
    }

    fun steerWithText(prompt: String, userLabel: String? = null) {
        val clean = prompt.trim()
        if (clean.isBlank()) {
            startStation(BuiltInCatalog.defaultStations.first())
            return
        }
        scope.launch {
            appendTranscript("You", userLabel ?: clean)
            _liveState.update { it.copy(statusBanner = "Steering DJ: $clean") }
            curateAndApply(
                directive = DjDirective.VOICE_STEER,
                replaceQueue = true,
                textSteeringPrompt = clean,
            )
        }
    }

    fun handleTalkToDjButton() {
        if (voiceCaptureManager.isCapturing) {
            voiceCaptureManager.requestStopEarly()
            return
        }

        scope.launch {
            val wasPlaying = withContext(Dispatchers.Main) {
                val p = attachedPlayer
                val playing = p?.isPlaying == true
                p?.pause()
                playing
            }

            _liveState.update {
                it.copy(
                    isListeningForVoice = true,
                    statusBanner = "Listening to you...",
                )
            }
            onCustomButtonsInvalidated?.invoke()

            val settings = settingsRepository.currentSettings()
            val result = voiceCaptureManager.captureVoicePrompt(settings.micSource)

            _liveState.update { it.copy(isListeningForVoice = false) }
            onCustomButtonsInvalidated?.invoke()

            when (result) {
                is VoiceCaptureResult.Success -> {
                    appendTranscript("You", "(Voice command • ${result.durationMs / 1000.0}s)")
                    _liveState.update { it.copy(statusBanner = "Thinking...") }
                    curateAndApply(
                        directive = DjDirective.VOICE_STEER,
                        replaceQueue = true,
                        audioBytes = result.wavBytes,
                    )
                }
                is VoiceCaptureResult.EmptySpeech -> {
                    _liveState.update { it.copy(statusBanner = "Didn't catch anything — resuming music.") }
                    if (wasPlaying) {
                        withContext(Dispatchers.Main) { attachedPlayer?.play() }
                    }
                }
                is VoiceCaptureResult.PermissionDenied -> {
                    _liveState.update { it.copy(statusBanner = result.message) }
                    speakQuickNoticeAndResume(result.message, resumePlayback = wasPlaying)
                }
                is VoiceCaptureResult.CaptureFailed -> {
                    _liveState.update { it.copy(statusBanner = result.message) }
                    speakQuickNoticeAndResume(result.message, resumePlayback = wasPlaying)
                }
            }
        }
    }

    fun saveCurrentVibeAsStation(customTitle: String? = null) {
        scope.launch {
            val vibe = _liveState.value.activeVibe
            val title = customTitle?.takeIf { it.isNotBlank() }
                ?: vibe?.summary?.take(36)
                ?: _liveState.value.stationTitle
            val prompt = vibe?.let {
                "Play ${it.summary} (genres: ${it.genres.joinToString(", ")}, energy ${it.energy}/10, tempo ${it.tempoFeel}, era ${it.era})."
            } ?: activeStationPrompt
            val now = System.currentTimeMillis()
            savedStationDao.upsert(
                SavedStationEntity(
                    id = "custom_${UUID.randomUUID().toString().take(8)}",
                    title = title,
                    subtitle = vibe?.genres?.take(3)?.joinToString(" • ").orEmpty().ifBlank { "Saved AI Station" },
                    seedPrompt = prompt,
                    createdAtEpochMs = now,
                    lastPlayedEpochMs = now,
                ),
            )
            val stationCount = BuiltInCatalog.defaultStations.size + savedStationDao.getAll().size
            onBrowseChildrenChanged?.invoke(AiDjMediaLibraryService.TAB_STATIONS, stationCount)
            _liveState.update { it.copy(statusBanner = "Saved station: $title") }
        }
    }

    fun deleteSavedStation(id: String) {
        scope.launch {
            savedStationDao.deleteById(id)
            val stationCount = BuiltInCatalog.defaultStations.size + savedStationDao.getAll().size
            onBrowseChildrenChanged?.invoke(AiDjMediaLibraryService.TAB_STATIONS, stationCount)
        }
    }

    fun playSingleTrackImmediately(track: Track) {
        scope.launch {
            playedVideoIds.add(track.videoId)
            val item = MediaItemMapper.fromTrack(track, context = appContext)
            withContext(Dispatchers.Main) {
                val player = attachedPlayer ?: return@withContext
                suppressNextTransitionTelemetry = true
                player.setMediaItem(item)
                player.prepare()
                player.play()
                syncPlayerUiState(player)
            }
        }
    }

    private suspend fun speakQuickNoticeAndResume(message: String, resumePlayback: Boolean) {
        val settings = settingsRepository.currentSettings()
        if (!settings.djVoiceEnabled) {
            if (resumePlayback) {
                withContext(Dispatchers.Main) { attachedPlayer?.play() }
            }
            return
        }
        val clip = voiceSynthesizer.synthesizeToFile(message)
        if (clip != null) {
            val djItem = MediaItemMapper.fromDjBreak(
                QueueItem.DjBreak(
                    id = "dj_notice_${System.currentTimeMillis()}",
                    script = message,
                    audioFilePath = clip.absolutePath,
                    title = "AI DJ",
                    subtitle = "Voice Notice",
                ),
                artworkUri = djArtworkUri,
            )
            withContext(Dispatchers.Main) {
                val player = attachedPlayer ?: return@withContext
                val insertIdx = player.currentMediaItemIndex.coerceAtLeast(0)
                suppressNextTransitionTelemetry = true
                player.addMediaItem(insertIdx, djItem)
                player.seekTo(insertIdx, 0L)
                player.prepare()
                player.play()
                syncPlayerUiState(player)
            }
        } else if (resumePlayback) {
            withContext(Dispatchers.Main) { attachedPlayer?.play() }
        }
    }

    private suspend fun curateAndApply(
        directive: DjDirective,
        replaceQueue: Boolean,
        textSteeringPrompt: String? = null,
        audioBytes: ByteArray? = null,
    ) = curationMutex.withLock {
        _liveState.update { it.copy(isThinking = true) }
        try {
            val settings = settingsRepository.currentSettings()
            val apiKey = credentialsStore.getGeminiApiKey()
            val taste = loadOrRefreshTasteSnapshot()
            val dbRecentIds = listeningEventDao.getRecentVideoIds(limit = 50)
            val excludeIds = (playedVideoIds + dbRecentIds).toSet()
            val now = System.currentTimeMillis()
            cooldownDao.pruneExpired(now)
            val cooldownArtists = (
                cooldownDao.getActive(now).map { it.value } +
                    moodTracker.activeCooldownArtists
                ).toSet()

            val directorResponse: DjDirectorResponse? = if (!apiKey.isNullOrBlank()) {
                runCatching {
                    geminiDirector.curate(
                        request = DirectorRequest(
                            directive = directive,
                            persona = settings.djPersona,
                            currentVibe = moodTracker.activeVibe,
                            stationPrompt = activeStationPrompt,
                            recentOutcomes = recentSessionOutcomes.takeLast(8),
                            cooldownArtists = cooldownArtists.toList(),
                            tasteSnapshot = taste,
                            textSteeringPrompt = textSteeringPrompt,
                            audioSteeringBytes = audioBytes,
                        ),
                        apiKey = apiKey,
                        modelId = settings.geminiDirectorModel,
                    )
                }.onFailure { err ->
                    _liveState.update {
                        it.copy(statusBanner = "Gemini unavailable (${err.message?.take(60)}); using YTM Radio fallback")
                    }
                }.getOrNull()
            } else {
                _liveState.update {
                    it.copy(statusBanner = "Add your Gemini API key in Setup for AI DJ curation (playing YTM fallback)")
                }
                null
            }

            if (directorResponse != null) {
                if (directive == DjDirective.VOICE_STEER) {
                    moodTracker.onVoiceSteeringApplied(directorResponse.vibeProfile)
                } else {
                    moodTracker.updateActiveVibe(directorResponse.vibeProfile)
                }
            }

            val resolvedTracks: List<ResolvedTrack> = resolveBatchWithFallback(
                directorResponse = directorResponse,
                taste = taste,
                excludeIds = excludeIds,
                cooldownArtists = cooldownArtists,
                textSteeringPrompt = textSteeringPrompt,
            )

            if (resolvedTracks.isEmpty()) {
                _liveState.update {
                    it.copy(statusBanner = "Could not resolve playable tracks from YouTube Music right now.")
                }
                return@withLock
            }

            val shouldSpeak = scriptScheduler.shouldSpeak(
                directive = directive,
                moodState = moodTracker.currentState,
                djVoiceEnabled = settings.djVoiceEnabled,
                talkFrequency = settings.djTalkFrequency,
            )

            val djLine = directorResponse?.djLine?.trim().orEmpty()
            var djMediaItem: MediaItem? = null
            if (shouldSpeak && djLine.isNotBlank()) {
                val clipFile = voiceSynthesizer.synthesizeToFile(
                    script = djLine,
                    styleDirective = directorResponse?.djDeliveryStyle,
                )
                if (clipFile != null) {
                    scriptScheduler.onDjBreakScheduled()
                    appendTranscript("AI DJ", djLine)
                    djMediaItem = MediaItemMapper.fromDjBreak(
                        QueueItem.DjBreak(
                            id = "dj_${System.currentTimeMillis()}",
                            script = djLine,
                            audioFilePath = clipFile.absolutePath,
                            title = "AI DJ • ${settings.djPersona.displayName}",
                            subtitle = directorResponse?.vibeProfile?.summary ?: _liveState.value.stationTitle,
                        ),
                        artworkUri = djArtworkUri,
                    )
                }
            }

            val newMediaItems = buildList {
                val seenTrackIds = mutableSetOf<String>()
                djMediaItem?.let { add(it) }
                resolvedTracks.forEach { resolved ->
                    val item = MediaItemMapper.fromTrack(resolved.track, resolved.reason, context = appContext)
                    if (seenTrackIds.add(item.mediaId)) {
                        add(item)
                    }
                }
            }

            val shouldReplaceNow = replaceQueue &&
                (directive != DjDirective.VOICE_STEER || directorResponse?.replaceCurrentTrack != false)

            withContext(Dispatchers.Main) {
                val player = attachedPlayer ?: return@withContext
                if (shouldReplaceNow) {
                    suppressNextTransitionTelemetry = true
                    player.setMediaItems(newMediaItems, /* resetPosition = */ true)
                    player.prepare()
                    player.play()
                } else if (replaceQueue) {
                    // Replace only the unplayed tail after current song
                    val currentIdx = player.currentMediaItemIndex
                    val currentMediaId = player.currentMediaItem?.mediaId
                    if (currentIdx >= 0 && currentIdx + 1 < player.mediaItemCount) {
                        player.removeMediaItems(currentIdx + 1, player.mediaItemCount)
                    }
                    val filteredItems = newMediaItems.filter { item ->
                        MediaItemMapper.isDjBreak(item) || item.mediaId != currentMediaId
                    }
                    if (filteredItems.isNotEmpty()) {
                        player.addMediaItems(filteredItems)
                    }
                    if (!player.isPlaying) {
                        player.prepare()
                        player.play()
                    }
                } else {
                    val currentIdx = player.currentMediaItemIndex.coerceAtLeast(0)
                    val existingUpcomingIds = buildSet {
                        for (i in currentIdx until player.mediaItemCount) {
                            add(player.getMediaItemAt(i).mediaId)
                        }
                    }
                    val filteredItems = newMediaItems.filter { item ->
                        MediaItemMapper.isDjBreak(item) || item.mediaId !in existingUpcomingIds
                    }
                    if (filteredItems.isNotEmpty()) {
                        player.addMediaItems(filteredItems)
                    }
                }
                syncPlayerUiState(player)
            }

            _liveState.update {
                it.copy(
                    activeVibe = directorResponse?.vibeProfile ?: it.activeVibe,
                    moodState = moodTracker.currentState,
                    statusBanner = directorResponse?.vibeProfile?.summary ?: it.statusBanner,
                )
            }
        } finally {
            _liveState.update { it.copy(isThinking = false) }
        }
    }

    private suspend fun resolveBatchWithFallback(
        directorResponse: DjDirectorResponse?,
        taste: TasteSnapshot,
        excludeIds: Set<String>,
        cooldownArtists: Set<String>,
        textSteeringPrompt: String?,
    ): List<ResolvedTrack> {
        val fromGemini = if (directorResponse != null && directorResponse.candidateTracks.isNotEmpty()) {
            trackResolver.resolveCandidates(
                candidates = directorResponse.candidateTracks,
                excludeVideoIds = excludeIds,
                cooldownArtists = cooldownArtists,
                maxTracks = 5,
            )
        } else {
            emptyList()
        }

        // Blend YTM Watch Radio when LOCKED_IN or when Gemini returned fewer than 3 matches
        val combined = fromGemini.toMutableList()
        if (combined.size < 4) {
            val seedVideoId = trackedVideoId
                ?: taste.likedTracks.firstOrNull()?.videoId
                ?: taste.recentHistory.firstOrNull()?.videoId
            if (seedVideoId != null) {
                val usedIds = excludeIds + combined.map { it.track.videoId }
                val radio = trackResolver.resolveWatchRadioFallback(
                    seedVideoId = seedVideoId,
                    excludeVideoIds = usedIds,
                    cooldownArtists = cooldownArtists,
                    maxTracks = 5 - combined.size,
                )
                combined.addAll(radio)
            }
        }

        if (combined.isEmpty()) {
            val fallbackQuery = textSteeringPrompt?.takeIf { it.isNotBlank() }
                ?: activeStationPrompt.take(40)
            val searched = runCatching { ytmClient.searchSongs(fallbackQuery, limit = 6) }
                .getOrDefault(emptyList())
                .filter { it.videoId !in excludeIds }
            combined.addAll(searched.map { ResolvedTrack(track = it, reason = "YouTube Music search") })
        }

        return combined.take(5)
    }

    private suspend fun loadOrRefreshTasteSnapshot(): TasteSnapshot {
        val cached = tasteSnapshotDao.get()
        val now = System.currentTimeMillis()
        if (cached != null && now - cached.updatedAtEpochMs < TASTE_CACHE_TTL_MS) {
            runCatching { json.decodeFromString(TasteSnapshot.serializer(), cached.jsonPayload) }
                .getOrNull()
                ?.let { return it }
        }

        val liked = runCatching { ytmClient.getLikedSongs(limit = 30) }.getOrDefault(emptyList())
        val history = runCatching { ytmClient.getListeningHistory(limit = 25) }.getOrDefault(emptyList())
        val localTopArtists = listeningEventDao.getTopLikedArtists(limit = 10)
        val ytmArtists = (liked + history)
            .groupingBy { it.artist }
            .eachCount()
            .entries
            .sortedByDescending { it.value }
            .map { it.key }
        val topArtists = (localTopArtists + ytmArtists).distinct().take(15)

        val snapshot = TasteSnapshot(
            likedTracks = liked,
            recentHistory = history,
            topArtists = topArtists,
            updatedAtEpochMs = now,
        )
        try {
            tasteSnapshotDao.upsert(
                TasteSnapshotEntity(
                    id = 1,
                    jsonPayload = json.encodeToString(TasteSnapshot.serializer(), snapshot),
                    updatedAtEpochMs = now,
                ),
            )
        } catch (_: Exception) {
        }
        return snapshot
    }

    private suspend fun persistCooldowns(artists: Set<String>) {
        if (artists.isEmpty()) return
        val expiresAt = System.currentTimeMillis() + COOLDOWN_TTL_MS
        cooldownDao.upsertAll(
            artists.map { artist ->
                SessionCooldownEntity(
                    key = "artist:${artist.lowercase()}",
                    kind = "ARTIST",
                    value = artist,
                    expiresAtEpochMs = expiresAt,
                )
            },
        )
    }

    private suspend fun persistOutcome(outcome: TrackOutcome, score: Double) {
        listeningEventDao.insert(
            ListeningEventEntity(
                videoId = outcome.videoId,
                title = outcome.title,
                artist = outcome.artist,
                durationMs = outcome.durationMs,
                listenedMs = outcome.listenedMs,
                engagementScore = score,
                seekBackCount = outcome.seekBackCount,
                explicitLike = outcome.explicitLike,
                endReason = outcome.endReason.name,
                vibeSummary = moodTracker.activeVibe?.summary.orEmpty(),
                timestampEpochMs = outcome.timestampEpochMs,
            ),
        )
    }

    private suspend fun removePendingDjBreaksFromQueue() {
        withContext(Dispatchers.Main) {
            val player = attachedPlayer ?: return@withContext
            val currentIdx = player.currentMediaItemIndex
            for (i in (player.mediaItemCount - 1) downTo (currentIdx + 1)) {
                val item = player.getMediaItemAt(i)
                if (MediaItemMapper.isDjBreak(item)) {
                    MediaItemMapper.djClipPath(item)?.let { djAudioCache.deleteClip(it) }
                    player.removeMediaItem(i)
                }
            }
            if (currentIdx >= 0 && MediaItemMapper.isDjBreak(player.currentMediaItem)) {
                if (player.hasNextMediaItem()) {
                    suppressNextTransitionTelemetry = true
                    player.seekToNextMediaItem()
                }
            }
            syncPlayerUiState(player)
        }
    }

    private fun appendTranscript(speaker: String, text: String) {
        _liveState.update { state ->
            val updated = (state.transcript + DjTranscriptEntry(speaker = speaker, text = text)).takeLast(20)
            state.copy(transcript = updated)
        }
    }

    private fun computeCurrentListenedMs(): Long {
        val activeDelta = trackedLastPlayStartedMs?.let { (System.currentTimeMillis() - it).coerceAtLeast(0L) } ?: 0L
        return trackedAccumulatedListenMs + activeDelta
    }

    private fun finalizeTrackedSong(reason: TrackEndReason) {
        val videoId = trackedVideoId ?: return
        val listenedMs = computeCurrentListenedMs()
        val outcome = TrackOutcome(
            videoId = videoId,
            title = trackedTitle,
            artist = trackedArtist,
            durationMs = trackedDurationMs,
            listenedMs = listenedMs,
            seekBackCount = trackedSeekBacks,
            explicitLike = trackedExplicitLike,
            endReason = reason,
            timestampEpochMs = System.currentTimeMillis(),
        )
        resetTrackedSong()

        // Skip duplicate recording if user already explicitly loved & recorded this track
        if (outcome.explicitLike && reason == TrackEndReason.COMPLETED) return

        recentSessionOutcomes.add(outcome)
        while (recentSessionOutcomes.size > 20) recentSessionOutcomes.removeAt(0)

        val eval = moodTracker.recordOutcome(outcome)
        _liveState.update {
            it.copy(
                moodState = eval.state,
                rollingScore = eval.rollingScore,
            )
        }

        scope.launch {
            persistOutcome(outcome, moodTracker.scoreOutcome(outcome))
            if (eval.cooldownArtists.isNotEmpty()) {
                persistCooldowns(eval.cooldownArtists)
            }

            when (eval.recommendedDirective) {
                DjDirective.PIVOT_DIRECTION -> {
                    _liveState.update {
                        it.copy(statusBanner = "Sensing skips — heading a new direction!")
                    }
                    curateAndApply(
                        directive = DjDirective.PIVOT_DIRECTION,
                        replaceQueue = true,
                    )
                }
                DjDirective.DRIFT_NUDGE -> {
                    // Gently adjust unplayed queue tail without cutting off the current song
                    curateAndApply(
                        directive = DjDirective.DRIFT_NUDGE,
                        replaceQueue = true,
                    )
                }
                else -> Unit
            }
        }
    }

    private fun cleanupFinishedDjClipIfAny() {
        val finishedClip = trackedDjClipPath ?: return
        trackedDjClipPath = null
        scope.launch { djAudioCache.deleteClip(finishedClip) }
    }

    private fun beginTrackingItem(item: MediaItem?, isPlaying: Boolean) {
        resetTrackedSong()
        if (item == null) return

        if (MediaItemMapper.isDjBreak(item)) {
            trackedDjClipPath = MediaItemMapper.djClipPath(item)
            return
        }

        val vid = MediaItemMapper.videoId(item) ?: return
        playedVideoIds.add(vid)
        scriptScheduler.onMusicTrackPlayed()

        trackedVideoId = vid
        trackedTitle = item.mediaMetadata.title?.toString().orEmpty()
        trackedArtist = item.mediaMetadata.artist?.toString().orEmpty()
        trackedDurationMs = item.mediaMetadata.extras?.getLong(MediaItemMapper.EXTRA_DURATION_MS, 0L) ?: 0L
        trackedLastPlayStartedMs = if (isPlaying) System.currentTimeMillis() else null
        refreshCurrentTrackLikeStatus(vid)
    }

    private fun refreshCurrentTrackLikeStatus(videoId: String) {
        likeStatusLookupJob?.cancel()
        likeStatusLookupJob = scope.launch {
            val likedInYtm = runCatching { ytmClient.isTrackLiked(videoId) }.getOrNull() ?: return@launch
            withContext(Dispatchers.Main) {
                if (trackedVideoId != videoId) return@withContext
                trackedIsLikedInYtm = likedInYtm
                val isLoved = trackedExplicitLike || trackedIsLikedInYtm
                val previousLoved = _liveState.value.isCurrentTrackLoved
                _liveState.update { state ->
                    if (state.nowPlayingVideoId == videoId && !state.nowPlayingIsDjBreak) {
                        state.copy(isCurrentTrackLoved = isLoved)
                    } else {
                        state
                    }
                }
                if (isLoved != previousLoved) {
                    onCustomButtonsInvalidated?.invoke()
                }
            }
        }
    }

    private fun resetTrackedSong() {
        likeStatusLookupJob?.cancel()
        likeStatusLookupJob = null
        trackedVideoId = null
        trackedTitle = ""
        trackedArtist = ""
        trackedDurationMs = 0L
        trackedAccumulatedListenMs = 0L
        trackedLastPlayStartedMs = null
        trackedSeekBacks = 0
        trackedExplicitLike = false
        trackedIsLikedInYtm = false
    }

    private fun maybeScheduleQueuePrefetch(player: Player) {
        val currentIdx = player.currentMediaItemIndex
        if (currentIdx < 0) return
        var remainingMusic = 0
        for (i in (currentIdx + 1) until player.mediaItemCount) {
            if (!MediaItemMapper.isDjBreak(player.getMediaItemAt(i))) {
                remainingMusic += 1
            }
        }
        if (remainingMusic <= 2 && prefetchJob?.isActive != true) {
            val directive = when (moodTracker.currentState) {
                SessionMoodState.LOCKED_IN -> DjDirective.CONTINUE_GROOVE
                SessionMoodState.DRIFTING -> DjDirective.DRIFT_NUDGE
                else -> DjDirective.CONTINUE_GROOVE
            }
            prefetchJob = scope.launch {
                curateAndApply(directive = directive, replaceQueue = false)
            }
        }
    }

    private fun syncPlayerUiState(player: Player) {
        val current = player.currentMediaItem
        val currentIdx = player.currentMediaItemIndex
        val upNextList = buildList {
            if (currentIdx >= 0) {
                for (i in (currentIdx + 1) until player.mediaItemCount) {
                    val item = player.getMediaItemAt(i)
                    add(
                        UpNextEntry(
                            mediaId = item.mediaId,
                            title = item.mediaMetadata.title?.toString().orEmpty(),
                            subtitle = item.mediaMetadata.artist?.toString().orEmpty(),
                            isDjBreak = MediaItemMapper.isDjBreak(item),
                            artworkUrl = MediaItemMapper.displayArtworkUriString(item),
                            isExplicit = MediaItemMapper.isExplicit(item),
                        ),
                    )
                }
            }
        }

        val isDjBreak = MediaItemMapper.isDjBreak(current)
        val previousUpNext = _liveState.value.upNext
        val previousLoved = _liveState.value.isCurrentTrackLoved
        val isLoved = !isDjBreak && (trackedExplicitLike || trackedIsLikedInYtm)
        _liveState.update {
            it.copy(
                isPlaying = player.isPlaying,
                nowPlayingTitle = current?.mediaMetadata?.title?.toString(),
                nowPlayingArtist = current?.mediaMetadata?.artist?.toString(),
                nowPlayingArtworkUrl = MediaItemMapper.displayArtworkUriString(current),
                nowPlayingIsDjBreak = isDjBreak,
                nowPlayingVideoId = MediaItemMapper.videoId(current),
                isCurrentTrackLoved = isLoved,
                upNext = upNextList,
            )
        }
        if (isLoved != previousLoved) {
            onCustomButtonsInvalidated?.invoke()
        }
        if (upNextList != previousUpNext) {
            onBrowseChildrenChanged?.invoke(AiDjMediaLibraryService.TAB_UP_NEXT, upNextList.size)
        }
    }

    private val playerListener = object : Player.Listener {
        override fun onIsPlayingChanged(isPlaying: Boolean) {
            val now = System.currentTimeMillis()
            if (isPlaying) {
                if (trackedVideoId != null && trackedLastPlayStartedMs == null) {
                    trackedLastPlayStartedMs = now
                }
            } else {
                trackedLastPlayStartedMs?.let { started ->
                    trackedAccumulatedListenMs += (now - started).coerceAtLeast(0L)
                }
                trackedLastPlayStartedMs = null
            }
            attachedPlayer?.let { syncPlayerUiState(it) }
        }

        override fun onMediaItemTransition(mediaItem: MediaItem?, reason: Int) {
            val player = attachedPlayer ?: return

            cleanupFinishedDjClipIfAny()

            if (suppressNextTransitionTelemetry) {
                suppressNextTransitionTelemetry = false
                beginTrackingItem(mediaItem, player.isPlaying)
                syncPlayerUiState(player)
                return
            }

            if (trackedVideoId != null) {
                val endReason = when (reason) {
                    Player.MEDIA_ITEM_TRANSITION_REASON_AUTO -> TrackEndReason.COMPLETED
                    Player.MEDIA_ITEM_TRANSITION_REASON_SEEK -> TrackEndReason.SKIPPED_NEXT
                    Player.MEDIA_ITEM_TRANSITION_REASON_REPEAT -> TrackEndReason.REPLAYED
                    else -> TrackEndReason.REPLACED_BY_PIVOT
                }
                finalizeTrackedSong(endReason)
            }

            beginTrackingItem(mediaItem, player.isPlaying)
            syncPlayerUiState(player)
            maybeScheduleQueuePrefetch(player)
        }

        override fun onPositionDiscontinuity(
            oldPosition: Player.PositionInfo,
            newPosition: Player.PositionInfo,
            reason: Int,
        ) {
            if (
                reason == Player.DISCONTINUITY_REASON_SEEK &&
                oldPosition.mediaItemIndex == newPosition.mediaItemIndex &&
                oldPosition.positionMs - newPosition.positionMs > SEEK_BACK_THRESHOLD_MS
            ) {
                trackedSeekBacks += 1
            }
        }

        override fun onPlaybackStateChanged(playbackState: Int) {
            val player = attachedPlayer ?: return
            if (playbackState == Player.STATE_READY && trackedDurationMs <= 0L && player.duration > 0L) {
                trackedDurationMs = player.duration
            }
            if (playbackState == Player.STATE_ENDED && trackedVideoId != null) {
                finalizeTrackedSong(TrackEndReason.COMPLETED)
                maybeScheduleQueuePrefetch(player)
            }
            syncPlayerUiState(player)
        }

        override fun onPlayerError(error: PlaybackException) {
            val player = attachedPlayer ?: return
            val failedItem = player.currentMediaItem
            val failedVideoId = MediaItemMapper.videoId(failedItem)

            if (failedVideoId != null && retriedVideoIds.add(failedVideoId)) {
                // First failure: invalidate possibly-expired stream URL and retry once
                streamUrlCache.invalidate(failedVideoId)
                _liveState.update { it.copy(statusBanner = "Refreshing stream URL...") }
                player.prepare()
                player.play()
                return
            }

            // Second failure (or broken DJ clip): skip cleanly without penalizing mood tracker
            cleanupFinishedDjClipIfAny()
            resetTrackedSong()
            if (player.hasNextMediaItem()) {
                _liveState.update {
                    it.copy(statusBanner = "Skipped unavailable track (${error.errorCodeName})")
                }
                suppressNextTransitionTelemetry = true
                player.seekToNextMediaItem()
                player.prepare()
                player.play()
            } else {
                _liveState.update {
                    it.copy(statusBanner = "Track unavailable — fetching fresh tracks...")
                }
                maybeScheduleQueuePrefetch(player)
            }
        }
    }

    private companion object {
        const val SEEK_BACK_THRESHOLD_MS = 15_000L
        const val TASTE_CACHE_TTL_MS = 30 * 60 * 1_000L
        const val COOLDOWN_TTL_MS = 4 * 60 * 60 * 1_000L
    }
}
