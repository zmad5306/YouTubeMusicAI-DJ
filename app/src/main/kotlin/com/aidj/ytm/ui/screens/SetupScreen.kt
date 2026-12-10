package com.aidj.ytm.ui.screens

import android.Manifest
import androidx.activity.compose.rememberLauncherForActivityResult
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.ArrowBack
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.DirectionsCar
import androidx.compose.material.icons.filled.Key
import androidx.compose.material.icons.filled.MusicNote
import androidx.compose.material.icons.filled.RecordVoiceOver
import androidx.compose.material.icons.filled.Tune
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.OutlinedTextFieldDefaults
import androidx.compose.material3.Switch
import androidx.compose.material3.SwitchDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.dp
import com.aidj.ytm.core.datastore.YtmCredentials
import com.aidj.ytm.core.model.AppSettings
import com.aidj.ytm.core.model.DjPersonaPreset
import com.aidj.ytm.core.model.DjTalkFrequency
import com.aidj.ytm.core.model.MicSourcePreference
import com.aidj.ytm.ui.CompanionAuxState
import com.aidj.ytm.ui.components.YtmInlineNavButton
import com.aidj.ytm.ui.theme.YtmAiDjTheme
import com.aidj.ytm.ui.theme.YtmColors

@Composable
fun SetupScreen(
    hasGeminiKey: Boolean,
    ytmCreds: YtmCredentials?,
    settings: AppSettings,
    aux: CompanionAuxState,
    onOpenYtmLogin: () -> Unit,
    onSignOutYtm: () -> Unit,
    onSaveGeminiApiKey: (String) -> Unit,
    onTestGeminiConnection: () -> Unit,
    onSelectPersona: (DjPersonaPreset) -> Unit,
    onSelectTalkFrequency: (DjTalkFrequency) -> Unit,
    onSetSyncLikesToYtm: (Boolean) -> Unit,
    onSetMicSource: (MicSourcePreference) -> Unit,
    onUpdateModels: (String, String) -> Unit,
    modifier: Modifier = Modifier,
    onBack: (() -> Unit)? = null,
) {
    var apiKeyDraft by remember { mutableStateOf("") }
    var directorModelDraft by remember(settings.geminiDirectorModel) {
        mutableStateOf(settings.geminiDirectorModel)
    }
    var ttsModelDraft by remember(settings.geminiTtsModel) {
        mutableStateOf(settings.geminiTtsModel)
    }

    val permLauncher = rememberLauncherForActivityResult(
        contract = ActivityResultContracts.RequestMultiplePermissions(),
    ) {}

    val ytmSignedIn = ytmCreds?.isSignedIn == true

    val accountCards: @Composable () -> Unit = {
        SettingsGroupCard(
            icon = Icons.Default.MusicNote,
            title = "YouTube Music Account",
            statusLabel = if (ytmSignedIn) "Connected" else "Sign in required",
            statusActive = ytmSignedIn,
            onBack = onBack,
        ) {
            Text(
                text = if (ytmSignedIn) {
                    "Liked Songs, personal playlists, listening history, and Premium audio streams are active."
                } else {
                    "Connect your YouTube Music account to unlock Liked Songs Radio, playlists, and Premium streams."
                },
                style = MaterialTheme.typography.bodySmall,
                color = YtmColors.TextSecondary,
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                YtmPrimaryButton(
                    text = if (ytmSignedIn) "Reconnect YTM" else "Sign in to YouTube Music",
                    onClick = onOpenYtmLogin,
                )
                if (ytmSignedIn) {
                    YtmSecondaryButton(text = "Sign out", onClick = onSignOutYtm)
                }
            }
        }

        SettingsGroupCard(
            icon = Icons.Default.Key,
            title = "Gemini AI Engine",
            statusLabel = if (hasGeminiKey) "Key Encrypted" else "Not configured",
            statusActive = hasGeminiKey,
        ) {
            Text(
                text = if (hasGeminiKey) {
                    "API key is encrypted in Android Keystore via Tink AEAD."
                } else {
                    "Add your Gemini API key to enable live AI music curation and spoken radio DJ breaks."
                },
                style = MaterialTheme.typography.bodySmall,
                color = YtmColors.TextSecondary,
            )
            YtmOutlinedField(
                value = apiKeyDraft,
                onValueChange = { apiKeyDraft = it },
                label = "Paste Gemini API Key",
            )
            Row(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                YtmPrimaryButton(
                    text = "Save Key",
                    onClick = {
                        onSaveGeminiApiKey(apiKeyDraft)
                        apiKeyDraft = ""
                    },
                    enabled = apiKeyDraft.isNotBlank(),
                )
                YtmSecondaryButton(
                    text = "Test Connection",
                    onClick = onTestGeminiConnection,
                )
            }
            aux.geminiTestResult?.let {
                Text(
                    text = it,
                    style = MaterialTheme.typography.bodySmall,
                    color = if (it.startsWith("Connected")) YtmColors.LockedInGreen else YtmColors.CrimsonGlow,
                )
            }
        }

        SettingsGroupCard(
            icon = Icons.Default.DirectionsCar,
            title = "Android Auto & Voice",
            statusLabel = "Car Ready",
            statusActive = true,
        ) {
            Text(
                text = "Grant microphone & notification permissions for Talk-to-DJ steering in the car. " +
                    "For sideloaded builds, open Android Auto Settings → tap Version 10× → Developer Settings → enable Unknown sources.",
                style = MaterialTheme.typography.bodySmall,
                color = YtmColors.TextSecondary,
            )
            YtmPrimaryButton(
                text = "Grant Mic & Notification Permissions",
                onClick = {
                    permLauncher.launch(
                        arrayOf(
                            Manifest.permission.RECORD_AUDIO,
                            Manifest.permission.POST_NOTIFICATIONS,
                        ),
                    )
                },
            )
        }
    }

    val djAndModelsCards: @Composable () -> Unit = {
        SettingsGroupCard(
            icon = Icons.Default.RecordVoiceOver,
            title = "AI DJ Persona & Radio Style",
        ) {
            Text(
                text = "HOST PERSONALITY",
                style = MaterialTheme.typography.labelSmall,
                color = YtmColors.TextSecondary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DjPersonaPreset.entries.forEach { preset ->
                    YtmSelectPill(
                        label = preset.displayName,
                        selected = settings.djPersona == preset,
                        onClick = { onSelectPersona(preset) },
                    )
                }
            }
            Text(
                text = settings.djPersona.description,
                style = MaterialTheme.typography.bodySmall,
                color = YtmColors.TextSecondary,
            )

            HorizontalDivider(color = YtmColors.Hairline)

            Text(
                text = "TALK FREQUENCY",
                style = MaterialTheme.typography.labelSmall,
                color = YtmColors.TextSecondary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                DjTalkFrequency.entries.forEach { freq ->
                    YtmSelectPill(
                        label = freq.displayName,
                        selected = settings.djTalkFrequency == freq,
                        onClick = { onSelectTalkFrequency(freq) },
                    )
                }
            }

            HorizontalDivider(color = YtmColors.Hairline)

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(2.dp),
                ) {
                    Text(
                        text = "Sync Likes to YouTube Music",
                        style = MaterialTheme.typography.titleSmall,
                        color = YtmColors.TextPrimary,
                    )
                    Text(
                        text = "Tapping Love also sends Thumbs-Up to YTM",
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmColors.TextSecondary,
                    )
                }
                Switch(
                    checked = settings.syncLikesToYtm,
                    onCheckedChange = onSetSyncLikesToYtm,
                    colors = SwitchDefaults.colors(
                        checkedThumbColor = Color.White,
                        checkedTrackColor = YtmColors.Crimson,
                        uncheckedThumbColor = YtmColors.TextSecondary,
                        uncheckedTrackColor = YtmColors.SurfacePill,
                        uncheckedBorderColor = YtmColors.HairlineStrong,
                    ),
                )
            }

            HorizontalDivider(color = YtmColors.Hairline)

            Text(
                text = "MICROPHONE SOURCE",
                style = MaterialTheme.typography.labelSmall,
                color = YtmColors.TextSecondary,
            )
            FlowRow(
                horizontalArrangement = Arrangement.spacedBy(8.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                MicSourcePreference.entries.forEach { mic ->
                    YtmSelectPill(
                        label = mic.displayName,
                        selected = settings.micSource == mic,
                        onClick = { onSetMicSource(mic) },
                    )
                }
            }
        }

        SettingsGroupCard(
            icon = Icons.Default.Tune,
            title = "Advanced Gemini Models",
        ) {
            YtmOutlinedField(
                value = directorModelDraft,
                onValueChange = { directorModelDraft = it },
                label = "Director Model ID",
            )
            YtmOutlinedField(
                value = ttsModelDraft,
                onValueChange = { ttsModelDraft = it },
                label = "TTS Model ID",
            )
            YtmSecondaryButton(
                text = "Apply Model IDs",
                onClick = { onUpdateModels(directorModelDraft, ttsModelDraft) },
            )
            aux.feedbackMessage?.let { msg ->
                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.AutoAwesome,
                        contentDescription = null,
                        tint = YtmColors.CrimsonGlow,
                        modifier = Modifier.size(14.dp),
                    )
                    Text(
                        text = msg,
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmColors.TextPrimary,
                    )
                }
            }
        }
    }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(YtmColors.Background),
    ) {
        val isWidescreen = maxWidth >= 680.dp && maxWidth > maxHeight

        if (isWidescreen) {
            Row(
                modifier = Modifier
                    .fillMaxSize()
                    .padding(horizontal = 24.dp, vertical = 14.dp),
                horizontalArrangement = Arrangement.spacedBy(20.dp),
            ) {
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            accountCards()
                        }
                    }
                }
                LazyColumn(
                    modifier = Modifier
                        .weight(1f)
                        .fillMaxHeight(),
                    contentPadding = PaddingValues(bottom = 16.dp),
                    verticalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    item {
                        Column(verticalArrangement = Arrangement.spacedBy(14.dp)) {
                            djAndModelsCards()
                        }
                    }
                }
            }
        } else {
            LazyColumn(
                modifier = Modifier.fillMaxSize(),
                contentPadding = PaddingValues(horizontal = 16.dp, vertical = 12.dp),
                verticalArrangement = Arrangement.spacedBy(16.dp),
            ) {
                item {
                    Column(verticalArrangement = Arrangement.spacedBy(16.dp)) {
                        accountCards()
                        djAndModelsCards()
                    }
                }
                item { Spacer(Modifier.height(12.dp)) }
            }
        }
    }
}

@Composable
private fun SettingsGroupCard(
    icon: ImageVector,
    title: String,
    statusLabel: String? = null,
    statusActive: Boolean = false,
    onBack: (() -> Unit)? = null,
    content: @Composable () -> Unit,
) {
    Column(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(16.dp))
            .background(YtmColors.SurfaceCard)
            .border(1.dp, YtmColors.Hairline, RoundedCornerShape(16.dp))
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Row(
                modifier = Modifier.weight(1f),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                if (onBack != null) {
                    YtmInlineNavButton(Icons.AutoMirrored.Filled.ArrowBack, "Back", onClick = onBack)
                } else {
                    Box(
                        modifier = Modifier
                            .size(34.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(YtmColors.Crimson.copy(alpha = 0.16f)),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = icon,
                            contentDescription = null,
                            tint = YtmColors.CrimsonGlow,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
                Text(
                    text = title,
                    style = MaterialTheme.typography.titleMedium,
                    color = YtmColors.TextPrimary,
                )
            }
            if (statusLabel != null) {
                val dotColor = if (statusActive) YtmColors.LockedInGreen else YtmColors.CrimsonGlow
                Row(
                    modifier = Modifier
                        .clip(RoundedCornerShape(50))
                        .background(dotColor.copy(alpha = 0.14f))
                        .padding(horizontal = 9.dp, vertical = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(5.dp),
                ) {
                    Box(
                        modifier = Modifier
                            .size(6.dp)
                            .clip(CircleShape)
                            .background(dotColor),
                    )
                    Text(
                        text = statusLabel,
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
        }
        content()
    }
}

@Composable
private fun YtmPrimaryButton(
    text: String,
    onClick: () -> Unit,
    enabled: Boolean = true,
) {
    Button(
        onClick = onClick,
        enabled = enabled,
        shape = RoundedCornerShape(50),
        colors = ButtonDefaults.buttonColors(
            containerColor = Color.White,
            contentColor = YtmColors.Background,
            disabledContainerColor = YtmColors.SurfacePill,
            disabledContentColor = YtmColors.TextTertiary,
        ),
        contentPadding = PaddingValues(horizontal = 18.dp, vertical = 10.dp),
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun YtmSecondaryButton(
    text: String,
    onClick: () -> Unit,
) {
    OutlinedButton(
        onClick = onClick,
        shape = RoundedCornerShape(50),
        border = ButtonDefaults.outlinedButtonBorder(enabled = true).copy(
            brush = SolidColor(YtmColors.HairlineStrong),
        ),
        colors = ButtonDefaults.outlinedButtonColors(
            contentColor = Color.White,
        ),
        contentPadding = PaddingValues(horizontal = 16.dp, vertical = 10.dp),
    ) {
        Text(text = text, style = MaterialTheme.typography.labelLarge)
    }
}

@Composable
private fun YtmSelectPill(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(50))
            .background(if (selected) Color.White else YtmColors.SurfaceElevated)
            .border(
                1.dp,
                if (selected) Color.White else YtmColors.Hairline,
                RoundedCornerShape(50),
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 14.dp, vertical = 8.dp),
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelLarge,
            color = if (selected) YtmColors.Background else YtmColors.TextPrimary,
        )
    }
}

@Composable
private fun YtmOutlinedField(
    value: String,
    onValueChange: (String) -> Unit,
    label: String,
) {
    OutlinedTextField(
        value = value,
        onValueChange = onValueChange,
        label = { Text(label) },
        singleLine = true,
        shape = RoundedCornerShape(12.dp),
        colors = OutlinedTextFieldDefaults.colors(
            focusedBorderColor = YtmColors.Crimson,
            unfocusedBorderColor = YtmColors.HairlineStrong,
            focusedLabelColor = YtmColors.CrimsonGlow,
            unfocusedLabelColor = YtmColors.TextSecondary,
            focusedTextColor = Color.White,
            unfocusedTextColor = Color.White,
            cursorColor = YtmColors.Crimson,
            focusedContainerColor = YtmColors.SurfaceElevated,
            unfocusedContainerColor = YtmColors.SurfaceElevated,
        ),
        modifier = Modifier.fillMaxWidth(),
    )
}

@Preview(name = "Setup & Settings (YT Music Dark)", device = Devices.PHONE, showSystemUi = true)
@Composable
private fun SetupScreenPreview() {
    YtmAiDjTheme {
        SetupScreen(
            hasGeminiKey = true,
            ytmCreds = YtmCredentials(cookie = "SAPISID=preview"),
            settings = AppSettings(),
            aux = CompanionAuxState(geminiTestResult = "Connected to Gemini (gemini-3.8-flash)!"),
            onOpenYtmLogin = {},
            onSignOutYtm = {},
            onSaveGeminiApiKey = {},
            onTestGeminiConnection = {},
            onSelectPersona = {},
            onSelectTalkFrequency = {},
            onSetSyncLikesToYtm = {},
            onSetMicSource = {},
            onUpdateModels = { _, _ -> },
        )
    }
}
