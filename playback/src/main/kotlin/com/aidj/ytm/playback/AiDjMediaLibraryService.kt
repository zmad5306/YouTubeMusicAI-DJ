package com.aidj.ytm.playback

import android.os.Bundle
import androidx.annotation.OptIn
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaLibraryService
import androidx.media3.session.MediaSession
import androidx.media3.session.SessionCommand
import androidx.media3.session.SessionResult
import com.aidj.ytm.core.database.SavedStationDao
import com.aidj.ytm.core.datastore.SettingsRepository
import com.aidj.ytm.core.model.PreviousButtonAction
import com.aidj.ytm.core.model.VoiceTriggerSource
import com.aidj.ytm.playback.voice.VoiceTurnCoordinator
import com.aidj.ytm.playback.voice.VoiceTurnState
import com.aidj.ytm.core.model.BuiltInCatalog
import com.aidj.ytm.core.model.StationPreset
import com.aidj.ytm.data.ytm.YouTubeMusicClient
import com.google.common.collect.ImmutableList
import com.google.common.util.concurrent.Futures
import com.google.common.util.concurrent.ListenableFuture
import dagger.hilt.android.AndroidEntryPoint
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.cancel
import kotlinx.coroutines.guava.future
import kotlinx.coroutines.launch
import okhttp3.OkHttpClient
import javax.inject.Inject
import javax.inject.Named

@AndroidEntryPoint
@OptIn(UnstableApi::class)
class AiDjMediaLibraryService : MediaLibraryService() {

    @Inject
    lateinit var ytmClient: YouTubeMusicClient

    @Inject
    lateinit var streamCache: YtmStreamUrlCache

    @Inject
    lateinit var orchestrator: AiDjOrchestrator

    @Inject
    lateinit var savedStationDao: SavedStationDao

    @Inject
    lateinit var voiceCoordinator: VoiceTurnCoordinator

    @Inject
    lateinit var settingsRepository: SettingsRepository

    @Volatile
    private var previousButtonAction: PreviousButtonAction = PreviousButtonAction.TALK_TO_DJ

    private var sessionPlayer: DjSessionPlayer? = null

    @Inject
    @Named("ytmOkHttpClient")
    lateinit var okHttpClient: OkHttpClient

    private val serviceScope = CoroutineScope(SupervisorJob() + Dispatchers.Main.immediate)

    private var player: ExoPlayer? = null
    private var mediaLibrarySession: MediaLibrarySession? = null

    override fun onCreate() {
        super.onCreate()
        val dataSourceFactory = createYtmResolvingDataSourceFactory(
            context = this,
            okHttpClient = okHttpClient,
            streamCache = streamCache,
        )
        val audioAttributes = AudioAttributes.Builder()
            .setUsage(C.USAGE_MEDIA)
            .setContentType(C.AUDIO_CONTENT_TYPE_MUSIC)
            .build()

        val exoPlayer = ExoPlayer.Builder(this)
            .setMediaSourceFactory(DefaultMediaSourceFactory(dataSourceFactory))
            .setAudioAttributes(audioAttributes, /* handleAudioFocus = */ true)
            .setHandleAudioBecomingNoisy(true)
            .build()

        player = exoPlayer
        // The session sees a forwarding player that repurposes ⏮ and shows voice feedback;
        // the orchestrator keeps controlling the real ExoPlayer.
        val forwardingPlayer = DjSessionPlayer(
            player = exoPlayer,
            previousAction = { previousButtonAction },
            isListening = { voiceCoordinator.isListening },
            overlay = { voiceOverlayFor(voiceCoordinator.turnState.value) },
            onStartVoiceTurn = { voiceCoordinator.onTalkTrigger(VoiceTriggerSource.PREVIOUS_BUTTON) },
            onSubmitVoiceTurn = { voiceCoordinator.submitListening() },
        )
        sessionPlayer = forwardingPlayer
        val session = MediaLibrarySession.Builder(this, forwardingPlayer, LibrarySessionCallback())
            .setId(SESSION_ID)
            .setMediaButtonPreferences(buildCustomButtons(djVoiceEnabled = true))
            .build()
        mediaLibrarySession = session

        serviceScope.launch {
            settingsRepository.settings.collect { previousButtonAction = it.previousButtonAction }
        }
        serviceScope.launch {
            voiceCoordinator.turnState.collect { sessionPlayer?.refresh() }
        }

        orchestrator.attachPlayer(
            player = exoPlayer,
            onButtonsChanged = {
                serviceScope.launchOnMain {
                    val enabled = orchestrator.liveState.value.djVoiceEnabled
                    mediaLibrarySession?.setMediaButtonPreferences(buildCustomButtons(enabled))
                }
            },
            onBrowseChanged = { parentId, itemCount ->
                serviceScope.launchOnMain {
                    mediaLibrarySession?.notifyChildrenChanged(parentId, itemCount, null)
                }
            },
        )
    }

    private fun CoroutineScope.launchOnMain(block: () -> Unit) {
        kotlinx.coroutines.CoroutineScope(coroutineContext).run {
            android.os.Handler(android.os.Looper.getMainLooper()).post(block)
        }
    }

    private fun voiceOverlayFor(state: VoiceTurnState): VoiceOverlay? = when (state) {
        VoiceTurnState.Idle -> null
        VoiceTurnState.Listening -> VoiceOverlay("🎙 Listening…", "Speak now • press ⏮ again to send")
        VoiceTurnState.Thinking -> VoiceOverlay("💭 Thinking…", "AI DJ")
        is VoiceTurnState.Speaking -> VoiceOverlay("🎙 AI DJ", state.text.ifBlank { "…" }.take(90))
    }

    private fun buildCustomButtons(djVoiceEnabled: Boolean): List<CommandButton> = listOf(
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setDisplayName("Talk to DJ")
            .setCustomIconResId(R.drawable.ic_dj_mic)
            .setSessionCommand(SessionCommand(ACTION_TALK_TO_DJ, Bundle.EMPTY))
            // Primary car slot next to ⏭ so it's one glance-free tap away
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build(),
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setDisplayName("Jamming / Love")
            .setCustomIconResId(R.drawable.ic_dj_love)
            .setSessionCommand(SessionCommand(ACTION_LOVE_TRACK, Bundle.EMPTY))
            .setSlots(CommandButton.SLOT_BACK_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build(),
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setDisplayName("Switch Direction")
            .setCustomIconResId(R.drawable.ic_dj_pivot)
            .setSessionCommand(SessionCommand(ACTION_PIVOT_VIBE, Bundle.EMPTY))
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build(),
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setDisplayName(if (djVoiceEnabled) "Mute DJ Voice" else "Enable DJ Voice")
            .setCustomIconResId(if (djVoiceEnabled) R.drawable.ic_dj_voice_on else R.drawable.ic_dj_voice_off)
            .setSessionCommand(SessionCommand(ACTION_TOGGLE_DJ_VOICE, Bundle.EMPTY))
            .setSlots(CommandButton.SLOT_OVERFLOW)
            .build(),
    )

    override fun onGetSession(controllerInfo: MediaSession.ControllerInfo): MediaLibrarySession? =
        mediaLibrarySession

    override fun onDestroy() {
        player?.let { orchestrator.detachPlayer(it) }
        mediaLibrarySession?.release()
        sessionPlayer = null
        mediaLibrarySession = null
        player?.release()
        player = null
        serviceScope.cancel()
        super.onDestroy()
    }

    private inner class LibrarySessionCallback : MediaLibrarySession.Callback {

        override fun onConnect(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
        ): MediaSession.ConnectionResult {
            val sessionCommands = MediaSession.ConnectionResult.DEFAULT_SESSION_AND_LIBRARY_COMMANDS
                .buildUpon()
                .add(SessionCommand(ACTION_TALK_TO_DJ, Bundle.EMPTY))
                .add(SessionCommand(ACTION_LOVE_TRACK, Bundle.EMPTY))
                .add(SessionCommand(ACTION_PIVOT_VIBE, Bundle.EMPTY))
                .add(SessionCommand(ACTION_TOGGLE_DJ_VOICE, Bundle.EMPTY))
                .build()
            return MediaSession.ConnectionResult.AcceptedResultBuilder(session, controller)
                .setAvailableSessionCommands(sessionCommands)
                .setMediaButtonPreferences(
                    buildCustomButtons(orchestrator.liveState.value.djVoiceEnabled),
                )
                .build()
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootItem = MediaItem.Builder()
                .setMediaId(ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("YouTube Music AI DJ")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .build(),
                )
                .build()
            // Advertise in-app search so Android Auto shows its search / voice-search affordance.
            val rootExtras = Bundle().apply {
                putBoolean(EXTRA_SEARCH_SUPPORTED, true)
            }
            val rootParams = LibraryParams.Builder()
                .setOffline(params?.isOffline ?: false)
                .setRecent(params?.isRecent ?: false)
                .setSuggested(params?.isSuggested ?: false)
                .setExtras(rootExtras)
                .build()
            return Futures.immediateFuture(LibraryResult.ofItem(rootItem, rootParams))
        }

        override fun onGetChildren(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            parentId: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            serviceScope.future {
                val items: List<MediaItem> = when (parentId) {
                    ROOT_ID -> buildRootTabs()
                    TAB_STATIONS -> buildStationsList()
                    TAB_PIVOTS -> buildQuickPivotsList()
                    TAB_LIBRARY -> buildYtmLibrarySeedsList()
                    TAB_UP_NEXT -> buildUpNextList()
                    else -> emptyList()
                }
                LibraryResult.ofItemList(ImmutableList.copyOf(items), params)
            }

        override fun onAddMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
        ): ListenableFuture<MutableList<MediaItem>> =
            serviceScope.future {
                val first = mediaItems.firstOrNull()
                if (first != null && handleVirtualMediaItemSelection(first)) {
                    // Orchestrator drives queue & playback directly
                    return@future mutableListOf()
                }
                val resolved = mediaItems.mapNotNull { item ->
                    when {
                        item.localConfiguration != null -> item
                        item.mediaId.isNotBlank() -> item.buildUpon()
                            .setUri("${MediaItemMapper.SCHEME_YTM}://${item.mediaId}")
                            .build()
                        else -> null
                    }
                }.toMutableList()
                resolved
            }

        override fun onSetMediaItems(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            mediaItems: MutableList<MediaItem>,
            startIndex: Int,
            startPositionMs: Long,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            serviceScope.future {
                val first = mediaItems.firstOrNull()
                val searchQuery = first?.requestMetadata?.searchQuery
                if (!searchQuery.isNullOrBlank()) {
                    // Search query from Android Auto's in-app search (keyboard or the car's search mic)
                    orchestrator.steerWithText(searchQuery)
                    return@future MediaSession.MediaItemsWithStartPosition(
                        emptyList(),
                        C.INDEX_UNSET,
                        C.TIME_UNSET,
                    )
                }
                if (first != null && handleVirtualMediaItemSelection(first)) {
                    return@future MediaSession.MediaItemsWithStartPosition(
                        emptyList(),
                        C.INDEX_UNSET,
                        C.TIME_UNSET,
                    )
                }
                val resolved = mediaItems.mapNotNull { item ->
                    when {
                        item.localConfiguration != null -> item
                        item.mediaId.isNotBlank() -> item.buildUpon()
                            .setUri("${MediaItemMapper.SCHEME_YTM}://${item.mediaId}")
                            .build()
                        else -> null
                    }
                }
                MediaSession.MediaItemsWithStartPosition(resolved, startIndex, startPositionMs)
            }

        override fun onPlaybackResumption(
            mediaSession: MediaSession,
            controller: MediaSession.ControllerInfo,
            isForPlayback: Boolean,
        ): ListenableFuture<MediaSession.MediaItemsWithStartPosition> =
            serviceScope.future {
                if (isForPlayback) {
                    orchestrator.resumeOrStartDefaultStation()
                }
                val currentPlayer = player
                val currentItems = buildList {
                    if (currentPlayer != null) {
                        for (i in 0 until currentPlayer.mediaItemCount) {
                            add(currentPlayer.getMediaItemAt(i))
                        }
                    }
                }
                val idx = currentPlayer?.currentMediaItemIndex?.takeIf { it in currentItems.indices }
                    ?: C.INDEX_UNSET
                val pos = currentPlayer?.currentPosition?.takeIf { idx != C.INDEX_UNSET } ?: C.TIME_UNSET
                MediaSession.MediaItemsWithStartPosition(currentItems, idx, pos)
            }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> =
            serviceScope.future {
                // Expose 1 synthetic AI DJ steering item + matching YTM tracks for Android Auto search
                val tracks = runCatching { ytmClient.searchSongs(query, limit = 8) }
                    .getOrDefault(emptyList())
                session.notifySearchResultChanged(browser, query, tracks.size + 1, params)
                LibraryResult.ofVoid()
            }

        override fun onGetSearchResult(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            page: Int,
            pageSize: Int,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<ImmutableList<MediaItem>>> =
            serviceScope.future {
                val steerItem = MediaItem.Builder()
                    .setMediaId("$PREFIX_VOICE_STEER$query")
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle("Steer AI DJ: \"$query\"")
                            .setSubtitle("Start or steer your AI radio station")
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                            .build(),
                    )
                    .build()
                val tracks = runCatching { ytmClient.searchSongs(query, limit = pageSize.coerceAtLeast(8)) }
                    .getOrDefault(emptyList())
                    .map { MediaItemMapper.fromTrack(it) }
                LibraryResult.ofItemList(ImmutableList.copyOf(listOf(steerItem) + tracks), params)
            }

        override fun onCustomCommand(
            session: MediaSession,
            controller: MediaSession.ControllerInfo,
            customCommand: SessionCommand,
            args: Bundle,
        ): ListenableFuture<SessionResult> {
            when (customCommand.customAction) {
                ACTION_TALK_TO_DJ -> voiceCoordinator.onTalkTrigger(VoiceTriggerSource.CAR_BUTTON)
                ACTION_LOVE_TRACK -> orchestrator.loveCurrentTrack()
                ACTION_PIVOT_VIBE -> orchestrator.triggerManualPivot()
                ACTION_TOGGLE_DJ_VOICE -> orchestrator.toggleDjVoice()
            }
            return Futures.immediateFuture(SessionResult(SessionResult.RESULT_SUCCESS))
        }

        private suspend fun handleVirtualMediaItemSelection(item: MediaItem): Boolean {
            val id = item.mediaId
            return when {
                id.startsWith(PREFIX_STATION) -> {
                    val stationId = id.removePrefix(PREFIX_STATION)
                    val preset = BuiltInCatalog.defaultStations.firstOrNull { it.id == stationId }
                        ?: savedStationDao.getAll().firstOrNull { it.id == stationId }?.let {
                            StationPreset(
                                id = it.id,
                                title = it.title,
                                subtitle = it.subtitle,
                                seedPrompt = it.seedPrompt,
                                isPersonalSeed = true,
                            )
                        }
                        ?: BuiltInCatalog.defaultStations.first()
                    orchestrator.startStation(preset)
                    true
                }
                id.startsWith(PREFIX_PIVOT) -> {
                    val pivotId = id.removePrefix(PREFIX_PIVOT)
                    val pivot = BuiltInCatalog.quickVibePivots.firstOrNull { it.id == pivotId }
                    if (pivot != null) {
                        orchestrator.applyQuickPivot(pivot)
                    } else {
                        orchestrator.triggerManualPivot()
                    }
                    true
                }
                id == ID_LIKED_SONGS_RADIO -> {
                    orchestrator.startFromLikedSongs()
                    true
                }
                id.startsWith(PREFIX_YTM_PLAYLIST) -> {
                    val playlistId = id.removePrefix(PREFIX_YTM_PLAYLIST)
                    val title = item.mediaMetadata.title?.toString() ?: "Playlist"
                    orchestrator.startFromYtmPlaylist(playlistId, title)
                    true
                }
                id.startsWith(PREFIX_VOICE_STEER) -> {
                    orchestrator.steerWithText(id.removePrefix(PREFIX_VOICE_STEER))
                    true
                }
                else -> false
            }
        }

        private fun buildRootTabs(): List<MediaItem> = listOf(
            browsableTab(TAB_STATIONS, "AI Stations"),
            browsableTab(TAB_PIVOTS, "Quick Vibe Pivots"),
            browsableTab(TAB_LIBRARY, "YTM Library Seeds"),
            browsableTab(TAB_UP_NEXT, "Up Next"),
        )

        private suspend fun buildStationsList(): List<MediaItem> {
            val saved = runCatching { savedStationDao.getAll() }.getOrDefault(emptyList())
            val all = BuiltInCatalog.defaultStations + saved.map {
                StationPreset(it.id, it.title, it.subtitle, it.seedPrompt, isPersonalSeed = true)
            }
            return all.map { station ->
                MediaItem.Builder()
                    .setMediaId("$PREFIX_STATION${station.id}")
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(station.title)
                            .setSubtitle(station.subtitle)
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                            .build(),
                    )
                    .build()
            }
        }

        private fun buildQuickPivotsList(): List<MediaItem> =
            BuiltInCatalog.quickVibePivots.map { pivot ->
                MediaItem.Builder()
                    .setMediaId("$PREFIX_PIVOT${pivot.id}")
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(pivot.title)
                            .setSubtitle(pivot.subtitle)
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                            .build(),
                    )
                    .build()
            }

        private suspend fun buildYtmLibrarySeedsList(): List<MediaItem> {
            val items = mutableListOf(
                MediaItem.Builder()
                    .setMediaId(ID_LIKED_SONGS_RADIO)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle("Liked Songs AI Radio")
                            .setSubtitle("Anchored on your YouTube Music Thumbs-Up tracks")
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                            .build(),
                    )
                    .build(),
            )
            val playlists = runCatching { ytmClient.getUserPlaylists(limit = 20) }.getOrDefault(emptyList())
            playlists.forEach { pl ->
                items.add(
                    MediaItem.Builder()
                        .setMediaId("$PREFIX_YTM_PLAYLIST${pl.playlistId}")
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(pl.title)
                                .setSubtitle(pl.subtitle ?: "Seed AI DJ from playlist")
                                .setIsBrowsable(false)
                                .setIsPlayable(true)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
                                .build(),
                        )
                        .build(),
                )
            }
            return items
        }

        private fun buildUpNextList(): List<MediaItem> =
            orchestrator.liveState.value.upNext.map { entry ->
                MediaItem.Builder()
                    .setMediaId(entry.mediaId)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(if (entry.isDjBreak) "🎙 ${entry.title}" else entry.title)
                            .setSubtitle(entry.subtitle)
                            .setIsBrowsable(false)
                            .setIsPlayable(!entry.isDjBreak)
                            .setMediaType(
                                if (entry.isDjBreak) {
                                    MediaMetadata.MEDIA_TYPE_RADIO_STATION
                                } else {
                                    MediaMetadata.MEDIA_TYPE_MUSIC
                                },
                            )
                            .build(),
                    )
                    .build()
            }

        private fun browsableTab(id: String, title: String): MediaItem =
            MediaItem.Builder()
                .setMediaId(id)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .build(),
                )
                .build()
    }

    companion object {
        const val SESSION_ID = "ai_dj_media_session"
        const val ROOT_ID = "root"
        const val TAB_STATIONS = "tab_stations"
        const val TAB_PIVOTS = "tab_pivots"
        const val TAB_LIBRARY = "tab_library"
        const val TAB_UP_NEXT = "tab_up_next"

        const val PREFIX_STATION = "station:"
        const val PREFIX_PIVOT = "pivot:"
        const val PREFIX_YTM_PLAYLIST = "ytm_playlist:"
        const val PREFIX_VOICE_STEER = "voice_steer:"
        const val ID_LIKED_SONGS_RADIO = "ytm_liked_radio"

        const val EXTRA_SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"

        const val ACTION_TALK_TO_DJ = "com.aidj.ytm.action.TALK_TO_DJ"
        const val ACTION_LOVE_TRACK = "com.aidj.ytm.action.LOVE_TRACK"
        const val ACTION_PIVOT_VIBE = "com.aidj.ytm.action.PIVOT_VIBE"
        const val ACTION_TOGGLE_DJ_VOICE = "com.aidj.ytm.action.TOGGLE_DJ_VOICE"
    }
}
