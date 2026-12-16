package com.freewave.app.data.remote.spotify

import com.freewave.app.data.local.entity.PlaylistEntity
import com.freewave.app.data.local.entity.PlaylistSource
import com.freewave.app.data.preferences.TokenCredentialStore
import com.freewave.app.data.remote.ytm.InnerTubeParsers
import com.freewave.app.data.repository.LibraryRepository
import io.ktor.client.HttpClient
import io.ktor.client.request.get
import io.ktor.client.request.headers
import io.ktor.client.statement.bodyAsText
import io.ktor.http.HttpHeaders
import io.ktor.http.isSuccess
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import javax.inject.Inject
import javax.inject.Singleton

@Singleton
class SpotifyImportService @Inject constructor(
    private val httpClient: HttpClient,
    private val tokenStore: TokenCredentialStore,
    private val matcher: SpotifyToYtmMatcher,
    private val libraryRepository: LibraryRepository,
) {
    suspend fun fetchFromUrl(url: String): Result<SpotifyCollection> = withContext(Dispatchers.IO) {
        runCatching {
            val parsed = SpotifyParsers.parseSpotifyUrl(url)
                ?: throw IllegalArgumentException("Paste a valid Spotify playlist, album, or track URL")

            val bearerToken = tokenStore.getSpotifyAccessToken()
            if (!bearerToken.isNullOrBlank() && parsed.kind == SpotifyResourceKind.PLAYLIST) {
                fetchViaOptionalWebApi(parsed.id, bearerToken).getOrNull()?.let { return@runCatching it }
            }

            val embedUrl = "https://open.spotify.com/embed/${parsed.kind.embedPath}/${parsed.id}"
            val response = httpClient.get(embedUrl) {
                headers {
                    append(
                        HttpHeaders.UserAgent,
                        "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36",
                    )
                    append(HttpHeaders.AcceptLanguage, "en-US,en;q=0.9")
                }
            }
            if (!response.status.isSuccess()) {
                throw IllegalStateException("Spotify returned HTTP ${response.status.value} for this link (make sure playlist is public)")
            }
            SpotifyParsers.parseEmbedHtml(
                html = response.bodyAsText(),
                fallbackKind = parsed.kind,
                fallbackId = parsed.id,
            )
        }
    }

    fun parseCsv(rawCsv: String, fileName: String): SpotifyCollection =
        SpotifyParsers.parseCsvContent(rawCsv = rawCsv, fallbackName = fileName)

    fun parseJson(rawJson: String, fileName: String): List<SpotifyCollection> =
        SpotifyParsers.parseSpotifyJsonContent(rawJson = rawJson, fallbackName = fileName)

    suspend fun matchTracks(
        collection: SpotifyCollection,
        onProgress: (matchedCount: Int, totalCount: Int) -> Unit = { _, _ -> },
    ): List<SpotifyMatchEntry> = withContext(Dispatchers.IO) {
        matcher.matchCollection(collection = collection, onProgress = onProgress)
    }

    suspend fun saveMatchedPlaylist(
        collection: SpotifyCollection,
        entries: List<SpotifyMatchEntry>,
    ): String = withContext(Dispatchers.IO) {
        val playlistId = "sp_${collection.externalId}"
        val resolvedTracks = entries.mapNotNull { entry ->
            val ytm = entry.matchedTrack ?: return@mapNotNull null
            ytm.toTrackEntity().copy(
                spotifyId = entry.sourceTrack.spotifyId,
                artworkUrl = ytm.artworkUrl ?: entry.sourceTrack.artworkUrl ?: collection.artworkUrl,
            )
        }
        libraryRepository.upsertPlaylist(
            PlaylistEntity(
                id = playlistId,
                name = collection.name,
                source = PlaylistSource.SPOTIFY_IMPORT,
                externalId = collection.externalId,
                artworkUrl = collection.artworkUrl ?: resolvedTracks.firstOrNull()?.artworkUrl,
            ),
        )
        libraryRepository.replacePlaylistTracks(playlistId = playlistId, tracks = resolvedTracks)
        playlistId
    }

    private suspend fun fetchViaOptionalWebApi(
        playlistId: String,
        bearerToken: String,
    ): Result<SpotifyCollection> = runCatching {
        val tracks = mutableListOf<SpotifyTrackItem>()
        var playlistName = "Spotify Playlist"
        var coverUrl: String? = null
        var nextUrl: String? = "https://api.spotify.com/v1/playlists/$playlistId"

        var page = 0
        while (nextUrl != null && page < 15) {
            val response = httpClient.get(nextUrl) {
                headers { append(HttpHeaders.Authorization, "Bearer $bearerToken") }
            }
            if (!response.status.isSuccess()) {
                throw IllegalStateException("Spotify API HTTP ${response.status.value}")
            }
            val root = InnerTubeParsers.json.parseToJsonElement(response.bodyAsText()).jsonObject
            val tracksBlock = if (page == 0) {
                playlistName = root["name"]?.jsonPrimitive?.contentOrNull?.ifBlank { playlistName } ?: playlistName
                val images = root["images"] as? kotlinx.serialization.json.JsonArray
                coverUrl = (images?.firstOrNull() as? JsonObject)?.get("url")?.jsonPrimitive?.contentOrNull
                root["tracks"] as? JsonObject
            } else {
                root
            }
            val items = (tracksBlock?.get("items") as? kotlinx.serialization.json.JsonArray).orEmpty()
            for (elem in items) {
                val trackObj = ((elem as? JsonObject)?.get("track") as? JsonObject) ?: continue
                SpotifyParsers.parseWebApiTrack(trackObj)?.let { tracks += it }
            }
            nextUrl = tracksBlock?.get("next")?.jsonPrimitive?.contentOrNull
            page++
        }

        SpotifyCollection(
            kind = SpotifyResourceKind.PLAYLIST,
            externalId = playlistId,
            name = playlistName,
            artworkUrl = coverUrl,
            tracks = tracks,
        )
    }
}
