package com.freewave.app.playback.source

import android.util.Log
import com.freewave.app.data.remote.spotify.SpotifyToYtmMatcher
import com.freewave.app.data.remote.spotify.SpotifyTrackItem
import com.freewave.app.data.remote.ytm.YtmRepository
import com.freewave.app.data.remote.ytm.YtmSearchFilter
import com.freewave.app.data.remote.ytm.YtmTrackItem
import com.freewave.app.playback.PlaybackTrack
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.withContext
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

/**
 * Automatically heals unplayable or cookie/poToken-gated YTM official Art Tracks by
 * searching clean alternate audio / Music Video uploads with matching duration, verifying
 * HTTP 1 MiB playability through [YtmStreamProvider], and persisting healed Spotify mappings.
 */
@Singleton
class UnplayableTrackHealer @Inject constructor(
    private val ytmRepository: YtmRepository,
    private val ytmStreamProvider: YtmStreamProvider,
    private val spotifyAudioResolver: SpotifyAudioResolver,
) {
    private val failedVideoIdsByTrackKey = ConcurrentHashMap<String, MutableSet<String>>()
    private val healAttemptsByTrackKey = ConcurrentHashMap<String, Int>()

    suspend fun healTrack(
        track: PlaybackTrack,
        failedVideoId: String? = track.ytmVideoId,
    ): PlaybackTrack? = withContext(Dispatchers.IO) {
        val trackKey = track.id.ifBlank { "${track.title}|${track.artist}" }
        val failedSet = failedVideoIdsByTrackKey.computeIfAbsent(trackKey) {
            ConcurrentHashMap.newKeySet()
        }
        if (!failedVideoId.isNullOrBlank()) {
            failedSet.add(failedVideoId)
        }

        val attemptNumber = healAttemptsByTrackKey.compute(trackKey) { _, prev -> (prev ?: 0) + 1 } ?: 1
        if (attemptNumber > MAX_HEAL_ATTEMPTS_PER_TRACK) {
            Log.w(TAG, "Auto-heal budget exhausted for ${track.title} ($trackKey)")
            return@withContext null
        }

        val cleanTitle = SpotifyToYtmMatcher.cleanSearchTitle(track.title)
        val primaryArtist = SpotifyToYtmMatcher.primaryArtist(track.artist)
        val baseQuery = listOf(cleanTitle, primaryArtist).filter { it.isNotBlank() }.joinToString(" ")
        if (baseQuery.isBlank()) return@withContext null

        val reference = SpotifyTrackItem(
            spotifyId = track.spotifyId,
            title = track.title,
            artists = track.artist,
            album = track.album,
            durationMs = track.durationMs,
            artworkUrl = track.artworkUri,
        )

        val candidates: List<YtmTrackItem> = coroutineScope {
            val songsDeferred = async {
                ytmRepository.search(baseQuery, YtmSearchFilter.SONGS, recordHistory = false)
                    .getOrNull()?.tracks.orEmpty()
            }
            val videosDeferred = async {
                ytmRepository.search("$baseQuery audio", YtmSearchFilter.VIDEOS, recordHistory = false)
                    .getOrNull()?.tracks.orEmpty()
            }
            val merged = (songsDeferred.await() + videosDeferred.await())
                .distinctBy { it.videoId }
                .filter { candidate ->
                    candidate.videoId.isNotBlank() &&
                        candidate.videoId !in failedSet &&
                        isDurationCompatible(track.durationMs, candidate.durationMs)
                }

            val fallbackAll = if (merged.isEmpty()) {
                ytmRepository.search(baseQuery, YtmSearchFilter.ALL, recordHistory = false)
                    .getOrNull()?.tracks.orEmpty()
                    .filter { candidate ->
                        candidate.videoId.isNotBlank() &&
                            candidate.videoId !in failedSet &&
                            isDurationCompatible(track.durationMs, candidate.durationMs)
                    }
            } else {
                emptyList()
            }
            merged.ifEmpty { fallbackAll }
        }

        val ranked = candidates
            .map { candidate -> candidate to SpotifyToYtmMatcher.scoreCandidate(reference, candidate) }
            .filter { (_, score) -> score >= MINIMUM_HEAL_SCORE }
            .sortedByDescending { (_, score) -> score }
            .take(MAX_CANDIDATES_TO_PROBE)

        for ((candidate, score) in ranked) {
            try {
                ytmStreamProvider.resolveStream(candidate.videoId, forceHighQuality = false)
                Log.i(
                    TAG,
                    "Healed unplayable track '${track.title}' ($failedVideoId -> ${candidate.videoId}, score=$score)",
                )
                val spId = track.spotifyId?.takeIf { it.isNotBlank() }
                    ?: track.id.takeIf { it.startsWith("spotify:") }?.removePrefix("spotify:")
                if (!spId.isNullOrBlank()) {
                    runCatching {
                        spotifyAudioResolver.overrideAudioMapping(
                            spotifyId = spId,
                            trackEntityId = track.id,
                            newVideoId = candidate.videoId,
                            fallbackTitle = track.title,
                            fallbackArtist = track.artist,
                            fallbackAlbum = track.album,
                            fallbackDurationMs = track.durationMs,
                            fallbackArtworkUrl = track.artworkUri,
                        )
                    }
                }
                return@withContext track.copy(
                    uri = "${StreamUriResolver.YTM_SCHEME}://${candidate.videoId}",
                    ytmVideoId = candidate.videoId,
                )
            } catch (ce: CancellationException) {
                throw ce
            } catch (_: Throwable) {
                failedSet.add(candidate.videoId)
            }
        }
        null
    }

    fun resetHealHistory(trackId: String) {
        if (trackId.isBlank()) return
        healAttemptsByTrackKey.remove(trackId)
        failedVideoIdsByTrackKey.remove(trackId)
    }

    private fun isDurationCompatible(expectedMs: Long, candidateMs: Long): Boolean {
        if (expectedMs <= 0L || candidateMs <= 0L) return true
        return abs(expectedMs - candidateMs) <= MAX_HEAL_DURATION_DIFF_MS
    }

    companion object {
        private const val TAG = "UnplayableTrackHealer"
        private const val MAX_HEAL_ATTEMPTS_PER_TRACK = 2
        private const val MAX_CANDIDATES_TO_PROBE = 4
        private const val MINIMUM_HEAL_SCORE = 30
        private const val MAX_HEAL_DURATION_DIFF_MS = 45_000L
    }
}
