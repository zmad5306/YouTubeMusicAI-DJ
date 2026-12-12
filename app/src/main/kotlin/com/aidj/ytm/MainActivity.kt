package com.aidj.ytm

import android.Manifest
import android.app.AlertDialog
import android.app.SearchManager
import android.content.Intent
import android.content.pm.PackageManager
import android.graphics.Color
import android.net.Uri
import android.os.BadParcelableException
import android.os.Bundle
import android.provider.MediaStore
import android.provider.Settings
import androidx.activity.ComponentActivity
import androidx.activity.compose.BackHandler
import androidx.activity.SystemBarStyle
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.activity.viewModels
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.padding
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.outlined.ArrowBack
import androidx.compose.material.icons.outlined.DirectionsCar
import androidx.compose.material.icons.outlined.GraphicEq
import androidx.compose.material.icons.outlined.Home
import androidx.compose.material.icons.outlined.Settings
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aidj.ytm.playback.voice.DriveModeController
import com.aidj.ytm.ui.MainViewModel
import com.aidj.ytm.ui.auth.YtmLoginWebViewScreen
import com.aidj.ytm.ui.components.YtmInlineNavButton
import com.aidj.ytm.ui.components.YtmMiniPlayer
import com.aidj.ytm.ui.drive.DriveTab
import com.aidj.ytm.ui.drive.HandsFreeVoiceSettingsCard
import com.aidj.ytm.ui.screens.NowPlayingScreen
import com.aidj.ytm.ui.screens.SetupScreen
import com.aidj.ytm.ui.screens.StationsScreen
import com.aidj.ytm.ui.theme.YtmAiDjTheme
import com.aidj.ytm.ui.theme.YtmColors
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {
    private val viewModel: MainViewModel by viewModels()

    @Inject
    lateinit var driveModeController: DriveModeController

    private var pendingDriveStart = false

    private val microphonePermission = registerForActivityResult(ActivityResultContracts.RequestPermission()) { granted ->
        if (granted) {
            viewModel.talkToDj()
        } else if (!shouldShowRequestPermissionRationale(Manifest.permission.RECORD_AUDIO)) {
            AlertDialog.Builder(this)
                .setTitle("Microphone access")
                .setMessage("Enable microphone access in app settings to make voice requests.")
                .setPositiveButton("App settings") { _, _ ->
                    startActivity(Intent(Settings.ACTION_APPLICATION_DETAILS_SETTINGS, Uri.fromParts("package", packageName, null)))
                }
                .setNegativeButton("Cancel", null)
                .show()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        enableEdgeToEdge(
            statusBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
            navigationBarStyle = SystemBarStyle.dark(Color.TRANSPARENT),
        )
        setContent {
            YtmAiDjTheme {
                AiDjRootScreen(viewModel, onTalkToDj = ::talkToDj)
            }
        }
        if (savedInstanceState == null) handleLaunchIntent(intent)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        handleLaunchIntent(intent)
    }

    override fun onResume() {
        super.onResume()
        if (!pendingDriveStart) return
        pendingDriveStart = false
        if (ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
            PackageManager.PERMISSION_GRANTED
        ) {
            driveModeController.start()
            moveTaskToBack(true)
        }
    }

    private fun talkToDj() {
        val permission = Manifest.permission.RECORD_AUDIO
        when {
            ContextCompat.checkSelfPermission(this, permission) == PackageManager.PERMISSION_GRANTED ->
                viewModel.talkToDj()
            shouldShowRequestPermissionRationale(permission) -> AlertDialog.Builder(this)
                .setTitle("Microphone access")
                .setMessage("Talk to DJ uses the microphone to hear your request.")
                .setPositiveButton("Continue") { _, _ -> microphonePermission.launch(permission) }
                .setNegativeButton("Cancel", null)
                .show()
            else -> microphonePermission.launch(permission)
        }
    }

    private fun handleLaunchIntent(intent: Intent) {
        when (intent.action) {
            ACTION_START_DRIVE -> pendingDriveStart = true
            MediaStore.INTENT_ACTION_MEDIA_PLAY_FROM_SEARCH -> handleMediaSearch(intent)
        }
    }

    private fun handleMediaSearch(intent: Intent) {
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

    companion object {
        const val ACTION_START_DRIVE = "com.aidj.ytm.action.START_DRIVE"
    }
}

@Composable
private fun AiDjRootScreen(viewModel: MainViewModel, onTalkToDj: () -> Unit) {
    val hasGeminiKey by viewModel.hasGeminiKey.collectAsStateWithLifecycle()
    val ytmCreds by viewModel.ytmCredentials.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val liveState by viewModel.liveState.collectAsStateWithLifecycle()
    val auxState by viewModel.auxState.collectAsStateWithLifecycle()
    val savedStations by viewModel.savedStations.collectAsStateWithLifecycle()
    val progress by viewModel.playbackProgress.collectAsStateWithLifecycle()
    val wakeModel by viewModel.wakeModelState.collectAsStateWithLifecycle()

    var selectedTab by rememberSaveable { mutableIntStateOf(0) }
    var settingsFromTab by rememberSaveable { mutableIntStateOf(0) }
    var driveFromTab by rememberSaveable { mutableIntStateOf(2) }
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
    val openDriveMode = {
        driveFromTab = selectedTab
        selectedTab = 3
    }
    val leaveDriveMode = { selectedTab = driveFromTab }
    BackHandler(enabled = selectedTab != 0) {
        when (selectedTab) {
            2 -> leaveSettings()
            3 -> leaveDriveMode()
            else -> selectedTab = 0
        }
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
                    onTalkToDj = onTalkToDj,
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
                            YtmInlineNavButton(Icons.Outlined.DirectionsCar, "Drive Mode", onClick = openDriveMode)
                            YtmInlineNavButton(Icons.Outlined.Settings, "Settings", onClick = openSettings)
                        }
                    },
                )
                3 -> Column(modifier = Modifier.padding(padding).fillMaxSize()) {
                    YtmInlineNavButton(Icons.AutoMirrored.Outlined.ArrowBack, "Back", onClick = leaveDriveMode)
                    DriveTab(modifier = Modifier.weight(1f), viewModel = viewModel, onTalkToDj = onTalkToDj)
                }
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
                    handsFreeSettings = {
                        OutlinedButton(onClick = openDriveMode) { Text("Drive Mode") }
                        HandsFreeVoiceSettingsCard(settings, auxState, wakeModel, viewModel)
                    },
                )
            }
        }
    }
}
