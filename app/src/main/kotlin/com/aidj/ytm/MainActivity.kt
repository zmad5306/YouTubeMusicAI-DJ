package com.aidj.ytm

import android.app.SearchManager
import android.content.Intent
import android.graphics.Color
import android.os.BadParcelableException
import android.os.Bundle
import android.provider.MediaStore
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.viewModels
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.Scaffold
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aidj.ytm.ui.MainViewModel
import com.aidj.ytm.ui.auth.YtmLoginWebViewScreen
import com.aidj.ytm.ui.components.YtmInlineNavButton
import com.aidj.ytm.ui.components.YtmMiniPlayer
import com.aidj.ytm.ui.screens.NowPlayingScreen
import com.aidj.ytm.ui.screens.SetupScreen
import com.aidj.ytm.ui.screens.StationsScreen
import com.aidj.ytm.ui.theme.YtmAiDjTheme
import com.aidj.ytm.ui.theme.YtmColors
import dagger.hilt.android.AndroidEntryPoint

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            YtmAiDjTheme {
                AiDjRootScreen(viewModel)
            }
        }
        if (savedInstanceState == null) handleMediaSearch(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleMediaSearch(intent)
    }

    private fun handleMediaSearch(intent: Intent) {
        if (intent.action != MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH) return
        // Consume only text supplied by the media client. Never forward its intent or URIs.
        val query = try {
            sequenceOf(
                SearchManager.QUERY,
                MediaStore.EXTRA_MEDIA_GENRE,
                MediaStore.EXTRA_MEDIA_PLAYLIST,
                MediaStore.EXTRA_MEDIA_TITLE,
                MediaStore.EXTRA_MEDIA_ARTIST,
                MediaStore.EXTRA_MEDIA_ALBUM,
            ).mapNotNull { key -> intent.getStringExtra(key)?.trim() }
                .firstOrNull { it.isNotEmpty() }
                .orEmpty()
        } catch (_: BadParcelableException) {
            return
        }
        viewModel.playFromSearch(query)
    }
}

@Composable
private fun AiDjRootScreen(viewModel: MainViewModel) {
    val hasGeminiKey by viewModel.hasGeminiKey.collectAsStateWithLifecycle()
    val ytmCreds by viewModel.ytmCredentials.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val liveState by viewModel.liveState.collectAsStateWithLifecycle()
    val auxState by viewModel.auxState.collectAsStateWithLifecycle()
    val savedStations by viewModel.savedStations.collectAsStateWithLifecycle()
    val progress by viewModel.playbackProgress.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var settingsFromTab by rememberSaveable { mutableIntStateOf(0) }
    var showYtmLogin by remember { mutableStateOf(false) }

    if (showYtmLogin) {
        YtmLoginWebViewScreen(
            onCookiesCaptured = { cookies ->
                viewModel.onYtmCookiesCaptured(cookies)
                showYtmLogin = false
            },
            onDismiss = { showYtmLogin = false },
        )
        return
    }

    val openSettings = {
        settingsFromTab = selectedTab
        selectedTab = 2
    }
    val leaveSettings = { selectedTab = settingsFromTab }
    BackHandler(enabled = selectedTab != 0) {
        if (selectedTab == 2) leaveSettings() else selectedTab = 0
    }

    BoxWithConstraints(modifier = Modifier.fillMaxSize()) {
        val isWidescreen = maxWidth >= 680.dp && maxWidth > maxHeight

        Scaffold(
            modifier = Modifier.fillMaxSize(),
            containerColor = YtmColors.Background,
            bottomBar = {
                if (!isWidescreen && selectedTab != 0) {
                    YtmMiniPlayer(
                        live = liveState,
                        progress = progress,
                        onOpenNowPlaying = { selectedTab = 0 },
                        onTogglePlayPause = viewModel::togglePlayPause,
                        onSkipNext = viewModel::skipNext,
                    )
                }
            },
        ) { padding ->
            when (selectedTab) {
                0 -> NowPlayingScreen(
                    modifier = Modifier.padding(padding),
                    live = liveState,
                    progress = progress,
                    onTogglePlayPause = viewModel::togglePlayPause,
                    onSkipPrevious = viewModel::skipPrevious,
                    onSkipNext = viewModel::skipNext,
                    onSeekTo = viewModel::seekTo,
                    onLoveTrack = viewModel::loveCurrentTrack,
                    onPivotVibe = viewModel::triggerManualPivot,
                    onSaveStation = viewModel::saveCurrentVibeAsStation,
                    onToggleDjVoice = viewModel::toggleDjVoice,
                    onSteerWithText = viewModel::steerWithText,
                    navigationActions = {
                        Row {
                            YtmInlineNavButton(Icons.Outlined.Home, "Home") { selectedTab = 1 }
                            YtmInlineNavButton(Icons.Outlined.Settings, "Settings", onClick = openSettings)
                        }
                    },
                )
                1 -> StationsScreen(
                    modifier = Modifier.padding(padding),
                    savedStations = savedStations,
                    aux = auxState,
                    onStartStation = { preset ->
                        viewModel.startStation(preset)
                        selectedTab = 0
                    },
                    onStartSavedStation = { saved ->
                        viewModel.startSavedStation(saved)
                        selectedTab = 0
                    },
                    onDeleteSavedStation = viewModel::deleteSavedStation,
                    onApplyQuickPivot = { pivot ->
                        viewModel.applyQuickPivot(pivot)
                        selectedTab = 0
                    },
                    onStartLikedSongsRadio = {
                        viewModel.startLikedSongsRadio()
                        selectedTab = 0
                    },
                    onStartPlaylistRadio = { pl ->
                        viewModel.startPlaylistRadio(pl)
                        selectedTab = 0
                    },
                    onSearchYtm = viewModel::searchYtm,
                    onPlayTrack = { track ->
                        viewModel.playTrack(track)
                        selectedTab = 0
                    },
                    navigationActions = {
                        Row {
                            YtmInlineNavButton(Icons.Outlined.GraphicEq, "Now Playing") { selectedTab = 0 }
                            YtmInlineNavButton(Icons.Outlined.Settings, "Settings", onClick = openSettings)
                        }
                    },
                )
                else -> SetupScreen(
                    modifier = Modifier.padding(padding),
                    hasGeminiKey = hasGeminiKey,
                    ytmCreds = ytmCreds,
                    settings = settings,
                    aux = auxState,
                    onOpenYtmLogin = { showYtmLogin = true },
                    onSignOutYtm = viewModel::signOutYtm,
                    onSaveGeminiApiKey = viewModel::saveGeminiApiKey,
                    onTestGeminiConnection = viewModel::testGeminiConnection,
                    onSelectPersona = viewModel::selectPersona,
                    onSelectTalkFrequency = viewModel::selectTalkFrequency,
                    onSetSyncLikesToYtm = viewModel::setSyncLikesToYtm,
                    onUpdateModels = viewModel::updateModels,
                    onBack = leaveSettings,
                )
            }
        }
    }
}
