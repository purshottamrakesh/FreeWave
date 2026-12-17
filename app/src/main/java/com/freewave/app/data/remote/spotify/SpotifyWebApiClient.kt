package com.freewave.app.data.remote.spotify

import android.util.Log
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.jsonPrimitive
import kotlinx.serialization.json.longOrNull
import okhttp3.HttpUrl
import okhttp3.HttpUrl.Companion.toHttpUrl
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.IOException
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Direct authenticated Spotify Web API + Web Player client (`$0` / uses user's Keystore `sp_dc` token handshake).
 * Supports full paginated fetching for Liked Songs, Playlists, Followed Artists, Saved Albums, Search, Home & Radio.
 */
@Singleton
class SpotifyWebApiClient @Inject constructor(
    private val okHttpClient: OkHttpClient,
    private val authRepository: SpotifyAuthRepository,
) {
    private val json = Json { ignoreUnknownKeys = true; isLenient = true }

    suspend fun fetchLikedSongs(maxPages: Int = 100): Result<List<SpotifyTrackItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val tracks = mutableListOf<SpotifyTrackItem>()
                var nextUrl: String? = "$API_BASE/me/tracks?limit=50&offset=0"
                var page = 0
                while (!nextUrl.isNullOrBlank() && page < maxPages) {
                    page++
                    val body = executeAuthorizedGet(nextUrl)
                        ?: throw IOException("Failed to fetch Spotify Liked Songs (page $page)")
                    val root = json.parseToJsonElement(body).jsonObject
                    val items = root["items"]?.jsonArray.orEmpty()
                    items.forEach { elem ->
                        val trackObj = elem.asObj()?.get("track")?.asObj() ?: return@forEach
                        SpotifyWebApiParsers.parseTrackObject(trackObj)?.let(tracks::add)
                    }
                    nextUrl = root["next"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                }
                tracks
            }
        }

    suspend fun fetchUserPlaylists(maxPages: Int = 20): Result<List<SpotifyPlaylistSummary>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val playlists = mutableListOf<SpotifyPlaylistSummary>()
                var nextUrl: String? = "$API_BASE/me/playlists?limit=50&offset=0"
                var page = 0
                while (!nextUrl.isNullOrBlank() && page < maxPages) {
                    page++
                    val body = executeAuthorizedGet(nextUrl)
                        ?: throw IOException("Failed to fetch Spotify Playlists (page $page)")
                    val root = json.parseToJsonElement(body).jsonObject
                    root["items"]?.jsonArray.orEmpty().forEach { elem ->
                        elem.asObj()?.let { obj ->
                            SpotifyWebApiParsers.parsePlaylistSummary(obj)?.let(playlists::add)
                        }
                    }
                    nextUrl = root["next"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                }
                playlists
            }
        }

    suspend fun fetchPlaylistCollection(
        playlistId: String,
        maxPages: Int = 100,
    ): Result<SpotifyCollection> = withContext(Dispatchers.IO) {
        runCatching {
            val cleanId = playlistId.removePrefix("spotify:playlist:").trim()
            val headerBody = executeAuthorizedGet("$API_BASE/playlists/$cleanId?market=from_token")
                ?: throw IOException("Failed to load Spotify playlist $cleanId")
            val root = json.parseToJsonElement(headerBody).jsonObject
            val name = root["name"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                ?: "Spotify Playlist"
            val artwork = SpotifyWebApiParsers.extractFirstImageUrl(root["images"])

            val tracks = mutableListOf<SpotifyTrackItem>()
            var tracksContainer = root["tracks"]?.asObj()
            var page = 0
            while (tracksContainer != null && page < maxPages) {
                page++
                tracksContainer["items"]?.jsonArray.orEmpty().forEach { elem ->
                    val trackObj = elem.asObj()?.get("track")?.asObj() ?: return@forEach
                    SpotifyWebApiParsers.parseTrackObject(trackObj)?.let(tracks::add)
                }
                val nextUrl = tracksContainer["next"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                tracksContainer = if (!nextUrl.isNullOrBlank()) {
                    val pageBody = executeAuthorizedGet(nextUrl)
                        ?: throw IOException("Interrupted fetching playlist tracks at page ${page + 1}")
                    json.parseToJsonElement(pageBody).jsonObject
                } else {
                    null
                }
            }

            SpotifyCollection(
                kind = SpotifyResourceKind.PLAYLIST,
                externalId = cleanId,
                name = name,
                artworkUrl = artwork,
                tracks = tracks,
            )
        }
    }

    suspend fun fetchFollowedArtists(maxPages: Int = 20): Result<List<SpotifyArtistItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val artists = mutableListOf<SpotifyArtistItem>()
                var nextUrl: String? = "$API_BASE/me/following?type=artist&limit=50"
                var page = 0
                while (!nextUrl.isNullOrBlank() && page < maxPages) {
                    page++
                    val body = executeAuthorizedGet(nextUrl)
                        ?: throw IOException("Failed to fetch followed artists (page $page)")
                    val artistsNode = json.parseToJsonElement(body).jsonObject["artists"]?.asObj() ?: break
                    artistsNode["items"]?.jsonArray.orEmpty().forEach { elem ->
                        elem.asObj()?.let { SpotifyWebApiParsers.parseArtistObject(it)?.let(artists::add) }
                    }
                    nextUrl = artistsNode["next"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                }
                artists
            }
        }

    suspend fun fetchSavedAlbums(maxPages: Int = 25): Result<List<SpotifyAlbumItem>> =
        withContext(Dispatchers.IO) {
            runCatching {
                val albums = mutableListOf<SpotifyAlbumItem>()
                var nextUrl: String? = "$API_BASE/me/albums?limit=50&offset=0"
                var page = 0
                while (!nextUrl.isNullOrBlank() && page < maxPages) {
                    page++
                    val body = executeAuthorizedGet(nextUrl)
                        ?: throw IOException("Failed to fetch saved albums (page $page)")
                    val root = json.parseToJsonElement(body).jsonObject
                    root["items"]?.jsonArray.orEmpty().forEach { elem ->
                        val albumObj = elem.asObj()?.get("album")?.asObj() ?: return@forEach
                        SpotifyWebApiParsers.parseAlbumObject(albumObj)?.let(albums::add)
                    }
                    nextUrl = root["next"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                }
                albums
            }
        }

    suspend fun fetchAlbumDetail(albumId: String, maxPages: Int = 20): Result<SpotifyAlbumDetail> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanId = albumId.removePrefix("spotify:album:").trim()
                val body = executeAuthorizedGet("$API_BASE/albums/$cleanId?market=from_token")
                    ?: throw IOException("Failed to load Spotify album $cleanId")
                val root = json.parseToJsonElement(body).jsonObject
                val album = SpotifyWebApiParsers.parseAlbumObject(root)
                    ?: throw IOException("Invalid Spotify album response")

                val tracks = mutableListOf<SpotifyTrackItem>()
                var container = root["tracks"]?.asObj()
                var page = 0
                while (container != null && page < maxPages) {
                    page++
                    container["items"]?.jsonArray.orEmpty().forEach { elem ->
                        elem.asObj()?.let { trackObj ->
                            SpotifyWebApiParsers.parseTrackObject(
                                obj = trackObj,
                                fallbackAlbum = album.name,
                                fallbackArtwork = album.artworkUrl,
                                fallbackAlbumId = album.spotifyAlbumId,
                            )?.let(tracks::add)
                        }
                    }
                    val nextUrl = container["next"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
                    container = if (!nextUrl.isNullOrBlank()) {
                        val pageBody = executeAuthorizedGet(nextUrl)
                            ?: throw IOException("Interrupted fetching album tracks at page ${page + 1}")
                        json.parseToJsonElement(pageBody).jsonObject
                    } else {
                        null
                    }
                }
                SpotifyAlbumDetail(album = album, tracks = tracks)
            }
        }

    suspend fun fetchArtistDetail(artistId: String): Result<SpotifyArtistDetail> =
        withContext(Dispatchers.IO) {
            runCatching {
                val cleanId = artistId.removePrefix("spotify:artist:").trim()
                coroutineScope {
                    val artistDef = async { executeAuthorizedGet("$API_BASE/artists/$cleanId") }
                    val topDef = async { executeAuthorizedGet("$API_BASE/artists/$cleanId/top-tracks?market=from_token") }
                    val albumsDef = async {
                        executeAuthorizedGet("$API_BASE/artists/$cleanId/albums?include_groups=album,single&limit=25&market=from_token")
                    }

                    val artistBody = artistDef.await() ?: throw IOException("Failed to load artist $cleanId")
                    val artistObj = json.parseToJsonElement(artistBody).jsonObject
                    val artist = SpotifyWebApiParsers.parseArtistObject(artistObj)
                        ?: throw IOException("Invalid Spotify artist payload")

                    val topTracks = topDef.await()?.let { body ->
                        json.parseToJsonElement(body).jsonObject["tracks"]?.jsonArray.orEmpty()
                            .mapNotNull { it.asObj()?.let(SpotifyWebApiParsers::parseTrackObject) }
                    }.orEmpty()

                    val albums = albumsDef.await()?.let { body ->
                        json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty()
                            .mapNotNull { it.asObj()?.let(SpotifyWebApiParsers::parseAlbumObject) }
                    }.orEmpty()

                    SpotifyArtistDetail(artist = artist, topTracks = topTracks, albums = albums)
                }
            }
        }

    suspend fun search(query: String, limit: Int = 20, offset: Int = 0): Result<SpotifySearchResults> =
        withContext(Dispatchers.IO) {
            runCatching {
                val url = "$API_BASE/search".toHttpUrl().newBuilder()
                    .addQueryParameter("q", query.trim())
                    .addQueryParameter("type", "track,album,artist,playlist")
                    .addQueryParameter("limit", limit.coerceIn(1, 50).toString())
                    .addQueryParameter("offset", offset.coerceAtLeast(0).toString())
                    .addQueryParameter("market", "from_token")
                    .build()
                val body = executeAuthorizedGet(url)
                    ?: throw IOException("Spotify search failed")
                SpotifyWebApiParsers.parseSearchResults(body, json)
            }
        }

    suspend fun fetchHomeFeed(): Result<SpotifyHomeFeed> =
        withContext(Dispatchers.IO) {
            runCatching {
                coroutineScope {
                    val recentDef = async {
                        runCatching {
                            executeAuthorizedGet("$API_BASE/me/player/recently-played?limit=15")
                        }.getOrNull()
                    }
                    val topTracksDef = async {
                        runCatching {
                            executeAuthorizedGet("$API_BASE/me/top/tracks?limit=15&time_range=short_term")
                        }.getOrNull()
                    }
                    val topArtistsDef = async {
                        runCatching {
                            executeAuthorizedGet("$API_BASE/me/top/artists?limit=12&time_range=short_term")
                        }.getOrNull()
                    }
                    val playlistsDef = async {
                        runCatching {
                            executeAuthorizedGet("$API_BASE/me/playlists?limit=15&offset=0")
                        }.getOrNull()
                    }

                    val sections = mutableListOf<SpotifyHomeSection>()

                    recentDef.await()?.let { body ->
                        val tracks = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty()
                            .mapNotNull { item ->
                                item.asObj()?.get("track")?.asObj()?.let(SpotifyWebApiParsers::parseTrackObject)
                            }
                            .distinctBy { it.spotifyId ?: "${it.title}|${it.artists}" }
                        if (tracks.isNotEmpty()) {
                            sections += SpotifyHomeSection(
                                title = "Recently Played",
                                subtitle = "From your Spotify listening history",
                                tracks = tracks,
                            )
                        }
                    }

                    topTracksDef.await()?.let { body ->
                        val tracks = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty()
                            .mapNotNull { it.asObj()?.let(SpotifyWebApiParsers::parseTrackObject) }
                        if (tracks.isNotEmpty()) {
                            sections += SpotifyHomeSection(
                                title = "Your Top Mix",
                                subtitle = "Heavy rotation on Spotify",
                                tracks = tracks,
                            )
                        }
                    }

                    topArtistsDef.await()?.let { body ->
                        val artists = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty()
                            .mapNotNull { it.asObj()?.let(SpotifyWebApiParsers::parseArtistObject) }
                        if (artists.isNotEmpty()) {
                            sections += SpotifyHomeSection(
                                title = "Your Favorite Artists",
                                artists = artists,
                            )
                        }
                    }

                    playlistsDef.await()?.let { body ->
                        val playlists = json.parseToJsonElement(body).jsonObject["items"]?.jsonArray.orEmpty()
                            .mapNotNull { it.asObj()?.let(SpotifyWebApiParsers::parsePlaylistSummary) }
                        if (playlists.isNotEmpty()) {
                            sections += SpotifyHomeSection(
                                title = "Your Playlists",
                                playlists = playlists,
                            )
                        }
                    }

                    SpotifyHomeFeed(sections = sections)
                }
            }
        }

    suspend fun fetchRadioTracks(seedTrackId: String, limit: Int = 20): List<SpotifyTrackItem> =
        withContext(Dispatchers.IO) {
            val cleanId = seedTrackId.removePrefix("spotify:track:").trim()
            if (cleanId.isBlank()) return@withContext emptyList()

            val apolloUrl = "$RADIO_APOLLO_URL/spotify:track:$cleanId".toHttpUrl().newBuilder()
                .addQueryParameter("count", limit.coerceIn(1, 50).toString())
                .addQueryParameter("autoplay", "true")
                .build()
            val apolloBody = runCatching { executeAuthorizedGet(apolloUrl) }.getOrNull()
            if (!apolloBody.isNullOrBlank()) {
                val parsed = SpotifyWebApiParsers.parseRadioOrRecommendationTracks(apolloBody, json)
                if (parsed.isNotEmpty()) return@withContext parsed
            }

            val recUrl = "$API_BASE/recommendations".toHttpUrl().newBuilder()
                .addQueryParameter("seed_tracks", cleanId)
                .addQueryParameter("limit", limit.coerceIn(1, 50).toString())
                .build()
            val recBody = runCatching { executeAuthorizedGet(recUrl) }.getOrNull() ?: return@withContext emptyList()
            SpotifyWebApiParsers.parseRadioOrRecommendationTracks(recBody, json)
        }

    private suspend fun executeAuthorizedGet(url: String): String? =
        executeAuthorizedGet(url.toHttpUrl())

    private suspend fun executeAuthorizedGet(url: HttpUrl): String? {
        var tokens = authRepository.getActiveTokens() ?: return null
        val first = runHttpGet(tokens.personalToken, tokens.clientToken, url)
        if (first.code == 401) {
            val refreshed = authRepository.getPersonalToken(forceRefresh = true) ?: return null
            val clientToken = authRepository.getClientToken()
            tokens = SpotifyAuthTokens(refreshed, clientToken)
            val second = runHttpGet(tokens.personalToken, tokens.clientToken, url)
            return if (second.code in 200..299) second.body else null
        }
        return if (first.code in 200..299) first.body else null
    }

    private data class HttpResult(val code: Int, val body: String?)

    private fun runHttpGet(personalToken: String, clientToken: String?, url: HttpUrl): HttpResult {
        val req = Request.Builder()
            .url(url)
            .header("Authorization", "Bearer $personalToken")
            .header("User-Agent", SpotifyWebPlayer.CHROME_DESKTOP_USER_AGENT)
            .header("App-platform", "WebPlayer")
            .header("Origin", SpotifyAuthRepository.SPOTIFY_ORIGIN)
            .header("Referer", "${SpotifyAuthRepository.SPOTIFY_ORIGIN}/")
            .header("Accept", "application/json")
            .apply {
                if (!clientToken.isNullOrBlank()) {
                    header("Client-Token", clientToken)
                }
            }
            .get()
            .build()
        return runCatching {
            okHttpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    Log.w(TAG, "Spotify Web API HTTP ${resp.code} for ${url.encodedPath}")
                }
                HttpResult(resp.code, if (resp.isSuccessful) resp.body.string() else null)
            }
        }.onFailure { err ->
            Log.w(TAG, "Spotify Web API call failed: ${err.message}")
        }.getOrDefault(HttpResult(-1, null))
    }

    companion object {
        private const val TAG = "SpotifyWebApiClient"
        private const val API_BASE = "https://api.spotify.com/v1"
        private const val RADIO_APOLLO_URL = "https://spclient.wg.spotify.com/radio-apollo/v3/stations"
    }
}

object SpotifyWebApiParsers {

    fun parseTrackObject(
        obj: JsonObject,
        fallbackAlbum: String? = null,
        fallbackArtwork: String? = null,
        fallbackAlbumId: String? = null,
    ): SpotifyTrackItem? {
        if (obj["is_local"]?.jsonPrimitive?.contentOrNull == "true") return null
        val type = obj["type"]?.jsonPrimitive?.contentOrNull
        if (type != null && type != "track") return null

        val title = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        val durationMs = obj["duration_ms"]?.jsonPrimitive?.longOrNull ?: 0L
        val previewUrl = obj["preview_url"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

        val artistsList = obj["artists"]?.jsonArray.orEmpty().mapNotNull { artistElem ->
            artistElem.asObj()?.get("name")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
        }
        val firstArtistId = obj["artists"]?.jsonArray?.firstOrNull()?.asObj()
            ?.get("id")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }

        val albumObj = obj["album"]?.asObj()
        val albumName = albumObj?.get("name")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() }
            ?: fallbackAlbum
        val albumId = albumObj?.get("id")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: fallbackAlbumId
        val artwork = extractFirstImageUrl(albumObj?.get("images")) ?: fallbackArtwork

        return SpotifyTrackItem(
            spotifyId = id,
            title = title,
            artists = artistsList.joinToString(", ").ifBlank { "Unknown Artist" },
            album = albumName,
            durationMs = durationMs,
            artworkUrl = artwork,
            previewUrl = previewUrl,
            albumId = albumId,
            artistId = firstArtistId,
        )
    }

    fun parsePlaylistSummary(obj: JsonObject): SpotifyPlaylistSummary? {
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val owner = obj["owner"]?.asObj()?.get("display_name")?.jsonPrimitive?.contentOrNull
            ?: obj["owner"]?.asObj()?.get("id")?.jsonPrimitive?.contentOrNull
        val trackCount = obj["tracks"]?.asObj()?.get("total")?.jsonPrimitive?.intOrNull ?: 0
        val artwork = extractFirstImageUrl(obj["images"])
        return SpotifyPlaylistSummary(
            spotifyPlaylistId = id,
            name = name,
            ownerName = owner,
            artworkUrl = artwork,
            trackCount = trackCount,
        )
    }

    fun parseArtistObject(obj: JsonObject): SpotifyArtistItem? {
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val artwork = extractFirstImageUrl(obj["images"])
        val genres = obj["genres"]?.jsonArray.orEmpty()
            .mapNotNull { it.jsonPrimitive.contentOrNull?.takeIf(String::isNotBlank) }
        val followers = obj["followers"]?.asObj()?.get("total")?.jsonPrimitive?.intOrNull ?: 0
        return SpotifyArtistItem(
            spotifyArtistId = id,
            name = name,
            artworkUrl = artwork,
            genres = genres,
            followers = followers,
        )
    }

    fun parseAlbumObject(obj: JsonObject): SpotifyAlbumItem? {
        val id = obj["id"]?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() } ?: return null
        val name = obj["name"]?.jsonPrimitive?.contentOrNull?.trim()?.takeIf { it.isNotBlank() } ?: return null
        val artists = obj["artists"]?.jsonArray.orEmpty()
            .mapNotNull { it.asObj()?.get("name")?.jsonPrimitive?.contentOrNull?.trim()?.takeIf(String::isNotBlank) }
            .joinToString(", ")
            .ifBlank { "Various Artists" }
        val artwork = extractFirstImageUrl(obj["images"])
        val releaseYear = obj["release_date"]?.jsonPrimitive?.contentOrNull?.take(4)
        val totalTracks = obj["total_tracks"]?.jsonPrimitive?.intOrNull ?: 0
        return SpotifyAlbumItem(
            spotifyAlbumId = id,
            name = name,
            artists = artists,
            artworkUrl = artwork,
            releaseYear = releaseYear,
            trackCount = totalTracks,
        )
    }

    fun parseSearchResults(rawBody: String, json: Json = Json { ignoreUnknownKeys = true }): SpotifySearchResults {
        val root = json.parseToJsonElement(rawBody).jsonObject
        val tracks = root["tracks"]?.asObj()?.get("items")?.jsonArray.orEmpty()
            .mapNotNull { it.asObj()?.let(::parseTrackObject) }
        val albums = root["albums"]?.asObj()?.get("items")?.jsonArray.orEmpty()
            .mapNotNull { it.asObj()?.let(::parseAlbumObject) }
        val artists = root["artists"]?.asObj()?.get("items")?.jsonArray.orEmpty()
            .mapNotNull { it.asObj()?.let(::parseArtistObject) }
        val playlists = root["playlists"]?.asObj()?.get("items")?.jsonArray.orEmpty()
            .mapNotNull { it.asObj()?.let(::parsePlaylistSummary) }
        return SpotifySearchResults(
            tracks = tracks,
            albums = albums,
            artists = artists,
            playlists = playlists,
        )
    }

    fun parseRadioOrRecommendationTracks(
        rawBody: String,
        json: Json = Json { ignoreUnknownKeys = true },
    ): List<SpotifyTrackItem> {
        val root = json.parseToJsonElement(rawBody).jsonObject
        val tracksArr = root["tracks"]?.jsonArray
        if (!tracksArr.isNullOrEmpty()) {
            return tracksArr.mapNotNull { it.asObj()?.let(::parseTrackObject) }
        }
        val stationsTracks = mutableListOf<SpotifyTrackItem>()
        root["stations"]?.jsonArray.orEmpty().forEach { station ->
            station.asObj()?.get("tracks")?.jsonArray.orEmpty().forEach { elem ->
                elem.asObj()?.let { parseTrackObject(it)?.let(stationsTracks::add) }
            }
        }
        return stationsTracks
    }

    internal fun extractFirstImageUrl(element: JsonElement?): String? {
        val arr = element as? JsonArray ?: return null
        return arr.firstNotNullOfOrNull { item ->
            item.asObj()?.get("url")?.jsonPrimitive?.contentOrNull?.takeIf { it.isNotBlank() }
        }
    }
}

private fun JsonElement.asObj(): JsonObject? = this as? JsonObject
