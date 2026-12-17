package com.freewave.app.ui.ytm

import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.NotificationsActive
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.SystemUpdate
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.remember
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.preferences.DefaultMusicSource
import com.freewave.app.data.remote.ytm.YtmShelfEntry
import com.freewave.app.data.remote.ytm.YtmTrackItem
import com.freewave.app.playback.PlaybackUiState
import com.freewave.app.playback.cache.OfflineDownloadEntry
import com.freewave.app.playback.toPlaybackTrack
import com.freewave.app.ui.playback.TrackArtworkBadge
import com.freewave.app.ui.theme.liquidGlass
import dev.chrisbanes.haze.HazeState
import java.util.Calendar

fun timeOfDayGreeting(
    hourOfDay: Int = Calendar.getInstance().get(Calendar.HOUR_OF_DAY),
): String = when (hourOfDay) {
    in 5..11 -> "Good morning"
    in 12..16 -> "Good afternoon"
    in 17..21 -> "Good evening"
    else -> "Late night"
}

@Composable
fun YtmHomeScreen(
    uiState: YtmHomeUiState,
    playbackState: PlaybackUiState,
    downloadsById: Map<String, OfflineDownloadEntry> = emptyMap(),
    recentlyPlayed: List<TrackEntity> = emptyList(),
    activeSource: DefaultMusicSource = DefaultMusicSource.YTM,
    spotifyConnected: Boolean = false,
    updateAvailable: Boolean = false,
    onUpdateBadgeClick: () -> Unit = {},
    onOpenPermissionsClick: (() -> Unit)? = null,
    onSelectSource: (DefaultMusicSource) -> Unit = {},
    onPlayRecentlyPlayed: (List<TrackEntity>, Int) -> Unit = { _, _ -> },
    hazeState: HazeState?,
    contentPadding: PaddingValues,
    onRefresh: () -> Unit,
    onLoadMore: () -> Unit,
    onPlayTrack: (YtmTrackItem) -> Unit,
    onPlayNext: (YtmTrackItem) -> Unit,
    onAddToQueue: (YtmTrackItem) -> Unit,
    onDownloadTrack: (YtmTrackItem) -> Unit = {},
    onRemoveDownload: (String) -> Unit = {},
    onOpenBrowse: (browseId: String, params: String?) -> Unit,
) {
    val greeting = remember { timeOfDayGreeting() }
    val jumpBackItems = remember(recentlyPlayed) { recentlyPlayed.take(6) }

    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = contentPadding.calculateTopPadding() + 12.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Minimal Liquid Glass Top Studio Header (greeting + brand + YTM/Spotify pill + badges)
        item {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .liquidGlass(hazeState = hazeState, cornerRadius = 22.dp, useRefraction = false)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = greeting,
                        style = MaterialTheme.typography.labelSmall,
                        color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                        maxLines = 1,
                    )
                    Text(
                        text = "FreeWave",
                        style = MaterialTheme.typography.titleLarge,
                        fontWeight = FontWeight.Bold,
                        maxLines = 1,
                    )
                }

                Row(
                    verticalAlignment = Alignment.CenterVertically,
                    horizontalArrangement = Arrangement.spacedBy(6.dp),
                ) {
                    GlassSourceSwitcherPill(
                        activeSource = activeSource,
                        spotifyConnected = spotifyConnected,
                        onSelectSource = onSelectSource,
                    )
                    if (updateAvailable) {
                        Box(
                            modifier = Modifier
                                .size(34.dp)
                                .clip(CircleShape)
                                .background(MaterialTheme.colorScheme.primary.copy(alpha = 0.22f))
                                .clickable(onClick = onUpdateBadgeClick),
                            contentAlignment = Alignment.Center,
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.SystemUpdate,
                                contentDescription = "Update Available",
                                tint = MaterialTheme.colorScheme.primary,
                                modifier = Modifier.size(18.dp),
                            )
                            Box(
                                modifier = Modifier
                                    .align(Alignment.TopEnd)
                                    .padding(6.dp)
                                    .size(7.dp)
                                    .clip(CircleShape)
                                    .background(MaterialTheme.colorScheme.secondary),
                            )
                        }
                    } else if (onOpenPermissionsClick != null) {
                        IconButton(
                            onClick = onOpenPermissionsClick,
                            modifier = Modifier.size(34.dp),
                        ) {
                            Icon(
                                imageVector = Icons.Rounded.NotificationsActive,
                                contentDescription = "Permissions Guard",
                                modifier = Modifier.size(17.dp),
                                tint = MaterialTheme.colorScheme.secondary,
                            )
                        }
                    }
                    IconButton(
                        onClick = onRefresh,
                        modifier = Modifier.size(34.dp),
                    ) {
                        Icon(
                            imageVector = Icons.Rounded.Refresh,
                            contentDescription = "Refresh Home Feed",
                            modifier = Modifier.size(19.dp),
                        )
                    }
                }
            }
        }

        // Frosted Glass Mood & Genre Pills
        if (uiState.feed.moods.isNotEmpty()) {
            item {
                LazyRow(
                    horizontalArrangement = Arrangement.spacedBy(8.dp),
                ) {
                    items(
                        items = uiState.feed.moods,
                        key = { "${it.browseId}|${it.params.orEmpty()}" },
                    ) { mood ->
                        val tint = mood.accentColor?.let { Color(it) } ?: MaterialTheme.colorScheme.primary
                        Box(
                            modifier = Modifier
                                .liquidGlass(
                                    hazeState = hazeState,
                                    cornerRadius = 999.dp,
                                    tint = tint,
                                    useRefraction = false,
                                )
                                .clickable { onOpenBrowse(mood.browseId, mood.params) }
                                .padding(horizontal = 14.dp, vertical = 8.dp),
                        ) {
                            Text(
                                text = mood.title,
                                style = MaterialTheme.typography.labelLarge,
                                fontWeight = FontWeight.Medium,
                                color = MaterialTheme.colorScheme.onSurface,
                                maxLines = 1,
                            )
                        }
                    }
                }
            }
        }

        // Compact 2-Column Jump Back In / Recently Played Grid
        if (jumpBackItems.isNotEmpty()) {
            item {
                YtmSectionHeader(title = "Jump Back In")
            }
            val rows = jumpBackItems.chunked(2)
            items(
                items = rows,
                key = { row -> "jump_${row.joinToString("_") { it.id }}" },
            ) { rowTracks ->
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    rowTracks.forEach { entity ->
                        val idx = jumpBackItems.indexOf(entity).coerceAtLeast(0)
                        val trackKey = entity.toPlaybackTrack().cacheKey
                        val currentTrack = playbackState.currentTrack
                        val isCurrent = currentTrack?.cacheKey == trackKey ||
                            (entity.ytmVideoId != null && currentTrack?.ytmVideoId == entity.ytmVideoId)
                        JumpBackInTile(
                            track = entity,
                            isCurrentTrack = isCurrent,
                            isPlaying = playbackState.isPlaying,
                            hazeState = hazeState,
                            onClick = { onPlayRecentlyPlayed(jumpBackItems, idx) },
                            modifier = Modifier.weight(1f),
                        )
                    }
                    if (rowTracks.size == 1) {
                        Spacer(modifier = Modifier.weight(1f))
                    }
                }
            }
        }

        if (uiState.isLoading && uiState.feed.sections.isEmpty()) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 48.dp),
                    contentAlignment = Alignment.Center,
                ) {
                    CircularProgressIndicator()
                }
            }
        }

        uiState.errorMessage?.let { err ->
            item {
                YtmErrorBannerCard(
                    message = err,
                    hazeState = hazeState,
                    onRetry = onRefresh,
                )
            }
        }

        uiState.feed.sections.forEach { section ->
            item(key = "header_${section.title}") {
                YtmSectionHeader(
                    title = section.title,
                    subtitle = section.strapline,
                )
            }

            val tracks = section.entries.filterIsInstance<YtmShelfEntry.Track>().map { it.item }
            val cards = section.entries.filterIsInstance<YtmShelfEntry.Card>()

            if (tracks.isNotEmpty()) {
                items(
                    items = tracks.take(8),
                    key = { "${section.title}_track_${it.cacheKey}" },
                ) { track ->
                    val currentTrack = playbackState.currentTrack
                    val current = currentTrack?.cacheKey == track.cacheKey ||
                        (currentTrack?.ytmVideoId != null && currentTrack.ytmVideoId == track.videoId)
                    val contentKey = track.cacheKey
                    YtmTrackRow(
                        track = track,
                        isCurrentTrack = current,
                        isPlaying = playbackState.isPlaying,
                        downloadEntry = downloadsById[contentKey],
                        onPlay = { onPlayTrack(track) },
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        onDownload = { onDownloadTrack(track) },
                        onRemoveDownload = { onRemoveDownload(contentKey) },
                        onOpenBrowse = onOpenBrowse,
                        showInlinePlayNext = false,
                    )
                }
            }

            if (cards.isNotEmpty()) {
                item(key = "cards_${section.title}") {
                    LazyRow(
                        horizontalArrangement = Arrangement.spacedBy(12.dp),
                    ) {
                        items(
                            items = cards,
                            key = { "${section.title}_${it.browseId}" },
                        ) { card ->
                            YtmMediaCard(
                                card = card,
                                hazeState = hazeState,
                                onClick = { onOpenBrowse(card.browseId, card.params) },
                            )
                        }
                    }
                }
            }
        }

        if (uiState.feed.continuation != null) {
            item {
                Box(
                    modifier = Modifier.fillMaxWidth(),
                    contentAlignment = Alignment.Center,
                ) {
                    OutlinedButton(
                        onClick = onLoadMore,
                        enabled = !uiState.isLoadingMore,
                    ) {
                        if (uiState.isLoadingMore) {
                            CircularProgressIndicator(
                                modifier = Modifier
                                    .height(16.dp)
                                    .width(16.dp),
                                strokeWidth = 2.dp,
                            )
                            Spacer(modifier = Modifier.width(8.dp))
                        }
                        Text("Load More Shelves")
                    }
                }
            }
        }
    }
}

@Composable
private fun GlassSourceSwitcherPill(
    activeSource: DefaultMusicSource,
    spotifyConnected: Boolean,
    onSelectSource: (DefaultMusicSource) -> Unit,
) {
    Row(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(Color.White.copy(alpha = 0.08f))
            .border(1.dp, Color.White.copy(alpha = 0.14f), RoundedCornerShape(999.dp))
            .padding(2.dp),
        horizontalArrangement = Arrangement.spacedBy(2.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        SourceSegmentChip(
            label = "YTM",
            selected = activeSource == DefaultMusicSource.YTM,
            onClick = { onSelectSource(DefaultMusicSource.YTM) },
        )
        SourceSegmentChip(
            label = if (spotifyConnected) "Spotify" else "Spotify +",
            selected = activeSource == DefaultMusicSource.SPOTIFY,
            onClick = { onSelectSource(DefaultMusicSource.SPOTIFY) },
        )
    }
}

@Composable
private fun SourceSegmentChip(
    label: String,
    selected: Boolean,
    onClick: () -> Unit,
) {
    Box(
        modifier = Modifier
            .clip(RoundedCornerShape(999.dp))
            .background(
                if (selected) MaterialTheme.colorScheme.primary.copy(alpha = 0.28f)
                else Color.Transparent,
            )
            .clickable(onClick = onClick)
            .padding(horizontal = 10.dp, vertical = 5.dp),
        contentAlignment = Alignment.Center,
    ) {
        Text(
            text = label,
            style = MaterialTheme.typography.labelMedium,
            fontWeight = if (selected) FontWeight.Bold else FontWeight.Medium,
            color = if (selected) {
                MaterialTheme.colorScheme.primary
            } else {
                MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f)
            },
            maxLines = 1,
        )
    }
}

@Composable
private fun JumpBackInTile(
    track: TrackEntity,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    hazeState: HazeState?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Row(
        modifier = modifier
            .liquidGlass(
                hazeState = hazeState,
                cornerRadius = 14.dp,
                tint = if (isCurrentTrack) MaterialTheme.colorScheme.primary else Color.White,
                useRefraction = false,
            )
            .clickable(onClick = onClick)
            .padding(8.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        TrackArtworkBadge(
            artworkUri = track.artworkUrl,
            seedKey = track.id,
            isPlaying = isCurrentTrack && isPlaying,
            size = 42.dp,
            cornerRadius = 10.dp,
        )
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.labelLarge,
                fontWeight = FontWeight.SemiBold,
                color = if (isCurrentTrack) MaterialTheme.colorScheme.primary else MaterialTheme.colorScheme.onSurface,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            Text(
                text = track.artist,
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.66f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
    }
}
