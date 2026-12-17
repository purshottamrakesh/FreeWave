package com.freewave.app.ui.accounts

import androidx.compose.foundation.background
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
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.ArrowBack
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.AccountCircle
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.CloudDownload
import androidx.compose.material.icons.rounded.Delete
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FolderOpen
import androidx.compose.material.icons.rounded.LibraryMusic
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material.icons.rounded.Shuffle
import androidx.compose.material.icons.rounded.Sync
import androidx.compose.material3.Button
import androidx.compose.material3.CircularProgressIndicator
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.IconButton
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.freewave.app.data.local.entity.PlaylistEntity
import com.freewave.app.data.local.entity.PlaylistSource
import com.freewave.app.data.local.entity.SpotifyAlbumEntity
import com.freewave.app.data.local.entity.SpotifyArtistEntity
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.preferences.AccountSessionState
import com.freewave.app.playback.PlaybackUiState
import com.freewave.app.playback.cache.DownloadFormatting
import com.freewave.app.playback.cache.OfflineDownloadEntry
import com.freewave.app.playback.cache.TrackDownloadState
import com.freewave.app.playback.toPlaybackTrack
import com.freewave.app.ui.downloads.TrackDownloadRingButton
import com.freewave.app.ui.downloads.aggregateDownloadTelemetry
import com.freewave.app.ui.playback.TrackArtworkBadge
import com.freewave.app.ui.playback.formatPlaybackDuration
import com.freewave.app.ui.theme.liquidGlass
import dev.chrisbanes.haze.HazeState
import java.util.Locale

enum class LibraryTab(val label: String) {
    PLAYLISTS("Playlists"),
    DOWNLOADS("Downloads"),
    LOCAL("Local"),
    ACCOUNTS("Accounts & Sync"),
}

@Composable
fun LibraryHubScreen(
    playlists: List<PlaylistEntity>,
    selectedPlaylistId: String?,
    selectedPlaylistTracks: List<TrackEntity>,
    downloadsById: Map<String, OfflineDownloadEntry>,
    localTracks: List<TrackEntity>,
    spotifyFollowedArtists: List<SpotifyArtistEntity> = emptyList(),
    spotifySavedAlbums: List<SpotifyAlbumEntity> = emptyList(),
    accountSession: AccountSessionState,
    syncUiState: AccountSyncUiState,
    playbackState: PlaybackUiState,
    hazeState: HazeState?,
    contentPadding: PaddingValues,
    onSelectPlaylist: (String?) -> Unit,
    onDeletePlaylist: (String) -> Unit,
    onPlayPlaylistTracks: (List<TrackEntity>, Int) -> Unit,
    onDownloadPlaylistTracks: (List<TrackEntity>) -> Unit,
    onDownloadTrack: (TrackEntity) -> Unit,
    onRemoveDownload: (String) -> Unit,
    onRetryDownload: (String) -> Unit,
    onPlayNext: (TrackEntity) -> Unit,
    onAddToQueue: (TrackEntity) -> Unit,
    onPickLocalAudio: () -> Unit,
    onPlayLocalAt: (Int) -> Unit,
    onOpenYtmLogin: () -> Unit,
    onSyncYtmLibrary: () -> Unit,
    onSignOutYtm: () -> Unit,
    onOpenSpotifyLogin: () -> Unit = {},
    onSyncSpotifyLibrary: () -> Unit = {},
    onSignOutSpotify: () -> Unit = {},
    onOpenSpotifyImport: () -> Unit,
    onOpenBrowse: (browseId: String, params: String?) -> Unit = { _, _ -> },
    onDismissSyncBanner: () -> Unit,
    openDownloadsTrigger: Int = 0,
    onCancelAllDownloads: () -> Unit = {},
    onRetryAllFailedDownloads: () -> Unit = {},
) {
    var activeTab by rememberSaveable { mutableStateOf(LibraryTab.PLAYLISTS) }
    androidx.compose.runtime.LaunchedEffect(openDownloadsTrigger) {
        if (openDownloadsTrigger > 0) {
            activeTab = LibraryTab.DOWNLOADS
        }
    }
    val selectedPlaylist = playlists.firstOrNull { it.id == selectedPlaylistId }
    val downloadsList = downloadsById.values.sortedWith(
        compareBy<OfflineDownloadEntry> {
            when (it.state) {
                TrackDownloadState.DOWNLOADING -> 0
                TrackDownloadState.QUEUED -> 1
                TrackDownloadState.FAILED -> 2
                TrackDownloadState.COMPLETED -> 3
                TrackDownloadState.NOT_DOWNLOADED -> 4
            }
        }.thenBy { it.title },
    )
    val completedCount = downloadsList.count { it.state == TrackDownloadState.COMPLETED }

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
        if (selectedPlaylist != null && activeTab == LibraryTab.PLAYLISTS) {
            item {
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    IconButton(onClick = { onSelectPlaylist(null) }) {
                        Icon(Icons.AutoMirrored.Rounded.ArrowBack, contentDescription = "Back to Playlists")
                    }
                    Column(modifier = Modifier.weight(1f)) {
                        Text(
                            text = selectedPlaylist.name,
                            style = MaterialTheme.typography.titleLarge,
                            fontWeight = FontWeight.Bold,
                            maxLines = 1,
                            overflow = TextOverflow.Ellipsis,
                        )
                        Text(
                            text = "${playlistSourceBadge(selectedPlaylist.source)} • ${selectedPlaylistTracks.size} tracks",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                        )
                    }
                }
            }

            if (selectedPlaylistTracks.isNotEmpty()) {
                item {
                    Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                        Button(onClick = { onPlayPlaylistTracks(selectedPlaylistTracks, 0) }) {
                            Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Play All")
                        }
                        OutlinedButton(
                            onClick = { onPlayPlaylistTracks(selectedPlaylistTracks.shuffled(), 0) },
                        ) {
                            Icon(Icons.Rounded.Shuffle, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Shuffle")
                        }
                        OutlinedButton(onClick = { onDownloadPlaylistTracks(selectedPlaylistTracks) }) {
                            Icon(Icons.Rounded.CloudDownload, contentDescription = null, modifier = Modifier.size(18.dp))
                            Spacer(modifier = Modifier.width(6.dp))
                            Text("Save Offline")
                        }
                    }
                }

                itemsIndexed(
                    items = selectedPlaylistTracks,
                    key = { idx, t -> "pl_${selectedPlaylist.id}_${idx}_${t.id}" },
                ) { index, track ->
                    val dlEntry = downloadsById[track.toPlaybackTrack().cacheKey]
                    PlaylistTrackEntityRow(
                        track = track,
                        downloadEntry = dlEntry,
                        isPlaying = playbackState.currentTrack?.id == track.id && playbackState.isPlaying,
                        onPlay = { onPlayPlaylistTracks(selectedPlaylistTracks, index) },
                        onPlayNext = { onPlayNext(track) },
                        onAddToQueue = { onAddToQueue(track) },
                        onDownload = { onDownloadTrack(track) },
                        onRemoveDownload = { onRemoveDownload(track.toPlaybackTrack().cacheKey) },
                    )
                }
            } else {
                item {
                    Text(
                        text = "No matched tracks saved in this playlist yet.",
                        style = MaterialTheme.typography.bodyMedium,
                        modifier = Modifier.padding(vertical = 24.dp),
                    )
                }
            }
            return@LazyColumn
        }

        item {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Column(modifier = Modifier.weight(1f)) {
                    Text(
                        text = "Library",
                        style = MaterialTheme.typography.headlineSmall,
                        fontWeight = FontWeight.Bold,
                    )
                    Text(
                        text = "${playlists.size} playlist(s) • $completedCount offline • ${localTracks.size} local",
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f),
                    )
                }
                OutlinedButton(onClick = onOpenSpotifyImport) {
                    Text("Spotify Import")
                }
            }
        }

        item {
            LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                items(LibraryTab.entries) { tab ->
                    val suffix = when (tab) {
                        LibraryTab.PLAYLISTS -> " (${playlists.size})"
                        LibraryTab.DOWNLOADS -> " (${downloadsList.size})"
                        LibraryTab.LOCAL -> " (${localTracks.size})"
                        LibraryTab.ACCOUNTS -> ""
                    }
                    FilterChip(
                        selected = activeTab == tab,
                        onClick = { activeTab = tab },
                        label = { Text("${tab.label}$suffix") },
                    )
                }
            }
        }

        syncUiState.bannerMessage?.let { msg ->
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(hazeState = hazeState, cornerRadius = 16.dp, useRefraction = false)
                        .padding(12.dp),
                ) {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = msg,
                            style = MaterialTheme.typography.bodySmall,
                            modifier = Modifier.weight(1f),
                        )
                        androidx.compose.material3.TextButton(onClick = onDismissSyncBanner) {
                            Text("OK")
                        }
                    }
                }
            }
        }

        syncUiState.errorMessage?.let { err ->
            item {
                Column(
                    modifier = Modifier
                        .fillMaxWidth()
                        .liquidGlass(hazeState = hazeState, cornerRadius = 16.dp, useRefraction = false)
                        .padding(12.dp),
                ) {
                    Text(
                        text = err,
                        style = MaterialTheme.typography.bodySmall,
                        color = MaterialTheme.colorScheme.error,
                    )
                }
            }
        }

        when (activeTab) {
            LibraryTab.PLAYLISTS -> {
                if (playlists.isEmpty()) {
                    item {
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlass(hazeState = hazeState, cornerRadius = 18.dp, useRefraction = false)
                                .padding(18.dp),
                            verticalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            Text(
                                text = "No Synced or Imported Playlists Yet",
                                style = MaterialTheme.typography.titleMedium,
                                fontWeight = FontWeight.Bold,
                            )
                            Text(
                                text = "Sign in to YouTube Music to sync your Liked Songs & Playlists, or paste any Spotify Playlist/Album link or CSV.",
                                style = MaterialTheme.typography.bodySmall,
                                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                            )
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onOpenYtmLogin) { Text("Sign in YTM") }
                                OutlinedButton(onClick = onOpenSpotifyImport) { Text("Import Spotify") }
                            }
                        }
                    }
                } else {
                    items(playlists, key = { it.id }) { pl ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .liquidGlass(hazeState = hazeState, cornerRadius = 16.dp, useRefraction = false)
                                .clickable { onSelectPlaylist(pl.id) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TrackArtworkBadge(
                                artworkUri = pl.artworkUrl,
                                seedKey = pl.id,
                                isPlaying = false,
                                size = 50.dp,
                                cornerRadius = 12.dp,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = pl.name,
                                    style = MaterialTheme.typography.titleSmall,
                                    fontWeight = FontWeight.SemiBold,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = playlistSourceBadge(pl.source),
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                                )
                            }
                            IconButton(onClick = { onDeletePlaylist(pl.id) }) {
                                Icon(Icons.Rounded.Delete, contentDescription = "Delete Playlist")
                            }
                        }
                    }
                }

                if (spotifyFollowedArtists.isNotEmpty()) {
                    item {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Followed Artists on Spotify (${spotifyFollowedArtists.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(spotifyFollowedArtists, key = { it.id }) { artist ->
                                Column(
                                    modifier = Modifier
                                        .width(124.dp)
                                        .liquidGlass(hazeState = hazeState, cornerRadius = 16.dp, useRefraction = false)
                                        .clickable { onOpenBrowse("spotify:artist:${artist.spotifyArtistId}", null) }
                                        .padding(10.dp),
                                    horizontalAlignment = Alignment.CenterHorizontally,
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    TrackArtworkBadge(
                                        artworkUri = artist.artworkUrl,
                                        seedKey = artist.id,
                                        isPlaying = false,
                                        size = 76.dp,
                                        cornerRadius = 38.dp,
                                    )
                                    Text(
                                        text = artist.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }

                if (spotifySavedAlbums.isNotEmpty()) {
                    item {
                        Spacer(modifier = Modifier.height(6.dp))
                        Text(
                            text = "Saved Spotify Albums (${spotifySavedAlbums.size})",
                            style = MaterialTheme.typography.titleMedium,
                            fontWeight = FontWeight.Bold,
                        )
                    }
                    item {
                        LazyRow(horizontalArrangement = Arrangement.spacedBy(10.dp)) {
                            items(spotifySavedAlbums, key = { it.id }) { album ->
                                Column(
                                    modifier = Modifier
                                        .width(148.dp)
                                        .liquidGlass(hazeState = hazeState, cornerRadius = 16.dp, useRefraction = false)
                                        .clickable { onOpenBrowse("spotify:album:${album.spotifyAlbumId}", null) }
                                        .padding(10.dp),
                                    verticalArrangement = Arrangement.spacedBy(6.dp),
                                ) {
                                    TrackArtworkBadge(
                                        artworkUri = album.artworkUrl,
                                        seedKey = album.id,
                                        isPlaying = false,
                                        size = 128.dp,
                                        cornerRadius = 12.dp,
                                    )
                                    Text(
                                        text = album.name,
                                        style = MaterialTheme.typography.labelMedium,
                                        fontWeight = FontWeight.SemiBold,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = album.artists,
                                        style = MaterialTheme.typography.labelSmall,
                                        color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            LibraryTab.DOWNLOADS -> {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(hazeState = hazeState, cornerRadius = 16.dp, useRefraction = false)
                            .padding(14.dp),
                        verticalArrangement = Arrangement.spacedBy(6.dp),
                    ) {
                        Text(
                            text = "Offline Downloads (Highest Bitrate)",
                            style = MaterialTheme.typography.titleSmall,
                            fontWeight = FontWeight.Bold,
                        )
                        Text(
                            text = "Downloaded songs play offline inside FreeWave AND are saved into your phone's Music/FreeWave folder.",
                            style = MaterialTheme.typography.bodySmall,
                            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                        )
                        val completedEntities = downloadsList
                            .filter { it.state == TrackDownloadState.COMPLETED }
                            .mapNotNull { it.trackEntity }
                        val liveAggregate = aggregateDownloadTelemetry(downloadsList)
                        if (liveAggregate != null) {
                            Text(
                                text = "${liveAggregate.headlineTitle} • ${liveAggregate.detailSummary}",
                                style = MaterialTheme.typography.labelMedium,
                                color = MaterialTheme.colorScheme.primary,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        }
                        if (completedEntities.isNotEmpty() || liveAggregate != null) {
                            Spacer(modifier = Modifier.height(4.dp))
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (completedEntities.isNotEmpty()) {
                                    Button(onClick = { onPlayPlaylistTracks(completedEntities, 0) }) {
                                        Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                                        Spacer(modifier = Modifier.width(6.dp))
                                        Text("Play All Offline (${completedEntities.size})")
                                    }
                                }
                                if (liveAggregate?.failedCount ?: 0 > 0) {
                                    OutlinedButton(onClick = onRetryAllFailedDownloads) {
                                        Text("Retry Failed (${liveAggregate?.failedCount ?: 0})")
                                    }
                                }
                                if ((liveAggregate?.activeCount ?: 0) + (liveAggregate?.queuedCount ?: 0) > 0) {
                                    OutlinedButton(onClick = onCancelAllDownloads) {
                                        Text("Cancel Active")
                                    }
                                }
                            }
                        }
                    }
                }

                if (downloadsList.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Tap the Download icon on any Home, Search, or Playlist song to save it offline at highest available quality.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.7f),
                            )
                        }
                    }
                } else {
                    items(downloadsList, key = { "dl_${it.contentId}" }) { item ->
                        Column(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.72f))
                                .clickable(enabled = item.trackEntity != null) {
                                    item.trackEntity?.let { onPlayPlaylistTracks(listOf(it), 0) }
                                }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalArrangement = Arrangement.spacedBy(6.dp),
                        ) {
                            Row(verticalAlignment = Alignment.CenterVertically) {
                                TrackArtworkBadge(
                                    artworkUri = item.artworkUrl,
                                    seedKey = item.contentId,
                                    isPlaying = false,
                                    size = 44.dp,
                                    cornerRadius = 10.dp,
                                )
                                Spacer(modifier = Modifier.width(12.dp))
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = item.title,
                                        style = MaterialTheme.typography.titleSmall,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    val statusLabel = when (item.state) {
                                        TrackDownloadState.COMPLETED -> {
                                            val mb = DownloadFormatting.formatSizeMb(item.bytesDownloaded)
                                            val exported = if (!item.exportedStorageUri.isNullOrBlank()) " • In Music/FreeWave" else ""
                                            "${item.artist} • $mb$exported"
                                        }
                                        TrackDownloadState.DOWNLOADING ->
                                            "${item.percent.toInt()}% • " + DownloadFormatting.formatProgressSummary(
                                                bytesDownloaded = item.bytesDownloaded,
                                                contentLength = item.contentLength,
                                                speedBytesPerSec = item.speedBytesPerSec,
                                            )
                                        TrackDownloadState.QUEUED ->
                                            DownloadFormatting.formatProgressSummary(
                                                bytesDownloaded = item.bytesDownloaded,
                                                contentLength = item.contentLength,
                                                speedBytesPerSec = 0L,
                                                isWaitingForNetwork = item.isWaitingForNetwork || item.bytesDownloaded == 0L,
                                            )
                                        TrackDownloadState.FAILED -> "${item.artist} • Failed — tap ring to retry"
                                        TrackDownloadState.NOT_DOWNLOADED -> item.artist
                                    }
                                    Text(
                                        text = statusLabel,
                                        style = MaterialTheme.typography.bodySmall,
                                        color = if (item.state == TrackDownloadState.DOWNLOADING) {
                                            MaterialTheme.colorScheme.primary
                                        } else {
                                            MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f)
                                        },
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                }
                                TrackDownloadRingButton(
                                    entry = item,
                                    onDownload = { item.trackEntity?.let(onDownloadTrack) },
                                    onRemoveOrCancel = { onRemoveDownload(item.contentId) },
                                    onRetry = { onRetryDownload(item.contentId) },
                                )
                            }
                            if (item.state == TrackDownloadState.DOWNLOADING || item.state == TrackDownloadState.QUEUED) {
                                LinearProgressIndicator(
                                    progress = { (item.percent / 100f).coerceIn(0f, 1f) },
                                    modifier = Modifier.fillMaxWidth(),
                                )
                            }
                        }
                    }
                }
            }

            LibraryTab.LOCAL -> {
                item {
                    Row(
                        modifier = Modifier.fillMaxWidth(),
                        horizontalArrangement = Arrangement.SpaceBetween,
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Text(
                            text = "${localTracks.size} local track(s) imported",
                            style = MaterialTheme.typography.bodyMedium,
                        )
                        Button(onClick = onPickLocalAudio) {
                            Icon(Icons.Rounded.FolderOpen, contentDescription = null)
                            Spacer(modifier = Modifier.width(8.dp))
                            Text("Pick Audio")
                        }
                    }
                }
                if (localTracks.isEmpty()) {
                    item {
                        Box(
                            modifier = Modifier
                                .fillMaxWidth()
                                .padding(vertical = 36.dp),
                            contentAlignment = Alignment.Center,
                        ) {
                            Text(
                                text = "Tap \"Pick Audio\" to load MP3, FLAC, M4A, or WAV files from your device.",
                                style = MaterialTheme.typography.bodyMedium,
                                color = MaterialTheme.colorScheme.onBackground.copy(alpha = 0.72f),
                            )
                        }
                    }
                } else {
                    itemsIndexed(localTracks, key = { _, track -> track.id }) { index, track ->
                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .clip(RoundedCornerShape(14.dp))
                                .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.7f))
                                .clickable { onPlayLocalAt(index) }
                                .padding(horizontal = 12.dp, vertical = 10.dp),
                            verticalAlignment = Alignment.CenterVertically,
                        ) {
                            TrackArtworkBadge(
                                artworkUri = track.artworkUrl,
                                seedKey = track.id,
                                isPlaying = false,
                                size = 44.dp,
                                cornerRadius = 10.dp,
                            )
                            Spacer(modifier = Modifier.width(12.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = track.title,
                                    style = MaterialTheme.typography.titleSmall,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = "${track.artist} • ${formatPlaybackDuration(track.durationMs)}",
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                            }
                            IconButton(onClick = { onPlayNext(track) }) {
                                Icon(Icons.Rounded.PlayArrow, contentDescription = "Play Next")
                            }
                            IconButton(onClick = { onAddToQueue(track) }) {
                                Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = "Add to Queue")
                            }
                        }
                    }
                }
            }

            LibraryTab.ACCOUNTS -> {
                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(hazeState = hazeState, cornerRadius = 20.dp, useRefraction = false)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.AccountCircle, contentDescription = null, modifier = Modifier.size(30.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "YouTube Music Account Sync",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = if (accountSession.ytmSignedIn) {
                                        "Signed in (${accountSession.ytmAccountLabel ?: "YouTube Music"}) • Encrypted via Keystore"
                                    } else {
                                        "Sync your Liked Music, Saved Playlists & personalized Home mixes"
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                                )
                            }
                        }
                        if (accountSession.ytmSignedIn) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onSyncYtmLibrary,
                                    enabled = !syncUiState.isSyncingYtm,
                                ) {
                                    if (syncUiState.isSyncingYtm) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (syncUiState.isSyncingYtm) "Syncing..." else "Sync Library")
                                }
                                OutlinedButton(onClick = onSignOutYtm) {
                                    Text("Sign Out")
                                }
                            }
                        } else {
                            Button(onClick = onOpenYtmLogin) {
                                Text("Sign In with Google / YTM")
                            }
                        }
                    }
                }

                item {
                    Column(
                        modifier = Modifier
                            .fillMaxWidth()
                            .liquidGlass(hazeState = hazeState, cornerRadius = 20.dp, useRefraction = false)
                            .padding(16.dp),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        Row(verticalAlignment = Alignment.CenterVertically) {
                            Icon(Icons.Rounded.LibraryMusic, contentDescription = null, modifier = Modifier.size(30.dp))
                            Spacer(modifier = Modifier.width(10.dp))
                            Column(modifier = Modifier.weight(1f)) {
                                Text(
                                    text = "Spotify Account (\$0 / Web Login)",
                                    style = MaterialTheme.typography.titleMedium,
                                    fontWeight = FontWeight.Bold,
                                )
                                Text(
                                    text = if (accountSession.spotifyConnected) {
                                        "Connected (${accountSession.spotifyAccountLabel ?: "Spotify Account"}) • Encrypted sp_dc in Keystore"
                                    } else {
                                        "Sign in to Spotify to sync Liked Songs, Playlists, Artists & Search — zero API key required."
                                    },
                                    style = MaterialTheme.typography.bodySmall,
                                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.72f),
                                )
                            }
                        }
                        if (accountSession.spotifyConnected) {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(
                                    onClick = onSyncSpotifyLibrary,
                                    enabled = !syncUiState.isSyncingSpotify,
                                ) {
                                    if (syncUiState.isSyncingSpotify) {
                                        CircularProgressIndicator(modifier = Modifier.size(16.dp), strokeWidth = 2.dp)
                                    } else {
                                        Icon(Icons.Rounded.Sync, contentDescription = null, modifier = Modifier.size(18.dp))
                                    }
                                    Spacer(modifier = Modifier.width(6.dp))
                                    Text(if (syncUiState.isSyncingSpotify) "Syncing..." else "Sync Library")
                                }
                                OutlinedButton(onClick = onSignOutSpotify) {
                                    Text("Disconnect")
                                }
                            }
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                OutlinedButton(onClick = onOpenSpotifyLogin) {
                                    Text("Re-authenticate")
                                }
                                OutlinedButton(onClick = onOpenSpotifyImport) {
                                    Text("URL / CSV Utility")
                                }
                            }
                        } else {
                            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                                Button(onClick = onOpenSpotifyLogin) {
                                    Text("Connect Spotify Account")
                                }
                                OutlinedButton(onClick = onOpenSpotifyImport) {
                                    Text("URL / CSV Import")
                                }
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun PlaylistTrackEntityRow(
    track: TrackEntity,
    downloadEntry: OfflineDownloadEntry?,
    isPlaying: Boolean,
    onPlay: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onDownload: () -> Unit,
    onRemoveDownload: () -> Unit,
) {
    Row(
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(MaterialTheme.colorScheme.surface.copy(alpha = 0.68f))
            .clickable(onClick = onPlay)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackArtworkBadge(
            artworkUri = track.artworkUrl,
            seedKey = track.id,
            isPlaying = isPlaying,
            size = 44.dp,
            cornerRadius = 10.dp,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val telemetry = if (downloadEntry != null &&
                (downloadEntry.state == TrackDownloadState.DOWNLOADING || downloadEntry.state == TrackDownloadState.QUEUED)
            ) {
                " • " + DownloadFormatting.formatProgressSummary(
                    bytesDownloaded = downloadEntry.bytesDownloaded,
                    contentLength = downloadEntry.contentLength,
                    speedBytesPerSec = downloadEntry.speedBytesPerSec,
                    isWaitingForNetwork = downloadEntry.isWaitingForNetwork,
                )
            } else {
                ""
            }
            val dur = if (track.durationMs > 0L) " • ${formatPlaybackDuration(track.durationMs)}" else ""
            Text(
                text = "${track.artist}$dur$telemetry",
                style = MaterialTheme.typography.bodySmall,
                color = if (telemetry.isNotEmpty()) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        TrackDownloadRingButton(
            entry = downloadEntry,
            onDownload = onDownload,
            onRemoveOrCancel = onRemoveDownload,
        )
        IconButton(onClick = onPlayNext) {
            Icon(Icons.Rounded.PlayArrow, contentDescription = "Play Next")
        }
        IconButton(onClick = onAddToQueue) {
            Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = "Add to Queue")
        }
    }
}

private fun playlistSourceBadge(source: PlaylistSource): String = when (source) {
    PlaylistSource.YTM -> "YouTube Music"
    PlaylistSource.SPOTIFY_IMPORT -> "Spotify Import"
    PlaylistSource.SPOTIFY -> "Spotify"
    PlaylistSource.LOCAL -> "Local Playlist"
}
