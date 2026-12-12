package com.aidj.ytm.playback

import android.app.PendingIntent
import android.app.SearchManager
import android.content.Intent
import android.os.BadParcelableException
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Log
import android.view.KeyEvent
import androidx.annotation.DrawableRes
import androidx.annotation.OptIn
import androidx.core.content.IntentCompat
import androidx.media3.common.AudioAttributes
import androidx.media3.common.C
import androidx.media3.common.MediaItem
import androidx.media3.common.MediaMetadata
import androidx.media3.common.Player
import androidx.media3.common.util.UnstableApi
import androidx.media3.exoplayer.DefaultLoadControl
import androidx.media3.exoplayer.ExoPlayer
import androidx.media3.exoplayer.source.DefaultMediaSourceFactory
import androidx.media3.session.CommandButton
import androidx.media3.session.LibraryResult
import androidx.media3.session.MediaConstants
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

        // Avoid playing a few seconds at a time when the audio stream can't keep up.
        val loadControl = DefaultLoadControl.Builder()
            .setBufferDurationsMsForStreaming(
                /* minBufferMs = */ 30_000,
                /* maxBufferMs = */ 60_000,
                /* bufferForPlaybackMs = */ 3_000,
                /* bufferForPlaybackAfterRebufferMs = */ 6_000,
            )
            .build()
        val exoPlayer = ExoPlayer.Builder(this)
            .setLoadControl(loadControl)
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
        val sessionExtras = Bundle().apply {
            putBoolean(MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_NEXT, true)
            putBoolean(MediaConstants.EXTRAS_KEY_SLOT_RESERVATION_SEEK_TO_PREV, true)
        }
        val sessionBuilder = MediaLibrarySession.Builder(this, forwardingPlayer, LibrarySessionCallback())
            .setId(SESSION_ID)
            .setExtras(sessionExtras)
            // Gemini briefly takes audio focus while listening. Keep Pause available until
            // a real pause command clears the user's intent to play.
            .setShowPlayButtonIfPlaybackIsSuppressed(false)
            .setMediaButtonPreferences(currentCustomButtons())
        buildSessionActivityPendingIntent()?.let(sessionBuilder::setSessionActivity)
        val session = sessionBuilder.build()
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
                postOnMain {
                    mediaLibrarySession?.setMediaButtonPreferences(currentCustomButtons())
                }
            },
            onBrowseChanged = { parentId, itemCount ->
                postOnMain {
                    mediaLibrarySession?.notifyChildrenChanged(parentId, itemCount, null)
                }
            },
        )
    }

    private fun postOnMain(block: () -> Unit) {
        Handler(Looper.getMainLooper()).post(block)
    }

    private fun voiceOverlayFor(state: VoiceTurnState): VoiceOverlay? = when (state) {
        VoiceTurnState.Idle -> null
        VoiceTurnState.Listening -> VoiceOverlay("🎙 Listening…", "Speak now • press ⏮ again to send")
        VoiceTurnState.Thinking -> VoiceOverlay("💭 Thinking…", "AI DJ")
        is VoiceTurnState.Speaking -> VoiceOverlay("🎙 AI DJ", state.text.ifBlank { "…" }.take(90))
    }

    private fun buildSessionActivityPendingIntent(): PendingIntent? {
        val launchIntent = packageManager.getLaunchIntentForPackage(packageName)?.apply {
            addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP or Intent.FLAG_ACTIVITY_CLEAR_TOP)
        } ?: return null
        return PendingIntent.getActivity(
            this,
            0,
            launchIntent,
            PendingIntent.FLAG_UPDATE_CURRENT or PendingIntent.FLAG_IMMUTABLE,
        )
    }

    private fun currentCustomButtons(): List<CommandButton> {
        val state = orchestrator.liveState.value
        return buildCustomButtons(
            djVoiceEnabled = state.djVoiceEnabled,
            isCurrentTrackLoved = state.isCurrentTrackLoved,
        )
    }

    private fun buildCustomButtons(
        djVoiceEnabled: Boolean,
        isCurrentTrackLoved: Boolean,
    ): List<CommandButton> = listOf(
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setDisplayName("Talk to DJ")
            .setCustomIconResId(R.drawable.ic_dj_mic)
            .setSessionCommand(SessionCommand(ACTION_TALK_TO_DJ, Bundle.EMPTY))
            // Primary car slot next to ⏭ so it's one glance-free tap away
            .setSlots(CommandButton.SLOT_FORWARD_SECONDARY, CommandButton.SLOT_OVERFLOW)
            .build(),
        CommandButton.Builder(CommandButton.ICON_UNDEFINED)
            .setDisplayName(if (isCurrentTrackLoved) "Loved" else "Like Track")
            .setCustomIconResId(if (isCurrentTrackLoved) R.drawable.ic_dj_love else R.drawable.ic_dj_love_outline)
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
        override fun onMediaButtonEvent(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            intent: Intent,
        ): Boolean {
            val key = IntentCompat.getParcelableExtra(intent, Intent.EXTRA_KEY_EVENT, KeyEvent::class.java)
            if (key?.action == KeyEvent.ACTION_DOWN && key.keyCode in setOf(
                    KeyEvent.KEYCODE_MEDIA_PLAY,
                    KeyEvent.KEYCODE_MEDIA_PAUSE,
                    KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE,
                )
            ) {
                Log.d("AiDjMediaControl", "${KeyEvent.keyCodeToString(key.keyCode)} from ${controllerInfo.packageName}")
            }
            return false // Media3 handles the key.
        }

        override fun onPlayerInteractionFinished(
            session: MediaSession,
            controllerInfo: MediaSession.ControllerInfo,
            playerCommands: Player.Commands,
        ) {
            if (playerCommands.contains(Player.COMMAND_PLAY_PAUSE)) {
                Log.d("AiDjMediaControl", "playWhenReady=${session.player.playWhenReady} after ${controllerInfo.packageName}")
            }
        }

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
                .setMediaButtonPreferences(currentCustomButtons())
                .build()
        }

        override fun onGetLibraryRoot(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<MediaItem>> {
            val rootExtras = Bundle().apply {
                params?.extras?.let { putAll(it) }
                putBoolean(EXTRA_SEARCH_SUPPORTED, true)
                putInt(
                    MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE,
                    MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                )
                putInt(
                    MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE,
                    MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
                )
            }
            val rootParams = LibraryParams.Builder()
                .setExtras(rootExtras)
                .setOffline(params?.isOffline ?: false)
                .setRecent(params?.isRecent ?: false)
                .setSuggested(params?.isSuggested ?: false)
                .build()

            val rootItem = MediaItem.Builder()
                .setMediaId(ROOT_ID)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle("YT Music AI DJ")
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .build(),
                )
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
                val searchQuery = first?.let { item ->
                    val extras = item.requestMetadata.extras
                    resolveMediaSearchQuery(
                        searchQuery = item.requestMetadata.searchQuery,
                        mediaId = item.mediaId,
                        extraLookup = { key ->
                            try {
                                extras?.getString(key)
                            } catch (_: BadParcelableException) {
                                null
                            }
                        },
                    )
                }
                if (searchQuery != null) {
                    Log.d("AiDjMediaControl", "Playback search via media session from ${controller.packageName}")
                    if (searchQuery.isBlank()) {
                        val current = currentQueue()
                        if (current.mediaItems.isNotEmpty()) return@future current
                    }
                    val items = orchestrator.resolvePlaybackSearch(searchQuery)
                    check(items.isNotEmpty()) { "No playable results for media search" }
                    return@future MediaSession.MediaItemsWithStartPosition(items, 0, C.TIME_UNSET)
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
                currentQueue()
            }

        private fun currentQueue(): MediaSession.MediaItemsWithStartPosition {
            val currentPlayer = player
            val items = currentPlayer?.let { p -> List(p.mediaItemCount) { p.getMediaItemAt(it) } }.orEmpty()
            val index = currentPlayer?.currentMediaItemIndex?.takeIf { it in items.indices }
                ?: C.INDEX_UNSET
            val position = currentPlayer?.currentPosition?.takeIf { index != C.INDEX_UNSET }
                ?: C.TIME_UNSET
            return MediaSession.MediaItemsWithStartPosition(items, index, position)
        }

        override fun onSearch(
            session: MediaLibrarySession,
            browser: MediaSession.ControllerInfo,
            query: String,
            params: LibraryParams?,
        ): ListenableFuture<LibraryResult<Void>> =
            serviceScope.future {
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
                            .setArtworkUri(
                                ArtworkContentProvider.cardUri(
                                    this@AiDjMediaLibraryService,
                                    ArtworkContentProvider.CARD_VOICE_STEER,
                                ),
                            )
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                            .setExtras(groupExtras("AI DJ Voice Steer"))
                            .build(),
                    )
                    .build()
                val tracks = runCatching { ytmClient.searchSongs(query, limit = pageSize.coerceAtLeast(8)) }
                    .getOrDefault(emptyList())
                    .map { track ->
                        val base = MediaItemMapper.fromTrack(track, context = this@AiDjMediaLibraryService)
                        val mergedExtras = Bundle().apply {
                            base.mediaMetadata.extras?.let { putAll(it) }
                            putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, "Songs")
                        }
                        base.buildUpon()
                            .setMediaMetadata(
                                base.mediaMetadata.buildUpon().setExtras(mergedExtras).build(),
                            )
                            .build()
                    }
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
            browsableTab(
                id = TAB_STATIONS,
                title = "Home",
                iconRes = R.drawable.ic_tab_home,
                playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            ),
            browsableTab(
                id = TAB_PIVOTS,
                title = "Vibes",
                iconRes = R.drawable.ic_tab_vibes,
                playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            ),
            browsableTab(
                id = TAB_LIBRARY,
                title = "Library",
                iconRes = R.drawable.ic_tab_library,
                playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
            ),
            browsableTab(
                id = TAB_UP_NEXT,
                title = "Up Next",
                iconRes = R.drawable.ic_tab_queue,
                playableStyle = MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_LIST_ITEM,
            ),
        )

        private suspend fun buildStationsList(): List<MediaItem> {
            val ctx = this@AiDjMediaLibraryService
            val items = mutableListOf<MediaItem>()

            BuiltInCatalog.defaultStations.forEach { station ->
                val cardKey = ArtworkContentProvider.cardKeyForStation(station.id)
                items.add(
                    MediaItem.Builder()
                        .setMediaId("$PREFIX_STATION${station.id}")
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(station.title)
                                .setSubtitle(station.subtitle)
                                .setArtworkUri(ArtworkContentProvider.cardUri(ctx, cardKey))
                                .setIsBrowsable(false)
                                .setIsPlayable(true)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                                .setExtras(groupExtras("AI Radio Stations"))
                                .build(),
                        )
                        .build(),
                )
            }

            val saved = runCatching { savedStationDao.getAll() }.getOrDefault(emptyList())
            saved.forEach { station ->
                val cardKey = ArtworkContentProvider.cardKeyForStation(station.id, isPersonalSaved = true)
                items.add(
                    MediaItem.Builder()
                        .setMediaId("$PREFIX_STATION${station.id}")
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(station.title)
                                .setSubtitle(station.subtitle)
                                .setArtworkUri(ArtworkContentProvider.cardUri(ctx, cardKey))
                                .setIsBrowsable(false)
                                .setIsPlayable(true)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                                .setExtras(groupExtras("Your Saved Vibes"))
                                .build(),
                        )
                        .build(),
                )
            }

            return items
        }

        private fun buildQuickPivotsList(): List<MediaItem> {
            val ctx = this@AiDjMediaLibraryService
            return BuiltInCatalog.quickVibePivots.map { pivot ->
                val cardKey = ArtworkContentProvider.cardKeyForPivot(pivot.id)
                MediaItem.Builder()
                    .setMediaId("$PREFIX_PIVOT${pivot.id}")
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(pivot.title)
                            .setSubtitle(pivot.subtitle)
                            .setArtworkUri(ArtworkContentProvider.cardUri(ctx, cardKey))
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                            .setExtras(groupExtras("Shift the Mood"))
                            .build(),
                    )
                    .build()
            }
        }

        private suspend fun buildYtmLibrarySeedsList(): List<MediaItem> {
            val ctx = this@AiDjMediaLibraryService
            val items = mutableListOf(
                MediaItem.Builder()
                    .setMediaId(ID_LIKED_SONGS_RADIO)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle("Liked Songs AI Radio")
                            .setSubtitle("Your YouTube Music Likes & smart blends")
                            .setArtworkUri(
                                ArtworkContentProvider.cardUri(ctx, ArtworkContentProvider.CARD_LIKED_SONGS),
                            )
                            .setIsBrowsable(false)
                            .setIsPlayable(true)
                            .setMediaType(MediaMetadata.MEDIA_TYPE_RADIO_STATION)
                            .setExtras(groupExtras("Your Mixes"))
                            .build(),
                    )
                    .build(),
            )
            val playlists = runCatching { ytmClient.getUserPlaylists(limit = 20) }.getOrDefault(emptyList())
            playlists.forEach { pl ->
                val artUri = ArtworkContentProvider.remoteUri(
                    context = ctx,
                    remoteUrl = pl.artworkUrl,
                    fallbackCardKey = ArtworkContentProvider.cardKeyForStation(pl.playlistId, isPersonalSaved = true),
                )
                items.add(
                    MediaItem.Builder()
                        .setMediaId("$PREFIX_YTM_PLAYLIST${pl.playlistId}")
                        .setMediaMetadata(
                            MediaMetadata.Builder()
                                .setTitle(pl.title)
                                .setSubtitle(pl.subtitle ?: "Seed AI DJ from playlist")
                                .setArtworkUri(artUri)
                                .setIsBrowsable(false)
                                .setIsPlayable(true)
                                .setMediaType(MediaMetadata.MEDIA_TYPE_PLAYLIST)
                                .setExtras(groupExtras("Your Playlists"))
                                .build(),
                        )
                        .build(),
                )
            }
            return items
        }

        private fun buildUpNextList(): List<MediaItem> {
            val ctx = this@AiDjMediaLibraryService
            return orchestrator.liveState.value.upNext.map { entry ->
                val artUri = if (entry.isDjBreak) {
                    ArtworkContentProvider.cardUri(ctx, ArtworkContentProvider.CARD_DJ_BREAK)
                } else {
                    ArtworkContentProvider.remoteUri(
                        context = ctx,
                        remoteUrl = entry.artworkUrl,
                        fallbackCardKey = ArtworkContentProvider.CARD_DEFAULT_TRACK,
                    )
                }
                val extras = Bundle().apply {
                    putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, "Coming Up")
                    if (entry.isExplicit) {
                        putLong(
                            MediaConstants.EXTRAS_KEY_IS_EXPLICIT,
                            MediaConstants.EXTRAS_VALUE_ATTRIBUTE_PRESENT,
                        )
                    }
                }
                MediaItem.Builder()
                    .setMediaId(entry.mediaId)
                    .setMediaMetadata(
                        MediaMetadata.Builder()
                            .setTitle(entry.title)
                            .setSubtitle(if (entry.isDjBreak) "AI DJ • ${entry.subtitle}" else entry.subtitle)
                            .setArtworkUri(artUri)
                            .setIsBrowsable(false)
                            .setIsPlayable(!entry.isDjBreak)
                            .setMediaType(
                                if (entry.isDjBreak) {
                                    MediaMetadata.MEDIA_TYPE_RADIO_STATION
                                } else {
                                    MediaMetadata.MEDIA_TYPE_MUSIC
                                },
                            )
                            .setExtras(extras)
                            .build(),
                    )
                    .build()
            }
        }

        private fun browsableTab(
            id: String,
            title: String,
            @DrawableRes iconRes: Int,
            playableStyle: Int,
        ): MediaItem {
            val extras = Bundle().apply {
                putInt(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_PLAYABLE, playableStyle)
                putInt(
                    MediaConstants.EXTRAS_KEY_CONTENT_STYLE_BROWSABLE,
                    MediaConstants.EXTRAS_VALUE_CONTENT_STYLE_GRID_ITEM,
                )
            }
            return MediaItem.Builder()
                .setMediaId(id)
                .setMediaMetadata(
                    MediaMetadata.Builder()
                        .setTitle(title)
                        .setArtworkUri(
                            ArtworkContentProvider.resourceIconUri(this@AiDjMediaLibraryService, iconRes),
                        )
                        .setIsBrowsable(true)
                        .setIsPlayable(false)
                        .setMediaType(MediaMetadata.MEDIA_TYPE_FOLDER_MIXED)
                        .setExtras(extras)
                        .build(),
                )
                .build()
        }

        private fun groupExtras(groupTitle: String): Bundle = Bundle().apply {
            putString(MediaConstants.EXTRAS_KEY_CONTENT_STYLE_GROUP_TITLE, groupTitle)
        }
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

        const val ACTION_TALK_TO_DJ = "com.aidj.ytm.action.TALK_TO_DJ"
        const val ACTION_LOVE_TRACK = "com.aidj.ytm.action.LOVE_TRACK"
        const val ACTION_PIVOT_VIBE = "com.aidj.ytm.action.PIVOT_VIBE"
        const val ACTION_TOGGLE_DJ_VOICE = "com.aidj.ytm.action.TOGGLE_DJ_VOICE"

        private const val EXTRA_SEARCH_SUPPORTED = "android.media.browse.SEARCH_SUPPORTED"

        @Suppress("DEPRECATION")
        internal val MEDIA_SEARCH_EXTRA_KEYS: List<String> = listOf(
            SearchManager.QUERY,
            MediaStore.EXTRA_MEDIA_GENRE,
            MediaStore.EXTRA_MEDIA_PLAYLIST,
            MediaStore.EXTRA_MEDIA_TITLE,
            MediaStore.EXTRA_MEDIA_ARTIST,
            MediaStore.EXTRA_MEDIA_ALBUM,
        )

        internal fun resolveMediaSearchQuery(
            searchQuery: String?,
            mediaId: String,
            extraLookup: (String) -> String?,
        ): String? {
            val trimmedQuery = searchQuery?.trim()
            if (!trimmedQuery.isNullOrEmpty()) return trimmedQuery

            if (searchQuery != null || mediaId.isBlank()) {
                val extraQuery = MEDIA_SEARCH_EXTRA_KEYS
                    .asSequence()
                    .mapNotNull { key -> extraLookup(key)?.trim() }
                    .firstOrNull { it.isNotEmpty() }
                if (extraQuery != null) return extraQuery
                if (searchQuery != null) return ""
            }

            return mediaId
                .takeIf { it.startsWith(PREFIX_VOICE_STEER) }
                ?.removePrefix(PREFIX_VOICE_STEER)
                ?.trim()
        }
    }
}
