package com.freewave.app.ui.ytm

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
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
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.KeyboardActions
import androidx.compose.foundation.text.KeyboardOptions
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.Clear
import androidx.compose.material.icons.rounded.History
import androidx.compose.material.icons.rounded.Search
import androidx.compose.material3.AssistChip
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.input.ImeAction
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.freewave.app.data.local.entity.SearchHistoryEntity
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.preferences.DefaultMusicSource
import com.freewave.app.data.remote.ytm.YtmSearchFilter
import com.freewave.app.data.remote.ytm.YtmShelfEntry
import com.freewave.app.data.remote.ytm.YtmTrackItem
import com.freewave.app.playback.PlaybackUiState
import com.freewave.app.playback.cache.OfflineDownloadEntry
import com.freewave.app.ui.playback.TrackArtworkBadge
import com.freewave.app.ui.playback.formatPlaybackDuration
import dev.chrisbanes.haze.HazeState

@OptIn(ExperimentalLayoutApi::class)
@Composable
fun YtmSearchScreen(
    uiState: YtmSearchUiState,
    recentSearches: List<SearchHistoryEntity>,
    playbackState: PlaybackUiState,
    downloadsById: Map<String, OfflineDownloadEntry> = emptyMap(),
    activeSource: DefaultMusicSource = DefaultMusicSource.YTM,
    spotifyConnected: Boolean = false,
    onSelectSource: (DefaultMusicSource) -> Unit = {},
    hazeState: HazeState?,
    contentPadding: PaddingValues,
    onQueryChange: (String) -> Unit,
    onSubmitSearch: (String?) -> Unit,
    onSelectFilter: (YtmSearchFilter) -> Unit,
    onLoadMore: () -> Unit,
    onClearHistory: () -> Unit,
    onPlayYtmTrack: (YtmTrackItem) -> Unit,
    onPlayNext: (YtmTrackItem) -> Unit,
    onAddToQueue: (YtmTrackItem) -> Unit,
    onDownloadTrack: (YtmTrackItem) -> Unit = {},
    onRemoveDownload: (String) -> Unit = {},
    onPlayLocalTrack: (TrackEntity) -> Unit,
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
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Text(
                    text = "Search",
                    style = MaterialTheme.typography.headlineSmall,
                    fontWeight = FontWeight.Bold,
                )
                Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    FilterChip(
                        selected = activeSource == DefaultMusicSource.YTM,
                        onClick = { onSelectSource(DefaultMusicSource.YTM) },
                        label = { Text("YTM") },
                    )
                    FilterChip(
                        selected = activeSource == DefaultMusicSource.SPOTIFY,
                        onClick = { onSelectSource(DefaultMusicSource.SPOTIFY) },
                        label = { Text(if (spotifyConnected) "Spotify" else "Connect Spotify") },
                    )
                }
            }
        }

        item {
            OutlinedTextField(
                value = uiState.query,
                onValueChange = onQueryChange,
                modifier = Modifier.fillMaxWidth(),
                placeholder = { Text("Songs, artists, albums, playlists or local files") },
                leadingIcon = { Icon(Icons.Rounded.Search, contentDescription = null) },
                trailingIcon = {
                    Row(verticalAlignment = Alignment.CenterVertically) {
                        if (uiState.query.isNotEmpty()) {
                            IconButton(onClick = { onQueryChange("") }) {
                                Icon(Icons.Rounded.Clear, contentDescription = "Clear Query")
                            }
                        }
                        IconButton(onClick = { onSubmitSearch(null) }) {
                            Icon(Icons.Rounded.Search, contentDescription = "Run Search")
                        }
                    }
                },
                singleLine = true,
                shape = RoundedCornerShape(16.dp),
                keyboardOptions = KeyboardOptions(imeAction = ImeAction.Search),
                keyboardActions = KeyboardActions(onSearch = { onSubmitSearch(null) }),
            )
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(YtmSearchFilter.entries) { filter ->
                    FilterChip(
                        selected = uiState.activeFilter == filter,
                        onClick = { onSelectFilter(filter) },
                        label = { Text(filter.label) },
                    )
                }
            }
        }

        if (!uiState.hasSearched && recentSearches.isNotEmpty()) {
            item {
                Column(verticalArrangement = Arrangement.spacedBy(8.dp)) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "Recent Searches",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.SemiBold,
                        )
                        TextButton(onClick = onClearHistory) {
                            Text("Clear")
                        }
                    }
                    FlowRow(
                        horizontalArrangement = Arrangement.spacedBy(8.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        recentSearches.forEach { entry ->
                            AssistChip(
                                onClick = { onSubmitSearch(entry.query) },
                                leadingIcon = { Icon(Icons.Rounded.History, contentDescription = null) },
                                label = { Text(entry.query) },
                            )
                        }
                    }
                }
            }
        }

        if (uiState.localMatches.isNotEmpty()) {
            item {
                YtmSectionHeader(title = "On This Device")
            }
            items(
                items = uiState.localMatches.take(5),
                key = { "local_${it.id}" },
            ) { local ->
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .clip(RoundedCornerShape(14.dp))
                        .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.65f))
                        .clickable { onPlayLocalTrack(local) }
                        .padding(horizontal = 12.dp, vertical = 10.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    TrackArtworkBadge(
                        artworkUri = local.artworkUrl,
                        seedKey = local.id,
                        isPlaying = playbackState.currentTrack?.id == local.id && playbackState.isPlaying,
                        size = 42.dp,
                        cornerRadius = 10.dp,
                    )
                    Spacer(modifier = Modifier.width(12.dp))
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = local.title,
                            style = MaterialTheme.typography.titleSmall,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${local.artist} • ${formatPlaybackDuration(local.durationMs)}",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                    }
                }
            }
        }

        if (uiState.isSearching) {
            item {
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .padding(vertical = 32.dp),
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
                    onRetry = { onSubmitSearch(null) },
                )
            }
        }

        val results = uiState.results

        if (results.artists.isNotEmpty()) {
            item { YtmSectionHeader(title = "Artists") }
            item {
                CardRowCarousel(
                    cards = results.artists,
                    hazeState = hazeState,
                    onOpenBrowse = onOpenBrowse,
                )
            }
        }

        if (results.albums.isNotEmpty()) {
            item { YtmSectionHeader(title = "Albums") }
            item {
                CardRowCarousel(
                    cards = results.albums,
                    hazeState = hazeState,
                    onOpenBrowse = onOpenBrowse,
                )
            }
        }

        if (results.playlists.isNotEmpty()) {
            item { YtmSectionHeader(title = "Playlists") }
            item {
                CardRowCarousel(
                    cards = results.playlists,
                    hazeState = hazeState,
                    onOpenBrowse = onOpenBrowse,
                )
            }
        }

        if (results.tracks.isNotEmpty()) {
            item {
                YtmSectionHeader(
                    title = if (uiState.activeFilter == YtmSearchFilter.VIDEOS) "Videos" else "Songs & Tracks",
                )
            }
            items(
                items = results.tracks,
                key = { "search_${it.cacheKey}" },
            ) { track ->
                val contentKey = track.cacheKey
                val currentTrack = playbackState.currentTrack
                YtmTrackRow(
                    track = track,
                    isCurrentTrack = currentTrack?.cacheKey == contentKey ||
                        (currentTrack?.ytmVideoId != null && currentTrack.ytmVideoId == track.videoId),
                    isPlaying = playbackState.isPlaying,
                    downloadEntry = downloadsById[contentKey],
                    onPlay = { onPlayYtmTrack(track) },
                    onPlayNext = { onPlayNext(track) },
                    onAddToQueue = { onAddToQueue(track) },
                    onDownload = { onDownloadTrack(track) },
                    onRemoveDownload = { onRemoveDownload(contentKey) },
                    onOpenBrowse = onOpenBrowse,
                )
            }
        }

        if (uiState.hasSearched &&
            !uiState.isSearching &&
            uiState.errorMessage == null &&
            results.tracks.isEmpty() &&
            results.albums.isEmpty() &&
            results.artists.isEmpty() &&
            results.playlists.isEmpty()
        ) {
            item {
                val sourceLabel = if (activeSource == DefaultMusicSource.SPOTIFY) "Spotify" else "YouTube Music"
                Text(
                    text = "No matching $sourceLabel results found for \"${uiState.query}\".",
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                    modifier = Modifier.padding(vertical = 24.dp),
                )
            }
        }

        if (results.continuation != null) {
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
                        Text("Load More Results")
                    }
                }
            }
        }
    }
}

@Composable
private fun CardRowCarousel(
    cards: List<YtmShelfEntry.Card>,
    hazeState: HazeState?,
    onOpenBrowse: (browseId: String, params: String?) -> Unit,
) {
    LazyRow(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        items(items = cards, key = { it.browseId }) { card ->
            YtmMediaCard(
                card = card,
                hazeState = hazeState,
                onClick = { onOpenBrowse(card.browseId, card.params) },
            )
        }
    }
}
