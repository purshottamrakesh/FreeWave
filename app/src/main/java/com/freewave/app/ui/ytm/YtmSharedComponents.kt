package com.freewave.app.ui.ytm

import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.QueueMusic
import androidx.compose.material.icons.rounded.Album
import androidx.compose.material.icons.rounded.MoreVert
import androidx.compose.material.icons.rounded.Person
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.Refresh
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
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
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.freewave.app.data.remote.ytm.YtmItemKind
import com.freewave.app.data.remote.ytm.YtmShelfEntry
import com.freewave.app.data.remote.ytm.YtmTrackItem
import com.freewave.app.playback.cache.DownloadFormatting
import com.freewave.app.playback.cache.OfflineDownloadEntry
import com.freewave.app.playback.cache.TrackDownloadState
import com.freewave.app.ui.downloads.TrackDownloadRingButton
import com.freewave.app.ui.playback.TrackArtworkBadge
import com.freewave.app.ui.playback.formatPlaybackDuration
import com.freewave.app.ui.theme.liquidGlass
import dev.chrisbanes.haze.HazeState

@Composable
fun YtmSectionHeader(
    title: String,
    subtitle: String? = null,
    modifier: Modifier = Modifier,
) {
    Column(modifier = modifier.fillMaxWidth()) {
        if (!subtitle.isNullOrBlank()) {
            Text(
                text = subtitle.uppercase(),
                style = MaterialTheme.typography.labelSmall,
                color = MaterialTheme.colorScheme.primary.copy(alpha = 0.85f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        Text(
            text = title,
            style = MaterialTheme.typography.titleLarge,
            fontWeight = FontWeight.Bold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun YtmTrackRow(
    track: YtmTrackItem,
    isCurrentTrack: Boolean,
    isPlaying: Boolean,
    downloadEntry: OfflineDownloadEntry? = null,
    onPlay: () -> Unit,
    onPlayNext: () -> Unit,
    onAddToQueue: () -> Unit,
    onDownload: (() -> Unit)? = null,
    onRemoveDownload: (() -> Unit)? = null,
    onOpenBrowse: ((browseId: String, params: String?) -> Unit)? = null,
    showInlinePlayNext: Boolean = true,
    modifier: Modifier = Modifier,
) {
    var menuExpanded by remember { mutableStateOf(false) }

    Row(
        modifier = modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(14.dp))
            .background(
                if (isCurrentTrack) {
                    MaterialTheme.colorScheme.primary.copy(alpha = 0.14f)
                } else {
                    MaterialTheme.colorScheme.surface.copy(alpha = 0.65f)
                },
            )
            .clickable(onClick = onPlay)
            .padding(horizontal = 12.dp, vertical = 10.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackArtworkBadge(
            artworkUri = track.artworkUrl,
            seedKey = "ytm:${track.videoId}",
            isPlaying = isCurrentTrack && isPlaying,
            size = 46.dp,
            cornerRadius = 10.dp,
        )
        Spacer(modifier = Modifier.width(12.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = track.title,
                style = MaterialTheme.typography.titleSmall,
                fontWeight = if (isCurrentTrack) FontWeight.Bold else FontWeight.SemiBold,
                color = if (isCurrentTrack) {
                    MaterialTheme.colorScheme.primary
                } else {
                    MaterialTheme.colorScheme.onSurface
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val metaParts = buildList {
                if (track.artist.isNotBlank()) add(track.artist)
                if (!track.album.isNullOrBlank()) add(track.album)
                if (track.durationMs > 0L) add(formatPlaybackDuration(track.durationMs))
            }
            Text(
                text = metaParts.joinToString(" • ").ifBlank { "YouTube Music" },
                style = MaterialTheme.typography.bodySmall,
                color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f),
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            if (downloadEntry != null &&
                (downloadEntry.state == TrackDownloadState.DOWNLOADING ||
                    downloadEntry.state == TrackDownloadState.QUEUED)
            ) {
                Text(
                    text = DownloadFormatting.formatProgressSummary(
                        bytesDownloaded = downloadEntry.bytesDownloaded,
                        contentLength = downloadEntry.contentLength,
                        speedBytesPerSec = downloadEntry.speedBytesPerSec,
                        isWaitingForNetwork = downloadEntry.isWaitingForNetwork,
                    ),
                    style = MaterialTheme.typography.labelSmall,
                    color = MaterialTheme.colorScheme.primary.copy(alpha = 0.9f),
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
        if (onDownload != null || downloadEntry?.state == TrackDownloadState.COMPLETED) {
            TrackDownloadRingButton(
                entry = downloadEntry,
                onDownload = { onDownload?.invoke() },
                onRemoveOrCancel = { onRemoveDownload?.invoke() },
            )
        }
        if (showInlinePlayNext) {
            IconButton(onClick = onPlayNext) {
                Icon(
                    imageVector = Icons.Rounded.PlayArrow,
                    contentDescription = "Play Next",
                )
            }
        }
        Box {
            IconButton(onClick = { menuExpanded = true }) {
                Icon(
                    imageVector = Icons.Rounded.MoreVert,
                    contentDescription = "Track Options",
                )
            }
            DropdownMenu(
                expanded = menuExpanded,
                onDismissRequest = { menuExpanded = false },
            ) {
                DropdownMenuItem(
                    text = { Text("Play Next") },
                    leadingIcon = { Icon(Icons.Rounded.PlayArrow, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onPlayNext()
                    },
                )
                DropdownMenuItem(
                    text = { Text("Add to Queue") },
                    leadingIcon = { Icon(Icons.AutoMirrored.Rounded.QueueMusic, contentDescription = null) },
                    onClick = {
                        menuExpanded = false
                        onAddToQueue()
                    },
                )
                if (onOpenBrowse != null && !track.artistBrowseId.isNullOrBlank()) {
                    DropdownMenuItem(
                        text = { Text("Go to Artist") },
                        leadingIcon = { Icon(Icons.Rounded.Person, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onOpenBrowse(track.artistBrowseId, null)
                        },
                    )
                }
                if (onOpenBrowse != null && !track.albumBrowseId.isNullOrBlank()) {
                    DropdownMenuItem(
                        text = { Text("Go to Album") },
                        leadingIcon = { Icon(Icons.Rounded.Album, contentDescription = null) },
                        onClick = {
                            menuExpanded = false
                            onOpenBrowse(track.albumBrowseId, null)
                        },
                    )
                }
            }
        }
    }
}

@Composable
fun YtmMediaCard(
    card: YtmShelfEntry.Card,
    hazeState: HazeState?,
    onClick: () -> Unit,
    modifier: Modifier = Modifier,
) {
    val artCorner = if (card.kind == YtmItemKind.ARTIST) 66.dp else 14.dp
    Column(
        modifier = modifier
            .width(148.dp)
            .liquidGlass(hazeState = hazeState, cornerRadius = 18.dp, useRefraction = false)
            .clickable(onClick = onClick)
            .padding(10.dp),
    ) {
        TrackArtworkBadge(
            artworkUri = card.artworkUrl,
            seedKey = card.browseId,
            isPlaying = false,
            size = 128.dp,
            cornerRadius = artCorner,
        )
        Spacer(modifier = Modifier.height(8.dp))
        Text(
            text = card.title,
            style = MaterialTheme.typography.titleSmall,
            fontWeight = FontWeight.SemiBold,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
        Text(
            text = card.subtitle.ifBlank { card.kind.name.lowercase().replaceFirstChar { it.uppercase() } },
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.65f),
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
fun YtmErrorBannerCard(
    message: String,
    hazeState: HazeState?,
    onRetry: () -> Unit,
    modifier: Modifier = Modifier,
) {
    Column(
        modifier = modifier
            .fillMaxWidth()
            .liquidGlass(hazeState = hazeState, cornerRadius = 18.dp, useRefraction = false)
            .padding(16.dp),
        verticalArrangement = Arrangement.spacedBy(10.dp),
    ) {
        Text(
            text = "Connection Notice",
            style = MaterialTheme.typography.titleMedium,
            fontWeight = FontWeight.Bold,
        )
        Text(
            text = message,
            style = MaterialTheme.typography.bodySmall,
            color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.78f),
        )
        Button(onClick = onRetry) {
            Icon(Icons.Rounded.Refresh, contentDescription = null, modifier = Modifier.size(18.dp))
            Spacer(modifier = Modifier.width(6.dp))
            Text("Retry")
        }
    }
}
