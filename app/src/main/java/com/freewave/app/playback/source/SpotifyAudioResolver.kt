package com.freewave.app.playback.source

import com.freewave.app.data.local.dao.TrackDao
import com.freewave.app.data.remote.spotify.SpotifyToYtmMatcher
import com.freewave.app.data.remote.spotify.SpotifyTrackItem
import com.freewave.app.data.remote.spotify.toSpotifyTrackEntity
import com.freewave.app.data.remote.ytm.YtmTrackItem
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Resolves `spotify://<spotifyId>` playback/download URIs to full playable YouTube Music videoIds
 * silently in the background, caching verified mappings in memory & Room for instant repeat plays.
 */
@Singleton
class SpotifyAudioResolver @Inject constructor(
    private val trackDao: TrackDao,
    private val matcher: SpotifyToYtmMatcher,
) : SpotifyAudioBridge {

    private val memoryMap = ConcurrentHashMap<String, String>()

    override suspend fun resolveYtmVideoId(
        spotifyId: String,
        titleHint: String?,
        artistHint: String?,
        durationMsHint: Long?,
    ): String? {
        val cleanId = spotifyId.removePrefix("spotify:track:").trim()
        if (cleanId.isBlank()) return null

        memoryMap[cleanId]?.let { cached ->
            if (cached.isNotBlank()) return cached
        }

        val existing = trackDao.getBySpotifyId(cleanId) ?: trackDao.getById("spotify:$cleanId")
        existing?.ytmVideoId?.takeIf { it.isNotBlank() }?.let { stored ->
            memoryMap[cleanId] = stored
            return stored
        }

        val title = titleHint?.takeIf { it.isNotBlank() } ?: existing?.title
            ?: throw IOException("Missing metadata to resolve Spotify track $cleanId")
        val artist = artistHint?.takeIf { it.isNotBlank() } ?: existing?.artist ?: ""
        val durationMs = durationMsHint?.takeIf { it > 0L } ?: existing?.durationMs ?: 0L

        val queryItem = SpotifyTrackItem(
            spotifyId = cleanId,
            title = title,
            artists = artist,
            album = existing?.album,
            durationMs = durationMs,
            artworkUrl = existing?.artworkUrl,
        )

        val matched = matcher.matchSingleTrack(queryItem).matchedTrack
            ?: throw IOException("No playable full audio found for \"$title\"")

        memoryMap[cleanId] = matched.videoId
        if (existing != null) {
            trackDao.updateYtmVideoId(existing.id, matched.videoId)
        } else {
            trackDao.upsert(
                queryItem.toSpotifyTrackEntity().copy(ytmVideoId = matched.videoId),
            )
        }
        return matched.videoId
    }

    suspend fun findAlternateAudioSources(
        title: String,
        artist: String,
        durationMs: Long,
    ): List<YtmTrackItem> {
        val entry = matcher.matchSingleTrack(
            SpotifyTrackItem(
                spotifyId = null,
                title = title,
                artists = artist,
                durationMs = durationMs,
            ),
        )
        return buildList {
            entry.matchedTrack?.let(::add)
            addAll(entry.alternates)
        }.distinctBy { it.videoId }
    }

    suspend fun overrideAudioMapping(
        spotifyId: String,
        trackEntityId: String?,
        newVideoId: String,
        fallbackTitle: String? = null,
        fallbackArtist: String? = null,
        fallbackAlbum: String? = null,
        fallbackDurationMs: Long = 0L,
        fallbackArtworkUrl: String? = null,
    ) {
        val cleanId = spotifyId.removePrefix("spotify:track:").trim()
        if (cleanId.isNotBlank()) {
            memoryMap[cleanId] = newVideoId
        }
        val targetId = trackEntityId ?: "spotify:$cleanId"
        val existing = trackDao.getById(targetId)
            ?: cleanId.takeIf { it.isNotBlank() }?.let { trackDao.getBySpotifyId(it) }
        if (existing != null) {
            trackDao.updateYtmVideoId(existing.id, newVideoId)
        } else if (cleanId.isNotBlank() && !fallbackTitle.isNullOrBlank()) {
            val stub = SpotifyTrackItem(
                spotifyId = cleanId,
                title = fallbackTitle,
                artists = fallbackArtist.orEmpty(),
                album = fallbackAlbum,
                durationMs = fallbackDurationMs,
                artworkUrl = fallbackArtworkUrl,
            )
            trackDao.upsert(stub.toSpotifyTrackEntity().copy(ytmVideoId = newVideoId))
        }
    }
}
