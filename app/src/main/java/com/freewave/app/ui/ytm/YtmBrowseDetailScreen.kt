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
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.freewave.app.data.remote.ytm.YtmItemKind
import com.freewave.app.data.remote.ytm.YtmShelfEntry
import com.freewave.app.data.remote.ytm.YtmTrackItem
import com.freewave.app.playback.PlaybackUiState
import com.freewave.app.playback.cache.OfflineDownloadEntry
import com.freewave.app.ui.playback.TrackArtworkBadge
import com.freewave.app.ui.theme.liquidGlass
import dev.chrisbanes.haze.HazeState

@Composable
fun YtmBrowseDetailScreen(
    uiState: YtmDetailUiState,
    playbackState: PlaybackUiState,
    downloadsById: Map<String, OfflineDownloadEntry> = emptyMap(),
    hazeState: HazeState?,
    contentPadding: PaddingValues,
    onBack: () -> Unit,
    onRetry: () -> Unit,
    onPlayTrack: (YtmTrackItem) -> Unit,
    onPlayCollection: (List<YtmTrackItem>, Int) -> Unit,
    onPlayNext: (YtmTrackItem) -> Unit,
    onAddToQueue: (YtmTrackItem) -> Unit,
    onDownloadTrack: (YtmTrackItem) -> Unit = {},
    onDownloadAll: (List<YtmTrackItem>) -> Unit = {},
    onRemoveDownload: (String) -> Unit = {},
    onOpenBrowse: (browseId: String, params: String?) -> Unit,
) {
    LazyColumn(
        modifier = Modifier.fillMaxSize(),
        contentPadding = PaddingValues(
            start = 16.dp,
            end = 16.dp,
            top = contentPadding.calculateTopPadding() + 10.dp,
            bottom = contentPadding.calculateBottomPadding() + 24.dp,
        ),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                IconButton(onClick = onBack) {
                    Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back")
                }
                Spacer(modifier = Modifier.width(6.dp))
                Text(
                    text = uiState.detail?.title ?: "Browse",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }

        if (uiState.isLoading) {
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
                    onRetry = onRetry,
                )
            }
        }

        val detail = uiState.detail
        if (detail != null) {
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(hazeState = hazeState, cornerRadius = 22.dp, useRefraction = false)
                        .padding(16.dp),
                    verticalArrangement = Arrangement.spacedBy(12.dp),
                ) {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        TrackArtworkBadge(
                            artworkUri = detail.artworkUrl,
                            seedKey = detail.browseId,
                            isPlaying = false,
                            size = 92.dp,
                            cornerRadius = if (detail.kind == YtmItemKind.ARTIST) 46.dp else 16.dp,
                        )
                        Spacer(modifier = Modifier.width(14.dp))
                        Column(modifier = Modifier.weight(1f)) {
                            Text(
                                text = detail.title,
                                style = MaterialTheme.typography.titleLarge,
                                fontWeight = FontWeight.Bold,
                                maxLines = 2,
                                overflow = TextOverflow.Ellipsis,
                            )
                            if (detail.subtitle.isNotBlank()) {
                                Spacer(modifier = Modifier.height(4.dp))
                                Text(
                                    text = detail.subtitle,
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                                    maxLines = 2,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                        }
                    }

                    detail.description?.let { desc ->
                        Text(
                            text = desc,
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                            maxLines = 3,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }

                    if (detail.tracks.isNotEmpty()) {
                        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                            Button(onClick = { onPlayCollection(detail.tracks, 0) }) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Play All")
                            }
                            OutlinedButton(
                                onClick = {
                                    onPlayCollection(detail.tracks.shuffled(), 0)
                                },
                            ) {
                                Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Shuffle")
                            }
                            OutlinedButton(onClick = { onDownloadAll(detail.tracks) }) {
                                Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                                Spacer(modifier = Modifier.width(6.dp))
                                Text("Save")
                            }
                        }
                    }
                }
            }

            if (detail.tracks.isNotEmpty()) {
                item {
                    YtmSectionHeader(
                        title = if (detail.kind == YtmItemKind.ARTIST) "Top Songs" else "Tracks",
                    )
                }
                itemsIndexed(
                    items = detail.tracks,
                    key = { idx, t -> "detail_${idx}_${t.cacheKey}" },
                ) { index, track ->
                    val contentKey = track.cacheKey
                    val currentTrack = playbackState.currentTrack
                    YtmTrackRow(
                        track = track,
                        isCurrentTrack = currentTrack?.cacheKey == contentKey ||
                            (currentTrack?.ytmVideoId != null && currentTrack.ytmVideoId == track.videoId),
                        isPlaying = playbackState.isPlaying,
                        downloadEntry = downloadsById[contentKey],
                        onPlay = {
                            if (detail.tracks.size > 1) {
                                onPlayCollection(detail.tracks, index)
                            } else {
                                onPlayTrack(track)
                            }
                        },
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        onDownload = { onDownloadTrack(track) },
                        onRemoveDownload = { onRemoveDownload(contentKey) },
                        onOpenBrowse = onOpenBrowse,
                    )
                }
            }

            detail.sections.forEach { section ->
                val cards = section.entries.filterIsInstance<YtmShelfEntry.Card>()
                if (cards.isNotEmpty()) {
                    item(key = "detail_sec_${section.title}") {
                        YtmSectionHeader(title = section.title)
                    }
                    item(key = "detail_cards_${section.title}") {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
                            items(cards, key = { it.browseId }) { card ->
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
        }
    }
}
