package com.aidj.ytm.ui.components

import androidx.compose.animation.core.FastOutSlowInEasing
import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.aspectRatio
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Pause
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.SkipNext
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.aidj.ytm.playback.AiDjLiveState
import com.aidj.ytm.ui.PlaybackProgress
import com.aidj.ytm.ui.theme.CoverVisualStyle
import com.aidj.ytm.ui.theme.YtmColors
import com.aidj.ytm.ui.theme.YtmVisualCatalog

@Composable
fun CoverArtworkBox(
    style: CoverVisualStyle,
    modifier: Modifier = Modifier,
    cornerRadius: Dp = 12.dp,
    showBadge: Boolean = true,
    showPlayButton: Boolean = false,
    iconSize: Dp = 36.dp,
) {
    Box(
        modifier = modifier
            .aspectRatio(1f)
            .clip(RoundedCornerShape(cornerRadius))
            .background(
                Brush.linearGradient(
                    colors = listOf(style.gradientStart, style.gradientEnd),
                ),
            )
            .border(1.dp, Color.White.copy(alpha = 0.09f), RoundedCornerShape(cornerRadius)),
    ) {
        // Ambient radial spotlight + concentric vinyl rings
        Canvas(modifier = Modifier.fillMaxSize()) {
            val w = size.width
            val h = size.height
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        style.glowColor.copy(alpha = 0.55f),
                        style.glowColor.copy(alpha = 0.14f),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.8f, h * 0.2f),
                    radius = w * 0.78f,
                ),
            )
            drawRect(
                brush = Brush.radialGradient(
                    colors = listOf(
                        style.accentColor.copy(alpha = 0.25f),
                        Color.Transparent,
                    ),
                    center = Offset(w * 0.16f, h * 0.88f),
                    radius = w * 0.55f,
                ),
            )
            val ringCenter = Offset(w * 0.5f, h * 0.45f)
            listOf(0.24f, 0.35f, 0.46f).forEachIndexed { idx, factor ->
                drawCircle(
                    color = Color.White.copy(alpha = 0.09f - idx * 0.02f),
                    radius = w * factor,
                    center = ringCenter,
                    style = Stroke(width = 1.5f),
                )
            }
        }

        // Top-left accent dash
        Box(
            modifier = Modifier
                .align(Alignment.TopStart)
                .padding(10.dp)
                .width(20.dp)
                .height(3.dp)
                .clip(RoundedCornerShape(2.dp))
                .background(style.accentColor),
        )

        // Centered glass medallion with emblem icon
        Box(
            modifier = Modifier
                .align(Alignment.Center)
                .padding(bottom = if (showBadge) 16.dp else 0.dp)
                .size(iconSize * 1.65f)
                .clip(CircleShape)
                .background(style.glowColor.copy(alpha = 0.25f))
                .border(1.5.dp, style.accentColor.copy(alpha = 0.55f), CircleShape),
            contentAlignment = Alignment.Center,
        ) {
            Icon(
                imageVector = style.icon,
                contentDescription = null,
                tint = Color.White,
                modifier = Modifier.size(iconSize),
            )
        }

        if (showPlayButton) {
            Box(
                modifier = Modifier
                    .align(Alignment.BottomEnd)
                    .padding(10.dp)
                    .size(32.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.65f))
                    .border(1.dp, Color.White.copy(alpha = 0.22f), CircleShape),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.PlayArrow,
                    contentDescription = null,
                    tint = Color.White,
                    modifier = Modifier.size(18.dp),
                )
            }
        }

        if (showBadge) {
            Row(
                modifier = Modifier
                    .align(Alignment.BottomStart)
                    .padding(horizontal = 10.dp, vertical = 10.dp)
                    .clip(RoundedCornerShape(6.dp))
                    .background(Color.Black.copy(alpha = 0.56f))
                    .padding(horizontal = 8.dp, vertical = 4.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                Box(
                    modifier = Modifier
                        .size(6.dp)
                        .clip(CircleShape)
                        .background(style.accentColor),
                )
                Text(
                    text = style.badge,
                    style = MaterialTheme.typography.labelSmall,
                    color = Color.White,
                    maxLines = 1,
                )
            }
        }
    }
}

@Composable
fun AnimatedEqualizerIndicator(
    isActive: Boolean,
    color: Color = YtmColors.Crimson,
    modifier: Modifier = Modifier,
) {
    val transition = rememberInfiniteTransition(label = "eq")
    val bar1 by transition.animateFloat(
        initialValue = 0.28f,
        targetValue = 0.95f,
        animationSpec = infiniteRepeatable(
            animation = tween(420, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "b1",
    )
    val bar2 by transition.animateFloat(
        initialValue = 0.9f,
        targetValue = 0.25f,
        animationSpec = infiniteRepeatable(
            animation = tween(360, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "b2",
    )
    val bar3 by transition.animateFloat(
        initialValue = 0.4f,
        targetValue = 1.0f,
        animationSpec = infiniteRepeatable(
            animation = tween(520, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "b3",
    )
    val bar4 by transition.animateFloat(
        initialValue = 0.75f,
        targetValue = 0.3f,
        animationSpec = infiniteRepeatable(
            animation = tween(390, easing = FastOutSlowInEasing),
            repeatMode = RepeatMode.Reverse,
        ),
        label = "b4",
    )
    val heights = if (isActive) listOf(bar1, bar2, bar3, bar4) else listOf(0.35f, 0.55f, 0.42f, 0.3f)

    Row(
        modifier = modifier.height(16.dp),
        horizontalArrangement = Arrangement.spacedBy(2.5.dp),
        verticalAlignment = Alignment.Bottom,
    ) {
        heights.forEach { frac ->
            Box(
                modifier = Modifier
                    .width(3.dp)
                    .fillMaxHeight(frac)
                    .clip(RoundedCornerShape(2.dp))
                    .background(color),
            )
        }
    }
}

@Composable
fun YtmMiniPlayer(
    live: AiDjLiveState,
    progress: PlaybackProgress,
    onOpenNowPlaying: () -> Unit,
    onTogglePlayPause: () -> Unit,
    onSkipNext: () -> Unit,
    modifier: Modifier = Modifier,
) {
    if (live.nowPlayingTitle.isNullOrBlank()) return

    Column(
        modifier = modifier
            .fillMaxWidth()
            .background(Color(0xFF1C1C20))
            .clickable(onClick = onOpenNowPlaying),
    ) {
        HorizontalDivider(color = YtmColors.Hairline, thickness = 0.5.dp)
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 12.dp, vertical = 8.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            if (!live.nowPlayingArtworkUrl.isNullOrBlank() && !live.nowPlayingIsDjBreak) {
                AsyncImage(
                    model = live.nowPlayingArtworkUrl,
                    contentDescription = "Now Playing Artwork",
                    contentScale = ContentScale.Crop,
                    modifier = Modifier
                        .size(44.dp)
                        .clip(RoundedCornerShape(6.dp))
                        .background(YtmColors.SurfaceElevated),
                )
            } else {
                CoverArtworkBox(
                    style = YtmVisualCatalog.styleForStation("station_personal_ai"),
                    modifier = Modifier.size(44.dp),
                    cornerRadius = 6.dp,
                    showBadge = false,
                    iconSize = 18.dp,
                )
            }

            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = live.nowPlayingTitle.orEmpty(),
                    style = MaterialTheme.typography.titleSmall,
                    color = YtmColors.TextPrimary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
                Text(
                    text = live.nowPlayingArtist ?: live.stationTitle,
                    style = MaterialTheme.typography.bodySmall,
                    color = YtmColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }

            IconButton(onClick = onTogglePlayPause, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = if (live.isPlaybackRequested) Icons.Default.Pause else Icons.Default.PlayArrow,
                    contentDescription = if (live.isPlaybackRequested) "Pause" else "Play",
                    tint = Color.White,
                    modifier = Modifier.size(26.dp),
                )
            }
            IconButton(onClick = onSkipNext, modifier = Modifier.size(40.dp)) {
                Icon(
                    imageVector = Icons.Default.SkipNext,
                    contentDescription = "Next",
                    tint = Color.White,
                    modifier = Modifier.size(24.dp),
                )
            }
        }
        // Signature YT Music hairline progress bar along the bottom edge
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(2.dp)
                .background(Color.White.copy(alpha = 0.12f)),
        ) {
            Box(
                modifier = Modifier
                    .fillMaxWidth(progress.fraction)
                    .fillMaxHeight()
                    .background(YtmColors.Crimson),
            )
        }
    }
}

@Composable
fun YtmInlineNavButton(
    icon: ImageVector,
    label: String,
    onClick: () -> Unit,
) {
    IconButton(onClick = onClick, modifier = Modifier.size(48.dp)) {
        Icon(
            imageVector = icon,
            contentDescription = label,
            tint = YtmColors.TextPrimary,
            modifier = Modifier.size(24.dp),
        )
    }
}

fun formatTimestamp(ms: Long): String {
    if (ms <= 0L) return "0:00"
    val totalSeconds = ms / 1000L
    val minutes = totalSeconds / 60L
    val seconds = totalSeconds % 60L
    return "%d:%02d".format(minutes, seconds)
}
