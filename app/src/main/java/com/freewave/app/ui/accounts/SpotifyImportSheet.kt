package com.freewave.app.ui.accounts

import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.LazyRow
import androidx.compose.foundation.lazy.items
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.rounded.CheckCircle
import androidx.compose.material.icons.rounded.Download
import androidx.compose.material.icons.rounded.FileOpen
import androidx.compose.material.icons.rounded.Link
import androidx.compose.material.icons.rounded.PlayArrow
import androidx.compose.material.icons.rounded.SwapHoriz
import androidx.compose.material3.AssistChip
import androidx.compose.material3.Button
import androidx.compose.material3.DropdownMenu
import androidx.compose.material3.DropdownMenuItem
import androidx.compose.material3.FilterChip
import androidx.compose.material3.Icon
import androidx.compose.material3.LinearProgressIndicator
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.OutlinedTextField
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import com.freewave.app.data.remote.spotify.MatchStatus
import com.freewave.app.data.remote.spotify.SpotifyCollection
import com.freewave.app.data.remote.spotify.SpotifyMatchEntry
import com.freewave.app.data.remote.ytm.YtmTrackItem
import com.freewave.app.ui.playback.TrackArtworkBadge
import com.freewave.app.ui.playback.formatPlaybackDuration

@Composable
fun SpotifyImportSheetContent(
    state: SpotifyImportUiState,
    hasByoSpotifyToken: Boolean,
    onUrlChange: (String) -> Unit,
    onImportUrl: () -> Unit,
    onPickCsvOrJsonFile: () -> Unit,
    onSelectCollection: (SpotifyCollection) -> Unit,
    onReplaceAlternate: (Int, YtmTrackItem) -> Unit,
    onSavePlaylist: (playImmediately: Boolean, downloadOffline: Boolean) -> Unit,
    onSaveByoToken: (String) -> Unit,
    onClearByoToken: () -> Unit,
    onReset: () -> Unit,
    onClose: () -> Unit,
) {
    var modeTab by remember { mutableIntStateOf(0) }
    var showTokenDrawer by remember { mutableStateOf(false) }
    var byoTokenDraft by remember { mutableStateOf("") }

    Column(
        modifier = Modifier
            .fillMaxWidth()
            .padding(horizontal = 18.dp, vertical = 8.dp)
            .padding(bottom = 22.dp),
        verticalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Column(modifier = Modifier.weight(1f)) {
                Text(
                    text = "Spotify Playlist & Library Import",
                    style = MaterialTheme.typography.titleLarge,
                    fontWeight = FontWeight.Bold,
                )
                Text(
                    text = "100% Free — No Spotify Premium or Developer Key Needed",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.primary,
                )
            }
            if (state.stage != SpotifyImportStage.IDLE) {
                TextButton(onClick = onReset) { Text("New Import") }
            }
        }

        if (state.stage == SpotifyImportStage.IDLE || state.stage == SpotifyImportStage.ERROR) {
            Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                FilterChip(
                    selected = modeTab == 0,
                    onClick = { modeTab = 0 },
                    leadingIcon = { Icon(Icons.Rounded.Link, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("Paste Link") },
                )
                FilterChip(
                    selected = modeTab == 1,
                    onClick = { modeTab = 1 },
                    leadingIcon = { Icon(Icons.Rounded.FileOpen, contentDescription = null, modifier = Modifier.size(16.dp)) },
                    label = { Text("CSV / JSON File") },
                )
            }

            if (modeTab == 0) {
                OutlinedTextField(
                    value = state.urlInput,
                    onValueChange = onUrlChange,
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Spotify Playlist, Album, or Track URL") },
                    placeholder = { Text("https://open.spotify.com/playlist/...") },
                    singleLine = true,
                    shape = RoundedCornerShape(14.dp),
                )
                Text(
                    text = "Public links import instantly via Spotify embed metadata (up to 100 tracks). For Liked Songs or huge playlists, use Exportify CSV / Spotify JSON.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.7f),
                )
                Button(
                    onClick = onImportUrl,
                    enabled = state.urlInput.isNotBlank(),
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Text("Import & Match on YouTube Music")
                }
            } else {
                Text(
                    text = "Select an Exportify `.csv` playlist export or Spotify GDPR `YourLibrary.json` / `Playlist1.json` file from phone storage. Matches unlimited tracks automatically.",
                    style = MaterialTheme.typography.bodySmall,
                    color = MaterialTheme.colorScheme.onSurface.copy(alpha = 0.74f),
                )
                Button(
                    onClick = onPickCsvOrJsonFile,
                    modifier = Modifier.fillMaxWidth(),
                ) {
                    Icon(Icons.Rounded.FileOpen, contentDescription = null)
                    Spacer(modifier = Modifier.width(8.dp))
                    Text("Choose Spotify CSV / JSON File")
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                TextButton(onClick = { showTokenDrawer = !showTokenDrawer }) {
                    Text(if (showTokenDrawer) "Hide Power-User Token" else "Optional: BYO Spotify API Token")
                }
                if (hasByoSpotifyToken) {
                    TextButton(onClick = onClearByoToken) { Text("Clear Token") }
                }
            }

            if (showTokenDrawer) {
                OutlinedTextField(
                    value = byoTokenDraft,
                    onValueChange = { byoTokenDraft = it },
                    modifier = Modifier.fillMaxWidth(),
                    label = { Text("Spotify OAuth Bearer Token (optional)") },
                    singleLine = true,
                )
                OutlinedButton(
                    onClick = {
                        onSaveByoToken(byoTokenDraft)
                        byoTokenDraft = ""
                        showTokenDrawer = false
                    },
                    enabled = byoTokenDraft.isNotBlank(),
                ) {
                    Text("Save Encrypted Token")
                }
            }
        }

        state.statusMessage?.let { msg ->
            Text(
                text = msg,
                style = MaterialTheme.typography.bodySmall,
                color = if (state.stage == SpotifyImportStage.ERROR) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.85f)
                },
            )
        }

        if (state.stage == SpotifyImportStage.FETCHING || state.stage == SpotifyImportStage.MATCHING) {
            if (state.totalCount > 0) {
                LinearProgressIndicator(
                    progress = { (state.matchedProgress.toFloat() / state.totalCount.toFloat()).coerceIn(0f, 1f) },
                    modifier = Modifier.fillMaxWidth(),
                )
            } else {
                LinearProgressIndicator(modifier = Modifier.fillMaxWidth())
            }
        }

        if (state.stage == SpotifyImportStage.REVIEW) {
            if (state.parsedCollections.size > 1) {
                LazyRow(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
                    items(state.parsedCollections) { col ->
                        FilterChip(
                            selected = col.externalId == state.activeCollection?.externalId,
                            onClick = { onSelectCollection(col) },
                            label = { Text("${col.name} (${col.tracks.size})") },
                        )
                    }
                }
            }

            LazyColumn(
                modifier = Modifier
                    .fillMaxWidth()
                    .heightIn(max = 320.dp),
                verticalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                itemsIndexed(state.matchEntries) { index, entry ->
                    SpotifyMatchReviewRow(
                        entry = entry,
                        onPickAlternate = { alt -> onReplaceAlternate(index, alt) },
                    )
                }
            }

            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                OutlinedButton(
                    onClick = { onSavePlaylist(false, false) },
                    modifier = Modifier.weight(1f),
                ) {
                    Text("Save")
                }
                Button(
                    onClick = { onSavePlaylist(true, false) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.PlayArrow, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Play")
                }
                Button(
                    onClick = { onSavePlaylist(false, true) },
                    modifier = Modifier.weight(1f),
                ) {
                    Icon(Icons.Rounded.Download, contentDescription = null, modifier = Modifier.size(18.dp))
                    Spacer(modifier = Modifier.width(4.dp))
                    Text("Offline")
                }
            }
        }

        if (state.stage == SpotifyImportStage.SAVED) {
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                Icon(Icons.Rounded.CheckCircle, contentDescription = null, tint = MaterialTheme.colorScheme.primary)
                Text(
                    text = "Playlist ready in Library -> Playlists",
                    style = MaterialTheme.typography.titleSmall,
                    fontWeight = FontWeight.SemiBold,
                )
            }
            Button(onClick = onClose, modifier = Modifier.fillMaxWidth()) {
                Text("Done")
            }
        }
    }
}

@Composable
private fun SpotifyMatchReviewRow(
    entry: SpotifyMatchEntry,
    onPickAlternate: (YtmTrackItem) -> Unit,
) {
    var menuOpen by remember { mutableStateOf(false) }

    Row(
        modifier = Modifier
            .fillMaxWidth()
            .padding(vertical = 4.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        TrackArtworkBadge(
            artworkUri = entry.matchedTrack?.artworkUrl ?: entry.sourceTrack.artworkUrl,
            seedKey = entry.matchedTrack?.videoId ?: entry.sourceTrack.title,
            isPlaying = false,
            size = 42.dp,
            cornerRadius = 10.dp,
        )
        Spacer(modifier = Modifier.width(10.dp))
        Column(modifier = Modifier.weight(1f)) {
            Text(
                text = entry.matchedTrack?.title ?: "${entry.sourceTrack.title} (No match)",
                style = MaterialTheme.typography.titleSmall,
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
            val sub = if (entry.matchedTrack != null) {
                "${entry.matchedTrack.artist} • Matched from \"${entry.sourceTrack.title}\""
            } else {
                "Source: ${entry.sourceTrack.artists}"
            }
            Text(
                text = sub,
                style = MaterialTheme.typography.bodySmall,
                color = if (entry.status == MatchStatus.UNMATCHED) {
                    MaterialTheme.colorScheme.error
                } else {
                    MaterialTheme.colorScheme.onSurface.copy(alpha = 0.68f)
                },
                maxLines = 1,
                overflow = TextOverflow.Ellipsis,
            )
        }
        if (entry.alternates.isNotEmpty()) {
            AssistChip(
                onClick = { menuOpen = true },
                leadingIcon = { Icon(Icons.Rounded.SwapHoriz, contentDescription = null, modifier = Modifier.size(16.dp)) },
                label = { Text("Swap") },
            )
            DropdownMenu(expanded = menuOpen, onDismissRequest = { menuOpen = false }) {
                entry.alternates.forEach { alt ->
                    DropdownMenuItem(
                        text = {
                            Column {
                                Text(alt.title, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                val dur = if (alt.durationMs > 0L) " • ${formatPlaybackDuration(alt.durationMs)}" else ""
                                Text(
                                    text = "${alt.artist}$dur",
                                    style = MaterialTheme.typography.bodySmall,
                                )
                            }
                        },
                        onClick = {
                            menuOpen = false
                            onPickAlternate(alt)
                        },
                    )
                }
            }
        }
    }
}
