package com.aidj.ytm.ui.screens

import androidx.compose.animation.animateColorAsState
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.filled.Send
import androidx.compose.material.icons.automirrored.filled.VolumeOff
import androidx.compose.material.icons.automirrored.filled.VolumeUp
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.BookmarkAdd
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.FavoriteBorder
import androidx.compose.material.icons.filled.Mic
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material.icons.filled.SkipPrevious
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Slider
import androidx.compose.material3.SliderDefaults
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.draw.shadow
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.aidj.ytm.core.model.SessionMoodState
import com.aidj.ytm.core.model.VibeProfile
import com.aidj.ytm.playback.AiDjLiveState
import com.aidj.ytm.ui.PlaybackProgress
import com.aidj.ytm.ui.components.AnimatedEqualizerIndicator
import com.aidj.ytm.ui.components.CoverArtworkBox
import com.aidj.ytm.ui.components.formatTimestamp
import com.aidj.ytm.ui.theme.YtmAiDjTheme
import com.aidj.ytm.ui.theme.YtmColors
import com.aidj.ytm.ui.theme.YtmVisualCatalog

@Composable
fun NowPlayingScreen(
    live: AiDjLiveState,
    progress: PlaybackProgress,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onSeekTo: (Long) -> Unit,
    onTalkToDj: () -> Unit,
    onLoveTrack: () -> Unit,
    onPivotVibe: () -> Unit,
    onSaveStation: () -> Unit,
    onToggleDjVoice: () -> Unit,
    onSteerWithText: (String) -> Unit,
    modifier: Modifier = Modifier,
    navigationActions: @Composable () -> Unit = {},
) {
    var steeringText by remember { mutableStateOf("") }
    var isScrubbing by remember { mutableStateOf(false) }
    var scrubFraction by remember { mutableFloatStateOf(0f) }

    val ambientColor by animateColorAsState(
        targetValue = YtmVisualCatalog.ambientAccentForMood(live.moodState, live.isListeningForVoice),
        animationSpec = tween(700),
        label = "ambientGlow",
    )

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(YtmColors.Background),
    ) {
        val isWidescreen = maxWidth >= 680.dp && maxWidth > maxHeight

        if (isWidescreen) {
            // Subtle horizontal ambient glow behind artwork on wide car/infotainment screens
            Box(
                modifier = Modifier
                    .fillMaxSize()
                    .background(
                        Brush.horizontalGradient(
                            colors = listOf(
                                ambientColor.copy(alpha = 0.42f),
                                ambientColor.copy(alpha = 0.14f),
                                YtmColors.Background,
                            ),
                        ),
                    ),
            )

            NowPlayingWidescreenContent(
                live = live,
                progress = progress,
                ambientColor = ambientColor,
                maxHeight = maxHeight,
                isScrubbing = isScrubbing,
                scrubFraction = scrubFraction,
                onScrubChange = { frac ->
                    isScrubbing = true
                    scrubFraction = frac
                },
                onScrubFinished = {
                    if (progress.durationMs > 0L) {
                        onSeekTo((scrubFraction * progress.durationMs).toLong())
                    }
                    isScrubbing = false
                },
                onTogglePlayPause = onTogglePlayPause,
                onSkipPrevious = onSkipPrevious,
                onSkipNext = onSkipNext,
                onTalkToDj = onTalkToDj,
                onLoveTrack = onLoveTrack,
                onPivotVibe = onPivotVibe,
                onSaveStation = onSaveStation,
                onToggleDjVoice = onToggleDjVoice,
                navigationActions = navigationActions,
            )
        } else {
            // Atmospheric YT Music gradient wash flowing down from top on portrait mobile
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .height(440.dp)
                    .background(
                        Brush.verticalGradient(
                            colors = listOf(
                                ambientColor.copy(alpha = 0.55f),
                                ambientColor.copy(alpha = 0.22f),
                                YtmColors.Background,
                            ),
                        ),
                    ),
            )

            NowPlayingPortraitContent(
                live = live,
                progress = progress,
                ambientColor = ambientColor,
                isScrubbing = isScrubbing,
                scrubFraction = scrubFraction,
                onScrubChange = { frac ->
                    isScrubbing = true
                    scrubFraction = frac
                },
                onScrubFinished = {
                    if (progress.durationMs > 0L) {
                        onSeekTo((scrubFraction * progress.durationMs).toLong())
                    }
                    isScrubbing = false
                },
                steeringText = steeringText,
                onSteeringTextChange = { steeringText = it },
                onSubmitSteering = {
                    if (steeringText.isNotBlank()) {
                        onSteerWithText(steeringText)
                        steeringText = ""
                    }
                },
                onTogglePlayPause = onTogglePlayPause,
                onSkipPrevious = onSkipPrevious,
                onSkipNext = onSkipNext,
                onTalkToDj = onTalkToDj,
                onLoveTrack = onLoveTrack,
                onPivotVibe = onPivotVibe,
                onSaveStation = onSaveStation,
                onToggleDjVoice = onToggleDjVoice,
                navigationActions = navigationActions,
            )
        }
    }
}

/**
 * Clean, zero-scroll 2-pane YT Music widescreen cockpit layout for Android Automotive / car
 * displays (such as the 12.3" 1920x720 Nissan Frontier screen) and landscape tablets.
 */
@Composable
private fun NowPlayingWidescreenContent(
    live: AiDjLiveState,
    progress: PlaybackProgress,
    ambientColor: Color,
    maxHeight: Dp,
    isScrubbing: Boolean,
    scrubFraction: Float,
    onScrubChange: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onTalkToDj: () -> Unit,
    onLoveTrack: () -> Unit,
    onPivotVibe: () -> Unit,
    onSaveStation: () -> Unit,
    onToggleDjVoice: () -> Unit,
    navigationActions: @Composable () -> Unit,
) {
    val artSize = (maxHeight - 64.dp).coerceIn(220.dp, 460.dp)
    val isCompactHeight = maxHeight < 500.dp

    Box(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                horizontal = 48.dp,
                vertical = if (isCompactHeight) 14.dp else 28.dp,
            ),
        contentAlignment = Alignment.Center,
    ) {
        Row(
            modifier = Modifier
                .widthIn(max = 1380.dp)
                .fillMaxWidth()
                .fillMaxHeight(),
            horizontalArrangement = Arrangement.spacedBy(52.dp),
            verticalAlignment = Alignment.CenterVertically,
        ) {
            // Left: Large Hero Square Album Artwork
            Box(
                modifier = Modifier.size(artSize),
                contentAlignment = Alignment.Center,
            ) {
                HeroAlbumArtwork(
                    live = live,
                    ambientColor = ambientColor,
                    modifier = Modifier.fillMaxSize(),
                    cornerRadius = 20.dp,
                    iconSize = if (isCompactHeight) 48.dp else 72.dp,
                )
            }

            // Right: Track Metadata, Scrubber, Large Car-Safe Transport & DJ Action Pills
            Column(
                modifier = Modifier
                    .weight(1f)
                    .fillMaxHeight(),
                verticalArrangement = Arrangement.SpaceEvenly,
            ) {
                // Active station context & live thinking banner
                Column(verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        Row(
                            modifier = Modifier.weight(1f),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(12.dp),
                        ) {
                            Text(
                                text = "AI RADIO • ${live.stationTitle.uppercase()}",
                                style = MaterialTheme.typography.labelLarge,
                                color = YtmColors.TextSecondary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                                modifier = Modifier.weight(1f, fill = false),
                            )
                            if (live.statusBanner != null || live.isThinking) {
                                Row(
                                    modifier = Modifier
                                        .weight(1f, fill = false)
                                        .clip(RoundedCornerShape(50))
                                        .background(Color.White.copy(alpha = 0.09f))
                                        .border(1.dp, YtmColors.Hairline, RoundedCornerShape(50))
                                        .padding(horizontal = 14.dp, vertical = 5.dp),
                                    verticalAlignment = Alignment.CenterVertically,
                                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                                ) {
                                    if (live.isThinking) {
                                        CircularProgressIndicator(
                                            modifier = Modifier.size(14.dp),
                                            strokeWidth = 2.dp,
                                            color = YtmColors.Crimson,
                                        )
                                    } else {
                                        Icon(
                                            imageVector = Icons.Default.AutoAwesome,
                                            contentDescription = null,
                                            tint = YtmColors.CrimsonGlow,
                                            modifier = Modifier.size(14.dp),
                                        )
                                    }
                                    Text(
                                        text = live.statusBanner ?: "Curating next tracks...",
                                        style = MaterialTheme.typography.labelMedium,
                                        color = YtmColors.TextPrimary,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                        navigationActions()
                    }
                    live.activeVibe?.let { vibe ->
                        Text(
                            text = "${vibe.summary} • Energy ${vibe.energy}/10 • ${vibe.tempoFeel}",
                            style = MaterialTheme.typography.bodyMedium,
                            color = YtmColors.TextTertiary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }

                // Track Title + Artist + Car-Sized Love & Save buttons
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = live.nowPlayingTitle ?: "Pick a station or talk to your DJ",
                            style = if (isCompactHeight) {
                                MaterialTheme.typography.headlineSmall
                            } else {
                                MaterialTheme.typography.headlineLarge
                            },
                            color = YtmColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = live.nowPlayingArtist ?: "Ready whenever you are",
                            style = MaterialTheme.typography.titleLarge,
                            color = YtmColors.TextSecondary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Row(
                        horizontalArrangement = Arrangement.spacedBy(6.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        IconButton(
                            onClick = onLoveTrack,
                            modifier = Modifier.size(56.dp),
                        ) {
                            Icon(
                                imageVector = if (live.isCurrentTrackLoved) {
                                    Icons.Default.Favorite
                                } else {
                                    Icons.Default.FavoriteBorder
                                },
                                contentDescription = "Love Track",
                                tint = if (live.isCurrentTrackLoved) YtmColors.Crimson else Color.White,
                                modifier = Modifier.size(32.dp),
                            )
                        }
                        IconButton(
                            onClick = onSaveStation,
                            modifier = Modifier.size(56.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Default.BookmarkAdd,
                                contentDescription = "Save Vibe Station",
                                tint = YtmColors.TextSecondary,
                                modifier = Modifier.size(30.dp),
                            )
                        }
                    }
                }

                // YT Music Scrub Bar & Timestamps
                ScrubProgressSection(
                    progress = progress,
                    isScrubbing = isScrubbing,
                    scrubFraction = scrubFraction,
                    onScrubChange = onScrubChange,
                    onScrubFinished = onScrubFinished,
                )

                // Large Car-Friendly Transport Controls Row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(
                        onClick = onPivotVibe,
                        modifier = Modifier.size(56.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.Shuffle,
                            contentDescription = "Switch Direction",
                            tint = Color.White.copy(alpha = 0.85f),
                            modifier = Modifier.size(30.dp),
                        )
                    }
                    IconButton(
                        onClick = onSkipPrevious,
                        modifier = Modifier.size(64.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipPrevious,
                            contentDescription = "Previous",
                            tint = Color.White,
                            modifier = Modifier.size(46.dp),
                        )
                    }
                    val playButtonSize = if (isCompactHeight) 70.dp else 86.dp
                    Box(
                        modifier = Modifier
                            .size(playButtonSize)
                            .shadow(16.dp, CircleShape)
                            .clip(CircleShape)
                            .background(Color.White)
                            .clickable(onClick = onTogglePlayPause),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = if (live.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                            contentDescription = if (live.isPlaying) "Pause" else "Play",
                            tint = YtmColors.Background,
                            modifier = Modifier.size(if (isCompactHeight) 40.dp else 50.dp),
                        )
                    }
                    IconButton(
                        onClick = onSkipNext,
                        modifier = Modifier.size(64.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Default.SkipNext,
                            contentDescription = "Next",
                            tint = Color.White,
                            modifier = Modifier.size(46.dp),
                        )
                    }
                    IconButton(
                        onClick = onToggleDjVoice,
                        modifier = Modifier.size(56.dp),
                    ) {
                        Icon(
                            imageVector = if (live.djVoiceEnabled) {
                                Icons.AutoMirrored.Filled.VolumeUp
                            } else {
                                Icons.AutoMirrored.Filled.VolumeOff
                            },
                            contentDescription = "Toggle DJ Voice",
                            tint = if (live.djVoiceEnabled) Color.White else YtmColors.TextTertiary,
                            modifier = Modifier.size(30.dp),
                        )
                    }
                }

                // Car-Friendly Action Strip (Talk to DJ primary + quick steering pills)
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    val listening = live.isListeningForVoice
                    Row(
                        modifier = Modifier
                            .height(52.dp)
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (listening) YtmColors.Crimson
                                else YtmColors.Crimson.copy(alpha = 0.24f),
                            )
                            .border(
                                1.5.dp,
                                if (listening) YtmColors.CrimsonGlow else YtmColors.Crimson.copy(alpha = 0.8f),
                                RoundedCornerShape(50),
                            )
                            .clickable(onClick = onTalkToDj)
                            .padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        if (listening) {
                            AnimatedEqualizerIndicator(isActive = true, color = Color.White)
                        } else {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(22.dp),
                            )
                        }
                        Text(
                            text = if (listening) "Listening..." else "Talk to DJ",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                        )
                    }

                    PlayerActionPill(
                        icon = Icons.Default.Shuffle,
                        label = "Switch Vibe",
                        onClick = onPivotVibe,
                        tall = true,
                    )
                    PlayerActionPill(
                        icon = if (live.isCurrentTrackLoved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        label = if (live.isCurrentTrackLoved) "Loved" else "Jamming",
                        iconTint = if (live.isCurrentTrackLoved) YtmColors.Crimson else Color.White,
                        onClick = onLoveTrack,
                        tall = true,
                    )
                    PlayerActionPill(
                        icon = Icons.Default.BookmarkAdd,
                        label = "Save Station",
                        onClick = onSaveStation,
                        tall = true,
                    )
                }
            }
        }
    }
}

@Composable
private fun NowPlayingPortraitContent(
    live: AiDjLiveState,
    progress: PlaybackProgress,
    ambientColor: Color,
    isScrubbing: Boolean,
    scrubFraction: Float,
    onScrubChange: (Float) -> Unit,
    onScrubFinished: () -> Unit,
    steeringText: String,
    onSteeringTextChange: (String) -> Unit,
    onSubmitSteering: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipPrevious: () -> Unit,
    onSkipNext: () -> Unit,
    onTalkToDj: () -> Unit,
    onLoveTrack: () -> Unit,
    onPivotVibe: () -> Unit,
    onSaveStation: () -> Unit,
    onToggleDjVoice: () -> Unit,
    navigationActions: @Composable () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Active Station Context Strip
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 20.dp),
                horizontalAlignment = Alignment.CenterHorizontally,
                verticalArrangement = Arrangement.spacedBy(4.dp),
            ) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(4.dp),
                    ) {
                        Text(
                            text = "PLAYING FROM AI RADIO",
                            style = MaterialTheme.typography.labelSmall,
                            color = YtmColors.TextSecondary,
                        )
                        Text(
                            text = live.stationTitle,
                            style = MaterialTheme.typography.titleSmall,
                            color = YtmColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    navigationActions()
                }
                live.activeVibe?.let { vibe ->
                    Text(
                        text = "${vibe.summary} • Energy ${vibe.energy}/10 • ${vibe.tempoFeel}",
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                if (live.statusBanner != null || live.isThinking) {
                    Spacer(Modifier.height(2.dp))
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(Color.White.copy(alpha = 0.08f))
                            .border(1.dp, YtmColors.Hairline, RoundedCornerShape(50))
                            .padding(horizontal = 12.dp, vertical = 5.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (live.isThinking) {
                            CircularProgressIndicator(
                                modifier = Modifier.size(13.dp),
                                strokeWidth = 2.dp,
                                color = YtmColors.Crimson,
                            )
                        } else {
                            Icon(
                                imageVector = Icons.Default.AutoAwesome,
                                contentDescription = null,
                                tint = YtmColors.CrimsonGlow,
                                modifier = Modifier.size(13.dp),
                            )
                        }
                        Text(
                            text = live.statusBanner ?: "Curating next tracks...",
                            style = MaterialTheme.typography.labelMedium,
                            color = YtmColors.TextPrimary,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        // Hero Album Artwork (YT Music large rounded square)
        item {
            Box(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 28.dp),
                contentAlignment = Alignment.Center,
            ) {
                HeroAlbumArtwork(
                    live = live,
                    ambientColor = ambientColor,
                    modifier = Modifier
                        .fillMaxWidth()
                        .widthIn(max = 320.dp)
                        .aspectRatio(1f),
                    cornerRadius = 16.dp,
                    iconSize = 54.dp,
                )
            }
        }

        // Track Title + Artist + Inline Like / Save Controls
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 22.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.SpaceBetween,
            ) {
                Column(
                    modifier = Modifier.weight(1f),
                    verticalArrangement = Arrangement.spacedBy(3.dp),
                ) {
                    Text(
                        text = live.nowPlayingTitle ?: "Pick a station or talk to your DJ",
                        style = MaterialTheme.typography.headlineSmall,
                        color = YtmColors.TextPrimary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                    Text(
                        text = live.nowPlayingArtist ?: "Ready whenever you are",
                        style = MaterialTheme.typography.bodyLarge,
                        color = YtmColors.TextSecondary,
                        maxLines = 1,
                        overflow = TextOverflow.Ellipsis,
                    )
                }
                Row(verticalAlignment = Alignment.CenterVertically) {
                    IconButton(onClick = onLoveTrack) {
                        Icon(
                            imageVector = if (live.isCurrentTrackLoved) {
                                Icons.Default.Favorite
                            } else {
                                Icons.Default.FavoriteBorder
                            },
                            contentDescription = "Love Track",
                            tint = if (live.isCurrentTrackLoved) YtmColors.Crimson else Color.White,
                            modifier = Modifier.size(26.dp),
                        )
                    }
                    IconButton(onClick = onSaveStation) {
                        Icon(
                            imageVector = Icons.Default.BookmarkAdd,
                            contentDescription = "Save Vibe Station",
                            tint = YtmColors.TextSecondary,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }
            }
        }

        // YT Music Scrub Bar & Timestamps
        item {
            Box(modifier = Modifier.padding(horizontal = 18.dp)) {
                ScrubProgressSection(
                    progress = progress,
                    isScrubbing = isScrubbing,
                    scrubFraction = scrubFraction,
                    onScrubChange = onScrubChange,
                    onScrubFinished = onScrubFinished,
                )
            }
        }

        // Signature YT Music Transport Controls Row
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                horizontalArrangement = Arrangement.SpaceEvenly,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onPivotVibe) {
                    Icon(
                        imageVector = Icons.Default.Shuffle,
                        contentDescription = "Switch Direction",
                        tint = Color.White.copy(alpha = 0.85f),
                        modifier = Modifier.size(24.dp),
                    )
                }
                IconButton(
                    onClick = onSkipPrevious,
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipPrevious,
                        contentDescription = "Previous",
                        tint = Color.White,
                        modifier = Modifier.size(36.dp),
                    )
                }
                Box(
                    modifier = Modifier
                        .size(68.dp)
                        .shadow(12.dp, CircleShape)
                        .clip(CircleShape)
                        .background(Color.White)
                        .clickable(onClick = onTogglePlayPause),
                    contentAlignment = Alignment.Center,
                ) {
                    Icon(
                        imageVector = if (live.isPlaying) Icons.Default.Pause else Icons.Default.PlayArrow,
                        contentDescription = if (live.isPlaying) "Pause" else "Play",
                        tint = YtmColors.Background,
                        modifier = Modifier.size(38.dp),
                    )
                }
                IconButton(
                    onClick = onSkipNext,
                    modifier = Modifier.size(52.dp),
                ) {
                    Icon(
                        imageVector = Icons.Default.SkipNext,
                        contentDescription = "Next",
                        tint = Color.White,
                        modifier = Modifier.size(36.dp),
                    )
                }
                IconButton(onClick = onToggleDjVoice) {
                    Icon(
                        imageVector = if (live.djVoiceEnabled) {
                            Icons.AutoMirrored.Filled.VolumeUp
                        } else {
                            Icons.AutoMirrored.Filled.VolumeOff
                        },
                        contentDescription = "Toggle DJ Voice",
                        tint = if (live.djVoiceEnabled) Color.White else YtmColors.TextTertiary,
                        modifier = Modifier.size(24.dp),
                    )
                }
            }
        }

        // YT Music Action Pills Row (Talk to DJ primary + quick steering actions)
        item {
            LazyRow(
                modifier = Modifier.fillMaxWidth(),
                contentPadding = PaddingValues(horizontal = 20.dp),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                item {
                    val listening = live.isListeningForVoice
                    Row(
                        modifier = Modifier
                            .clip(RoundedCornerShape(50))
                            .background(
                                if (listening) YtmColors.Crimson
                                else YtmColors.Crimson.copy(alpha = 0.2f),
                            )
                            .border(
                                1.dp,
                                if (listening) YtmColors.CrimsonGlow else YtmColors.Crimson.copy(alpha = 0.7f),
                                RoundedCornerShape(50),
                            )
                            .clickable(onClick = onTalkToDj)
                            .padding(horizontal = 16.dp, vertical = 10.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        if (listening) {
                            AnimatedEqualizerIndicator(isActive = true, color = Color.White)
                        } else {
                            Icon(
                                imageVector = Icons.Default.Mic,
                                contentDescription = null,
                                tint = Color.White,
                                modifier = Modifier.size(18.dp),
                            )
                        }
                        Text(
                            text = if (listening) "Listening..." else "Talk to DJ",
                            style = MaterialTheme.typography.labelLarge,
                            color = Color.White,
                        )
                    }
                }
                item {
                    PlayerActionPill(
                        icon = Icons.Default.Shuffle,
                        label = "Switch Vibe",
                        onClick = onPivotVibe,
                    )
                }
                item {
                    PlayerActionPill(
                        icon = if (live.isCurrentTrackLoved) Icons.Default.Favorite else Icons.Default.FavoriteBorder,
                        label = if (live.isCurrentTrackLoved) "Loved" else "Jamming",
                        iconTint = if (live.isCurrentTrackLoved) YtmColors.Crimson else Color.White,
                        onClick = onLoveTrack,
                    )
                }
                item {
                    PlayerActionPill(
                        icon = Icons.Default.BookmarkAdd,
                        label = "Save Station",
                        onClick = onSaveStation,
                    )
                }
            }
        }

        // Sleek Dark Text Steering Bar
        item {
            Box(modifier = Modifier.padding(horizontal = 20.dp)) {
                TextSteeringPill(
                    steeringText = steeringText,
                    onValueChange = onSteeringTextChange,
                    onSubmit = onSubmitSteering,
                )
            }
        }
    }
}

@Composable
private fun HeroAlbumArtwork(
    live: AiDjLiveState,
    ambientColor: Color,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 16.dp,
    iconSize: Dp = 54.dp,
) {
    val artModifier = modifier.shadow(
        elevation = 28.dp,
        shape = RoundedCornerShape(cornerRadius),
        ambientColor = ambientColor,
        spotColor = ambientColor,
    )

    if (!live.nowPlayingArtworkUrl.isNullOrBlank() && !live.nowPlayingIsDjBreak) {
        AsyncImage(
            model = live.nowPlayingArtworkUrl,
            contentDescription = "Album Art",
            contentScale = ContentScale.Crop,
            modifier = artModifier
                .clip(RoundedCornerShape(cornerRadius))
                .background(YtmColors.SurfaceCard)
                .border(1.dp, YtmColors.HairlineStrong, RoundedCornerShape(cornerRadius)),
        )
    } else {
        Box(modifier = artModifier) {
            CoverArtworkBox(
                style = YtmVisualCatalog.styleForStation("station_personal_ai"),
                modifier = Modifier.fillMaxSize(),
                cornerRadius = cornerRadius,
                showBadge = true,
                iconSize = iconSize,
            )
            if (live.nowPlayingIsDjBreak || live.isListeningForVoice) {
                Row(
                    modifier = Modifier
                        .align(Alignment.TopEnd)
                        .padding(14.dp)
                        .clip(RoundedCornerShape(50))
                        .background(YtmColors.Crimson)
                        .padding(horizontal = 10.dp, vertical = 5.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    AnimatedEqualizerIndicator(
                        isActive = true,
                        color = Color.White,
                    )
                    Text(
                        text = if (live.isListeningForVoice) "LISTENING" else "ON AIR",
                        style = MaterialTheme.typography.labelSmall,
                        color = Color.White,
                    )
                }
            }
        }
    }
}

@Composable
private fun ScrubProgressSection(
    progress: PlaybackProgress,
    isScrubbing: Boolean,
    scrubFraction: Float,
    onScrubChange: (Float) -> Unit,
    onScrubFinished: () -> Unit,
) {
    val displayedFraction = if (isScrubbing) scrubFraction else progress.fraction
    val displayedPositionMs = if (isScrubbing && progress.durationMs > 0L) {
        (scrubFraction * progress.durationMs).toLong()
    } else {
        progress.positionMs
    }

    Column(modifier = Modifier.fillMaxWidth()) {
        Slider(
            value = displayedFraction,
            onValueChange = onScrubChange,
            onValueChangeFinished = onScrubFinished,
            enabled = progress.durationMs > 0L,
            colors = SliderDefaults.colors(
                thumbColor = Color.White,
                activeTrackColor = Color.White,
                inactiveTrackColor = Color.White.copy(alpha = 0.22f),
                disabledThumbColor = Color.White.copy(alpha = 0.3f),
                disabledActiveTrackColor = Color.White.copy(alpha = 0.2f),
                disabledInactiveTrackColor = Color.White.copy(alpha = 0.12f),
            ),
            modifier = Modifier.fillMaxWidth(),
        )
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 4.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
        ) {
            Text(
                text = formatTimestamp(displayedPositionMs),
                style = MaterialTheme.typography.bodySmall,
                color = YtmColors.TextSecondary,
            )
            Text(
                text = formatTimestamp(progress.durationMs),
                style = MaterialTheme.typography.bodySmall,
                color = YtmColors.TextSecondary,
            )
        }
    }
}

@Composable
private fun TextSteeringPill(
    steeringText: String,
    onValueChange: (String) -> Unit,
    onSubmit: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(50))
            .background(YtmColors.SurfaceElevated)
            .border(1.dp, YtmColors.HairlineStrong, RoundedCornerShape(50))
            .padding(start = 16.dp, end = 6.dp, top = 6.dp, bottom = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Box(modifier = Modifier.weight(1f)) {
            if (steeringText.isEmpty()) {
                Text(
                    text = "Tell the DJ what to play next...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = YtmColors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = steeringText,
                onValueChange = onValueChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = Color.White),
                cursorBrush = SolidColor(YtmColors.Crimson),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        Box(
            modifier = Modifier
                .size(36.dp)
                .clip(CircleShape)
                .background(
                    if (steeringText.isNotBlank()) YtmColors.Crimson else YtmColors.SurfacePill,
                )
                .clickable(enabled = steeringText.isNotBlank(), onClick = onSubmit),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = Icons.AutoMirrored.Filled.Send,
                contentDescription = "Steer DJ",
                tint = if (steeringText.isNotBlank()) Color.White else YtmColors.TextTertiary,
                modifier = Modifier.size(16.dp),
            )
        }
    }
}

@Composable
private fun PlayerActionPill(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
    iconTint: Color = Color.White,
    tall: Boolean = false,
) {
    Row(
        modifier = Modifier
            .then(if (tall) Modifier.height(52.dp) else Modifier)
            .clip(RoundedCornerShape(50))
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, YtmColors.Hairline, RoundedCornerShape(50))
            .clickable(onClick = onClick)
            .padding(horizontal = if (tall) 20.dp else 14.dp, vertical = if (tall) 0.dp else 10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = iconTint,
            modifier = Modifier.size(if (tall) 20.dp else 17.dp),
        )
        Text(
            text = label,
            style = if (tall) MaterialTheme.typography.titleSmall else MaterialTheme.typography.labelLarge,
            color = Color.White,
            maxLines = 1,
        )
    }
}

private val previewLiveState = AiDjLiveState(
    stationTitle = "My Personal AI DJ",
    activeVibe = VibeProfile(
        summary = "Late-night synthwave & indie pop",
        genres = listOf("Synthwave", "Indie Pop"),
        energy = 7,
        tempoFeel = "Cruising",
        era = "2020s",
    ),
    moodState = SessionMoodState.LOCKED_IN,
    isPlaying = true,
    nowPlayingTitle = "Midnight City",
    nowPlayingArtist = "M83 • Hurry Up, We're Dreaming",
    isCurrentTrackLoved = true,
    statusBanner = "Locked in — staying on this vibe!",
)

@Preview(name = "Now Playing (Phone)", device = Devices.PHONE, showSystemUi = true)
@Composable
private fun NowPlayingScreenPreview() {
    YtmAiDjTheme {
        NowPlayingScreen(
            live = previewLiveState,
            progress = PlaybackProgress(positionMs = 94_000L, durationMs = 243_000L),
            onTogglePlayPause = {},
            onSkipPrevious = {},
            onSkipNext = {},
            onSeekTo = {},
            onTalkToDj = {},
            onLoveTrack = {},
            onPivotVibe = {},
            onSaveStation = {},
            onToggleDjVoice = {},
            onSteerWithText = {},
        )
    }
}

@Preview(
    name = "Now Playing (2026 Frontier 12.3\")",
    device = "spec:width=1824dp,height=656dp,dpi=160",
)
@Composable
private fun NowPlayingCarPreview() {
    YtmAiDjTheme {
        NowPlayingScreen(
            live = previewLiveState,
            progress = PlaybackProgress(positionMs = 94_000L, durationMs = 243_000L),
            onTogglePlayPause = {},
            onSkipPrevious = {},
            onSkipNext = {},
            onSeekTo = {},
            onTalkToDj = {},
            onLoveTrack = {},
            onPivotVibe = {},
            onSaveStation = {},
            onToggleDjVoice = {},
            onSteerWithText = {},
        )
    }
}
