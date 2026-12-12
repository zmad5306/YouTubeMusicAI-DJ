package com.aidj.ytm.ui.screens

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
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicTextField
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Close
import androidx.compose.material.icons.filled.DeleteOutline
import androidx.compose.material.icons.filled.PlayArrow
import androidx.compose.material.icons.filled.Search
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.SolidColor
import androidx.compose.ui.layout.ContentScale
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.tooling.preview.Devices
import androidx.compose.ui.tooling.preview.Preview
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import coil3.compose.AsyncImage
import com.aidj.ytm.core.database.SavedStationEntity
import com.aidj.ytm.core.model.BuiltInCatalog
import com.aidj.ytm.core.model.QuickVibePivot
import com.aidj.ytm.core.model.StationPreset
import com.aidj.ytm.core.model.Track
import com.aidj.ytm.core.model.YtmPlaylist
import com.aidj.ytm.ui.CompanionAuxState
import com.aidj.ytm.ui.components.CoverArtworkBox
import com.aidj.ytm.ui.theme.YtmAiDjTheme
import com.aidj.ytm.ui.theme.YtmColors
import com.aidj.ytm.ui.theme.YtmVisualCatalog

@Composable
fun StationsScreen(
    savedStations: List<SavedStationEntity>,
    aux: CompanionAuxState,
    onStartStation: (StationPreset) -> Unit,
    onStartSavedStation: (SavedStationEntity) -> Unit,
    onDeleteSavedStation: (String) -> Unit,
    onApplyQuickPivot: (QuickVibePivot) -> Unit,
    onStartLikedSongsRadio: () -> Unit,
    onStartPlaylistRadio: (YtmPlaylist) -> Unit,
    onSearchYtm: (String) -> Unit,
    onPlayTrack: (Track) -> Unit,
    modifier: Modifier = Modifier,
    navigationActions: @Composable () -> Unit = {},
) {
    var searchQuery by remember { mutableStateOf("") }

    BoxWithConstraints(
        modifier = modifier
            .fillMaxSize()
            .background(YtmColors.Background),
    ) {
        val isWidescreen = maxWidth >= 680.dp && maxWidth > maxHeight

        // Subtle YT Music Home atmospheric top glow
        Box(
            modifier = Modifier
                .fillMaxWidth()
                .height(260.dp)
                .background(
                    Brush.verticalGradient(
                        colors = listOf(
                            Color(0xFF47081C).copy(alpha = 0.50f),
                            Color(0xFF1A0A22).copy(alpha = 0.22f),
                            YtmColors.Background,
                        ),
                    ),
                ),
        )

        if (isWidescreen) {
            StationsWidescreenContent(
                maxWidth = maxWidth,
                maxHeight = maxHeight,
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                savedStations = savedStations,
                aux = aux,
                onStartStation = onStartStation,
                onStartSavedStation = onStartSavedStation,
                onDeleteSavedStation = onDeleteSavedStation,
                onApplyQuickPivot = onApplyQuickPivot,
                onStartLikedSongsRadio = onStartLikedSongsRadio,
                onStartPlaylistRadio = onStartPlaylistRadio,
                onSearchYtm = onSearchYtm,
                onPlayTrack = onPlayTrack,
                navigationActions = navigationActions,
            )
        } else {
            StationsPortraitContent(
                searchQuery = searchQuery,
                onSearchQueryChange = { searchQuery = it },
                savedStations = savedStations,
                aux = aux,
                onStartStation = onStartStation,
                onStartSavedStation = onStartSavedStation,
                onDeleteSavedStation = onDeleteSavedStation,
                onApplyQuickPivot = onApplyQuickPivot,
                onStartLikedSongsRadio = onStartLikedSongsRadio,
                onStartPlaylistRadio = onStartPlaylistRadio,
                onSearchYtm = onSearchYtm,
                onPlayTrack = onPlayTrack,
                navigationActions = navigationActions,
            )
        }
    }
}

/**
 * Zero-vertical-scroll YT Music widescreen home dashboard for Android Automotive / car screens.
 * Displays mood pivots + inline search, all AI Radio stations (including Liked Songs Radio),
 * and a horizontal library/saved-vibes shelf within a single viewport.
 */
@Composable
private fun StationsWidescreenContent(
    maxWidth: Dp,
    maxHeight: Dp,
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    savedStations: List<SavedStationEntity>,
    aux: CompanionAuxState,
    onStartStation: (StationPreset) -> Unit,
    onStartSavedStation: (SavedStationEntity) -> Unit,
    onDeleteSavedStation: (String) -> Unit,
    onApplyQuickPivot: (QuickVibePivot) -> Unit,
    onStartLikedSongsRadio: () -> Unit,
    onStartPlaylistRadio: (YtmPlaylist) -> Unit,
    onSearchYtm: (String) -> Unit,
    onPlayTrack: (Track) -> Unit,
    navigationActions: @Composable () -> Unit,
) {
    val isCompactHeight = maxHeight < 500.dp
    val stationArtSize = ((maxHeight - 230.dp) * 0.54f).coerceIn(112.dp, 184.dp)
    val shelfArtSize = ((maxHeight - 230.dp) * 0.44f).coerceIn(96.dp, 148.dp)

    Column(
        modifier = Modifier
            .fillMaxSize()
            .padding(
                horizontal = 24.dp,
                vertical = if (isCompactHeight) 10.dp else 16.dp,
            ),
        verticalArrangement = Arrangement.SpaceBetween,
    ) {
        // Row 1: Quick Vibe Pivot chips + compact YouTube Music Search bar
        Row(
            modifier = Modifier.fillMaxWidth(),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(16.dp),
        ) {
            LazyRow(
                modifier = Modifier.weight(1f),
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                itemsIndexed(
                    items = BuiltInCatalog.quickVibePivots,
                    key = { index, pivot -> "${index}_${pivot.id}" },
                ) { _, pivot ->
                    val visual = YtmVisualCatalog.styleForPivot(pivot.id)
                    Row(
                        modifier = Modifier
                            .height(42.dp)
                            .clip(RoundedCornerShape(10.dp))
                            .background(Color.White.copy(alpha = 0.10f))
                            .border(1.dp, YtmColors.Hairline, RoundedCornerShape(10.dp))
                            .clickable { onApplyQuickPivot(pivot) }
                            .padding(horizontal = 16.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                    ) {
                        Icon(
                            imageVector = visual.icon,
                            contentDescription = null,
                            tint = visual.accentColor,
                            modifier = Modifier.size(18.dp),
                        )
                        Text(
                            text = pivot.title,
                            style = MaterialTheme.typography.labelLarge,
                            color = YtmColors.TextPrimary,
                            maxLines = 1,
                        )
                    }
                }
            }

            // Compact inline search bar
            SearchBarPill(
                searchQuery = searchQuery,
                isSearching = aux.isSearching,
                onQueryChange = onSearchQueryChange,
                onSearch = { onSearchYtm(searchQuery) },
                modifier = Modifier.width((maxWidth * 0.32f).coerceIn(220.dp, 340.dp)),
            )
            navigationActions()
        }

        // Row 2: AI Radio Stations + Liked Songs AI Radio (all 5 fit cleanly edge-to-edge on ultrawide)
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Text(
                text = "AI Radio Stations",
                style = MaterialTheme.typography.titleLarge,
                color = YtmColors.TextPrimary,
            )
            if (maxWidth >= 1100.dp) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    BuiltInCatalog.defaultStations.forEach { preset ->
                        WidescreenStationTile(
                            preset = preset,
                            artSize = stationArtSize,
                            onClick = { onStartStation(preset) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    WidescreenLikedSongsTile(
                        artSize = stationArtSize,
                        onClick = onStartLikedSongsRadio,
                        modifier = Modifier.weight(1f),
                    )
                }
            } else {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(16.dp),
                ) {
                    itemsIndexed(
                        items = BuiltInCatalog.defaultStations,
                        key = { index, preset -> "${index}_${preset.id}" },
                    ) { _, preset ->
                        WidescreenStationTile(
                            preset = preset,
                            artSize = stationArtSize,
                            onClick = { onStartStation(preset) },
                            modifier = Modifier.width(stationArtSize + 150.dp),
                        )
                    }
                    item(key = "liked_songs_radio") {
                        WidescreenLikedSongsTile(
                            artSize = stationArtSize,
                            onClick = onStartLikedSongsRadio,
                            modifier = Modifier.width(stationArtSize + 150.dp),
                        )
                    }
                }
            }
        }

        // Row 3: Search Results (if active) OR Saved Vibes + YouTube Music Library Shelf
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            if (aux.searchResults.isNotEmpty()) {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.SpaceBetween,
                ) {
                    Text(
                        text = "Search Results",
                        style = MaterialTheme.typography.titleLarge,
                        color = YtmColors.TextPrimary,
                    )
                    Text(
                        text = "Tap any song to start an AI mix",
                        style = MaterialTheme.typography.bodySmall,
                        color = YtmColors.TextSecondary,
                    )
                }
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    itemsIndexed(
                        items = aux.searchResults,
                        key = { index, track -> "${index}_${track.videoId}" },
                    ) { _, track ->
                        WidescreenSearchTrackCard(
                            track = track,
                            artSize = shelfArtSize,
                            onClick = { onPlayTrack(track) },
                        )
                    }
                }
            } else {
                Text(
                    text = if (savedStations.isNotEmpty() || aux.userPlaylists.isNotEmpty()) {
                        "From Your Library & Saved Vibes"
                    } else {
                        "Your YouTube Music Library"
                    },
                    style = MaterialTheme.typography.titleLarge,
                    color = YtmColors.TextPrimary,
                )
                if (savedStations.isEmpty() && aux.userPlaylists.isEmpty()) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth()
                            .height(shelfArtSize + 24.dp)
                            .clip(RoundedCornerShape(14.dp))
                            .background(YtmColors.SurfaceCard)
                            .border(1.dp, YtmColors.Hairline, RoundedCornerShape(14.dp))
                            .padding(horizontal = 24.dp),
                        verticalAlignment = Alignment.CenterVertically,
                        horizontalArrangement = Arrangement.SpaceBetween,
                    ) {
                        Column(verticalArrangement = Arrangement.spacedBy(4.dp)) {
                            Text(
                                text = "Saved vibes & YouTube Music playlists appear here",
                                style = MaterialTheme.typography.titleMedium,
                                color = YtmColors.TextPrimary,
                            )
                            Text(
                                text = "Sign in to YouTube Music in Settings or tap Save Vibe while listening.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = YtmColors.TextSecondary,
                            )
                        }
                    }
                } else {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(16.dp),
                    ) {
                        itemsIndexed(
                            items = savedStations,
                            key = { index, saved -> "saved_${index}_${saved.id}" },
                        ) { _, saved ->
                            SavedStationCard(
                                saved = saved,
                                width = shelfArtSize,
                                onClick = { onStartSavedStation(saved) },
                                onDelete = { onDeleteSavedStation(saved.id) },
                            )
                        }
                        itemsIndexed(
                            items = aux.userPlaylists,
                            key = { index, pl -> "pl_${index}_${pl.playlistId}" },
                        ) { _, pl ->
                            PlaylistTileCard(
                                playlist = pl,
                                width = shelfArtSize,
                                onClick = { onStartPlaylistRadio(pl) },
                            )
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun StationsPortraitContent(
    searchQuery: String,
    onSearchQueryChange: (String) -> Unit,
    savedStations: List<SavedStationEntity>,
    aux: CompanionAuxState,
    onStartStation: (StationPreset) -> Unit,
    onStartSavedStation: (SavedStationEntity) -> Unit,
    onDeleteSavedStation: (String) -> Unit,
    onApplyQuickPivot: (QuickVibePivot) -> Unit,
    onStartLikedSongsRadio: () -> Unit,
    onStartPlaylistRadio: (YtmPlaylist) -> Unit,
    onSearchYtm: (String) -> Unit,
    onPlayTrack: (Track) -> Unit,
    navigationActions: @Composable () -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(bottom = 24.dp),
        verticalArrangement = Arrangement.spacedBy(22.dp),
    ) {
        // Mood chips and screen shortcuts share the same space.
        item {
            Row(
                modifier = Modifier.fillMaxWidth().padding(end = 8.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                LazyRow(
                    modifier = Modifier.weight(1f),
                    contentPadding = PaddingValues(horizontal = 16.dp),
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    itemsIndexed(
                        items = BuiltInCatalog.quickVibePivots,
                        key = { index, pivot -> "${index}_${pivot.id}" },
                    ) { _, pivot ->
                        val visual = YtmVisualCatalog.styleForPivot(pivot.id)
                        Row(
                            modifier = Modifier
                                .clip(RoundedCornerShape(8.dp))
                                .background(Color.White.copy(alpha = 0.10f))
                                .border(1.dp, YtmColors.Hairline, RoundedCornerShape(8.dp))
                                .clickable { onApplyQuickPivot(pivot) }
                                .padding(horizontal = 14.dp, vertical = 9.dp),
                            verticalAlignment = Alignment.CenterVertically,
                            horizontalArrangement = Arrangement.spacedBy(7.dp),
                        ) {
                            Icon(
                                imageVector = visual.icon,
                                contentDescription = null,
                                tint = visual.accentColor,
                                modifier = Modifier.size(16.dp),
                            )
                            Text(
                                text = pivot.title,
                                style = MaterialTheme.typography.labelLarge,
                                color = YtmColors.TextPrimary,
                            )
                        }
                    }
                }
                navigationActions()
            }
        }

        // Section: AI Radio Stations (2-column YT Music Mix Grid)
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SectionHeading(
                    eyebrow = "CURATED FOR YOU",
                    title = "AI Radio Stations",
                )

                val rows = BuiltInCatalog.defaultStations.chunked(2)
                rows.forEach { rowPresets ->
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        rowPresets.forEach { preset ->
                            StationGridCard(
                                preset = preset,
                                onClick = { onStartStation(preset) },
                                modifier = Modifier.weight(1f),
                            )
                        }
                        if (rowPresets.size == 1) {
                            Spacer(Modifier.weight(1f))
                        }
                    }
                }
            }
        }

        // Section: Your Saved Vibes (Horizontal Shelf)
        if (savedStations.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    SectionHeading(
                        eyebrow = "PERSONAL MIXES",
                        title = "Your Saved Vibes",
                        modifier = Modifier.padding(horizontal = 16.dp),
                    )
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        itemsIndexed(
                            items = savedStations,
                            key = { index, saved -> "${index}_${saved.id}" },
                        ) { _, saved ->
                            SavedStationCard(
                                saved = saved,
                                onClick = { onStartSavedStation(saved) },
                                onDelete = { onDeleteSavedStation(saved.id) },
                            )
                        }
                    }
                }
            }
        }

        // Section: From Your YouTube Music Library
        item {
            Column(
                modifier = Modifier.fillMaxWidth(),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SectionHeading(
                    eyebrow = "YOUTUBE MUSIC LIBRARY",
                    title = "Seed From Your Taste",
                    modifier = Modifier.padding(horizontal = 16.dp),
                )

                // Featured Liked Songs AI Radio Banner
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(horizontal = 16.dp)
                        .clip(RoundedCornerShape(14.dp))
                        .background(
                            Brush.horizontalGradient(
                                colors = listOf(
                                    Color(0xFF5D0020),
                                    Color(0xFF220A2A),
                                ),
                            ),
                        )
                        .border(1.dp, YtmColors.Crimson.copy(alpha = 0.4f), RoundedCornerShape(14.dp))
                        .clickable(onClick = onStartLikedSongsRadio)
                        .padding(14.dp),
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(14.dp),
                ) {
                    CoverArtworkBox(
                        style = YtmVisualCatalog.likedSongsStyle,
                        modifier = Modifier.size(64.dp),
                        cornerRadius = 10.dp,
                        showBadge = false,
                        iconSize = 26.dp,
                    )
                    Column(
                        modifier = Modifier.weight(1f),
                        verticalArrangement = Arrangement.spacedBy(3.dp),
                    ) {
                        Text(
                            text = "Liked Songs AI Radio",
                            style = MaterialTheme.typography.titleMedium,
                            color = Color.White,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "Anchored on your YouTube Music thumbs-up tracks & smart transitions",
                            style = MaterialTheme.typography.bodySmall,
                            color = Color.White.copy(alpha = 0.78f),
                            maxLines = 2,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                    Box(
                        modifier = Modifier
                            .size(40.dp)
                            .clip(CircleShape)
                            .background(Color.White),
                        contentAlignment = Alignment.Center,
                    ) {
                        Icon(
                            imageVector = Icons.Default.PlayArrow,
                            contentDescription = "Start Liked Songs AI Radio",
                            tint = YtmColors.Background,
                            modifier = Modifier.size(24.dp),
                        )
                    }
                }

                // User's YouTube Music Playlists Carousel
                if (aux.userPlaylists.isNotEmpty()) {
                    LazyRow(
                        contentPadding = PaddingValues(horizontal = 16.dp),
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        itemsIndexed(
                            items = aux.userPlaylists,
                            key = { index, pl -> "${index}_${pl.playlistId}" },
                        ) { _, pl ->
                            PlaylistTileCard(
                                playlist = pl,
                                onClick = { onStartPlaylistRadio(pl) },
                            )
                        }
                    }
                }
            }
        }

        // Section: Direct YouTube Music Search
        item {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 16.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                SectionHeading(
                    eyebrow = "DIRECT PLAYBACK",
                    title = "Search YouTube Music",
                )

                SearchBarPill(
                    searchQuery = searchQuery,
                    isSearching = aux.isSearching,
                    onQueryChange = onSearchQueryChange,
                    onSearch = { onSearchYtm(searchQuery) },
                    modifier = Modifier.fillMaxWidth(),
                )
            }
        }

        // Search Results Rows
        itemsIndexed(
            items = aux.searchResults,
            key = { index, track -> "${index}_${track.videoId}" },
        ) { _, track ->
            SearchResultTrackRow(
                track = track,
                onClick = { onPlayTrack(track) },
            )
        }
    }
}

@Composable
private fun SearchBarPill(
    searchQuery: String,
    isSearching: Boolean,
    onQueryChange: (String) -> Unit,
    onSearch: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .clip(RoundedCornerShape(50))
            .background(YtmColors.SurfaceElevated)
            .border(1.dp, YtmColors.HairlineStrong, RoundedCornerShape(50))
            .padding(start = 16.dp, end = 6.dp, top = 5.dp, bottom = 5.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Icon(
            imageVector = Icons.Default.Search,
            contentDescription = null,
            tint = YtmColors.TextSecondary,
            modifier = Modifier.size(18.dp),
        )
        Box(modifier = Modifier.weight(1f)) {
            if (searchQuery.isEmpty()) {
                Text(
                    text = "Search YouTube Music...",
                    style = MaterialTheme.typography.bodyMedium,
                    color = YtmColors.TextTertiary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
            BasicTextField(
                value = searchQuery,
                onValueChange = onQueryChange,
                singleLine = true,
                textStyle = MaterialTheme.typography.bodyMedium.copy(color = Color.White),
                cursorBrush = SolidColor(YtmColors.Crimson),
                modifier = Modifier.fillMaxWidth(),
            )
        }
        if (searchQuery.isNotEmpty()) {
            IconButton(
                onClick = { onQueryChange("") },
                modifier = Modifier.size(28.dp),
            ) {
                Icon(
                    imageVector = Icons.Default.Close,
                    contentDescription = "Clear search",
                    tint = YtmColors.TextSecondary,
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Box(
            modifier = Modifier
                .clip(RoundedCornerShape(50))
                .background(
                    if (searchQuery.isNotBlank() && !isSearching) {
                        YtmColors.Crimson
                    } else {
                        YtmColors.SurfacePill
                    },
                )
                .clickable(enabled = searchQuery.isNotBlank() && !isSearching, onClick = onSearch)
                .padding(horizontal = 14.dp, vertical = 7.dp),
            contentAlignment = Alignment.Center,
        ) {
            if (isSearching) {
                CircularProgressIndicator(
                    modifier = Modifier.size(15.dp),
                    strokeWidth = 2.dp,
                    color = Color.White,
                )
            } else {
                Text(
                    text = "Search",
                    style = MaterialTheme.typography.labelLarge,
                    color = if (searchQuery.isNotBlank()) Color.White else YtmColors.TextTertiary,
                )
            }
        }
    }
}

@Composable
private fun WidescreenStationTile(
    preset: StationPreset,
    artSize: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val style = YtmVisualCatalog.styleForStation(preset.id)
    Row(
        modifier = modifier
            .height(artSize)
            .clip(RoundedCornerShape(16.dp))
            .background(YtmColors.SurfaceCard)
            .border(1.dp, YtmColors.Hairline, RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CoverArtworkBox(
            style = style,
            modifier = Modifier.size(artSize - 20.dp),
            cornerRadius = 12.dp,
            showBadge = true,
            showPlayButton = true,
            iconSize = 28.dp,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = preset.title,
                style = MaterialTheme.typography.titleMedium,
                color = YtmColors.TextPrimary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = preset.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = YtmColors.TextSecondary,
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WidescreenLikedSongsTile(
    artSize: Dp,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .height(artSize)
            .clip(RoundedCornerShape(16.dp))
            .background(
                Brush.horizontalGradient(
                    colors = listOf(Color(0xFF5D0020), Color(0xFF220A2A)),
                ),
            )
            .border(1.dp, YtmColors.Crimson.copy(alpha = 0.45f), RoundedCornerShape(16.dp))
            .clickable(onClick = onClick)
            .padding(10.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        CoverArtworkBox(
            style = YtmVisualCatalog.likedSongsStyle,
            modifier = Modifier.size(artSize - 20.dp),
            cornerRadius = 12.dp,
            showBadge = true,
            showPlayButton = true,
            iconSize = 28.dp,
        )
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(5.dp),
        ) {
            Text(
                text = "Liked Songs AI Radio",
                style = MaterialTheme.typography.titleMedium,
                color = Color.White,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = "Anchored on your YouTube Music thumbs-up tracks",
                style = MaterialTheme.typography.bodySmall,
                color = Color.White.copy(alpha = 0.8f),
                maxLines = 3,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun WidescreenSearchTrackCard(
    track: Track,
    artSize: Dp,
    onClick: () -> Unit,
) {
    Column(
        modifier = Modifier
            .width(artSize)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(6.dp),
    ) {
        if (!track.artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = track.artworkUrl,
                contentDescription = track.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(artSize)
                    .clip(RoundedCornerShape(12.dp))
                    .background(YtmColors.SurfaceElevated)
                    .border(1.dp, YtmColors.Hairline, RoundedCornerShape(12.dp)),
            )
        } else {
            CoverArtworkBox(
                style = YtmVisualCatalog.styleForStation(track.videoId),
                modifier = Modifier.size(artSize),
                cornerRadius = 12.dp,
                showBadge = false,
                showPlayButton = true,
                iconSize = 26.dp,
            )
        }
        Text(
            text = track.title,
            style = MaterialTheme.typography.titleSmall,
            color = YtmColors.TextPrimary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = track.artist,
            style = MaterialTheme.typography.bodySmall,
            color = YtmColors.TextSecondary,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun SectionHeading(
    eyebrow: String,
    title: String,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier,
        verticalArrangement = Arrangement.spacedBy(2.dp),
    ) {
        Text(
            text = eyebrow,
            style = MaterialTheme.typography.labelSmall,
            color = YtmColors.TextSecondary,
        )
        Text(
            text = title,
            style = MaterialTheme.typography.headlineSmall,
            color = YtmColors.TextPrimary,
        )
    }
}

@Composable
private fun StationGridCard(
    preset: StationPreset,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val style = YtmVisualCatalog.styleForStation(preset.id)
    Column(
        modifier = modifier
            .clip(RoundedCornerShape(14.dp))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(8.dp),
    ) {
        CoverArtworkBox(
            style = style,
            modifier = Modifier.fillMaxWidth(),
            cornerRadius = 14.dp,
            showBadge = true,
            showPlayButton = true,
            iconSize = 32.dp,
        )
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = preset.title,
                style = MaterialTheme.typography.titleSmall,
                color = YtmColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = preset.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = YtmColors.TextSecondary,
                maxLines = 2,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SavedStationCard(
    saved: SavedStationEntity,
    onClick: () -> Unit,
    onDelete: () -> Unit,
    width: Dp = 148.dp,
) {
    val style = YtmVisualCatalog.styleForStation(saved.id, isSaved = true)
    Column(
        modifier = Modifier
            .width(width)
            .clip(RoundedCornerShape(12.dp))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        Box(modifier = Modifier.fillMaxWidth()) {
            CoverArtworkBox(
                style = style,
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 12.dp,
                showBadge = true,
                showPlayButton = true,
                iconSize = 26.dp,
            )
            Box(
                modifier = Modifier
                    .align(Alignment.TopEnd)
                    .padding(8.dp)
                    .size(28.dp)
                    .clip(CircleShape)
                    .background(Color.Black.copy(alpha = 0.55f))
                    .clickable(onClick = onDelete),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Default.DeleteOutline,
                    contentDescription = "Delete ${saved.title}",
                    tint = Color.White.copy(alpha = 0.85f),
                    modifier = Modifier.size(16.dp),
                )
            }
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = saved.title,
                style = MaterialTheme.typography.titleSmall,
                color = YtmColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = saved.subtitle,
                style = MaterialTheme.typography.bodySmall,
                color = YtmColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun PlaylistTileCard(
    playlist: YtmPlaylist,
    onClick: () -> Unit,
    width: Dp = 136.dp,
) {
    Column(
        modifier = Modifier
            .width(width)
            .clip(RoundedCornerShape(10.dp))
            .clickable(onClick = onClick),
        verticalArrangement = Arrangement.spacedBy(7.dp),
    ) {
        if (!playlist.artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = playlist.artworkUrl,
                contentDescription = playlist.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .fillMaxWidth()
                    .aspectRatio(1f)
                    .clip(RoundedCornerShape(10.dp))
                    .background(YtmColors.SurfaceElevated)
                    .border(1.dp, YtmColors.Hairline, RoundedCornerShape(10.dp)),
            )
        } else {
            CoverArtworkBox(
                style = YtmVisualCatalog.styleForStation(playlist.playlistId, isSaved = true),
                modifier = Modifier.fillMaxWidth(),
                cornerRadius = 10.dp,
                showBadge = false,
                showPlayButton = true,
                iconSize = 26.dp,
            )
        }
        Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
            Text(
                text = playlist.title,
                style = MaterialTheme.typography.titleSmall,
                color = YtmColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = playlist.subtitle ?: "Playlist",
                style = MaterialTheme.typography.bodySmall,
                color = YtmColors.TextSecondary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}

@Composable
private fun SearchResultTrackRow(
    track: Track,
    onClick: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clickable(onClick = onClick)
            .padding(horizontal = 16.dp, vertical = 6.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        if (!track.artworkUrl.isNullOrBlank()) {
            AsyncImage(
                model = track.artworkUrl,
                contentDescription = track.title,
                contentScale = ContentScale.Crop,
                modifier = Modifier
                    .size(52.dp)
                    .clip(RoundedCornerShape(8.dp))
                    .background(YtmColors.SurfaceElevated),
            )
        } else {
            CoverArtworkBox(
                style = YtmVisualCatalog.styleForStation(track.videoId),
                modifier = Modifier.size(52.dp),
                cornerRadius = 8.dp,
                showBadge = false,
                iconSize = 20.dp,
            )
        }
        Column(
            modifier = Modifier.weight(1f),
            verticalArrangement = Arrangement.spacedBy(2.dp),
        ) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                color = YtmColors.TextPrimary,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(5.dp),
            ) {
                if (track.isExplicit) {
                    Box(
                        modifier = Modifier
                            .clip(RoundedCornerShape(3.dp))
                            .background(Color.White.copy(alpha = 0.16f))
                            .padding(horizontal = 4.dp, vertical = 1.dp),
                    ) {
                        Text(
                            text = "E",
                            style = MaterialTheme.typography.labelSmall,
                            color = YtmColors.TextSecondary,
                        )
                    }
                }
                Text(
                    text = track.artist,
                    style = MaterialTheme.typography.bodySmall,
                    color = YtmColors.TextSecondary,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        Icon(
            imageVector = Icons.Default.PlayArrow,
            contentDescription = "Play song",
            tint = YtmColors.TextSecondary,
            modifier = Modifier.size(22.dp),
        )
    }
}

private val previewSavedStations = listOf(
    SavedStationEntity(
        id = "custom_1",
        title = "90s Coastal Hip-Hop",
        subtitle = "Hip-Hop • Funk • Golden Era",
        seedPrompt = "90s hip hop",
        createdAtEpochMs = 0L,
        lastPlayedEpochMs = 0L,
    ),
    SavedStationEntity(
        id = "custom_2",
        title = "Rainy Sunday Acoustic",
        subtitle = "Indie Folk • Acoustic",
        seedPrompt = "rainy acoustic",
        createdAtEpochMs = 0L,
        lastPlayedEpochMs = 0L,
    ),
)

private val previewAux = CompanionAuxState(
    userPlaylists = listOf(
        YtmPlaylist("pl1", "Highway Anthems", "48 tracks"),
        YtmPlaylist("pl2", "Synthwave Focus", "32 tracks"),
        YtmPlaylist("pl3", "Weekend Chill", "64 tracks"),
    ),
)

@Preview(name = "Stations Home (Phone)", device = Devices.PHONE, showSystemUi = true)
@Composable
private fun StationsScreenPreview() {
    YtmAiDjTheme {
        StationsScreen(
            savedStations = previewSavedStations,
            aux = previewAux,
            onStartStation = {},
            onStartSavedStation = {},
            onDeleteSavedStation = {},
            onApplyQuickPivot = {},
            onStartLikedSongsRadio = {},
            onStartPlaylistRadio = {},
            onSearchYtm = {},
            onPlayTrack = {},
        )
    }
}

@Preview(
    name = "Stations Home (2026 Frontier 12.3\")",
    device = "spec:width=1824dp,height=656dp,dpi=160",
)
@Composable
private fun StationsCarPreview() {
    YtmAiDjTheme {
        StationsScreen(
            savedStations = previewSavedStations,
            aux = previewAux,
            onStartStation = {},
            onStartSavedStation = {},
            onDeleteSavedStation = {},
            onApplyQuickPivot = {},
            onStartLikedSongsRadio = {},
            onStartPlaylistRadio = {},
            onSearchYtm = {},
            onPlayTrack = {},
        )
    }
}
