package com.aidj.ytm.ui.theme

import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.AutoAwesome
import androidx.compose.material.icons.filled.Bolt
import androidx.compose.material.icons.filled.Explore
import androidx.compose.material.icons.filled.Favorite
import androidx.compose.material.icons.filled.GraphicEq
import androidx.compose.material.icons.filled.Nightlight
import androidx.compose.material.icons.filled.Piano
import androidx.compose.material.icons.filled.Radio
import androidx.compose.material.icons.filled.Shuffle
import androidx.compose.material.icons.filled.Star
import androidx.compose.material.icons.filled.Waves
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Typography
import androidx.compose.material3.darkColorScheme
import androidx.compose.runtime.Composable
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.sp
import com.aidj.ytm.core.model.SessionMoodState
import kotlin.math.abs

object YtmColors {
    val Background = Color(0xFF030303)
    val Surface = Color(0xFF0F0F0F)
    val SurfaceElevated = Color(0xFF1A1A1A)
    val SurfaceCard = Color(0xFF161618)
    val SurfacePill = Color(0xFF242428)
    val Hairline = Color(0x18FFFFFF)
    val HairlineStrong = Color(0x2BFFFFFF)

    val Crimson = Color(0xFFFF0033)
    val CrimsonGlow = Color(0xFFFF2A55)
    val CrimsonMuted = Color(0xFF3A0A16)

    val TextPrimary = Color(0xFFFFFFFF)
    val TextSecondary = Color(0xFFB8B8BE)
    val TextTertiary = Color(0xFF9A9AA2)

    val LockedInGreen = Color(0xFF22C55E)
    val DriftingAmber = Color(0xFFF59E0B)
    val PivotingMagenta = Color(0xFFE879F9)
    val VoiceCyan = Color(0xFF38BDF8)
}

private val YtmDarkColorScheme = darkColorScheme(
    primary = YtmColors.Crimson,
    onPrimary = Color.White,
    primaryContainer = YtmColors.CrimsonMuted,
    onPrimaryContainer = Color(0xFFFFD9DF),
    secondary = YtmColors.CrimsonGlow,
    onSecondary = Color.White,
    secondaryContainer = Color(0xFF26171C),
    onSecondaryContainer = Color(0xFFF5D0D8),
    tertiary = YtmColors.VoiceCyan,
    onTertiary = Color(0xFF031520),
    background = YtmColors.Background,
    onBackground = YtmColors.TextPrimary,
    surface = YtmColors.Surface,
    onSurface = YtmColors.TextPrimary,
    surfaceVariant = YtmColors.SurfaceElevated,
    onSurfaceVariant = YtmColors.TextSecondary,
    surfaceContainerLowest = YtmColors.Background,
    surfaceContainerLow = Color(0xFF101012),
    surfaceContainer = YtmColors.SurfaceCard,
    surfaceContainerHigh = YtmColors.SurfaceElevated,
    surfaceContainerHighest = YtmColors.SurfacePill,
    outline = YtmColors.HairlineStrong,
    outlineVariant = YtmColors.Hairline,
    error = Color(0xFFFF5252),
    onError = Color.White,
    errorContainer = Color(0xFF4C0D16),
    onErrorContainer = Color(0xFFFFDAD6),
)

private val YtmTypography = Typography(
    displaySmall = TextStyle(
        fontWeight = FontWeight.ExtraBold,
        fontSize = 30.sp,
        lineHeight = 36.sp,
        letterSpacing = (-0.6).sp,
    ),
    headlineMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 24.sp,
        lineHeight = 30.sp,
        letterSpacing = (-0.4).sp,
    ),
    headlineSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 20.sp,
        lineHeight = 26.sp,
        letterSpacing = (-0.25).sp,
    ),
    titleLarge = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 22.sp,
        lineHeight = 28.sp,
        letterSpacing = (-0.3).sp,
    ),
    titleMedium = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 16.sp,
        lineHeight = 22.sp,
        letterSpacing = (-0.1).sp,
    ),
    titleSmall = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodyLarge = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 15.sp,
        lineHeight = 22.sp,
    ),
    bodyMedium = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 14.sp,
        lineHeight = 20.sp,
    ),
    bodySmall = TextStyle(
        fontWeight = FontWeight.Normal,
        fontSize = 12.sp,
        lineHeight = 16.sp,
    ),
    labelLarge = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 13.sp,
        lineHeight = 18.sp,
    ),
    labelMedium = TextStyle(
        fontWeight = FontWeight.SemiBold,
        fontSize = 11.sp,
        lineHeight = 14.sp,
        letterSpacing = 0.4.sp,
    ),
    labelSmall = TextStyle(
        fontWeight = FontWeight.Bold,
        fontSize = 10.sp,
        lineHeight = 12.sp,
        letterSpacing = 0.8.sp,
    ),
)

@Composable
fun YtmAiDjTheme(content: @Composable () -> Unit) {
    MaterialTheme(
        colorScheme = YtmDarkColorScheme,
        typography = YtmTypography,
        content = content,
    )
}

data class CoverVisualStyle(
    val gradientStart: Color,
    val gradientEnd: Color,
    val glowColor: Color,
    val accentColor: Color,
    val badge: String,
    val icon: ImageVector,
)

object YtmVisualCatalog {
    fun styleForStation(stationId: String, isSaved: Boolean = false): CoverVisualStyle = when (stationId) {
        "station_personal_ai" -> CoverVisualStyle(
            gradientStart = Color(0xFF420618),
            gradientEnd = Color(0xFF0A0A0D),
            glowColor = Color(0xFFFF0033),
            accentColor = Color(0xFFFF335C),
            badge = "AI SUPERMIX",
            icon = Icons.Default.GraphicEq,
        )
        "station_drive_energy" -> CoverVisualStyle(
            gradientStart = Color(0xFF521605),
            gradientEnd = Color(0xFF0E080A),
            glowColor = Color(0xFFFF5500),
            accentColor = Color(0xFFFF9100),
            badge = "DRIVE TIME",
            icon = Icons.Default.Bolt,
        )
        "station_late_night" -> CoverVisualStyle(
            gradientStart = Color(0xFF170F42),
            gradientEnd = Color(0xFF070812),
            glowColor = Color(0xFF7C3AED),
            accentColor = Color(0xFFA78BFA),
            badge = "LATE NIGHT",
            icon = Icons.Default.Nightlight,
        )
        "station_deep_cuts" -> CoverVisualStyle(
            gradientStart = Color(0xFF05323E),
            gradientEnd = Color(0xFF070D12),
            glowColor = Color(0xFF00C2B8),
            accentColor = Color(0xFF2DD4BF),
            badge = "DISCOVER",
            icon = Icons.Default.Explore,
        )
        else -> {
            val palettes = listOf(
                Triple(Color(0xFF430F2F), Color(0xFFD91B60), Color(0xFFF472B6)),
                Triple(Color(0xFF0E2B46), Color(0xFF0284C7), Color(0xFF38BDF8)),
                Triple(Color(0xFF2F1854), Color(0xFF7C3AED), Color(0xFFC084FC)),
                Triple(Color(0xFF422209), Color(0xFFEA580C), Color(0xFFFB923C)),
                Triple(Color(0xFF08382D), Color(0xFF059669), Color(0xFF34D399)),
            )
            val pick = palettes[abs(stationId.hashCode()) % palettes.size]
            CoverVisualStyle(
                gradientStart = pick.first,
                gradientEnd = Color(0xFF0A0A0E),
                glowColor = pick.second,
                accentColor = pick.third,
                badge = if (isSaved) "SAVED VIBE" else "AI RADIO",
                icon = Icons.Default.Radio,
            )
        }
    }

    fun styleForPivot(pivotId: String): CoverVisualStyle = when (pivotId) {
        "pivot_more_energy" -> CoverVisualStyle(
            gradientStart = Color(0xFF571010),
            gradientEnd = Color(0xFF140808),
            glowColor = Color(0xFFFF1744),
            accentColor = Color(0xFFFF6E40),
            badge = "ENERGIZE",
            icon = Icons.Default.Bolt,
        )
        "pivot_chill_out" -> CoverVisualStyle(
            gradientStart = Color(0xFF0B2545),
            gradientEnd = Color(0xFF070D19),
            glowColor = Color(0xFF2563EB),
            accentColor = Color(0xFF60A5FA),
            badge = "CHILL",
            icon = Icons.Default.Waves,
        )
        "pivot_curveball" -> CoverVisualStyle(
            gradientStart = Color(0xFF3B0764),
            gradientEnd = Color(0xFF10061B),
            glowColor = Color(0xFFD946EF),
            accentColor = Color(0xFFF472B6),
            badge = "CURVEBALL",
            icon = Icons.Default.Shuffle,
        )
        "pivot_familiar" -> CoverVisualStyle(
            gradientStart = Color(0xFF422006),
            gradientEnd = Color(0xFF110A04),
            glowColor = Color(0xFFF59E0B),
            accentColor = Color(0xFFFBBF24),
            badge = "FAVORITES",
            icon = Icons.Default.Star,
        )
        "pivot_instrumental" -> CoverVisualStyle(
            gradientStart = Color(0xFF063327),
            gradientEnd = Color(0xFF06120E),
            glowColor = Color(0xFF10B981),
            accentColor = Color(0xFF34D399),
            badge = "GROOVES",
            icon = Icons.Default.Piano,
        )
        else -> CoverVisualStyle(
            gradientStart = Color(0xFF3B0764),
            gradientEnd = Color(0xFF10061B),
            glowColor = Color(0xFFD946EF),
            accentColor = Color(0xFFF472B6),
            badge = "VIBE",
            icon = Icons.Default.AutoAwesome,
        )
    }

    val likedSongsStyle = CoverVisualStyle(
        gradientStart = Color(0xFF6E0026),
        gradientEnd = Color(0xFF16051E),
        glowColor = Color(0xFFFF0033),
        accentColor = Color(0xFFFF4D88),
        badge = "LIKED RADIO",
        icon = Icons.Default.Favorite,
    )

    fun ambientAccentForMood(mood: SessionMoodState, isListening: Boolean): Color = when {
        isListening -> YtmColors.Crimson
        mood == SessionMoodState.LOCKED_IN -> Color(0xFF990A2E)
        mood == SessionMoodState.PIVOTING -> Color(0xFF6B188A)
        mood == SessionMoodState.VOICE_STEERED -> Color(0xFF0E4A6B)
        mood == SessionMoodState.DRIFTING -> Color(0xFF7A3A0A)
        else -> Color(0xFF4F091D)
    }
}
