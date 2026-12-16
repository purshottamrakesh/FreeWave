package com.freewave.app.data.remote.ytm

import com.freewave.app.data.local.entity.PlaylistEntity
import com.freewave.app.data.local.entity.PlaylistSource
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.preferences.TokenCredentialStore
import com.freewave.app.data.repository.LibraryRepository
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import javax.inject.Inject
import javax.inject.Singleton

data class YtmLibrarySyncSummary(
    val likedTrackCount: Int,
    val syncedPlaylistCount: Int,
)

@Singleton
class YtmRepository @Inject constructor(
    private val innerTubeApi: InnerTubeApi,
    private val libraryRepository: LibraryRepository,
    private val tokenStore: TokenCredentialStore,
) {
    private val homeCacheMutex = Mutex()
    private var cachedHomeFeed: YtmHomeFeed? = null
    private var cachedMoods: List<YtmMoodChip> = emptyList()

    suspend fun getHomeFeed(forceRefresh: Boolean = false): Result<YtmHomeFeed> =
        withContext(Dispatchers.IO) {
            homeCacheMutex.withLock {
                if (!forceRefresh) {
                    cachedHomeFeed?.let { return@withContext Result.success(it) }
                }
                runCatching {
                    val rawHome = innerTubeApi.browse(BROWSE_HOME)
                    val parsedHome = InnerTubeParsers.parseHomeFeed(rawHome)
                    val moods = parsedHome.moods.ifEmpty {
                        loadMoodsInternal()
                    }
                    val merged = parsedHome.copy(moods = moods)
                    cachedHomeFeed = merged
                    merged
                }
            }
        }

    suspend fun loadMoreHome(continuation: String): Result<YtmHomeFeed> =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = innerTubeApi.browse(browseId = BROWSE_HOME, continuation = continuation)
                InnerTubeParsers.parseHomeFeed(raw)
            }
        }

    suspend fun getMoodsAndGenres(): Result<List<YtmMoodChip>> =
        withContext(Dispatchers.IO) {
            runCatching { loadMoodsInternal() }
        }

    suspend fun search(
        query: String,
        filter: YtmSearchFilter,
        recordHistory: Boolean = true,
    ): Result<YtmSearchResults> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) {
            return@withContext Result.success(YtmSearchResults())
        }
        if (recordHistory) {
            runCatching { libraryRepository.recordSearch(trimmed) }
        }
        runCatching {
            val raw = innerTubeApi.search(query = trimmed, params = filter.params)
            InnerTubeParsers.parseSearchResults(raw, filter)
        }
    }

    suspend fun loadMoreSearch(
        continuation: String,
        filter: YtmSearchFilter,
    ): Result<YtmSearchResults> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = innerTubeApi.search(query = "", continuation = continuation)
            InnerTubeParsers.parseSearchResults(raw, filter)
        }
    }

    suspend fun getRadioQueue(
        videoId: String,
        playlistId: String? = null,
    ): Result<YtmRadioQueue> = withContext(Dispatchers.IO) {
        runCatching {
            val targetPlaylist = playlistId?.takeIf { it.isNotBlank() } ?: "RDAMVM$videoId"
            val raw = innerTubeApi.next(videoId = videoId, playlistId = targetPlaylist)
            InnerTubeParsers.parseRadioQueue(raw)
        }
    }

    suspend fun loadMoreRadio(continuation: String): Result<YtmRadioQueue> =
        withContext(Dispatchers.IO) {
            runCatching {
                val raw = innerTubeApi.next(videoId = null, playlistId = null, continuation = continuation)
                InnerTubeParsers.parseRadioQueue(raw)
            }
        }

    suspend fun getBrowseDetail(
        browseId: String,
        params: String? = null,
    ): Result<YtmBrowseDetail> = withContext(Dispatchers.IO) {
        runCatching {
            val raw = innerTubeApi.browse(browseId = browseId, params = params)
            InnerTubeParsers.parseBrowseDetail(browseId = browseId, rawJson = raw)
        }
    }

    suspend fun persistTracksAndRecordPlay(tracks: List<YtmTrackItem>, playedVideoId: String? = null) {
        if (tracks.isEmpty()) return
        withContext(Dispatchers.IO) {
            runCatching {
                val entities = tracks.map { it.toTrackEntity() }
                libraryRepository.upsertTracks(entities)
                playedVideoId?.let { vid ->
                    entities.firstOrNull { it.ytmVideoId == vid }?.let { entity ->
                        libraryRepository.recordPlay(entity)
                    }
                }
            }
        }
    }

    suspend fun syncYtmLibrary(): Result<YtmLibrarySyncSummary> = withContext(Dispatchers.IO) {
        if (!tokenStore.sessionState.value.ytmSignedIn) {
            return@withContext Result.failure(IllegalStateException("Sign in to YouTube Music first"))
        }
        runCatching {
            val likedRaw = runCatching { innerTubeApi.browse(BROWSE_LIKED_VIDEOS) }.getOrNull()
            val likedDetail = likedRaw?.let { InnerTubeParsers.parseBrowseDetail(BROWSE_LIKED_VIDEOS, it) }
            val likedEntities = likedDetail?.tracks.orEmpty().map { it.toTrackEntity().copy(isLiked = true) }
            if (likedEntities.isNotEmpty()) {
                libraryRepository.upsertPlaylist(
                    PlaylistEntity(
                        id = PLAYLIST_ID_YTM_LIKED,
                        name = "Liked Music (YouTube Music)",
                        source = PlaylistSource.YTM,
                        externalId = BROWSE_LIKED_VIDEOS,
                        artworkUrl = likedDetail?.artworkUrl ?: likedEntities.firstOrNull()?.artworkUrl,
                    ),
                )
                libraryRepository.replacePlaylistTracks(PLAYLIST_ID_YTM_LIKED, likedEntities)
            }

            val playlistsRaw = runCatching { innerTubeApi.browse(BROWSE_LIKED_PLAYLISTS) }.getOrNull()
            val playlistsBrowse = playlistsRaw?.let {
                InnerTubeParsers.parseBrowseDetail(BROWSE_LIKED_PLAYLISTS, it)
            }
            val cards = playlistsBrowse?.sections.orEmpty()
                .flatMap { it.entries }
                .filterIsInstance<YtmShelfEntry.Card>()
                .filter { it.browseId != BROWSE_LIKED_VIDEOS && !it.browseId.endsWith("SE") }
                .distinctBy { it.browseId }
                .take(15)

            var syncedPlaylists = 0
            val gate = Semaphore(4)
            coroutineScope {
                cards.map { card ->
                    async {
                        gate.withPermit {
                            val detail = runCatching {
                                val raw = innerTubeApi.browse(card.browseId, card.params)
                                InnerTubeParsers.parseBrowseDetail(card.browseId, raw)
                            }.getOrNull() ?: return@withPermit false

                            if (detail.tracks.isEmpty()) return@withPermit false
                            val playlistId = "ytm_pl_${card.browseId}"
                            libraryRepository.upsertPlaylist(
                                PlaylistEntity(
                                    id = playlistId,
                                    name = card.title,
                                    source = PlaylistSource.YTM,
                                    externalId = card.browseId,
                                    artworkUrl = card.artworkUrl ?: detail.artworkUrl,
                                ),
                            )
                            libraryRepository.replacePlaylistTracks(
                                playlistId = playlistId,
                                tracks = detail.tracks.map { it.toTrackEntity() },
                            )
                            true
                        }
                    }
                }.awaitAll().count { it }.let { syncedPlaylists = it }
            }

            tokenStore.markYtmSynced()
            homeCacheMutex.withLock { cachedHomeFeed = null }
            YtmLibrarySyncSummary(
                likedTrackCount = likedEntities.size,
                syncedPlaylistCount = syncedPlaylists + if (likedEntities.isNotEmpty()) 1 else 0,
            )
        }
    }

    suspend fun searchLocal(query: String): List<TrackEntity> = withContext(Dispatchers.IO) {
        val trimmed = query.trim()
        if (trimmed.isBlank()) emptyList() else libraryRepository.searchLocalTracks(trimmed)
    }

    private suspend fun loadMoodsInternal(): List<YtmMoodChip> {
        if (cachedMoods.isNotEmpty()) return cachedMoods
        val rawMoods = runCatching { innerTubeApi.browse(BROWSE_MOODS_AND_GENRES) }.getOrNull()
            ?: return emptyList()
        return InnerTubeParsers.parseMoodsAndGenres(rawMoods).also {
            if (it.isNotEmpty()) cachedMoods = it
        }
    }

    companion object {
        const val BROWSE_HOME = "FEmusic_home"
        const val BROWSE_MOODS_AND_GENRES = "FEmusic_moods_and_genres"
        const val BROWSE_LIKED_VIDEOS = "FEmusic_liked_videos"
        const val BROWSE_LIKED_PLAYLISTS = "FEmusic_liked_playlists"
        const val PLAYLIST_ID_YTM_LIKED = "ytm_pl_liked_music"
    }
}
