package com.freewave.app.ui.ytm

import androidx.lifecycle.ViewModel
import androidx.lifecycle.viewModelScope
import com.freewave.app.data.local.entity.SearchHistoryEntity
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.remote.ytm.YtmBrowseDetail
import com.freewave.app.data.remote.ytm.YtmHomeFeed
import com.freewave.app.data.remote.ytm.YtmRepository
import com.freewave.app.data.remote.ytm.YtmSearchFilter
import com.freewave.app.data.remote.ytm.YtmSearchResults
import com.freewave.app.data.remote.ytm.YtmTrackItem
import com.freewave.app.data.repository.LibraryRepository
import com.freewave.app.playback.PlaybackController
import com.freewave.app.playback.PlaybackTrack
import com.freewave.app.playback.cache.OfflineDownloadEntry
import com.freewave.app.playback.cache.OfflineDownloadRepository
import com.freewave.app.playback.toPlaybackTrack
import dagger.hilt.android.lifecycle.HiltViewModel
import kotlinx.coroutines.flow.MutableStateFlow
import kotlinx.coroutines.flow.SharingStarted
import kotlinx.coroutines.flow.StateFlow
import kotlinx.coroutines.flow.asStateFlow
import kotlinx.coroutines.flow.stateIn
import kotlinx.coroutines.flow.update
import kotlinx.coroutines.launch
import javax.inject.Inject

data class YtmHomeUiState(
    val isLoading: Boolean = false,
    val isLoadingMore: Boolean = false,
    val feed: YtmHomeFeed = YtmHomeFeed(),
    val errorMessage: String? = null,
)

data class YtmSearchUiState(
    val query: String = "",
    val activeFilter: YtmSearchFilter = YtmSearchFilter.ALL,
    val isSearching: Boolean = false,
    val isLoadingMore: Boolean = false,
    val results: YtmSearchResults = YtmSearchResults(),
    val localMatches: List<TrackEntity> = emptyList(),
    val errorMessage: String? = null,
    val hasSearched: Boolean = false,
)

data class YtmDetailUiState(
    val browseId: String = "",
    val isLoading: Boolean = false,
    val detail: YtmBrowseDetail? = null,
    val errorMessage: String? = null,
)

@HiltViewModel
class YtmBrowseViewModel @Inject constructor(
    private val ytmRepository: YtmRepository,
    private val libraryRepository: LibraryRepository,
    private val playbackController: PlaybackController,
    private val offlineDownloadRepository: OfflineDownloadRepository,
) : ViewModel() {

    val downloadsById: StateFlow<Map<String, OfflineDownloadEntry>> =
        offlineDownloadRepository.downloadsById

    private val _homeState = MutableStateFlow(YtmHomeUiState(isLoading = true))
    val homeState: StateFlow<YtmHomeUiState> = _homeState.asStateFlow()

    private val _searchState = MutableStateFlow(YtmSearchUiState())
    val searchState: StateFlow<YtmSearchUiState> = _searchState.asStateFlow()

    private val _detailStates = MutableStateFlow<Map<String, YtmDetailUiState>>(emptyMap())
    val detailStates: StateFlow<Map<String, YtmDetailUiState>> = _detailStates.asStateFlow()

    val recentSearches: StateFlow<List<SearchHistoryEntity>> = libraryRepository
        .observeRecentSearches(15)
        .stateIn(viewModelScope, SharingStarted.WhileSubscribed(5_000), emptyList())

    init {
        loadHome(forceRefresh = false)
    }

    fun loadHome(forceRefresh: Boolean = false) {
        viewModelScope.launch {
            _homeState.update { it.copy(isLoading = true, errorMessage = null) }
            val result = ytmRepository.getHomeFeed(forceRefresh = forceRefresh)
            _homeState.update { state ->
                result.fold(
                    onSuccess = { feed ->
                        state.copy(isLoading = false, feed = feed, errorMessage = null)
                    },
                    onFailure = { err ->
                        state.copy(
                            isLoading = false,
                            errorMessage = err.message ?: "Unable to load YouTube Music Home feed",
                        )
                    },
                )
            }
        }
    }

    fun loadMoreHome() {
        val token = _homeState.value.feed.continuation ?: return
        if (_homeState.value.isLoadingMore) return
        viewModelScope.launch {
            _homeState.update { it.copy(isLoadingMore = true) }
            val result = ytmRepository.loadMoreHome(token)
            _homeState.update { state ->
                result.fold(
                    onSuccess = { nextFeed ->
                        state.copy(
                            isLoadingMore = false,
                            feed = state.feed.copy(
                                sections = (state.feed.sections + nextFeed.sections)
                                    .distinctBy { it.title to it.entries.size },
                                continuation = nextFeed.continuation,
                            ),
                        )
                    },
                    onFailure = {
                        state.copy(isLoadingMore = false)
                    },
                )
            }
        }
    }

    fun updateSearchQuery(query: String) {
        _searchState.update { it.copy(query = query) }
        viewModelScope.launch {
            val local = ytmRepository.searchLocal(query)
            _searchState.update { it.copy(localMatches = local) }
        }
    }

    fun selectSearchFilter(filter: YtmSearchFilter) {
        _searchState.update { it.copy(activeFilter = filter) }
        if (_searchState.value.query.isNotBlank() && _searchState.value.hasSearched) {
            submitSearch(recordHistory = false)
        }
    }

    fun submitSearch(overrideQuery: String? = null, recordHistory: Boolean = true) {
        val targetQuery = (overrideQuery ?: _searchState.value.query).trim()
        if (targetQuery.isBlank()) return
        val filter = _searchState.value.activeFilter

        viewModelScope.launch {
            _searchState.update {
                it.copy(
                    query = targetQuery,
                    isSearching = true,
                    errorMessage = null,
                    hasSearched = true,
                )
            }
            val local = ytmRepository.searchLocal(targetQuery)
            val result = ytmRepository.search(targetQuery, filter, recordHistory = recordHistory)
            _searchState.update { state ->
                result.fold(
                    onSuccess = { ytm ->
                        state.copy(
                            isSearching = false,
                            results = ytm,
                            localMatches = local,
                            errorMessage = null,
                        )
                    },
                    onFailure = { err ->
                        state.copy(
                            isSearching = false,
                            localMatches = local,
                            errorMessage = err.message ?: "Search request failed",
                        )
                    },
                )
            }
        }
    }

    fun loadMoreSearch() {
        val token = _searchState.value.results.continuation ?: return
        val filter = _searchState.value.activeFilter
        if (_searchState.value.isLoadingMore) return
        viewModelScope.launch {
            _searchState.update { it.copy(isLoadingMore = true) }
            val result = ytmRepository.loadMoreSearch(token, filter)
            _searchState.update { state ->
                result.fold(
                    onSuccess = { more ->
                        state.copy(
                            isLoadingMore = false,
                            results = YtmSearchResults(
                                tracks = (state.results.tracks + more.tracks).distinctBy { it.videoId },
                                albums = (state.results.albums + more.albums).distinctBy { it.browseId },
                                artists = (state.results.artists + more.artists).distinctBy { it.browseId },
                                playlists = (state.results.playlists + more.playlists).distinctBy { it.browseId },
                                continuation = more.continuation,
                            ),
                        )
                    },
                    onFailure = {
                        state.copy(isLoadingMore = false)
                    },
                )
            }
        }
    }

    fun clearSearchHistory() {
        viewModelScope.launch {
            libraryRepository.clearSearchHistory()
        }
    }

    fun loadDetail(browseId: String, params: String? = null) {
        val key = detailKey(browseId, params)
        val existing = _detailStates.value[key]
        if (existing?.detail != null || existing?.isLoading == true) return

        viewModelScope.launch {
            _detailStates.update { map ->
                map + (key to YtmDetailUiState(browseId = browseId, isLoading = true))
            }
            val result = ytmRepository.getBrowseDetail(browseId = browseId, params = params)
            _detailStates.update { map ->
                map + (
                    key to result.fold(
                        onSuccess = { detail ->
                            YtmDetailUiState(browseId = browseId, isLoading = false, detail = detail)
                        },
                        onFailure = { err ->
                            YtmDetailUiState(
                                browseId = browseId,
                                isLoading = false,
                                errorMessage = err.message ?: "Unable to load details",
                            )
                        },
                    )
                )
            }
        }
    }

    fun reloadDetail(browseId: String, params: String? = null) {
        val key = detailKey(browseId, params)
        _detailStates.update { it - key }
        loadDetail(browseId, params)
    }

    fun playTrackWithRadio(track: YtmTrackItem) {
        playbackController.playTrack(track.toPlaybackTrack())
        viewModelScope.launch {
            ytmRepository.persistTracksAndRecordPlay(listOf(track), playedVideoId = track.videoId)
            ytmRepository.getRadioQueue(track.videoId, track.playlistId).onSuccess { radio ->
                val upNext = radio.tracks.filter { it.videoId != track.videoId }
                if (upNext.isNotEmpty()) {
                    ytmRepository.persistTracksAndRecordPlay(upNext)
                    playbackController.appendQueueTracks(upNext.map { it.toPlaybackTrack() })
                }
            }
        }
    }

    fun playTrackCollection(tracks: List<YtmTrackItem>, startIndex: Int = 0) {
        if (tracks.isEmpty()) return
        val safeIdx = startIndex.coerceIn(0, tracks.lastIndex)
        playbackController.playTracks(tracks.map { it.toPlaybackTrack() }, safeIdx)
        viewModelScope.launch {
            ytmRepository.persistTracksAndRecordPlay(tracks, playedVideoId = tracks[safeIdx].videoId)
        }
    }

    fun playNext(track: YtmTrackItem) {
        playbackController.playNext(track.toPlaybackTrack())
        viewModelScope.launch { ytmRepository.persistTracksAndRecordPlay(listOf(track)) }
    }

    fun addToQueue(track: YtmTrackItem) {
        playbackController.addToQueue(track.toPlaybackTrack())
        viewModelScope.launch { ytmRepository.persistTracksAndRecordPlay(listOf(track)) }
    }

    fun playLocalTrack(track: TrackEntity) {
        playbackController.playTrack(track.toPlaybackTrack())
    }

    fun downloadTrack(track: YtmTrackItem) {
        offlineDownloadRepository.downloadTrack(track)
    }

    fun downloadTracks(tracks: List<YtmTrackItem>) {
        offlineDownloadRepository.downloadTracks(tracks.map { it.toTrackEntity() })
    }

    fun removeDownload(contentId: String) {
        offlineDownloadRepository.removeDownload(contentId)
    }

    fun retryDownload(contentId: String) {
        offlineDownloadRepository.retryDownload(contentId)
    }

    fun downloadPlaybackTrack(track: PlaybackTrack) {
        offlineDownloadRepository.downloadPlaybackTrack(track)
    }

    companion object {
        fun detailKey(browseId: String, params: String?): String =
            if (params.isNullOrBlank()) browseId else "$browseId|$params"
    }
}
