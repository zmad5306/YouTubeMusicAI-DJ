package com.aidj.ytm.ui.drive

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.material3.Button
import androidx.compose.material3.Card
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.unit.dp
import com.aidj.ytm.core.model.AppSettings
import com.aidj.ytm.core.model.MicSourcePreference
import com.aidj.ytm.core.model.PreviousButtonAction
import com.aidj.ytm.core.model.WakeWordSensitivity
import com.aidj.ytm.playback.voice.WakeModelState
import com.aidj.ytm.ui.CompanionAuxState
import com.aidj.ytm.ui.MainViewModel

/** Setup card for everything hands-free: ⏮ mapping, "Hey DJ" wake word and the Gemini Live DJ. */
@OptIn(ExperimentalLayoutApi::class)
@Composable
fun HandsFreeVoiceSettingsCard(
    settings: AppSettings,
    aux: CompanionAuxState,
    wakeModel: WakeModelState,
    viewModel: MainViewModel,
) {
    var liveModelDraft by remember(settings.geminiLiveModel) { mutableStateOf(settings.geminiLiveModel) }

    Card(modifier = Modifier.fillMaxWidth()) {
        Column(modifier = Modifier.padding(16.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text("Hands-free voice", style = MaterialTheme.typography.titleMedium)

            // ⏮ mapping
            Text("Steering-wheel ⏮ button", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                PreviousButtonAction.entries.forEach { action ->
                    FilterChip(
                        selected = settings.previousButtonAction == action,
                        onClick = { viewModel.setPreviousButtonAction(action) },
                        label = { Text(action.displayName) },
                    )
                }
            }
            Text(
                "Talk to DJ: press ⏮ to talk, press again to send. Works whenever Drive Mode is on.",
                style = MaterialTheme.typography.bodySmall,
            )

            HorizontalDivider()

            Text("Voice request microphone", style = MaterialTheme.typography.titleSmall)
            FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                MicSourcePreference.entries.forEach { source ->
                    FilterChip(
                        selected = settings.micSource == source,
                        onClick = { viewModel.setMicSource(source) },
                        label = { Text(source.displayName) },
                    )
                }
            }

            HorizontalDivider()

            // Wake word
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("\"Hey DJ\" wake word", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Offline, on-device (Vosk). Uses the phone mic only while Drive Mode is on.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = settings.wakeWordEnabled, onCheckedChange = viewModel::setWakeWordEnabled)
            }
            if (settings.wakeWordEnabled) {
                Text("Sensitivity", style = MaterialTheme.typography.labelLarge)
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    WakeWordSensitivity.entries.forEach { s ->
                        FilterChip(
                            selected = settings.wakeWordSensitivity == s,
                            onClick = { viewModel.setWakeWordSensitivity(s) },
                            label = { Text(s.displayName) },
                        )
                    }
                }
                when (wakeModel) {
                    WakeModelState.Ready -> Row(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text("Offline model: installed", style = MaterialTheme.typography.bodySmall, modifier = Modifier.weight(1f))
                        OutlinedButton(onClick = viewModel::deleteWakeModel) { Text("Remove") }
                    }
                    is WakeModelState.Downloading -> Column {
                        Text("Downloading… ${(wakeModel.progress * 100).toInt()}%", style = MaterialTheme.typography.bodySmall)
                        LinearProgressIndicator(progress = { wakeModel.progress }, modifier = Modifier.fillMaxWidth())
                    }
                    WakeModelState.Unpacking -> Text("Unpacking model…", style = MaterialTheme.typography.bodySmall)
                    is WakeModelState.Failed -> Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                        Text("Download failed: ${wakeModel.message}", color = MaterialTheme.colorScheme.error, style = MaterialTheme.typography.bodySmall)
                        Button(onClick = viewModel::downloadWakeModel) { Text("Retry download") }
                    }
                    WakeModelState.NotDownloaded -> Button(onClick = viewModel::downloadWakeModel) {
                        Text("Download offline model (40 MB)")
                    }
                }
            }

            HorizontalDivider()

            // Gemini Live
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(Modifier.weight(1f)) {
                    Text("Conversational Live DJ", style = MaterialTheme.typography.titleSmall)
                    Text(
                        "Gemini Live answers out loud and controls the music. Falls back to the classic DJ if it's slow.",
                        style = MaterialTheme.typography.bodySmall,
                    )
                }
                Switch(checked = settings.liveVoiceEnabled, onCheckedChange = viewModel::setLiveVoiceEnabled)
            }
            if (settings.liveVoiceEnabled) {
                FlowRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    AppSettings.SUGGESTED_LIVE_MODELS.forEach { model ->
                        FilterChip(
                            selected = settings.geminiLiveModel == model,
                            onClick = { viewModel.setLiveModel(model) },
                            label = { Text(model) },
                        )
                    }
                }
                OutlinedTextField(
                    value = liveModelDraft,
                    onValueChange = { liveModelDraft = it },
                    label = { Text("Live model ID") },
                    singleLine = true,
                    modifier = Modifier.fillMaxWidth(),
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    OutlinedButton(
                        onClick = { viewModel.setLiveModel(liveModelDraft) },
                        enabled = liveModelDraft.isNotBlank() && liveModelDraft != settings.geminiLiveModel,
                    ) { Text("Use model") }
                    Button(onClick = viewModel::testLiveVoice) { Text("Test voice") }
                }
                aux.liveTestResult?.let {
                    Text(it, style = MaterialTheme.typography.bodySmall, color = MaterialTheme.colorScheme.primary)
                }
            }
        }
    }
}
