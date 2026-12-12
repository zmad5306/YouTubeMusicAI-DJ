package com.aidj.ytm

import android.Manifest
import android.content.Intent
import android.content.pm.PackageManager
import android.os.Build
import android.os.Bundle
import androidx.activity.ComponentActivity
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Delete
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Settings
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.NavigationBar
import androidx.compose.material3.NavigationBarItem
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TopAppBar
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.hilt.lifecycle.viewmodel.compose.hiltViewModel
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import coil3.compose.AsyncImage
import com.aidj.ytm.core.database.SavedStationEntity
import com.aidj.ytm.core.datastore.YtmCredentials
import com.aidj.ytm.core.model.AppSettings
import com.aidj.ytm.core.model.BuiltInCatalog
import com.aidj.ytm.core.model.DjPersonaPreset
import com.aidj.ytm.core.model.DjTalkFrequency
import com.aidj.ytm.core.model.MicSourcePreference
import com.aidj.ytm.core.model.SessionMoodState
import com.aidj.ytm.playback.AiDjLiveState
import com.aidj.ytm.playback.voice.DriveModeController
import com.aidj.ytm.ui.CompanionAuxState
import com.aidj.ytm.ui.MainViewModel
import com.aidj.ytm.ui.auth.YtmLoginWebViewScreen
import com.aidj.ytm.ui.drive.DriveTab
import com.aidj.ytm.ui.drive.HandsFreeVoiceSettingsCard
import dagger.hilt.android.AndroidEntryPoint
import javax.inject.Inject

@AndroidEntryPoint
class MainActivity : ComponentActivity() {

    @Inject
    lateinit var driveModeController: DriveModeController

    /** Set by the "Start Drive Mode" launcher shortcut; acted on once the activity is visible. */
    private var pendingDriveStart = false

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        pendingDriveStart = intent?.action == ACTION_START_DRIVE
        enableEdgeToEdge()
        setContent {
            MaterialTheme(colorScheme = darkColorScheme()) {
                AiDjRootScreen()
            }
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        if (intent.action == ACTION_START_DRIVE) pendingDriveStart = true
    }

    override fun onResume() {
        super.onResume()
        // A microphone foreground service may only be started while we're visible.
        if (pendingDriveStart) {
            pendingDriveStart = false
            val hasMic = ContextCompat.checkSelfPermission(this, Manifest.permission.RECORD_AUDIO) ==
                PackageManager.PERMISSION_GRANTED
            if (hasMic) {
                driveModeController.start()
                // Hand the screen back to the driver / Android Auto
                moveTaskToBack(true)
            }
        }
    }

    companion object {
        const val ACTION_START_DRIVE = "com.aidj.ytm.action.START_DRIVE"
    }
}

@OptIn(ExperimentalMaterial3Api::class)
@Composable
private fun AiDjRootScreen(
    viewModel: MainViewModel = hiltViewModel(),
) {
    val hasGeminiKey by viewModel.hasGeminiKey.collectAsStateWithLifecycle()
    val ytmCreds by viewModel.ytmCredentials.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()
    val liveState by viewModel.liveState.collectAsStateWithLifecycle()
    val auxState by viewModel.auxState.collectAsStateWithLifecycle()
    val savedStations by viewModel.savedStations.collectAsStateWithLifecycle()

    var selectedTab by remember { mutableIntStateOf(0) }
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

    Scaffold(
        topBar = {
            TopAppBar(
                title = { Text("YouTube Music AI DJ") },
                actions = {
                    IconButton(onClick = viewModel::toggleDjVoice) {
                        Icon(
                            imageVector = if (liveState.djVoiceEnabled) {
                                Icons.AutoMirrored.Filled.VolumeUp
                            } else {
                                Icons.AutoMirrored.Filled.VolumeOff
                            },
                            contentDescription = "Toggle DJ Voice",
                        )
                    }
                },
            )
        },
        bottomBar = {
            NavigationBar {
                NavigationBarItem(
                    selected = selectedTab == 0,
                    onClick = { selectedTab = 0 },
                    icon = { Icon(Icons.Default.DirectionsCar, contentDescription = null) },
                    label = { Text("Drive") },
                )
                NavigationBarItem(
                    selected = selectedTab == 1,
                    onClick = { selectedTab = 1 },
                    icon = { Icon(Icons.Default.GraphicEq, contentDescription = null) },
                    label = { Text("Now Playing") },
                )
                NavigationBarItem(
                    selected = selectedTab == 2,
                    onClick = { selectedTab = 2 },
                    icon = { Icon(Icons.Default.Radio, contentDescription = null) },
                    label = { Text("Stations") },
                )
                NavigationBarItem(
                    selected = selectedTab == 3,
                    onClick = { selectedTab = 3 },
                    icon = { Icon(Icons.Default.Settings, contentDescription = null) },
                    label = { Text("Setup") },
                )
            }
        },
    ) { padding ->
        when (selectedTab) {
            0 -> DriveTab(
                modifier = Modifier.padding(padding),
                viewModel = viewModel,
            )
            1 -> NowPlayingTab(
                modifier = Modifier.padding(padding),
                live = liveState,
                viewModel = viewModel,
            )
            2 -> StationsTab(
                modifier = Modifier.padding(padding),
                savedStations = savedStations,
                aux = auxState,
                onStationLaunched = { selectedTab = 1 },
                viewModel = viewModel,
            )
            else -> SetupSettingsTab(
                modifier = Modifier.padding(padding),
                hasGeminiKey = hasGeminiKey,
                ytmCreds = ytmCreds,
                settings = settings,
                aux = auxState,
                onOpenYtmLogin = { showYtmLogin = true },
                viewModel = viewModel,
            )
        }
    }
}

@Composable
private fun NowPlayingTab(
    modifier: Modifier,
    live: AiDjLiveState,
    viewModel: MainViewModel,
) {
    var steeringText by remember { mutableStateOf("") }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // Live Vibe & Mood State Card
        item {
            Card(
                modifier = Modifier.fillMaxWidth(),
                colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
            ) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = live.stationTitle,
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        MoodBadge(live.moodState)
                    }

                    live.activeVibe?.let { vibe ->
                        Text(
                            text = "${vibe.summary} • Energy ${vibe.energy}/10 • ${vibe.tempoFeel}",
                            style = MaterialTheme.typography.bodySmall,
                        )
                    }

                    live.statusBanner?.let { banner ->
                        Text(
                            text = banner,
                            style = MaterialTheme.typography.labelMedium,
                            color = MaterialTheme.colorScheme.primary,
                        )
                    }
                }
            }
        }

        // Now Playing & Transport Controls
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(
                    modifier = Modifier.padding(16.dp),
                    horizontalAlignment = Alignment.CenterHorizontally,
                    verticalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    if (!live.nowPlayingArtworkUrl.isNullOrBlank()) {
                        AsyncImage(
                            model = live.nowPlayingArtworkUrl,
                            contentDescription = "Album Art",
                            contentScale = ContentScale.Crop,
                            modifier = Modifier
                                .size(168.dp)
                                .clip(RoundedCornerShape(16.dp)),
                        )
                    }

                    Text(
                        text = live.nowPlayingTitle ?: "Pick a station or talk to your AI DJ",
                        style = MaterialTheme.typography.titleLarge,
                        maxLines = 2,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = live.nowPlayingArtist ?: "Ready to roll",
                        style = MaterialTheme.typography.bodyMedium,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )

                    if (live.isThinking) {
                        CircularProgressIndicator(modifier = Modifier.size(24.dp))
                    }

                    // Primary playback controls
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(onClick = viewModel::skipPrevious) {
                            Icon(Icons.Default.SkipPrevious, contentDescription = "Previous")
                        }
                        Button(onClick = viewModel::togglePlayPause) {
                            Icon(
                                imageVector = if (live.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                                contentDescription = "Play or Pause",
                            )
                        }
                        IconButton(onClick = viewModel::skipNext) {
                            Icon(Icons.Default.SkipNext, contentDescription = "Next")
                        }
                    }

                    // Smart DJ Action Row (mirrors Android Auto buttons)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceEvenly,
                    ) {
                        FilledTonalButton(
                            onClick = viewModel::talkToDj,
                            colors = if (live.isListeningForVoice) {
                                ButtonDefaults.filledTonalButtonColors(
                                    containerColor = MaterialTheme.colorScheme.errorContainer,
                                )
                            } else {
                                ButtonDefaults.filledTonalButtonColors()
                            },
                        ) {
                            Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(Modifier.size(6.dp))
                            Text(if (live.isListeningForVoice) "Listening..." else "Talk to DJ")
                        }

                        IconButton(onClick = viewModel::loveCurrentTrack) {
                            Icon(
                                imageVector = if (live.isCurrentTrackLoved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                                contentDescription = "Jamming / Love",
                                tint = if (live.isCurrentTrackLoved) Color(0xFFFF5252) else MaterialTheme.colorScheme.onSurface,
                            )
                        }

                        IconButton(onClick = viewModel::triggerManualPivot) {
                            Icon(Icons.Default.Shuffle, contentDescription = "Switch Direction")
                        }

                        IconButton(onClick = viewModel::saveCurrentVibeAsStation) {
                            Icon(Icons.Default.BookmarkAdd, contentDescription = "Save Vibe Station")
                        }
                    }

                    // Quick text steering bar (convenient when parked)
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        OutlinedTextField(
                            value = steeringText,
                            onValueChange = { steeringText = it },
                            label = { Text("Steer the DJ (e.g. upbeat 90s hip hop)") },
                            singleLine = true,
                            modifier = Modifier.weight(1f),
                        )
                        IconButton(
                            onClick = {
                                if (steeringText.isNotBlank()) {
                                    viewModel.steerWithText(steeringText)
                                    steeringText = ""
                                }
                            },
                        ) {
                            Icon(Icons.AutoMirrored.Filled.Send, contentDescription = "Send")
                        }
                    }
                }
            }
        }

        // DJ Transcript
        if (live.transcript.isNotEmpty()) {
            item {
                Text("DJ Live Feed", style = MaterialTheme.typography.titleSmall)
            }
            items(live.transcript.takeLast(5).reversed(), key = { it.id }) { entry ->
                Card(modifier = Modifier.fillMaxWidth()) {
                    Column(modifier = Modifier.padding(12.dp)) {
                        Text(
                            text = entry.speaker,
                            style = MaterialTheme.typography.labelSmall,
                            color = MaterialTheme.colorScheme.primary,
                        )
                        Text(entry.text, style = MaterialTheme.typography.bodyMedium)
                    }
                }
            }
        }

        // Up Next Queue
        if (live.upNext.isNotEmpty()) {
            item {
                Text("Up Next (${live.upNext.size})", style = MaterialTheme.typography.titleSmall)
            }
            items(live.upNext, key = { "${it.mediaId}_${it.title}" }) { item ->
                Column(modifier = Modifier.padding(vertical = 4.dp)) {
                    Text(
                        text = if (item.isDjBreak) "🎙 ${item.title}" else item.title,
                        style = MaterialTheme.typography.bodyMedium,
                        fontWeight = if (item.isDjBreak) FontWeight.SemiBold else FontWeight.Normal,
                    )
                    Text(
                        text = item.subtitle,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onSurfaceVariant,
                    )
                }
                HorizontalDivider()
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@Composable
private fun MoodBadge(state: SessionMoodState) {
    val label = when (state) {
        SessionMoodState.EXPLORING -> "Exploring"
        SessionMoodState.LOCKED_IN -> "Locked In 🔥"
        SessionMoodState.DRIFTING -> "Nudging"
        SessionMoodState.PIVOTING -> "Pivoting 🔀"
        SessionMoodState.VOICE_STEERED -> "Voice Steered 🎙"
    }
    AssistChip(onClick = {}, label = { Text(label) })
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun StationsTab(
    modifier: Modifier,
    savedStations: List<SavedStationEntity>,
    aux: CompanionAuxState,
    onStationLaunched: () -> Unit,
    viewModel: MainViewModel,
) {
    var searchQuery by remember { mutableStateOf("") }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }
        item { Text("AI Radio Stations", style = MaterialTheme.typography.titleMedium) }

        items(BuiltInCatalog.defaultStations, key = { it.id }) { preset ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        viewModel.startStation(preset)
                        onStationLaunched()
                    },
            ) {
                Column(modifier = Modifier.padding(14.dp)) {
                    Text(preset.title, style = MaterialTheme.typography.titleSmall)
                    Text(preset.subtitle, style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        if (savedStations.isNotEmpty()) {
            item { Text("Your Saved Vibes", style = MaterialTheme.typography.titleMedium) }
            items(savedStations, key = { it.id }) { saved ->
                Card(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clickable {
                            viewModel.startSavedStation(saved)
                            onStationLaunched()
                        },
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .padding(14.dp),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Column(modifier = Modifier.weight(1f)) {
                            Text(saved.title, style = MaterialTheme.typography.titleSmall)
                            Text(saved.subtitle, style = MaterialTheme.typography.bodySmall)
                        }
                        IconButton(onClick = { viewModel.deleteSavedStation(saved.id) }) {
                            Icon(Icons.Default.Delete, contentDescription = "Delete station")
                        }
                    }
                }
            }
        }

        item {
            Text("Quick Vibe Pivots", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                BuiltInCatalog.quickVibePivots.forEach { pivot ->
                    AssistChip(
                        onClick = {
                            viewModel.applyQuickPivot(pivot)
                            onStationLaunched()
                        },
                        label = { Text(pivot.title) },
                    )
                }
            }
        }

        item {
            Text("Seed from YouTube Music Library", style = MaterialTheme.typography.titleMedium)
            Spacer(Modifier.height(6.dp))
            Button(
                onClick = {
                    viewModel.startLikedSongsRadio()
                    onStationLaunched()
                },
            ) {
                Text("Start Liked Songs AI Radio")
            }
        }

        items(aux.userPlaylists, key = { it.playlistId }) { pl ->
            Card(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        viewModel.startPlaylistRadio(pl)
                        onStationLaunched()
                    },
            ) {
                Column(modifier = Modifier.padding(12.dp)) {
                    Text(pl.title, style = MaterialTheme.typography.bodyLarge)
                    Text(pl.subtitle ?: "YouTube Music Playlist", style = MaterialTheme.typography.bodySmall)
                }
            }
        }

        item {
            Text("Direct YouTube Music Search", style = MaterialTheme.typography.titleMedium)
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                OutlinedTextField(
                    value = searchQuery,
                    onValueChange = { searchQuery = it },
                    label = { Text("Search song") },
                    singleLine = true,
                    modifier = Modifier.weight(1f),
                )
                Button(
                    onClick = { viewModel.searchYtm(searchQuery) },
                    enabled = searchQuery.isNotBlank() && !aux.isSearching,
                ) {
                    Text("Go")
                }
            }
        }

        items(aux.searchResults, key = { it.videoId }) { track ->
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .clickable {
                        viewModel.playTrack(track)
                        onStationLaunched()
                    }
                    .padding(vertical = 8.dp),
            ) {
                Text(track.title, style = MaterialTheme.typography.bodyLarge)
                Text(track.artist, style = MaterialTheme.typography.bodySmall)
            }
            HorizontalDivider()
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun SetupSettingsTab(
    modifier: Modifier,
    hasGeminiKey: Boolean,
    ytmCreds: YtmCredentials?,
    settings: AppSettings,
    aux: CompanionAuxState,
    onOpenYtmLogin: () -> Unit,
    viewModel: MainViewModel,
) {
    var apiKeyDraft by remember { mutableStateOf("") }
    val wakeModel by viewModel.wakeModelState.collectAsStateWithLifecycle()
    var directorModelDraft by remember(settings.geminiDirectorModel) {
        mutableStateOf(settings.geminiDirectorModel)
    }
    var ttsModelDraft by remember(settings.geminiTtsModel) {
        mutableStateOf(settings.geminiTtsModel)
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) { _ -> }

    LazyColumn(
        modifier = modifier
            .fillMaxSize()
            .padding(horizontal = 16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item { Spacer(Modifier.height(4.dp)) }

        // YouTube Music Account Card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("YouTube Music Account", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (ytmCreds?.isSignedIn == true) {
                            "Status: Signed in (Liked Songs, History & Premium streams enabled)"
                        } else {
                            "Status: Not signed in (Sign in for Liked Songs, Playlists & Premium audio)"
                        },
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = onOpenYtmLogin) {
                            Text(if (ytmCreds?.isSignedIn == true) "Reconnect YTM" else "Sign in to YTM")
                        }
                        if (ytmCreds?.isSignedIn == true) {
                            OutlinedButton(onClick = viewModel::signOutYtm) {
                                Text("Sign out")
                            }
                        }
                    }
                }
            }
        }

        // Gemini API Key Card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Gemini API Setup", style = MaterialTheme.typography.titleMedium)
                    Text(
                        if (hasGeminiKey) "API Key: Encrypted & stored in Android Keystore" else "API Key: Not configured",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    OutlinedTextField(
                        value = apiKeyDraft,
                        onValueChange = { apiKeyDraft = it },
                        label = { Text("Paste Gemini API Key") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(
                            onClick = {
                                viewModel.saveGeminiApiKey(apiKeyDraft)
                                apiKeyDraft = ""
                            },
                            enabled = apiKeyDraft.isNotBlank(),
                        ) {
                            Text("Save Key")
                        }
                        OutlinedButton(onClick = viewModel::testGeminiConnection) {
                            Text("Test Connection")
                        }
                    }
                    aux.geminiTestResult?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        // Permissions & Android Auto Sideloading Card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Android Auto & Permissions", style = MaterialTheme.typography.titleMedium)
                    Text(
                        "Grant microphone & notification permissions so Drive Mode can hear ⏮ / \"Hey DJ\" requests " +
                            "with the phone locked. To show sideloaded apps in Android Auto, open Android Auto Settings → " +
                            "tap Version 10× → Developer Settings → enable Unknown sources.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                    Button(
                        onClick = {
                            val perms = buildList {
                                add(Manifest.permission.RECORD_AUDIO)
                                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
                                    add(Manifest.permission.POST_NOTIFICATIONS)
                                }
                            }.toTypedArray()
                            permLauncher.launch(perms)
                        },
                    ) {
                        Text("Grant Mic & Notification Permissions")
                    }
                }
            }
        }

        // Hands-free voice card
        item {
            HandsFreeVoiceSettingsCard(
                settings = settings,
                aux = aux,
                wakeModel = wakeModel,
                viewModel = viewModel,
            )
        }

        // DJ Persona & Behavior Card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                    Text("DJ Persona Preset", style = MaterialTheme.typography.titleMedium)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DjPersonaPreset.entries.forEach { preset ->
                            FilterChip(
                                selected = settings.djPersona == preset,
                                onClick = { viewModel.selectPersona(preset) },
                                label = { Text(preset.displayName) },
                            )
                        }
                    }
                    Text(settings.djPersona.description, style = MaterialTheme.typography.bodySmall)

                    HorizontalDivider()
                    Text("DJ Talk Frequency", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        DjTalkFrequency.entries.forEach { freq ->
                            FilterChip(
                                selected = settings.djTalkFrequency == freq,
                                onClick = { viewModel.selectTalkFrequency(freq) },
                                label = { Text(freq.displayName) },
                            )
                        }
                    }

                    HorizontalDivider()
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Sync 'Love / Jamming' likes to YTM", modifier = Modifier.weight(1f))
                        Switch(
                            checked = settings.syncLikesToYtm,
                            onCheckedChange = viewModel::setSyncLikesToYtm,
                        )
                    }

                    HorizontalDivider()
                    Text("Talk-to-DJ Microphone Source", style = MaterialTheme.typography.titleSmall)
                    FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        MicSourcePreference.entries.forEach { mic ->
                            FilterChip(
                                selected = settings.micSource == mic,
                                onClick = { viewModel.setMicSource(mic) },
                                label = { Text(mic.displayName) },
                            )
                        }
                    }
                }
            }
        }

        // Advanced Gemini Model IDs Card
        item {
            Card(modifier = Modifier.fillMaxWidth()) {
                Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Text("Gemini Model IDs", style = MaterialTheme.typography.titleMedium)
                    OutlinedTextField(
                        value = directorModelDraft,
                        onValueChange = { directorModelDraft = it },
                        label = { Text("Director Model ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    OutlinedTextField(
                        value = ttsModelDraft,
                        onValueChange = { ttsModelDraft = it },
                        label = { Text("TTS Model ID") },
                        singleLine = true,
                        modifier = Modifier.fillMaxWidth(),
                    )
                    Button(onClick = { viewModel.updateModels(directorModelDraft, ttsModelDraft) }) {
                        Text("Apply Models")
                    }
                    aux.feedbackMessage?.let {
                        Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                    }
                }
            }
        }

        item { Spacer(Modifier.height(16.dp)) }
    }
}
