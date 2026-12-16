package com.freewave.app.data.remote.ytm

import com.freewave.app.data.preferences.StreamingQuality
import com.freewave.app.playback.source.AudioStreamCandidate
import com.freewave.app.playback.source.StreamFormatSelector
import kotlinx.serialization.json.Json
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonElement
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.floatOrNull
import kotlinx.serialization.json.intOrNull
import kotlinx.serialization.json.jsonArray
import kotlinx.serialization.json.jsonObject
import kotlinx.serialization.json.longOrNull

object InnerTubeParsers {

    val json = Json {
        ignoreUnknownKeys = true
        isLenient = true
        explicitNulls = false
    }

    fun parseVisitorData(rootJson: String): String? {
        val root = runCatching { json.parseToJsonElement(rootJson).jsonObject }.getOrNull() ?: return null
        return root.obj("responseContext")?.str("visitorData")
            ?: root.str("visitorData")
    }

    fun parseHomeFeed(rawJson: String): YtmHomeFeed {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val sections = mutableListOf<YtmHomeSection>()
        val moods = mutableListOf<YtmMoodChip>()

        val sectionContents = extractBrowseSectionContents(root)
        val continuation = extractBrowseContinuation(root)
            ?: extractContinuationFromContinuationContents(root)

        val itemsToInspect = if (sectionContents.isNotEmpty()) {
            sectionContents
        } else {
            root.obj("continuationContents")
                ?.obj("sectionListContinuation")
                ?.arr("contents")
                ?.mapNotNull { it as? JsonObject }
                ?: emptyList()
        }

        for (item in itemsToInspect) {
            item.obj("musicCarouselShelfRenderer")?.let { shelf ->
                val title = readText(shelf.obj("header")?.obj("musicCarouselShelfBasicHeaderRenderer")?.obj("title"))
                    .ifBlank { "Listen Again" }
                val strapline = readText(shelf.obj("header")?.obj("musicCarouselShelfBasicHeaderRenderer")?.obj("strapline"))
                    .takeIf { it.isNotBlank() }
                val entries = shelf.arr("contents").mapNotNull { content ->
                    val obj = content as? JsonObject ?: return@mapNotNull null
                    parseShelfEntry(obj)
                }
                if (entries.isNotEmpty()) {
                    sections += YtmHomeSection(title = title, strapline = strapline, entries = entries)
                }
            }

            item.obj("musicShelfRenderer")?.let { shelf ->
                val title = readText(shelf.obj("title")).ifBlank { "Quick Picks" }
                val entries = shelf.arr("contents").mapNotNull { content ->
                    val obj = content as? JsonObject ?: return@mapNotNull null
                    parseShelfEntry(obj)
                }
                if (entries.isNotEmpty()) {
                    sections += YtmHomeSection(title = title, entries = entries)
                }
            }

            item.obj("gridRenderer")?.let { grid ->
                val title = readText(grid.obj("header")?.obj("gridHeaderRenderer")?.obj("title"))
                    .ifBlank { "Moods & Genres" }
                val gridMoods = mutableListOf<YtmMoodChip>()
                val gridEntries = mutableListOf<YtmShelfEntry>()
                for (gridItem in grid.arr("items")) {
                    val obj = gridItem as? JsonObject ?: continue
                    obj.obj("musicNavigationButtonRenderer")?.let { btn ->
                        parseMoodButton(btn)?.let { gridMoods += it }
                    } ?: parseShelfEntry(obj)?.let { gridEntries += it }
                }
                moods += gridMoods
                if (gridEntries.isNotEmpty()) {
                    sections += YtmHomeSection(title = title, entries = gridEntries)
                }
            }
        }

        // Home filter chips / mood header chips
        val headerChips = root.obj("contents")
            ?.obj("singleColumnBrowseResultsRenderer")
            ?.arr("tabs")
            ?.firstOrNull()
            ?.let { it as? JsonObject }
            ?.obj("tabRenderer")
            ?.obj("content")
            ?.obj("sectionListRenderer")
            ?.obj("header")
            ?.obj("chipCloudRenderer")
            ?.arr("chips")
            .orEmpty()

        for (chip in headerChips) {
            val chipRenderer = (chip as? JsonObject)?.obj("chipCloudChipRenderer") ?: continue
            val label = readText(chipRenderer.obj("text"))
            val endpoint = chipRenderer.obj("navigationEndpoint")?.obj("browseEndpoint") ?: continue
            val browseId = endpoint.str("browseId") ?: continue
            if (label.isNotBlank()) {
                moods += YtmMoodChip(
                    title = label,
                    browseId = browseId,
                    params = endpoint.str("params"),
                )
            }
        }

        return YtmHomeFeed(
            sections = sections.distinctBy { it.title to it.entries.size },
            moods = moods.distinctBy { it.browseId + ":" + it.params.orEmpty() },
            continuation = continuation,
        )
    }

    fun parseMoodsAndGenres(rawJson: String): List<YtmMoodChip> {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val chips = mutableListOf<YtmMoodChip>()
        for (section in extractBrowseSectionContents(root)) {
            val grid = section.obj("gridRenderer") ?: continue
            for (item in grid.arr("items")) {
                val btn = (item as? JsonObject)?.obj("musicNavigationButtonRenderer") ?: continue
                parseMoodButton(btn)?.let { chips += it }
            }
        }
        return chips.distinctBy { it.title to it.params }
    }

    fun parseSearchResults(rawJson: String, filter: YtmSearchFilter): YtmSearchResults {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val tracks = mutableListOf<YtmTrackItem>()
        val albums = mutableListOf<YtmShelfEntry.Card>()
        val artists = mutableListOf<YtmShelfEntry.Card>()
        val playlists = mutableListOf<YtmShelfEntry.Card>()

        val sectionContents = root.obj("contents")
            ?.obj("tabbedSearchResultsRenderer")
            ?.arr("tabs")
            ?.firstOrNull()
            ?.let { it as? JsonObject }
            ?.obj("tabRenderer")
            ?.obj("content")
            ?.obj("sectionListRenderer")
            ?.arr("contents")
            ?.mapNotNull { it as? JsonObject }
            ?: root.obj("continuationContents")
                ?.obj("musicShelfContinuation")
                ?.let { listOf(JsonObject(mapOf("musicShelfRenderer" to it))) }
            ?: emptyList()

        var continuation: String? = null

        for (section in sectionContents) {
            section.obj("musicCardShelfRenderer")?.let { topCard ->
                parseCardShelfTopResult(topCard, filter)?.let { entry ->
                    appendSearchEntry(entry, filter, tracks, albums, artists, playlists)
                }
                for (sub in topCard.arr("contents")) {
                    val obj = sub as? JsonObject ?: continue
                    parseShelfEntry(obj, filterToDefaultKind(filter))?.let { entry ->
                        appendSearchEntry(entry, filter, tracks, albums, artists, playlists)
                    }
                }
            }

            section.obj("musicShelfRenderer")?.let { shelf ->
                if (continuation == null) {
                    continuation = shelf.arr("continuations")
                        .firstOrNull()
                        ?.let { it as? JsonObject }
                        ?.obj("nextContinuationData")
                        ?.str("continuation")
                }
                val sectionTitle = readText(shelf.obj("title")).lowercase()
                val hintedKind = when {
                    filter == YtmSearchFilter.SONGS -> YtmItemKind.SONG
                    filter == YtmSearchFilter.VIDEOS -> YtmItemKind.VIDEO
                    filter == YtmSearchFilter.ALBUMS -> YtmItemKind.ALBUM
                    filter == YtmSearchFilter.ARTISTS -> YtmItemKind.ARTIST
                    filter == YtmSearchFilter.PLAYLISTS -> YtmItemKind.PLAYLIST
                    "song" in sectionTitle -> YtmItemKind.SONG
                    "video" in sectionTitle -> YtmItemKind.VIDEO
                    "album" in sectionTitle -> YtmItemKind.ALBUM
                    "artist" in sectionTitle -> YtmItemKind.ARTIST
                    "playlist" in sectionTitle -> YtmItemKind.PLAYLIST
                    else -> null
                }
                for (item in shelf.arr("contents")) {
                    val obj = item as? JsonObject ?: continue
                    parseShelfEntry(obj, hintedKind)?.let { entry ->
                        appendSearchEntry(entry, filter, tracks, albums, artists, playlists)
                    }
                }
            }
        }

        return YtmSearchResults(
            tracks = tracks.distinctBy { it.videoId },
            albums = albums.distinctBy { it.browseId },
            artists = artists.distinctBy { it.browseId },
            playlists = playlists.distinctBy { it.browseId },
            continuation = continuation,
        )
    }

    fun parseRadioQueue(rawJson: String): YtmRadioQueue {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val playlistPanel = root.obj("contents")
            ?.obj("singleColumnMusicWatchNextResultsRenderer")
            ?.obj("tabbedRenderer")
            ?.obj("watchNextTabbedResultsRenderer")
            ?.arr("tabs")
            ?.firstOrNull()
            ?.let { it as? JsonObject }
            ?.obj("tabRenderer")
            ?.obj("content")
            ?.obj("musicQueueRenderer")
            ?.obj("content")
            ?.obj("playlistPanelRenderer")
            ?: root.obj("continuationContents")?.obj("playlistPanelContinuation")

        if (playlistPanel == null) return YtmRadioQueue()

        val tracks = mutableListOf<YtmTrackItem>()
        for (item in playlistPanel.arr("contents")) {
            val obj = item as? JsonObject ?: continue
            val panelVideo = obj.obj("playlistPanelVideoRenderer")
                ?: obj.obj("playlistPanelVideoWrapperRenderer")
                    ?.obj("primaryRenderer")
                    ?.obj("playlistPanelVideoRenderer")
                ?: continue

            parsePlaylistPanelVideo(panelVideo)?.let { tracks += it }
        }

        val continuation = playlistPanel.arr("continuations")
            .firstOrNull()
            ?.let { it as? JsonObject }
            ?.obj("nextRadioContinuationData")
            ?.str("continuation")
            ?: playlistPanel.arr("continuations")
                .firstOrNull()
                ?.let { it as? JsonObject }
                ?.obj("nextContinuationData")
                ?.str("continuation")

        val playlistId = playlistPanel.str("playlistId")
            ?: tracks.firstOrNull()?.playlistId

        return YtmRadioQueue(
            tracks = tracks.distinctBy { it.videoId },
            playlistId = playlistId,
            continuation = continuation,
        )
    }

    fun parseBrowseDetail(browseId: String, rawJson: String): YtmBrowseDetail {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val header = root.obj("header")?.obj("musicDetailHeaderRenderer")
            ?: root.obj("header")?.obj("musicImmersiveHeaderRenderer")
            ?: root.obj("header")?.obj("musicVisualHeaderRenderer")
            ?: findResponsiveHeader(root)

        val title = readText(header?.obj("title")).ifBlank { "Collection" }
        val subtitle = readText(header?.obj("subtitle"))
            .ifBlank { readText(header?.obj("straplineTextOne")) }
        val description = readText(header?.obj("description")).takeIf { it.isNotBlank() }
        val artwork = pickBestThumbnail(header)
        val kind = inferKindFromBrowseId(browseId)

        val tracks = mutableListOf<YtmTrackItem>()
        val sections = mutableListOf<YtmHomeSection>()
        val fallbackAlbumTitle = if (kind == YtmItemKind.ALBUM) title else null
        val fallbackAlbumBrowseId = if (kind == YtmItemKind.ALBUM) browseId else null

        val sectionList = extractBrowseSectionContents(root)
        for (section in sectionList) {
            section.obj("musicShelfRenderer")?.let { shelf ->
                val shelfTitle = readText(shelf.obj("title")).ifBlank { "Tracks" }
                val shelfEntries = mutableListOf<YtmShelfEntry>()
                for (item in shelf.arr("contents")) {
                    val obj = item as? JsonObject ?: continue
                    val entry = parseShelfEntry(
                        obj = obj,
                        fallbackAlbum = fallbackAlbumTitle,
                        fallbackAlbumBrowseId = fallbackAlbumBrowseId,
                        fallbackArtist = if (kind == YtmItemKind.ARTIST) title else null,
                        fallbackArtistBrowseId = if (kind == YtmItemKind.ARTIST) browseId else null,
                    ) ?: continue
                    shelfEntries += entry
                    if (entry is YtmShelfEntry.Track) {
                        tracks += entry.item
                    }
                }
                if (shelfEntries.isNotEmpty()) {
                    sections += YtmHomeSection(title = shelfTitle, entries = shelfEntries)
                }
            }

            section.obj("musicCarouselShelfRenderer")?.let { shelf ->
                val shelfTitle = readText(shelf.obj("header")?.obj("musicCarouselShelfBasicHeaderRenderer")?.obj("title"))
                    .ifBlank { "More" }
                val shelfEntries = shelf.arr("contents").mapNotNull { content ->
                    val obj = content as? JsonObject ?: return@mapNotNull null
                    parseShelfEntry(obj)
                }
                if (shelfEntries.isNotEmpty()) {
                    sections += YtmHomeSection(title = shelfTitle, entries = shelfEntries)
                }
            }

            section.obj("gridRenderer")?.let { grid ->
                val gridTitle = readText(grid.obj("header")?.obj("gridHeaderRenderer")?.obj("title"))
                    .ifBlank { "Featured" }
                val gridEntries = grid.arr("items").mapNotNull { item ->
                    val obj = item as? JsonObject ?: return@mapNotNull null
                    parseShelfEntry(obj)
                }
                if (gridEntries.isNotEmpty()) {
                    sections += YtmHomeSection(title = gridTitle, entries = gridEntries)
                }
            }

            section.obj("musicPlaylistShelfRenderer")?.let { playlistShelf ->
                for (item in playlistShelf.arr("contents")) {
                    val obj = item as? JsonObject ?: continue
                    val entry = parseShelfEntry(obj)
                    if (entry is YtmShelfEntry.Track) {
                        tracks += entry.item
                    }
                }
            }
        }

        val radioPlaylistId = header?.obj("playButton")
            ?.obj("buttonRenderer")
            ?.obj("navigationEndpoint")
            ?.obj("watchEndpoint")
            ?.str("playlistId")
            ?: header?.obj("startRadioButton")
                ?.obj("buttonRenderer")
                ?.obj("navigationEndpoint")
                ?.obj("watchEndpoint")
                ?.str("playlistId")
            ?: tracks.firstOrNull()?.playlistId

        return YtmBrowseDetail(
            browseId = browseId,
            kind = kind,
            title = title,
            subtitle = subtitle,
            description = description,
            artworkUrl = artwork ?: tracks.firstOrNull()?.artworkUrl,
            tracks = tracks.distinctBy { it.videoId },
            sections = sections,
            radioPlaylistId = radioPlaylistId,
            continuation = extractBrowseContinuation(root),
        )
    }

    /**
     * Parses InnerTube `/player` JSON into playable audio stream candidates when direct URLs are exposed
     * (e.g., `ANDROID_VR` / `TVHTML5_SIMPLY_EMBEDDED_PLAYER` / unthrottled `WEB_REMIX` formats).
     */
    fun parsePlayerAudioCandidates(
        rawJson: String,
        sourceLabel: String,
        quality: StreamingQuality,
        requestHeaders: Map<String, String> = emptyMap(),
    ): PlayerParseResult {
        val root = json.parseToJsonElement(rawJson).jsonObject
        val status = root.obj("playabilityStatus")?.str("status").orEmpty()
        val reason = root.obj("playabilityStatus")?.str("reason")
            ?: root.obj("playabilityStatus")?.obj("errorScreen")?.let { readText(it) }
            ?: ""

        if (status.isNotBlank() && status != "OK") {
            return PlayerParseResult.Error(status = status, reason = reason)
        }

        val streamingData = root.obj("streamingData")
            ?: return PlayerParseResult.Error(status = "NO_STREAMING_DATA", reason = "Missing streamingData")

        val audioConfigLoudness = root.obj("playerConfig")
            ?.obj("audioConfig")
            ?.let { cfg -> cfg.float("loudnessDb") }

        val candidates = mutableListOf<AudioStreamCandidate>()
        for (elem in streamingData.arr("adaptiveFormats") + streamingData.arr("formats")) {
            val fmt = elem as? JsonObject ?: continue
            val mimeType = fmt.str("mimeType").orEmpty()
            if (!mimeType.startsWith("audio/")) continue
            val directUrl = fmt.str("url")
            if (directUrl.isNullOrBlank()) {
                // Signature cipher present -> defer to NewPipeExtractor JS signature/n-param decipherer.
                continue
            }
            val bitrateKbps = ((fmt.int("bitrate") ?: fmt.int("averageBitrate") ?: 0) / 1000)
                .coerceAtLeast(1)
            candidates += AudioStreamCandidate(
                url = directUrl,
                bitrateKbps = bitrateKbps,
                mimeType = mimeType,
                itag = fmt.int("itag"),
                loudnessDb = audioConfigLoudness,
                expiresAtMs = StreamFormatSelector.extractExpireEpochMs(directUrl),
                sourceLabel = sourceLabel,
                requestHeaders = requestHeaders,
            )
        }

        val selected = StreamFormatSelector.selectBest(candidates, quality)
        return if (selected != null) {
            PlayerParseResult.Success(selected, candidates)
        } else {
            PlayerParseResult.CipherRequired(reason = "Only signatureCipher formats returned by $sourceLabel")
        }
    }

    sealed interface PlayerParseResult {
        data class Success(
            val selected: AudioStreamCandidate,
            val allCandidates: List<AudioStreamCandidate>,
        ) : PlayerParseResult

        data class CipherRequired(val reason: String) : PlayerParseResult
        data class Error(val status: String, val reason: String) : PlayerParseResult
    }

    fun parseDurationMs(durationText: String?): Long {
        if (durationText.isNullOrBlank()) return 0L
        val parts = durationText.trim().split(':')
        if (parts.size < 2 || parts.size > 3) return 0L
        val nums = parts.map { it.toLongOrNull() ?: return 0L }
        val totalSeconds = when (nums.size) {
            2 -> nums[0] * 60 + nums[1]
            3 -> nums[0] * 3600 + nums[1] * 60 + nums[2]
            else -> 0L
        }
        return totalSeconds * 1000L
    }

    private fun parseShelfEntry(
        obj: JsonObject,
        hintedKind: YtmItemKind? = null,
        fallbackAlbum: String? = null,
        fallbackAlbumBrowseId: String? = null,
        fallbackArtist: String? = null,
        fallbackArtistBrowseId: String? = null,
    ): YtmShelfEntry? {
        obj.obj("musicResponsiveListItemRenderer")?.let {
            return parseResponsiveListItem(
                item = it,
                hintedKind = hintedKind,
                fallbackAlbum = fallbackAlbum,
                fallbackAlbumBrowseId = fallbackAlbumBrowseId,
                fallbackArtist = fallbackArtist,
                fallbackArtistBrowseId = fallbackArtistBrowseId,
            )
        }
        obj.obj("musicTwoRowItemRenderer")?.let {
            return parseTwoRowItem(it, hintedKind)
        }
        return null
    }

    private fun parseResponsiveListItem(
        item: JsonObject,
        hintedKind: YtmItemKind? = null,
        fallbackAlbum: String? = null,
        fallbackAlbumBrowseId: String? = null,
        fallbackArtist: String? = null,
        fallbackArtistBrowseId: String? = null,
    ): YtmShelfEntry? {
        val artworkUrl = pickBestThumbnail(item)
        val videoId = extractVideoIdFromListItem(item)
        val browseEndpoint = item.obj("navigationEndpoint")?.obj("browseEndpoint")
        val browseId = browseEndpoint?.str("browseId")

        val columnRuns = item.arr("flexColumns").mapNotNull { col ->
            (col as? JsonObject)
                ?.obj("musicResponsiveListItemFlexColumnRenderer")
                ?.obj("text")
                ?.arr("runs")
        }

        val titleRuns = columnRuns.getOrNull(0)
        val title = titleRuns?.let(::joinRunsText).orEmpty().ifBlank { return null }

        if (videoId == null && browseId != null) {
            val subtitle = columnRuns.drop(1).joinToString(" • ") { joinRunsText(it) }
                .ifBlank { "YouTube Music" }
            val kind = inferKindFromEndpoint(browseEndpoint, browseId, hintedKind)
            return YtmShelfEntry.Card(
                title = title,
                subtitle = subtitle,
                browseId = browseId,
                params = browseEndpoint.str("params"),
                artworkUrl = artworkUrl,
                kind = kind,
                playlistId = extractPlaylistIdFromOverlay(item),
            )
        }

        val resolvedVideoId = videoId ?: return null
        val watchEndpoint = extractWatchEndpointFromListItem(item)
        var artistName: String? = null
        var artistBrowseId: String? = null
        var albumTitle: String? = null
        var albumBrowseId: String? = null
        var durationMs = 0L
        val looseMetaTokens = mutableListOf<String>()

        for (runs in columnRuns.drop(1)) {
            for (runElem in runs) {
                val run = runElem as? JsonObject ?: continue
                val text = run.str("text")?.trim().orEmpty()
                if (text.isBlank() || text == "•" || text == "·" || text == "&" || text == ",") continue

                if (DURATION_REGEX.matches(text)) {
                    durationMs = parseDurationMs(text)
                    continue
                }

                val ep = run.obj("navigationEndpoint")?.obj("browseEndpoint")
                if (ep != null) {
                    val bId = ep.str("browseId")
                    val pageType = ep.obj("browseEndpointContextSupportedConfigs")
                        ?.obj("browseEndpointContextMusicConfig")
                        ?.str("pageType")
                    when {
                        pageType == "MUSIC_PAGE_TYPE_ARTIST" || bId?.startsWith("UC") == true -> {
                            artistName = listOfNotNull(artistName, text).joinToString(", ")
                            if (artistBrowseId == null) artistBrowseId = bId
                        }
                        pageType == "MUSIC_PAGE_TYPE_ALBUM" || bId?.startsWith("MPREb_") == true -> {
                            albumTitle = text
                            albumBrowseId = bId
                        }
                        else -> looseMetaTokens += text
                    }
                } else if (!NOISE_LABELS.contains(text.lowercase()) && !PLAY_COUNT_REGEX.matches(text)) {
                    looseMetaTokens += text
                }
            }
        }

        if (durationMs == 0L) {
            for (fixedCol in item.arr("fixedColumns")) {
                val text = readText(
                    (fixedCol as? JsonObject)
                        ?.obj("musicResponsiveListItemFixedColumnRenderer")
                        ?.obj("text"),
                )
                val parsed = parseDurationMs(text)
                if (parsed > 0L) {
                    durationMs = parsed
                    break
                }
            }
        }

        val resolvedArtist = artistName
            ?: looseMetaTokens.firstOrNull()
            ?: fallbackArtist
            ?: "YouTube Music"

        val isExplicit = item.arr("badges").any { badge ->
            (badge as? JsonObject)?.obj("musicInlineBadgeRenderer")
                ?.obj("icon")?.str("iconType") == "MUSIC_EXPLICIT_BADGE"
        }

        return YtmShelfEntry.Track(
            YtmTrackItem(
                videoId = resolvedVideoId,
                title = title,
                artist = resolvedArtist,
                artistBrowseId = artistBrowseId ?: fallbackArtistBrowseId,
                album = albumTitle ?: fallbackAlbum,
                albumBrowseId = albumBrowseId ?: fallbackAlbumBrowseId,
                durationMs = durationMs,
                artworkUrl = artworkUrl,
                isExplicit = isExplicit,
                playlistId = watchEndpoint?.str("playlistId"),
                params = watchEndpoint?.str("params"),
                kind = if (hintedKind == YtmItemKind.VIDEO) YtmItemKind.VIDEO else YtmItemKind.SONG,
            ),
        )
    }

    private fun parseTwoRowItem(item: JsonObject, hintedKind: YtmItemKind? = null): YtmShelfEntry? {
        val title = readText(item.obj("title")).ifBlank { return null }
        val subtitleRuns = item.obj("subtitle")?.arr("runs") ?: JsonArray(emptyList())
        val subtitle = joinRunsText(subtitleRuns).ifBlank { "YouTube Music" }
        val artworkUrl = pickBestThumbnail(item)

        val nav = item.obj("navigationEndpoint")
        val watch = nav?.obj("watchEndpoint")
        val videoId = watch?.str("videoId")
        if (!videoId.isNullOrBlank()) {
            var artist: String? = null
            var artistBrowseId: String? = null
            for (runElem in subtitleRuns) {
                val run = runElem as? JsonObject ?: continue
                val text = run.str("text")?.trim().orEmpty()
                if (text.isBlank() || text == "•") continue
                val ep = run.obj("navigationEndpoint")?.obj("browseEndpoint")
                val pageType = ep?.obj("browseEndpointContextSupportedConfigs")
                    ?.obj("browseEndpointContextMusicConfig")
                    ?.str("pageType")
                if (pageType == "MUSIC_PAGE_TYPE_ARTIST" || ep?.str("browseId")?.startsWith("UC") == true) {
                    artist = listOfNotNull(artist, text).joinToString(", ")
                    if (artistBrowseId == null) artistBrowseId = ep.str("browseId")
                }
            }
            val cleanedArtist = artist ?: subtitle.split("•")
                .map { it.trim() }
                .firstOrNull { it.isNotBlank() && !NOISE_LABELS.contains(it.lowercase()) }
                ?: "YouTube Music"

            return YtmShelfEntry.Track(
                YtmTrackItem(
                    videoId = videoId,
                    title = title,
                    artist = cleanedArtist,
                    artistBrowseId = artistBrowseId,
                    artworkUrl = artworkUrl,
                    playlistId = watch.str("playlistId"),
                    params = watch.str("params"),
                    kind = if (hintedKind == YtmItemKind.VIDEO) YtmItemKind.VIDEO else YtmItemKind.SONG,
                ),
            )
        }

        val browseEndpoint = nav?.obj("browseEndpoint") ?: return null
        val browseId = browseEndpoint.str("browseId") ?: return null
        val kind = inferKindFromEndpoint(browseEndpoint, browseId, hintedKind)
        val overlayPlaylistId = item.obj("thumbnailOverlay")
            ?.obj("musicItemThumbnailOverlayRenderer")
            ?.obj("content")
            ?.obj("musicPlayButtonRenderer")
            ?.obj("playNavigationEndpoint")
            ?.obj("watchEndpoint")
            ?.str("playlistId")

        return YtmShelfEntry.Card(
            title = title,
            subtitle = subtitle,
            browseId = browseId,
            params = browseEndpoint.str("params"),
            artworkUrl = artworkUrl,
            kind = kind,
            playlistId = overlayPlaylistId,
        )
    }

    private fun parseCardShelfTopResult(card: JsonObject, filter: YtmSearchFilter): YtmShelfEntry? {
        val title = readText(card.obj("title")).ifBlank { return null }
        val subtitle = readText(card.obj("subtitle"))
        val artwork = pickBestThumbnail(card)
        val onTap = card.obj("onTap")
        val watch = onTap?.obj("watchEndpoint")
        val videoId = watch?.str("videoId")
        if (!videoId.isNullOrBlank()) {
            val cleanArtist = subtitle.split("•")
                .map { it.trim() }
                .firstOrNull { it.isNotBlank() && !NOISE_LABELS.contains(it.lowercase()) && !DURATION_REGEX.matches(it) }
                ?: "YouTube Music"
            val durationMs = subtitle.split("•")
                .map { it.trim() }
                .firstOrNull { DURATION_REGEX.matches(it) }
                ?.let(::parseDurationMs)
                ?: 0L
            return YtmShelfEntry.Track(
                YtmTrackItem(
                    videoId = videoId,
                    title = title,
                    artist = cleanArtist,
                    durationMs = durationMs,
                    artworkUrl = artwork,
                    playlistId = watch.str("playlistId"),
                    params = watch.str("params"),
                    kind = if (filter == YtmSearchFilter.VIDEOS) YtmItemKind.VIDEO else YtmItemKind.SONG,
                ),
            )
        }
        val browseEndpoint = onTap?.obj("browseEndpoint") ?: return null
        val browseId = browseEndpoint.str("browseId") ?: return null
        return YtmShelfEntry.Card(
            title = title,
            subtitle = subtitle,
            browseId = browseId,
            params = browseEndpoint.str("params"),
            artworkUrl = artwork,
            kind = inferKindFromEndpoint(browseEndpoint, browseId, filterToDefaultKind(filter)),
        )
    }

    private fun parsePlaylistPanelVideo(panel: JsonObject): YtmTrackItem? {
        val videoId = panel.str("videoId") ?: return null
        val title = readText(panel.obj("title")).ifBlank { return null }
        val bylineRuns = panel.obj("longBylineText")?.arr("runs")
            ?: panel.obj("shortBylineText")?.arr("runs")
            ?: JsonArray(emptyList())

        var artist: String? = null
        var artistBrowseId: String? = null
        var album: String? = null
        var albumBrowseId: String? = null

        for (runElem in bylineRuns) {
            val run = runElem as? JsonObject ?: continue
            val text = run.str("text")?.trim().orEmpty()
            if (text.isBlank() || text == "•" || text == "·" || YEAR_REGEX.matches(text)) continue
            val ep = run.obj("navigationEndpoint")?.obj("browseEndpoint")
            val pageType = ep?.obj("browseEndpointContextSupportedConfigs")
                ?.obj("browseEndpointContextMusicConfig")
                ?.str("pageType")
            val bId = ep?.str("browseId")
            when {
                pageType == "MUSIC_PAGE_TYPE_ARTIST" || bId?.startsWith("UC") == true -> {
                    artist = listOfNotNull(artist, text).joinToString(", ")
                    if (artistBrowseId == null) artistBrowseId = bId
                }
                pageType == "MUSIC_PAGE_TYPE_ALBUM" || bId?.startsWith("MPREb_") == true -> {
                    album = text
                    albumBrowseId = bId
                }
            }
        }

        val resolvedArtist = artist
            ?: readText(panel.obj("shortBylineText")).ifBlank { "YouTube Music" }

        return YtmTrackItem(
            videoId = videoId,
            title = title,
            artist = resolvedArtist,
            artistBrowseId = artistBrowseId,
            album = album,
            albumBrowseId = albumBrowseId,
            durationMs = parseDurationMs(readText(panel.obj("lengthText"))),
            artworkUrl = pickBestThumbnail(panel),
            playlistId = panel.obj("navigationEndpoint")?.obj("watchEndpoint")?.str("playlistId"),
        )
    }

    private fun parseMoodButton(btn: JsonObject): YtmMoodChip? {
        val title = readText(btn.obj("buttonText")).ifBlank { return null }
        val ep = btn.obj("clickCommand")?.obj("browseEndpoint") ?: return null
        val browseId = ep.str("browseId") ?: return null
        val accentColor = btn.obj("solid")?.long("leftStripeColor")
        return YtmMoodChip(
            title = title,
            browseId = browseId,
            params = ep.str("params"),
            accentColor = accentColor,
        )
    }

    private fun appendSearchEntry(
        entry: YtmShelfEntry,
        filter: YtmSearchFilter,
        tracks: MutableList<YtmTrackItem>,
        albums: MutableList<YtmShelfEntry.Card>,
        artists: MutableList<YtmShelfEntry.Card>,
        playlists: MutableList<YtmShelfEntry.Card>,
    ) {
        when (entry) {
            is YtmShelfEntry.Track -> tracks += entry.item
            is YtmShelfEntry.Card -> when (entry.kind) {
                YtmItemKind.ALBUM -> albums += entry
                YtmItemKind.ARTIST -> artists += entry
                YtmItemKind.PLAYLIST -> playlists += entry
                YtmItemKind.SONG, YtmItemKind.VIDEO -> when (filter) {
                    YtmSearchFilter.ALBUMS -> albums += entry
                    YtmSearchFilter.ARTISTS -> artists += entry
                    else -> playlists += entry
                }
            }
        }
    }

    private fun filterToDefaultKind(filter: YtmSearchFilter): YtmItemKind? = when (filter) {
        YtmSearchFilter.ALL -> null
        YtmSearchFilter.SONGS -> YtmItemKind.SONG
        YtmSearchFilter.VIDEOS -> YtmItemKind.VIDEO
        YtmSearchFilter.ALBUMS -> YtmItemKind.ALBUM
        YtmSearchFilter.ARTISTS -> YtmItemKind.ARTIST
        YtmSearchFilter.PLAYLISTS -> YtmItemKind.PLAYLIST
    }

    private fun extractVideoIdFromListItem(item: JsonObject): String? {
        item.obj("playlistItemData")?.str("videoId")?.takeIf { it.isNotBlank() }?.let { return it }
        item.obj("overlay")
            ?.obj("musicItemThumbnailOverlayRenderer")
            ?.obj("content")
            ?.obj("musicPlayButtonRenderer")
            ?.obj("playNavigationEndpoint")
            ?.obj("watchEndpoint")
            ?.str("videoId")
            ?.takeIf { it.isNotBlank() }
            ?.let { return it }

        for (col in item.arr("flexColumns")) {
            val runs = (col as? JsonObject)
                ?.obj("musicResponsiveListItemFlexColumnRenderer")
                ?.obj("text")
                ?.arr("runs") ?: continue
            for (r in runs) {
                val vid = (r as? JsonObject)
                    ?.obj("navigationEndpoint")
                    ?.obj("watchEndpoint")
                    ?.str("videoId")
                if (!vid.isNullOrBlank()) return vid
            }
        }
        return null
    }

    private fun extractWatchEndpointFromListItem(item: JsonObject): JsonObject? {
        item.obj("overlay")
            ?.obj("musicItemThumbnailOverlayRenderer")
            ?.obj("content")
            ?.obj("musicPlayButtonRenderer")
            ?.obj("playNavigationEndpoint")
            ?.obj("watchEndpoint")
            ?.let { return it }

        for (col in item.arr("flexColumns")) {
            val runs = (col as? JsonObject)
                ?.obj("musicResponsiveListItemFlexColumnRenderer")
                ?.obj("text")
                ?.arr("runs") ?: continue
            for (r in runs) {
                (r as? JsonObject)?.obj("navigationEndpoint")?.obj("watchEndpoint")?.let { return it }
            }
        }
        return null
    }

    private fun extractPlaylistIdFromOverlay(item: JsonObject): String? =
        item.obj("overlay")
            ?.obj("musicItemThumbnailOverlayRenderer")
            ?.obj("content")
            ?.obj("musicPlayButtonRenderer")
            ?.obj("playNavigationEndpoint")
            ?.obj("watchEndpoint")
            ?.str("playlistId")

    private fun extractBrowseSectionContents(root: JsonObject): List<JsonObject> {
        val contents = root.obj("contents") ?: return emptyList()
        val singleColumn = contents.obj("singleColumnBrowseResultsRenderer")
            ?.arr("tabs")
            ?.firstOrNull()
            ?.let { it as? JsonObject }
            ?.obj("tabRenderer")
            ?.obj("content")
            ?.obj("sectionListRenderer")
            ?.arr("contents")
        if (singleColumn != null) {
            return singleColumn.mapNotNull { it as? JsonObject }
        }

        val twoColumn = contents.obj("twoColumnBrowseResultsRenderer")
        if (twoColumn != null) {
            val primary = twoColumn.arr("tabs")
                .firstOrNull()
                ?.let { it as? JsonObject }
                ?.obj("tabRenderer")
                ?.obj("content")
                ?.obj("sectionListRenderer")
                ?.arr("contents")
                .orEmpty()
            val secondary = twoColumn.obj("secondaryContents")
                ?.obj("sectionListRenderer")
                ?.arr("contents")
                .orEmpty()
            return (primary + secondary).mapNotNull { it as? JsonObject }
        }
        return emptyList()
    }

    private fun findResponsiveHeader(root: JsonObject): JsonObject? {
        val twoColumn = root.obj("contents")?.obj("twoColumnBrowseResultsRenderer") ?: return null
        val tabs = twoColumn.arr("tabs").firstOrNull() as? JsonObject ?: return null
        val firstSection = tabs.obj("tabRenderer")
            ?.obj("content")
            ?.obj("sectionListRenderer")
            ?.arr("contents")
            ?.firstOrNull() as? JsonObject
        return firstSection?.obj("musicResponsiveHeaderRenderer")
    }

    private fun extractBrowseContinuation(root: JsonObject): String? {
        val singleColumnList = root.obj("contents")
            ?.obj("singleColumnBrowseResultsRenderer")
            ?.arr("tabs")
            ?.firstOrNull()
            ?.let { it as? JsonObject }
            ?.obj("tabRenderer")
            ?.obj("content")
            ?.obj("sectionListRenderer")
            ?: root.obj("contents")
                ?.obj("twoColumnBrowseResultsRenderer")
                ?.obj("secondaryContents")
                ?.obj("sectionListRenderer")
            ?: return null

        return singleColumnList.arr("continuations")
            .firstOrNull()
            ?.let { it as? JsonObject }
            ?.obj("nextContinuationData")
            ?.str("continuation")
    }

    private fun extractContinuationFromContinuationContents(root: JsonObject): String? =
        root.obj("continuationContents")
            ?.obj("sectionListContinuation")
            ?.arr("continuations")
            ?.firstOrNull()
            ?.let { it as? JsonObject }
            ?.obj("nextContinuationData")
            ?.str("continuation")

    private fun inferKindFromEndpoint(
        endpoint: JsonObject,
        browseId: String,
        hintedKind: YtmItemKind?,
    ): YtmItemKind {
        val pageType = endpoint.obj("browseEndpointContextSupportedConfigs")
            ?.obj("browseEndpointContextMusicConfig")
            ?.str("pageType")
        return when (pageType) {
            "MUSIC_PAGE_TYPE_ALBUM" -> YtmItemKind.ALBUM
            "MUSIC_PAGE_TYPE_ARTIST", "MUSIC_PAGE_TYPE_USER_CHANNEL" -> YtmItemKind.ARTIST
            "MUSIC_PAGE_TYPE_PLAYLIST" -> YtmItemKind.PLAYLIST
            else -> hintedKind ?: inferKindFromBrowseId(browseId)
        }
    }

    private fun inferKindFromBrowseId(browseId: String): YtmItemKind = when {
        browseId.startsWith("MPREb_") || browseId.startsWith("OLAK") -> YtmItemKind.ALBUM
        browseId.startsWith("UC") -> YtmItemKind.ARTIST
        else -> YtmItemKind.PLAYLIST
    }

    private fun pickBestThumbnail(container: JsonObject?): String? {
        if (container == null) return null
        val thumbs = container.obj("thumbnailRenderer")
            ?.obj("musicThumbnailRenderer")
            ?.obj("thumbnail")
            ?.arr("thumbnails")
            ?: container.obj("thumbnail")
                ?.obj("musicThumbnailRenderer")
                ?.obj("thumbnail")
                ?.arr("thumbnails")
            ?: container.obj("thumbnail")?.arr("thumbnails")
            ?: return null

        val rawUrl = thumbs.mapNotNull { it as? JsonObject }
            .maxByOrNull { (it.int("width") ?: 0) * (it.int("height") ?: 1) }
            ?.str("url")
            ?: return null

        return normalizeThumbnailUrl(rawUrl)
    }

    private fun normalizeThumbnailUrl(url: String): String {
        val https = if (url.startsWith("//")) "https:$url" else url
        return if (https.contains("googleusercontent.com") && https.contains("=w")) {
            https.replace(THUMB_DIM_REGEX, "=w544-h544-l90-rj")
        } else {
            https
        }
    }

    private fun joinRunsText(runs: JsonArray): String =
        runs.mapNotNull { (it as? JsonObject)?.str("text") }.joinToString("")

    private fun readText(element: JsonElement?): String {
        val obj = element as? JsonObject ?: return ""
        obj.str("simpleText")?.let { return it }
        obj.arr("runs").takeIf { it.isNotEmpty() }?.let { return joinRunsText(it) }
        return ""
    }

    private fun JsonObject.obj(key: String): JsonObject? = this[key] as? JsonObject
    private fun JsonObject.arr(key: String): JsonArray = (this[key] as? JsonArray) ?: JsonArray(emptyList())
    private fun JsonObject.str(key: String): String? = (this[key] as? JsonPrimitive)?.contentOrNull
    private fun JsonObject.int(key: String): Int? = (this[key] as? JsonPrimitive)?.intOrNull
    private fun JsonObject.long(key: String): Long? = (this[key] as? JsonPrimitive)?.longOrNull
    private fun JsonObject.float(key: String): Float? = (this[key] as? JsonPrimitive)?.floatOrNull

    private val DURATION_REGEX = Regex("^\\d{1,2}:\\d{2}(:\\d{2})?$")
    private val YEAR_REGEX = Regex("^(19|20)\\d{2}$")
    private val PLAY_COUNT_REGEX = Regex("^[\\d.,]+[KMB]?\\s+(plays|views).*$", RegexOption.IGNORE_CASE)
    private val THUMB_DIM_REGEX = Regex("=w\\d+-h\\d+[^?]*")
    private val NOISE_LABELS = setOf("song", "video", "album", "ep", "single", "artist", "playlist")
}
