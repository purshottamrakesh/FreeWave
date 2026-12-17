package com.freewave.app.ui.ytm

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
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.AssistChip
import androidx.compose.material3.AssistChipDefaults
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.dp
import com.freewave.app.data.preferences.DefaultMusicSource
import com.freewave.app.data.remote.ytm.YtmShelfEntry
import com.freewave.app.data.remote.ytm.YtmTrackItem
import com.freewave.app.playback.PlaybackUiState
import com.freewave.app.playback.cache.OfflineDownloadEntry
import dev.chrisbanes.haze.HazeState

@Composable
fun YtmHomeScreen(
    uiState: YtmHomeUiState,
    playbackState: PlaybackUiState,
    downloadsById: Map<String, OfflineDownloadEntry> = emptyMap(),
    activeSource: DefaultMusicSource = DefaultMusicSource.YTM,
    spotifyConnected: Boolean = false,
    onSelectSource: (DefaultMusicSource) -> Unit = {},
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
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = contentPadding.calculateTopPadding() + 14.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(14.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "FreeWave",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = if (activeSource == DefaultMusicSource.SPOTIFY) {
                            "Spotify Direct • Instant Background Audio"
                        } else {
                            "YouTube Music • Hybrid Direct & NewPipe Streaming"
                        },
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f),
                    )
                }
                IconButton(onClick = onRefresh) {
                    Icon(Icons.Rounded.Refresh, contentDescription = "Refresh Home Feed")
                }
            }
        }

        item {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = activeSource == DefaultMusicSource.YTM,
                    onClick = { onSelectSource(DefaultMusicSource.YTM) },
                    label = { Text("YouTube Music") },
                )
                FilterChip(
                    selected = activeSource == DefaultMusicSource.SPOTIFY,
                    onClick = { onSelectSource(DefaultMusicSource.SPOTIFY) },
                    label = { Text(if (spotifyConnected) "Spotify" else "Spotify (Connect)") },
                )
            }
        }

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
                        AssistChip(
                            onClick = { onOpenBrowse(mood.browseId, mood.params) },
                            label = { Text(mood.title) },
                            colors = AssistChipDefaults.assistChipColors(
                                containerColor = tint.copy(alpha = 0.16f),
                                labelColor = MaterialTheme.colorScheme.onSurface,
                            ),
                        )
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
