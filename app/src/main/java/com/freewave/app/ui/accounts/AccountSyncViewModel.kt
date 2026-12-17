package com.freewave.app.ui.accounts

import android.content.Context
import android.net.Uri
import android.provider.OpenableColumns
import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.freewave.app.data.local.entity.PlaylistEntity
import com.freewave.app.data.local.entity.SpotifyAlbumEntity
import com.freewave.app.data.local.entity.SpotifyArtistEntity
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.preferences.AccountSessionState
import com.freewave.app.data.preferences.DefaultMusicSource
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.TokenCredentialStore
import com.freewave.app.data.remote.spotify.MatchStatus
import com.freewave.app.data.remote.spotify.SpotifyAuthOutcome
import com.freewave.app.data.remote.spotify.SpotifyAuthRepository
import com.freewave.app.data.remote.spotify.SpotifyCollection
import com.freewave.app.data.remote.spotify.SpotifyImportService
import com.freewave.app.data.remote.spotify.SpotifyLibraryRepository
import com.freewave.app.data.remote.spotify.SpotifyMatchEntry
import com.freewave.app.data.remote.ytm.YtmRepository
import com.freewave.app.data.remote.ytm.YtmTrackItem
import com.freewave.app.data.repository.LibraryRepository
import com.freewave.app.playback.PlaybackController
import com.freewave.app.playback.cache.OfflineDownloadEntry
import com.freewave.app.playback.cache.OfflineDownloadRepository
import com.freewave.app.playback.toPlaybackTrack
import dagger.hilt.android.lifecycle.HiltViewModel
import dagger.hilt.android.qualifiers.ApplicationContext
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.ExperimentalCoroutinesApi
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.flatMapLatest
import kotlinx.coroutines.flow.flowOf
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

enum class SpotifyImportStage {
    IDLE,
    FETCHING,
    MATCHING,
    REVIEW,
    SAVED,
    ERROR,
}

data class SpotifyImportUiState(
    val urlInput: String = "",
    val stage: SpotifyImportStage = SpotifyImportStage.IDLE,
    val matchedProgress: Int = 0,
    val totalCount: Int = 0,
    val parsedCollections: List<SpotifyCollection> = emptyList(),
    val activeCollection: SpotifyCollection? = null,
    val matchEntries: List<SpotifyMatchEntry> = emptyList(),
    val statusMessage: String? = null,
    val savedPlaylistId: String? = null,
)

data class AccountSyncUiState(
    val isSyncingYtm: Boolean = false,
    val isSyncingSpotify: Boolean = false,
    val showSpotifyLoginDialog: Boolean = false,
    val isVerifyingSpotifyAuth: Boolean = false,
    val spotifyAuthErrorMessage: String? = null,
    val bannerMessage: String? = null,
    val errorMessage: String? = null,
)

@HiltViewModel
class AccountSyncViewModel @Inject constructor(
    @param:ApplicationContext private val context: Context,
    private val tokenStore: TokenCredentialStore,
    private val preferencesRepository: PreferencesRepository,
    private val ytmRepository: YtmRepository,
    private val spotifyAuthRepository: SpotifyAuthRepository,
    private val spotifyLibraryRepository: SpotifyLibraryRepository,
    private val spotifyImportService: SpotifyImportService,
    private val libraryRepository: LibraryRepository,
    private val offlineDownloadRepository: OfflineDownloadRepository,
    private val playbackController: PlaybackController,
) : ViewModel() {

    val accountSession: StateFlow<AccountSessionState> = tokenStore.sessionState

    val playlists: StateFlow<List<PlaylistEntity>> = libraryRepository
        .observePlaylists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val spotifyFollowedArtists: StateFlow<List<SpotifyArtistEntity>> = spotifyLibraryRepository
        .observeFollowedArtists()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val spotifySavedAlbums: StateFlow<List<SpotifyAlbumEntity>> = spotifyLibraryRepository
        .observeSavedAlbums()
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    val downloadsById: StateFlow<Map<String, OfflineDownloadEntry>> =
        offlineDownloadRepository.downloadsById

    private val _selectedPlaylistId = MutableStateFlow<String?>(null)
    val selectedPlaylistId: StateFlow<String?> = _selectedPlaylistId.asStateFlow()

    @OptIn(ExperimentalCoroutinesApi::class)
    val selectedPlaylistTracks: StateFlow<List<TrackEntity>> = _selectedPlaylistId
        .flatMapLatest { id ->
            if (id == null) flowOf(emptyList()) else libraryRepository.observePlaylistTracks(id)
        }
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    private val _syncUiState = MutableStateFlow(AccountSyncUiState())
    val syncUiState: StateFlow<AccountSyncUiState> = _syncUiState.asStateFlow()

    private val _spotifyState = MutableStateFlow(SpotifyImportUiState())
    val spotifyState: StateFlow<SpotifyImportUiState> = _spotifyState.asStateFlow()

    fun onYtmCookieCaptured(cookieHeader: String, label: String) {
        tokenStore.saveYtmSession(cookieHeader = cookieHeader, accountLabel = label)
        _syncUiState.update {
            it.copy(
                bannerMessage = "Signed in to YouTube Music. Syncing library...",
                errorMessage = null,
            )
        }
        syncYtmLibrary()
    }

    fun syncYtmLibrary() {
        if (_syncUiState.value.isSyncingYtm) return
        viewModelScope.launch {
            _syncUiState.update { it.copy(isSyncingYtm = true, errorMessage = null) }
            val result = ytmRepository.syncYtmLibrary()
            _syncUiState.update { current ->
                result.fold(
                    onSuccess = { summary ->
                        current.copy(
                            isSyncingYtm = false,
                            bannerMessage = "Synced ${summary.likedTrackCount} liked track(s) and ${summary.syncedPlaylistCount} playlist(s).",
                            errorMessage = null,
                        )
                    },
                    onFailure = { err ->
                        current.copy(
                            isSyncingYtm = false,
                            errorMessage = err.message ?: "Unable to sync YouTube Music library",
                        )
                    },
                )
            }
        }
    }

    fun signOutYtm() {
        tokenStore.clearYtmSession()
        _syncUiState.update {
            it.copy(bannerMessage = "Signed out of YouTube Music.", errorMessage = null)
        }
    }

    fun saveOptionalSpotifyToken(token: String) {
        tokenStore.saveSpotifyAccessToken(token, "Spotify BYO Token")
    }

    fun clearSpotifyToken() {
        tokenStore.clearSpotifyAccessToken()
    }

    fun openSpotifyLoginDialog() {
        _syncUiState.update {
            it.copy(
                showSpotifyLoginDialog = true,
                isVerifyingSpotifyAuth = false,
                spotifyAuthErrorMessage = null,
            )
        }
    }

    fun dismissSpotifyLoginDialog() {
        _syncUiState.update {
            it.copy(
                showSpotifyLoginDialog = false,
                isVerifyingSpotifyAuth = false,
                spotifyAuthErrorMessage = null,
            )
        }
    }

    fun onSpotifySpDcCaptured(rawSpDc: String, label: String = "Spotify Account") {
        if (_syncUiState.value.isVerifyingSpotifyAuth) return
        viewModelScope.launch {
            _syncUiState.update {
                it.copy(
                    isVerifyingSpotifyAuth = true,
                    spotifyAuthErrorMessage = null,
                )
            }
            when (val outcome = spotifyAuthRepository.connectWithSpDc(rawSpDc, label)) {
                is SpotifyAuthOutcome.Connected -> {
                    preferencesRepository.setDefaultMusicSource(DefaultMusicSource.SPOTIFY)
                    _syncUiState.update {
                        it.copy(
                            showSpotifyLoginDialog = false,
                            isVerifyingSpotifyAuth = false,
                            spotifyAuthErrorMessage = null,
                            bannerMessage = "Spotify connected & active! Syncing Liked Songs, Playlists, Artists & Albums...",
                            errorMessage = null,
                        )
                    }
                    syncSpotifyLibrary()
                }
                SpotifyAuthOutcome.SessionRejected -> {
                    _syncUiState.update {
                        it.copy(
                            isVerifyingSpotifyAuth = false,
                            spotifyAuthErrorMessage = "Spotify refused this session cookie. Sign in again or paste a fresh sp_dc cookie.",
                        )
                    }
                }
                is SpotifyAuthOutcome.NetworkOrHandshakeFailed -> {
                    _syncUiState.update {
                        it.copy(
                            isVerifyingSpotifyAuth = false,
                            spotifyAuthErrorMessage = outcome.reason,
                        )
                    }
                }
            }
        }
    }

    fun syncSpotifyLibrary() {
        if (_syncUiState.value.isSyncingSpotify) return
        viewModelScope.launch {
            _syncUiState.update { it.copy(isSyncingSpotify = true, errorMessage = null) }
            val result = spotifyLibraryRepository.syncFullSpotifyLibrary()
            _syncUiState.update { current ->
                result.fold(
                    onSuccess = { summary ->
                        current.copy(
                            isSyncingSpotify = false,
                            bannerMessage = "Synced ${summary.likedTrackCount} Liked Songs, ${summary.syncedPlaylistCount} playlists, ${summary.followedArtistCount} artists, and ${summary.savedAlbumCount} albums.",
                            errorMessage = null,
                        )
                    },
                    onFailure = { err ->
                        current.copy(
                            isSyncingSpotify = false,
                            errorMessage = err.message ?: "Unable to sync Spotify library",
                        )
                    },
                )
            }
        }
    }

    fun signOutSpotifyAccount() {
        tokenStore.clearSpotifySession()
        clearSpotifyWebViewSessionCookies()
        viewModelScope.launch {
            preferencesRepository.setDefaultMusicSource(DefaultMusicSource.YTM)
        }
        _syncUiState.update {
            it.copy(
                bannerMessage = "Disconnected Spotify account (switched default source back to YouTube Music).",
                errorMessage = null,
            )
        }
    }

    fun clearSyncBanner() {
        _syncUiState.update { it.copy(bannerMessage = null, errorMessage = null) }
    }

    fun updateSpotifyUrlInput(url: String) {
        _spotifyState.update { it.copy(urlInput = url) }
    }

    fun resetSpotifyImport() {
        _spotifyState.value = SpotifyImportUiState()
    }

    fun startSpotifyUrlImport(rawUrl: String? = null) {
        val url = (rawUrl ?: _spotifyState.value.urlInput).trim()
        if (url.isBlank()) return
        viewModelScope.launch {
            _spotifyState.update {
                it.copy(
                    urlInput = url,
                    stage = SpotifyImportStage.FETCHING,
                    matchedProgress = 0,
                    totalCount = 0,
                    statusMessage = "Fetching Spotify tracklist...",
                )
            }
            val fetchResult = spotifyImportService.fetchFromUrl(url)
            fetchResult.fold(
                onSuccess = { collection ->
                    if (collection.tracks.isEmpty()) {
                        _spotifyState.update {
                            it.copy(
                                stage = SpotifyImportStage.ERROR,
                                statusMessage = "No tracks were exposed on this Spotify link (try Exportify CSV for large/private playlists).",
                            )
                        }
                    } else {
                        runMatchingPipeline(collection, listOf(collection))
                    }
                },
                onFailure = { err ->
                    _spotifyState.update {
                        it.copy(
                            stage = SpotifyImportStage.ERROR,
                            statusMessage = err.message ?: "Failed to read Spotify URL",
                        )
                    }
                },
            )
        }
    }

    fun importSpotifyFileUri(uri: Uri) {
        viewModelScope.launch(Dispatchers.IO) {
            val fileName = resolveFileName(uri) ?: "spotify_export"
            _spotifyState.update {
                it.copy(
                    stage = SpotifyImportStage.FETCHING,
                    statusMessage = "Reading $fileName...",
                )
            }
            val text = runCatching {
                context.contentResolver.openInputStream(uri)?.bufferedReader()?.use { it.readText() }
            }.getOrNull()

            if (text.isNullOrBlank()) {
                _spotifyState.update {
                    it.copy(
                        stage = SpotifyImportStage.ERROR,
                        statusMessage = "Could not read selected file ($fileName)",
                    )
                }
                return@launch
            }

            val collections = runCatching {
                if (fileName.endsWith(".json", ignoreCase = true) || text.trimStart().startsWith("{") || text.trimStart().startsWith("[")) {
                    spotifyImportService.parseJson(text, fileName)
                } else {
                    listOf(spotifyImportService.parseCsv(text, fileName))
                }
            }.getOrDefault(emptyList()).filter { it.tracks.isNotEmpty() }

            if (collections.isEmpty()) {
                _spotifyState.update {
                    it.copy(
                        stage = SpotifyImportStage.ERROR,
                        statusMessage = "No tracks recognized inside $fileName (supports Exportify CSV and Spotify YourLibrary/Playlist JSON).",
                    )
                }
                return@launch
            }

            runMatchingPipeline(collections.first(), collections)
        }
    }

    fun switchActiveSpotifyCollection(collection: SpotifyCollection) {
        viewModelScope.launch {
            runMatchingPipeline(collection, _spotifyState.value.parsedCollections)
        }
    }

    private suspend fun runMatchingPipeline(
        collection: SpotifyCollection,
        allCollections: List<SpotifyCollection>,
    ) {
        _spotifyState.update {
            it.copy(
                stage = SpotifyImportStage.MATCHING,
                parsedCollections = allCollections,
                activeCollection = collection,
                matchedProgress = 0,
                totalCount = collection.tracks.size,
                statusMessage = "Matching ${collection.tracks.size} track(s) on YouTube Music...",
            )
        }
        val matches = spotifyImportService.matchTracks(collection) { done, total ->
            _spotifyState.update { state ->
                state.copy(
                    matchedProgress = done,
                    totalCount = total,
                    statusMessage = "Matched $done / $total tracks on YouTube Music...",
                )
            }
        }
        val found = matches.count { it.matchedTrack != null }
        _spotifyState.update {
            it.copy(
                stage = SpotifyImportStage.REVIEW,
                matchEntries = matches,
                statusMessage = "Matched $found of ${matches.size} tracks. Review or save to FreeWave.",
            )
        }
    }

    fun replaceMatchWithAlternate(index: Int, alternate: YtmTrackItem) {
        _spotifyState.update { state ->
            if (index !in state.matchEntries.indices) return@update state
            val updated = state.matchEntries.toMutableList()
            val entry = updated[index]
            val pool = (listOfNotNull(entry.matchedTrack) + entry.alternates)
                .filter { it.videoId != alternate.videoId }
                .distinctBy { it.videoId }
            updated[index] = entry.copy(
                matchedTrack = alternate,
                alternates = pool,
                status = MatchStatus.EXACT,
            )
            state.copy(matchEntries = updated)
        }
    }

    fun confirmSaveSpotifyPlaylist(playImmediately: Boolean, downloadOffline: Boolean) {
        val state = _spotifyState.value
        val collection = state.activeCollection ?: return
        val entries = state.matchEntries
        viewModelScope.launch {
            val playlistId = spotifyImportService.saveMatchedPlaylist(collection, entries)
            val savedTracks = libraryRepository.getPlaylistTracks(playlistId)
            if (playImmediately && savedTracks.isNotEmpty()) {
                playbackController.playTracks(savedTracks.map { it.toPlaybackTrack() }, startIndex = 0)
            }
            if (downloadOffline && savedTracks.isNotEmpty()) {
                offlineDownloadRepository.downloadTracks(savedTracks)
            }
            _selectedPlaylistId.value = playlistId
            _spotifyState.update {
                it.copy(
                    stage = SpotifyImportStage.SAVED,
                    savedPlaylistId = playlistId,
                    statusMessage = "Saved \"${collection.name}\" (${savedTracks.size} tracks)" +
                        if (downloadOffline) " and started offline high-quality download." else ".",
                )
            }
        }
    }

    fun selectPlaylist(playlistId: String?) {
        _selectedPlaylistId.value = playlistId
    }

    fun playPlaylistTracks(tracks: List<TrackEntity>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        playbackController.playTracks(tracks.map { it.toPlaybackTrack() }, startIndex)
    }

    fun downloadPlaylistTracks(tracks: List<TrackEntity>) {
        offlineDownloadRepository.downloadTracks(tracks)
    }

    fun downloadTrack(track: TrackEntity) {
        offlineDownloadRepository.downloadTrackEntity(track)
    }

    fun removeDownload(contentId: String) {
        offlineDownloadRepository.removeDownload(contentId)
    }

    fun retryDownload(contentId: String) {
        offlineDownloadRepository.retryDownload(contentId)
    }

    fun deletePlaylist(playlistId: String) {
        viewModelScope.launch {
            if (_selectedPlaylistId.value == playlistId) {
                _selectedPlaylistId.value = null
            }
            libraryRepository.deletePlaylist(playlistId)
        }
    }

    private fun resolveFileName(uri: Uri): String? = runCatching {
        context.contentResolver.query(uri, arrayOf(OpenableColumns.DISPLAY_NAME), null, null, null)?.use { c ->
            if (c.moveToFirst()) {
                val idx = c.getColumnIndex(OpenableColumns.DISPLAY_NAME)
                if (idx >= 0) c.getString(idx) else null
            } else null
        } ?: uri.lastPathSegment
    }.getOrNull()
}
