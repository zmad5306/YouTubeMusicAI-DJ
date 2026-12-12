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
import com.aidj.ytm.core.model.DjVoiceAction
import com.aidj.ytm.core.model.DjVoiceActionResult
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
import com.aidj.ytm.data.gemini.LiveDjContext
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
import java.util.concurrent.atomic.AtomicInteger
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
        Uri.parse("android.resource://${appContext.packageName}/${R.drawable.ic_dj_artwork}")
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
    private var suppressNextTransitionTelemetry: Boolean = false

    private var prefetchJob: Job? = null

    // While a voice turn is active the music stays paused; anything that wants to start playback
    // (new curation, play_song, station start) is deferred until the turn ends.
    private val voiceHoldCount = AtomicInteger(0)

    @Volatile
    private var resumeAfterVoiceHold: Boolean = false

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

    fun startStation(preset: StationPreset, allowDjBreak: Boolean = true) {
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
                allowDjBreak = allowDjBreak,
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

    fun triggerManualPivot(allowDjBreak: Boolean = true) {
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
                allowDjBreak = allowDjBreak,
            )
        }
    }

    fun loveCurrentTrack() {
        val videoId = trackedVideoId ?: _liveState.value.nowPlayingVideoId ?: return
        trackedExplicitLike = true
        _liveState.update {
            it.copy(
                isCurrentTrackLoved = true,
                statusBanner = "Locked in — staying on this vibe!",
            )
        }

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
            if (settings.syncLikesToYtm) {
                val synced = runCatching { ytmClient.setLikeStatus(videoId, liked = true) }
                    .getOrDefault(false)
                if (synced) {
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

    // ---------------------------------------------------------------------------------------
    // Voice turn support (used by VoiceTurnCoordinator)
    // ---------------------------------------------------------------------------------------

    /** Pauses music for a voice turn. Returns true if music was playing. */
    suspend fun beginVoiceHold(): Boolean = withContext(Dispatchers.Main) {
        val player = attachedPlayer
        val playing = player?.isPlaying == true || player?.playWhenReady == true
        if (voiceHoldCount.getAndIncrement() == 0) {
            resumeAfterVoiceHold = playing
        } else if (playing) {
            resumeAfterVoiceHold = true
        }
        player?.pause()
        playing
    }

    /** Ends a voice turn hold and resumes music if it was playing (or a tool asked to start it). */
    suspend fun endVoiceHold() = withContext(Dispatchers.Main) {
        if (voiceHoldCount.decrementAndGet() <= 0) {
            voiceHoldCount.set(0)
            val player = attachedPlayer
            if (resumeAfterVoiceHold && player != null && player.mediaItemCount > 0) {
                player.prepare()
                player.play()
            }
            resumeAfterVoiceHold = false
        }
    }

    val isVoiceHoldActive: Boolean get() = voiceHoldCount.get() > 0

    /** Starts playback now, or defers it until the active voice turn ends. Main thread only. */
    private fun playOrDefer(player: Player) {
        if (voiceHoldCount.get() > 0) {
            resumeAfterVoiceHold = true
        } else {
            player.play()
        }
    }

    fun updateVoiceStatus(isListening: Boolean, isThinking: Boolean, banner: String?) {
        _liveState.update {
            it.copy(
                isListeningForVoice = isListening,
                isThinking = isThinking,
                statusBanner = banner ?: it.statusBanner,
            )
        }
    }

    fun recordTranscript(speaker: String, text: String) = appendTranscript(speaker, text)

    /** Snapshot for the Gemini Live system instruction. */
    suspend fun liveDjContext(): LiveDjContext {
        val settings = settingsRepository.currentSettings()
        val state = _liveState.value
        return LiveDjContext(
            persona = settings.djPersona,
            stationTitle = state.stationTitle,
            vibe = state.activeVibe,
            nowPlayingTitle = state.nowPlayingTitle?.takeIf { !state.nowPlayingIsDjBreak },
            nowPlayingArtist = state.nowPlayingArtist,
            upNext = state.upNext.filter { !it.isDjBreak }.map { "${it.title} - ${it.subtitle}" },
            recentConversation = state.transcript.takeLast(8).map { it.speaker to it.text },
        )
    }

    /** Fallback voice path: let the Director model interpret the raw audio and re-curate (with a DJ break). */
    suspend fun steerWithVoiceAudio(wavBytes: ByteArray, durationMs: Long) {
        appendTranscript("You", "(Voice request • ${durationMs / 1000.0}s)")
        _liveState.update { it.copy(statusBanner = "Thinking...") }
        curateAndApply(
            directive = DjDirective.VOICE_STEER,
            replaceQueue = true,
            audioBytes = wavBytes,
        )
    }

    /** Speaks a short notice through the DJ voice (or just resumes when the DJ voice is muted). */
    fun speakNotice(message: String, resumePlayback: Boolean) {
        _liveState.update { it.copy(statusBanner = message) }
        scope.launch { speakQuickNoticeAndResume(message, resumePlayback) }
    }

    /**
     * Executes a voice action from either the offline quick-command parser or a Gemini Live tool call.
     * Returns immediately with a short, speakable result; long work (curation) continues in the background.
     *
     * @param allowDjBreak false when Gemini Live is already talking, to avoid a second spoken DJ break.
     */
    suspend fun executeVoiceAction(action: DjVoiceAction, allowDjBreak: Boolean): DjVoiceActionResult {
        return when (action) {
            is DjVoiceAction.Steer -> {
                val request = action.request.trim()
                if (request.isBlank()) return DjVoiceActionResult(false, "No request given.")
                appendTranscript("You", request)
                _liveState.update { it.copy(statusBanner = "Steering DJ: $request") }
                scope.launch {
                    curateAndApply(
                        directive = DjDirective.VOICE_STEER,
                        replaceQueue = true,
                        textSteeringPrompt = request,
                        allowDjBreak = allowDjBreak,
                        replaceCurrentOverride = action.changeNow,
                    )
                }
                DjVoiceActionResult(true, if (action.changeNow) "Re-tuning the station now." else "Queued up after this song.")
            }
            is DjVoiceAction.PlaySong -> {
                val query = action.query.trim()
                val track = runCatching { ytmClient.searchSongs(query, limit = 3) }.getOrDefault(emptyList()).firstOrNull()
                    ?: return DjVoiceActionResult(false, "Couldn't find '$query' on YouTube Music.")
                appendTranscript("You", "Play $query")
                playSingleTrackImmediately(track, continueStation = true)
                DjVoiceActionResult(
                    true,
                    "Playing ${track.title} by ${track.artist}.",
                    mapOf("title" to track.title, "artist" to track.artist),
                )
            }
            DjVoiceAction.Skip -> {
                val skipped = withContext(Dispatchers.Main) {
                    val player = attachedPlayer ?: return@withContext false
                    if (player.hasNextMediaItem()) {
                        player.seekToNextMediaItem()
                        true
                    } else {
                        false
                    }
                }
                if (!skipped) triggerManualPivot(allowDjBreak)
                DjVoiceActionResult(true, "Skipped.")
            }
            DjVoiceAction.Love -> {
                loveCurrentTrack()
                DjVoiceActionResult(true, "Loved it. I'll stay on this vibe.")
            }
            DjVoiceAction.Dislike -> {
                val artist = trackedArtist.ifBlank { _liveState.value.nowPlayingArtist.orEmpty() }
                if (artist.isNotBlank()) persistCooldowns(setOf(artist))
                withContext(Dispatchers.Main) {
                    val player = attachedPlayer
                    if (player != null && player.hasNextMediaItem()) player.seekToNextMediaItem()
                }
                DjVoiceActionResult(true, "Got it, skipping and steering away from ${artist.ifBlank { "that" }}.")
            }
            DjVoiceAction.SwitchDirection -> {
                triggerManualPivot(allowDjBreak)
                DjVoiceActionResult(true, "Switching it up.")
            }
            DjVoiceAction.Pause -> {
                withContext(Dispatchers.Main) {
                    if (voiceHoldCount.get() > 0) resumeAfterVoiceHold = false else attachedPlayer?.pause()
                }
                DjVoiceActionResult(true, "Paused.")
            }
            DjVoiceAction.Resume -> {
                val hasQueue = withContext(Dispatchers.Main) {
                    val player = attachedPlayer ?: return@withContext false
                    if (player.mediaItemCount == 0) return@withContext false
                    if (voiceHoldCount.get() > 0) {
                        resumeAfterVoiceHold = true
                    } else {
                        player.prepare()
                        player.play()
                    }
                    true
                }
                if (!hasQueue) resumeOrStartDefaultStation()
                DjVoiceActionResult(true, "Music's back on.")
            }
            DjVoiceAction.WhatsPlaying -> {
                val st = _liveState.value
                val title = trackedTitle.ifBlank { st.nowPlayingTitle.orEmpty() }
                val artist = trackedArtist.ifBlank { st.nowPlayingArtist.orEmpty() }
                if (title.isBlank() || st.nowPlayingIsDjBreak && trackedTitle.isBlank()) {
                    DjVoiceActionResult(true, "Nothing is playing right now.", mapOf("station" to st.stationTitle))
                } else {
                    DjVoiceActionResult(
                        true,
                        "This is $title by $artist.",
                        buildMap {
                            put("title", title)
                            put("artist", artist)
                            put("station", st.stationTitle)
                            st.activeVibe?.summary?.let { put("vibe", it) }
                            st.upNext.firstOrNull { !it.isDjBreak }?.let { put("up_next", "${it.title} - ${it.subtitle}") }
                        },
                    )
                }
            }
            is DjVoiceAction.StartStation -> {
                val preset = findStationByName(action.name)
                    ?: StationPreset(
                        id = "voice_${UUID.randomUUID().toString().take(8)}",
                        title = action.name.trim().replaceFirstChar { it.uppercase() }.take(40),
                        subtitle = "Voice station",
                        seedPrompt = "Build a radio station for: ${action.name.trim()}",
                    )
                startStation(preset, allowDjBreak)
                DjVoiceActionResult(true, "Starting ${preset.title}.")
            }
            is DjVoiceAction.SaveStation -> {
                saveCurrentVibeAsStation(action.name)
                DjVoiceActionResult(true, "Saved this vibe as a station.")
            }
            is DjVoiceAction.SetDjVoice -> {
                settingsRepository.setDjVoiceEnabled(action.enabled)
                if (!action.enabled) removePendingDjBreaksFromQueue()
                _liveState.update { it.copy(djVoiceEnabled = action.enabled) }
                onCustomButtonsInvalidated?.invoke()
                DjVoiceActionResult(true, if (action.enabled) "DJ voice on." else "DJ breaks muted. Just say Hey DJ if you need me.")
            }
            is DjVoiceAction.SetTalkFrequency -> {
                settingsRepository.setDjTalkFrequency(action.frequency)
                DjVoiceActionResult(true, "Talk frequency set to ${action.frequency.name.lowercase()}.")
            }
            is DjVoiceAction.Unknown -> DjVoiceActionResult(false, "Unknown action ${action.name}.")
        }
    }

    private suspend fun findStationByName(name: String): StationPreset? {
        val needle = name.trim().lowercase()
        if (needle.isBlank()) return null
        val saved = runCatching { savedStationDao.getAll() }.getOrDefault(emptyList()).map {
            StationPreset(id = it.id, title = it.title, subtitle = it.subtitle, seedPrompt = it.seedPrompt, isPersonalSeed = true)
        }
        val all = saved + BuiltInCatalog.defaultStations
        return all.firstOrNull { it.title.lowercase() == needle }
            ?: all.firstOrNull { it.title.lowercase().contains(needle) || needle.contains(it.title.lowercase()) }
    }

    /** Real previous-track behaviour for the phone UI, bypassing the car ⏮ → Talk to DJ mapping. */
    fun seekToPreviousDirect() {
        mainHandler.post { attachedPlayer?.seekToPrevious() }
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

    fun playSingleTrackImmediately(track: Track, continueStation: Boolean = false) {
        scope.launch {
            playedVideoIds.add(track.videoId)
            val item = MediaItemMapper.fromTrack(track)
            withContext(Dispatchers.Main) {
                val player = attachedPlayer ?: return@withContext
                suppressNextTransitionTelemetry = true
                player.setMediaItem(item)
                player.prepare()
                playOrDefer(player)
                syncPlayerUiState(player)
            }
            if (continueStation) {
                // Keep the radio going after the requested song
                curateAndApply(directive = DjDirective.CONTINUE_GROOVE, replaceQueue = false, allowDjBreak = false)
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
        allowDjBreak: Boolean = true,
        replaceCurrentOverride: Boolean? = null,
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

            val shouldSpeak = allowDjBreak && scriptScheduler.shouldSpeak(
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
                djMediaItem?.let { add(it) }
                resolvedTracks.forEach { resolved ->
                    add(MediaItemMapper.fromTrack(resolved.track, resolved.reason))
                }
            }

            val shouldReplaceNow = replaceQueue && when {
                replaceCurrentOverride != null -> replaceCurrentOverride
                directive == DjDirective.VOICE_STEER -> directorResponse?.replaceCurrentTrack != false
                else -> true
            }

            withContext(Dispatchers.Main) {
                val player = attachedPlayer ?: return@withContext
                if (shouldReplaceNow) {
                    suppressNextTransitionTelemetry = true
                    player.setMediaItems(newMediaItems, /* resetPosition = */ true)
                    player.prepare()
                    playOrDefer(player)
                } else if (replaceQueue) {
                    // Replace only the unplayed tail after current song
                    val currentIdx = player.currentMediaItemIndex
                    if (currentIdx >= 0 && currentIdx + 1 < player.mediaItemCount) {
                        player.removeMediaItems(currentIdx + 1, player.mediaItemCount)
                    }
                    player.addMediaItems(newMediaItems)
                    if (!player.isPlaying) {
                        player.prepare()
                        playOrDefer(player)
                    }
                } else {
                    player.addMediaItems(newMediaItems)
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
    }

    private fun resetTrackedSong() {
        trackedVideoId = null
        trackedTitle = ""
        trackedArtist = ""
        trackedDurationMs = 0L
        trackedAccumulatedListenMs = 0L
        trackedLastPlayStartedMs = null
        trackedSeekBacks = 0
        trackedExplicitLike = false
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
                        ),
                    )
                }
            }
        }

        val isDjBreak = MediaItemMapper.isDjBreak(current)
        val previousUpNext = _liveState.value.upNext
        _liveState.update {
            it.copy(
                isPlaying = player.isPlaying,
                nowPlayingTitle = current?.mediaMetadata?.title?.toString(),
                nowPlayingArtist = current?.mediaMetadata?.artist?.toString(),
                nowPlayingArtworkUrl = current?.mediaMetadata?.artworkUri?.toString(),
                nowPlayingIsDjBreak = isDjBreak,
                nowPlayingVideoId = MediaItemMapper.videoId(current),
                isCurrentTrackLoved = trackedExplicitLike,
                upNext = upNextList,
            )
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
