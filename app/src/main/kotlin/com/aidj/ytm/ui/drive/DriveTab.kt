package com.aidj.ytm.ui.drive

import android.Manifest
import android.content.pm.PackageManager
import android.os.Build
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.Stop
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.Card
import androidx.compose.material3.CardDefaults
import androidx.compose.material3.FilledTonalButton
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.platform.LocalContext
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.core.content.ContextCompat
import androidx.lifecycle.compose.collectAsStateWithLifecycle
import com.aidj.ytm.playback.voice.VoiceTurnState
import com.aidj.ytm.playback.voice.WakeListenerStatus
import com.aidj.ytm.playback.voice.WakeModelState
import com.aidj.ytm.ui.MainViewModel

/** Big-button, glanceable screen for use in the car (and the place to switch Drive Mode on). */
@Composable
fun DriveTab(
    modifier: Modifier,
    viewModel: MainViewModel,
    onTalkToDj: () -> Unit,
) {
    val context = LocalContext.current
    val drive by viewModel.driveMode.collectAsStateWithLifecycle()
    val turn by viewModel.voiceTurn.collectAsStateWithLifecycle()
    val wake by viewModel.wakeStatus.collectAsStateWithLifecycle()
    val wakeModel by viewModel.wakeModelState.collectAsStateWithLifecycle()
    val micLevel by viewModel.micLevel.collectAsStateWithLifecycle()
    val live by viewModel.liveState.collectAsStateWithLifecycle()
    val settings by viewModel.settings.collectAsStateWithLifecycle()

    fun hasPermission(permission: String): Boolean =
        ContextCompat.checkSelfPermission(context, permission) == PackageManager.PERMISSION_GRANTED

    val permissionLauncher = rememberLauncherForActivityResult(
        ActivityResultContracts.RequestMultiplePermissions(),
    ) {
        if (hasPermission(Manifest.permission.RECORD_AUDIO)) viewModel.startDriveMode()
    }

    fun startDrive() {
        val missingPermissions = buildList {
            if (!hasPermission(Manifest.permission.RECORD_AUDIO)) add(Manifest.permission.RECORD_AUDIO)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                !hasPermission(Manifest.permission.POST_NOTIFICATIONS)
            ) {
                add(Manifest.permission.POST_NOTIFICATIONS)
            }
        }
        if (missingPermissions.isEmpty()) {
            viewModel.startDriveMode()
        } else {
            permissionLauncher.launch(missingPermissions.toTypedArray())
        }
    }

    Column(
        modifier = modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        // Drive Mode switch
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(
                containerColor = if (drive.active) {
                    MaterialTheme.colorScheme.primaryContainer
                } else {
                    MaterialTheme.colorScheme.surfaceVariant
                },
            ),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(
                    if (drive.active) "Drive Mode is ON" else "Drive Mode is off",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    if (drive.active) {
                        "Hands-free is ready: press ⏮ on the wheel or say \"Hey DJ\"."
                    } else {
                        "Turn this on before you drive so the DJ can hear you while the phone is locked."
                    },
                    style = MaterialTheme.typography.bodyMedium,
                )
                drive.lastError?.let {
                    Text(it, color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                }
                if (drive.active) {
                    OutlinedButton(onClick = viewModel::stopDriveMode, modifier = Modifier.fillMaxWidth()) {
                        Icon(Icons.Default.Stop, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text("Stop Drive Mode")
                    }
                } else {
                    Button(
                        onClick = ::startDrive,
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(64.dp),
                    ) {
                        Icon(Icons.Default.DirectionsCar, contentDescription = null)
                        Spacer(Modifier.size(8.dp))
                        Text("Start Drive Mode", style = MaterialTheme.typography.titleMedium)
                    }
                }
            }
        }

        // Voice status
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
                Text(turnLabel(turn), style = MaterialTheme.typography.titleLarge, fontWeight = FontWeight.SemiBold)
                if (turn == VoiceTurnState.Listening) {
                    LinearProgressIndicator(progress = { micLevel }, modifier = Modifier.fillMaxWidth())
                }
                Text(
                    wakeLabel(wake, settings.wakeWordEnabled, wakeModel, drive.active),
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
                when (val m = wakeModel) {
                    is WakeModelState.Downloading -> LinearProgressIndicator(
                        progress = { m.progress },
                        modifier = Modifier.fillMaxWidth(),
                    )
                    WakeModelState.NotDownloaded, is WakeModelState.Failed -> if (settings.wakeWordEnabled) {
                        OutlinedButton(onClick = viewModel::downloadWakeModel) {
                            Text("Download \"Hey DJ\" model (40 MB, one time)")
                        }
                    }
                    else -> Unit
                }
            }
        }

        // Big controls
        Button(
            onClick = onTalkToDj,
            modifier = Modifier
                .fillMaxWidth()
                .height(112.dp),
            colors = if (turn == VoiceTurnState.Listening) {
                ButtonDefaults.buttonColors(containerColor = MaterialTheme.colorScheme.error)
            } else {
                ButtonDefaults.buttonColors()
            },
        ) {
            Icon(Icons.Default.Mic, contentDescription = null, modifier = Modifier.size(36.dp))
            Spacer(Modifier.size(12.dp))
            Text(
                if (turn == VoiceTurnState.Listening) "Tap to send" else "Talk to DJ",
                style = MaterialTheme.typography.headlineSmall,
            )
        }
        Row(horizontalArrangement = Arrangement.spacedBy(10.dp), modifier = Modifier.fillMaxWidth()) {
            BigTonalButton("Love", Icons.Default.Favorite, Modifier.weight(1f), viewModel::loveCurrentTrack)
            BigTonalButton("Skip", Icons.Default.SkipNext, Modifier.weight(1f), viewModel::skipNext)
            BigTonalButton("Switch", Icons.Default.Shuffle, Modifier.weight(1f), viewModel::triggerManualPivot)
        }

        // Now playing glance
        Card(modifier = Modifier.fillMaxWidth()) {
            Column(Modifier.padding(16.dp)) {
                Text(
                    live.nowPlayingTitle ?: "Nothing playing yet",
                    style = MaterialTheme.typography.titleMedium,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    listOfNotNull(live.nowPlayingArtist, live.stationTitle).joinToString(" • "),
                    style = MaterialTheme.typography.bodySmall,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                live.statusBanner?.let {
                    Spacer(Modifier.height(6.dp))
                    Text(it, style = MaterialTheme.typography.labelMedium, color = MaterialTheme.colorScheme.primary)
                }
            }
        }

        // Cheat sheet
        Card(
            modifier = Modifier.fillMaxWidth(),
            colors = CardDefaults.cardColors(containerColor = MaterialTheme.colorScheme.surfaceVariant),
        ) {
            Column(Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(4.dp)) {
                Text("Hands-free cheat sheet", style = MaterialTheme.typography.titleSmall)
                Text("⏮ on the wheel: ${settings.previousButtonAction.displayName}", style = MaterialTheme.typography.bodySmall)
                Text("\"Hey DJ, skip\" • \"Hey DJ, love this\" • \"Hey DJ, change it up\"", style = MaterialTheme.typography.bodySmall)
                Text("\"Hey DJ, what's playing\" • \"Hey DJ, pause\" • \"Hey DJ, be quiet\"", style = MaterialTheme.typography.bodySmall)
                Text(
                    "\"Hey DJ, play some 90s hip hop\" (anything else goes to Gemini)",
                    style = MaterialTheme.typography.bodySmall,
                )
                Text(
                    "Tip: add the Drive Mode widget to your home screen for one-tap start.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

@Composable
private fun BigTonalButton(label: String, icon: ImageVector, modifier: Modifier, onClick: () -> Unit) {
    FilledTonalButton(onClick = onClick, modifier = modifier.height(80.dp)) {
        Column(horizontalAlignment = Alignment.CenterHorizontally) {
            Icon(icon, contentDescription = null, modifier = Modifier.size(28.dp))
            Text(label)
        }
    }
}

private fun turnLabel(turn: VoiceTurnState): String = when (turn) {
    VoiceTurnState.Idle -> "Ready"
    VoiceTurnState.Listening -> "🎙 Listening…"
    VoiceTurnState.Thinking -> "💭 Thinking…"
    is VoiceTurnState.Speaking -> "DJ: ${turn.text.ifBlank { "…" }}"
}

private fun wakeLabel(
    wake: WakeListenerStatus,
    enabled: Boolean,
    model: WakeModelState,
    driveActive: Boolean,
): String = when {
    !enabled -> "\"Hey DJ\" wake word is off (Setup → Hands-free voice)."
    model is WakeModelState.Downloading -> "Downloading \"Hey DJ\" model… ${(model.progress * 100).toInt()}%"
    model is WakeModelState.Unpacking -> "Unpacking \"Hey DJ\" model…"
    model is WakeModelState.Failed -> "\"Hey DJ\" model download failed: ${model.message}"
    model !is WakeModelState.Ready -> "\"Hey DJ\" needs a one-time offline model download."
    !driveActive -> "\"Hey DJ\" listens while Drive Mode is on (offline, on-device)."
    else -> when (wake) {
        WakeListenerStatus.Listening -> "Listening for \"Hey DJ\" (offline, on-device)."
        WakeListenerStatus.Paused -> "Wake word paused during the conversation."
        WakeListenerStatus.Starting -> "Starting \"Hey DJ\" listener…"
        WakeListenerStatus.MicBlocked -> "Microphone is blocked. Restart Drive Mode from the app."
        WakeListenerStatus.ModelMissing -> "\"Hey DJ\" model missing. Download it below."
        WakeListenerStatus.Off -> "\"Hey DJ\" listener is off."
        is WakeListenerStatus.Error -> "\"Hey DJ\" error: ${wake.message}"
    }
}
