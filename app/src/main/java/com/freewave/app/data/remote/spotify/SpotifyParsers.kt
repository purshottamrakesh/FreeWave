package com.freewave.app.data.remote.spotify

import com.freewave.app.data.remote.ytm.InnerTubeParsers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

object SpotifyParsers {

    private val NEXT_DATA_REGEX = Regex(
        """<script\s+id="__NEXT_DATA__"[^>]*>(.*?)</script>""",
        setOf(RegexOption.DOT_MATCHES_ALL, RegexOption.IGNORE_CASE),
    )

    private val SPOTIFY_HTTP_REGEX = Regex(
        """https?://open\.spotify\.com/(?:intl-[a-z-]+/)?(?:embed/)?(playlist|album|track)/([A-Za-z0-9]+)""",
        RegexOption.IGNORE_CASE,
    )

    private val SPOTIFY_URI_REGEX = Regex(
        """spotify:(playlist|album|track):([A-Za-z0-9]+)""",
        RegexOption.IGNORE_CASE,
    )

    fun parseSpotifyUrl(rawInput: String): SpotifyParsedUrl? {
        val trimmed = rawInput.trim()
        SPOTIFY_HTTP_REGEX.find(trimmed)?.let { m ->
            val kind = when (m.groupValues[1].lowercase()) {
                "album" -> SpotifyResourceKind.ALBUM
                "track" -> SpotifyResourceKind.TRACK
                else -> SpotifyResourceKind.PLAYLIST
            }
            return SpotifyParsedUrl(kind = kind, id = m.groupValues[2])
        }
        SPOTIFY_URI_REGEX.find(trimmed)?.let { m ->
            val kind = when (m.groupValues[1].lowercase()) {
                "album" -> SpotifyResourceKind.ALBUM
                "track" -> SpotifyResourceKind.TRACK
                else -> SpotifyResourceKind.PLAYLIST
            }
            return SpotifyParsedUrl(kind = kind, id = m.groupValues[2])
        }
        return null
    }

    fun parseEmbedHtml(
        html: String,
        fallbackKind: SpotifyResourceKind,
        fallbackId: String,
    ): SpotifyCollection {
        val nextDataMatch = NEXT_DATA_REGEX.find(html)
            ?: throw IllegalStateException("Spotify embed metadata was not found on this page")
        val root = InnerTubeParsers.json.parseToJsonElement(nextDataMatch.groupValues[1]).jsonObject
        val entity = root.obj("props")
            ?.obj("pageProps")
            ?.obj("state")
            ?.obj("data")
            ?.obj("entity")
            ?: throw IllegalStateException("Spotify entity payload is missing")

        val typeStr = entity.str("type")?.lowercase()
        val resolvedKind = when (typeStr) {
            "album" -> SpotifyResourceKind.ALBUM
            "track" -> SpotifyResourceKind.TRACK
            "playlist" -> SpotifyResourceKind.PLAYLIST
            else -> fallbackKind
        }

        val title = cleanNbsp(entity.str("title") ?: entity.str("name")).ifBlank { "Spotify Import" }
        val coverUrl = extractArtwork(entity)
        val externalId = entity.str("id")?.takeIf { it.isNotBlank() } ?: fallbackId

        if (resolvedKind == SpotifyResourceKind.TRACK) {
            val artists = entity.arr("artists")
                .mapNotNull { (it as? JsonObject)?.str("name")?.let(::cleanNbsp) }
                .joinToString(", ")
                .ifBlank { cleanNbsp(entity.str("subtitle")) }
            val trackItem = SpotifyTrackItem(
                spotifyId = externalId,
                title = title,
                artists = artists,
                durationMs = entity.long("duration") ?: 0L,
                artworkUrl = coverUrl,
            )
            return SpotifyCollection(
                kind = SpotifyResourceKind.TRACK,
                externalId = externalId,
                name = "$title — $artists".trimEnd(' ', '—'),
                artworkUrl = coverUrl,
                tracks = listOf(trackItem),
            )
        }

        val albumName = if (resolvedKind == SpotifyResourceKind.ALBUM) title else null
        val trackList = entity.arr("trackList").mapNotNull { elem ->
            val obj = elem as? JsonObject ?: return@mapNotNull null
            val trackTitle = cleanNbsp(obj.str("title"))
            if (trackTitle.isBlank()) return@mapNotNull null
            val subtitle = cleanNbsp(obj.str("subtitle"))
            val uriId = obj.str("uri")?.substringAfterLast(':')?.takeIf { it.isNotBlank() }
            SpotifyTrackItem(
                spotifyId = uriId,
                title = trackTitle,
                artists = subtitle,
                album = albumName,
                durationMs = obj.long("duration") ?: 0L,
                artworkUrl = coverUrl,
            )
        }

        return SpotifyCollection(
            kind = resolvedKind,
            externalId = externalId,
            name = title,
            artworkUrl = coverUrl,
            tracks = trackList,
        )
    }

    fun parseCsvContent(
        rawCsv: String,
        fallbackName: String = "Imported Spotify CSV",
    ): SpotifyCollection {
        val cleaned = rawCsv.removePrefix("\uFEFF")
        val rows = parseRfc4180Csv(cleaned).filter { row -> row.any { it.isNotBlank() } }
        if (rows.isEmpty()) {
            return SpotifyCollection(
                kind = SpotifyResourceKind.LIKED_SONGS,
                externalId = "csv_${fallbackName.hashCode()}",
                name = fallbackName,
                tracks = emptyList(),
            )
        }

        val header = rows.first().map { it.trim().lowercase() }
        val hasHeader = header.any {
            it.contains("track") || it.contains("title") || it.contains("artist") || it.contains("song")
        }
        val dataRows = if (hasHeader) rows.drop(1) else rows

        val tracks = if (hasHeader) {
            val titleIdx = findColumn(header, listOf("track name", "title", "song", "name"))
            val artistIdx = findColumn(header, listOf("artist name(s)", "artist name", "artists", "artist"))
            val albumIdx = findColumn(header, listOf("album name", "album"))
            val durationIdx = findColumn(header, listOf("duration (ms)", "duration_ms", "duration"))
            val uriIdx = findColumn(header, listOf("track uri", "spotify uri", "spotify id", "uri", "id"))

            dataRows.mapNotNull { row ->
                val title = row.getOrNull(titleIdx)?.trim().orEmpty()
                if (title.isBlank()) return@mapNotNull null
                val artists = row.getOrNull(artistIdx)?.let(::cleanNbsp).orEmpty()
                val album = albumIdx.takeIf { it >= 0 }?.let { row.getOrNull(it)?.trim()?.ifBlank { null } }
                val rawDur = durationIdx.takeIf { it >= 0 }?.let { row.getOrNull(it)?.trim() }
                val durMs = rawDur?.toLongOrNull() ?: InnerTubeParsers.parseDurationMs(rawDur)
                val uri = uriIdx.takeIf { it >= 0 }?.let {
                    row.getOrNull(it)?.trim()?.substringAfterLast(':')?.ifBlank { null }
                }
                SpotifyTrackItem(
                    spotifyId = uri,
                    title = title,
                    artists = artists,
                    album = album,
                    durationMs = durMs,
                )
            }
        } else {
            dataRows.mapNotNull { row ->
                val col0 = row.getOrNull(0)?.trim().orEmpty()
                val col1 = row.getOrNull(1)?.trim().orEmpty()
                when {
                    col0.isNotBlank() && col1.isNotBlank() -> SpotifyTrackItem(
                        spotifyId = null,
                        title = col0,
                        artists = col1,
                        album = row.getOrNull(2)?.trim()?.ifBlank { null },
                    )
                    col0.contains(" - ") -> SpotifyTrackItem(
                        spotifyId = null,
                        title = col0.substringAfter(" - ").trim(),
                        artists = col0.substringBefore(" - ").trim(),
                    )
                    else -> null
                }
            }
        }

        return SpotifyCollection(
            kind = SpotifyResourceKind.LIKED_SONGS,
            externalId = "csv_${fallbackName.lowercase().replace(Regex("[^a-z0-9]+"), "_")}",
            name = fallbackName.removeSuffix(".csv").removeSuffix(".CSV").ifBlank { "Spotify CSV" },
            tracks = tracks,
        )
    }

    fun parseSpotifyJsonContent(
        rawJson: String,
        fallbackName: String = "Imported Spotify JSON",
    ): List<SpotifyCollection> {
        val trimmed = rawJson.removePrefix("\uFEFF").trim()
        val elem = InnerTubeParsers.json.parseToJsonElement(trimmed)
        if (elem is JsonArray) {
            // Exportify/custom array of track objects
            val tracks = elem.mapNotNull { parseLooseJsonTrack(it as? JsonObject) }
            return if (tracks.isEmpty()) emptyList() else listOf(
                SpotifyCollection(
                    kind = SpotifyResourceKind.LIKED_SONGS,
                    externalId = "json_${fallbackName.hashCode()}",
                    name = fallbackName.removeSuffix(".json"),
                    tracks = tracks,
                ),
            )
        }

        val root = elem as? JsonObject ?: return emptyList()
        val collections = mutableListOf<SpotifyCollection>()

        // Spotify GDPR Playlist1.json format: { "playlists": [ { "name": ..., "items": [ { "track": ... } ] } ] }
        root.arr("playlists").forEachIndexed { idx, plElem ->
            val pl = plElem as? JsonObject ?: return@forEachIndexed
            val name = pl.str("name")?.ifBlank { "Spotify Playlist ${idx + 1}" } ?: "Spotify Playlist ${idx + 1}"
            val items = pl.arr("items").mapNotNull { itemElem ->
                val obj = itemElem as? JsonObject ?: return@mapNotNull null
                parseLooseJsonTrack(obj.obj("track") ?: obj)
            }
            if (items.isNotEmpty()) {
                collections += SpotifyCollection(
                    kind = SpotifyResourceKind.PLAYLIST,
                    externalId = "json_pl_${name.hashCode()}",
                    name = name,
                    tracks = items,
                )
            }
        }
        if (collections.isNotEmpty()) return collections

        // Spotify GDPR YourLibrary.json format: { "tracks": [ { "artist": ..., "album": ..., "track": ..., "uri": ... } ] }
        val libTracks = root.arr("tracks").mapNotNull { parseLooseJsonTrack(it as? JsonObject) }
        if (libTracks.isNotEmpty()) {
            collections += SpotifyCollection(
                kind = SpotifyResourceKind.LIKED_SONGS,
                externalId = "json_liked_songs",
                name = "Spotify Liked Songs",
                tracks = libTracks,
            )
            return collections
        }

        // Spotify Web API playlist JSON format: { "name": ..., "tracks": { "items": [ { "track": { ... } } ] } }
        val webTracks = root.obj("tracks")?.arr("items")?.mapNotNull { itemElem ->
            val obj = itemElem as? JsonObject ?: return@mapNotNull null
            parseWebApiTrack(obj.obj("track") ?: obj)
        }.orEmpty()
        if (webTracks.isNotEmpty()) {
            val name = root.str("name")?.ifBlank { fallbackName } ?: fallbackName
            collections += SpotifyCollection(
                kind = SpotifyResourceKind.PLAYLIST,
                externalId = root.str("id") ?: "json_api_${name.hashCode()}",
                name = name,
                artworkUrl = root.arr("images").firstOrNull()?.let { (it as? JsonObject)?.str("url") },
                tracks = webTracks,
            )
        }

        return collections
    }

    fun parseWebApiTrack(trackObj: JsonObject?): SpotifyTrackItem? {
        if (trackObj == null) return null
        val name = trackObj.str("name")?.trim().orEmpty()
        if (name.isBlank()) return null
        val artists = trackObj.arr("artists")
            .mapNotNull { (it as? JsonObject)?.str("name")?.trim() }
            .joinToString(", ")
        val albumObj = trackObj.obj("album")
        val albumName = albumObj?.str("name")?.trim()?.ifBlank { null }
        val artwork = albumObj?.arr("images")
            ?.mapNotNull { it as? JsonObject }
            ?.maxByOrNull { it.int("width") ?: 0 }
            ?.str("url")
        return SpotifyTrackItem(
            spotifyId = trackObj.str("id"),
            title = name,
            artists = artists,
            album = albumName,
            durationMs = trackObj.long("duration_ms") ?: 0L,
            artworkUrl = artwork,
        )
    }

    private fun parseLooseJsonTrack(obj: JsonObject?): SpotifyTrackItem? {
        if (obj == null) return null
        val title = obj.str("trackName")
            ?: obj.str("track")
            ?: obj.str("name")
            ?: obj.str("title")
            ?: return null
        val artist = obj.str("artistName")
            ?: obj.str("artist")
            ?: obj.arr("artists").mapNotNull { (it as? JsonObject)?.str("name") }.joinToString(", ")
        val album = obj.str("albumName")
            ?: obj.str("album")
            ?: obj.obj("album")?.str("name")
        val uri = obj.str("trackUri")
            ?: obj.str("uri")
            ?: obj.str("id")
        return SpotifyTrackItem(
            spotifyId = uri?.substringAfterLast(':')?.ifBlank { null },
            title = cleanNbsp(title),
            artists = cleanNbsp(artist),
            album = album?.let(::cleanNbsp)?.ifBlank { null },
            durationMs = obj.long("duration_ms") ?: obj.long("durationMs") ?: 0L,
        )
    }

    private fun parseRfc4180Csv(input: String): List<List<String>> {
        val rows = mutableListOf<List<String>>()
        var currentRow = mutableListOf<String>()
        val field = StringBuilder()
        var inQuotes = false
        var i = 0
        while (i < input.length) {
            val c = input[i]
            if (inQuotes) {
                if (c == '"') {
                    if (i + 1 < input.length && input[i + 1] == '"') {
                        field.append('"')
                        i++
                    } else {
                        inQuotes = false
                    }
                } else {
                    field.append(c)
                }
            } else {
                when (c) {
                    '"' -> inQuotes = true
                    ',' -> {
                        currentRow += field.toString()
                        field.setLength(0)
                    }
                    '\r' -> {
                        if (i + 1 < input.length && input[i + 1] == '\n') i++
                        currentRow += field.toString()
                        field.setLength(0)
                        rows += currentRow
                        currentRow = mutableListOf()
                    }
                    '\n' -> {
                        currentRow += field.toString()
                        field.setLength(0)
                        rows += currentRow
                        currentRow = mutableListOf()
                    }
                    else -> field.append(c)
                }
            }
            i++
        }
        if (field.isNotEmpty() || currentRow.isNotEmpty()) {
            currentRow += field.toString()
            rows += currentRow
        }
        return rows
    }

    private fun findColumn(header: List<String>, candidates: List<String>): Int {
        for (candidate in candidates) {
            val exact = header.indexOfFirst { it == candidate }
            if (exact >= 0) return exact
        }
        for (candidate in candidates) {
            val partial = header.indexOfFirst { it.contains(candidate) }
            if (partial >= 0) return partial
        }
        return -1
    }

    private fun extractArtwork(entity: JsonObject): String? {
        val coverSources = entity.obj("coverArt")?.arr("sources")
            ?.mapNotNull { it as? JsonObject }
        val bestCover = coverSources
            ?.maxByOrNull { it.int("width") ?: 0 }
            ?.str("url")
        if (!bestCover.isNullOrBlank()) return bestCover

        return entity.obj("visualIdentity")?.arr("image")
            ?.mapNotNull { it as? JsonObject }
            ?.maxByOrNull { it.int("maxWidth") ?: 0 }
            ?.str("url")
    }

    private fun cleanNbsp(value: String?): String =
        value.orEmpty().replace('\u00A0', ' ').trim()

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arr(key: String): JsonArray = (this[key] as? JsonArray) ?: JsonArray(emptyList())
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
}
