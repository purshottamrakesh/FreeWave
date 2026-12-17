package com.freewave.app.playback.source

import android.net.Uri
import android.util.Log
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.playback.PlaybackTrack
import com.freewave.app.playback.RepeatMode
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.Job
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.delay
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import javax.inject.Inject
import javax.inject.Singleton

/**
 * Silently pre-resolves metadata mappings and playable YTM stream URLs for upcoming queue
 * tracks so `Skip Next` and automatic queue advances start playing instantaneously (`< 500ms`).
 *
 * Pre-warms across both Wi-Fi and 5G/LTE by default unless `offlineOnly` is enabled or the
 * user opts into Data Saver Wi-Fi-only pre-warming.
 */
@Singleton
class QueuePreWarmer @Inject constructor(
    private val ytmStreamProvider: YtmStreamProvider,
    private val spotifyAudioBridge: SpotifyAudioBridge,
    private val preferencesRepository: PreferencesRepository,
    private val networkResilienceMonitor: NetworkResilienceMonitor,
) {
    private val scope = CoroutineScope(SupervisorJob() + Dispatchers.IO)

    @Volatile
    private var activeJob: Job? = null

    @Volatile
    private var activeSignature: String? = null

    fun prewarmUpcoming(
        queue: List<PlaybackTrack>,
        currentIndex: Int,
        repeatMode: RepeatMode = RepeatMode.OFF,
    ) {
        val signature = buildSignature(queue, currentIndex, repeatMode) ?: return
        if (signature == activeSignature && activeJob?.isActive == true) {
            return
        }
        activeSignature = signature
        activeJob?.cancel()
        activeJob = scope.launch {
            delay(PREWARM_SETTLE_DELAY_MS)
            prewarmUpcomingNow(queue, currentIndex, repeatMode)
        }
    }

    suspend fun prewarmUpcomingNow(
        queue: List<PlaybackTrack>,
        currentIndex: Int,
        repeatMode: RepeatMode = RepeatMode.OFF,
    ): Int {
        if (queue.isEmpty() || currentIndex !in queue.indices) return 0
        val prefs = runCatching { preferencesRepository.preferences.first() }.getOrNull() ?: return 0
        if (prefs.offlineOnly) return 0
        if (!networkResilienceMonitor.isNetworkAvailable.value) return 0
        if (prefs.prewarmWifiOnly && !networkResilienceMonitor.isUnmeteredNetwork.value) return 0

        val upcoming = upcomingCandidates(queue, currentIndex, repeatMode)
        if (upcoming.isEmpty()) return 0

        var warmedCount = 0
        for (track in upcoming) {
            if (track.isLocal) continue
            try {
                val resolvedVideoId = when {
                    track.uri.startsWith("${StreamUriResolver.YTM_SCHEME}://") ->
                        track.uri.removePrefix("${StreamUriResolver.YTM_SCHEME}://")
                            .substringBefore('?')
                            .takeIf { it.isNotBlank() }

                    track.uri.startsWith("${StreamUriResolver.SPOTIFY_SCHEME}://") -> {
                        val parsed = runCatching { Uri.parse(track.uri) }.getOrNull()
                        val spId = parsed?.host?.takeIf { it.isNotBlank() }
                            ?: track.spotifyId
                            ?: track.id.removePrefix("spotify:")
                        spotifyAudioBridge.resolveYtmVideoId(
                            spotifyId = spId,
                            titleHint = track.title.takeIf { it.isNotBlank() } ?: parsed?.getQueryParameter("title"),
                            artistHint = track.artist.takeIf { it.isNotBlank() } ?: parsed?.getQueryParameter("artist"),
                            durationMsHint = track.durationMs.takeIf { it > 0L }
                                ?: parsed?.getQueryParameter("durationMs")?.toLongOrNull(),
                        )?.takeIf { it.isNotBlank() }
                    }

                    else -> track.ytmVideoId?.takeIf { it.isNotBlank() }
                }

                if (!resolvedVideoId.isNullOrBlank()) {
                    ytmStreamProvider.resolveStream(resolvedVideoId, forceHighQuality = false)
                    warmedCount++
                }
            } catch (ce: CancellationException) {
                throw ce
            } catch (err: Throwable) {
                Log.d(TAG, "Skipped pre-warm for ${track.title}: ${err.message}")
            }
        }
        return warmedCount
    }

    private fun buildSignature(
        queue: List<PlaybackTrack>,
        currentIndex: Int,
        repeatMode: RepeatMode,
    ): String? {
        if (queue.isEmpty() || currentIndex !in queue.indices) return null
        val upcoming = upcomingCandidates(queue, currentIndex, repeatMode)
        if (upcoming.isEmpty()) return null
        return "${queue[currentIndex].id}->${upcoming.joinToString(",") { it.id }}"
    }

    private fun upcomingCandidates(
        queue: List<PlaybackTrack>,
        currentIndex: Int,
        repeatMode: RepeatMode,
    ): List<PlaybackTrack> {
        val currentId = queue.getOrNull(currentIndex)?.id
        val directNext = queue.drop(currentIndex + 1).take(PREWARM_LOOKAHEAD)
        val wrapped = if (directNext.isEmpty() && repeatMode == RepeatMode.ALL && queue.size > 1) {
            listOf(queue.first())
        } else {
            emptyList()
        }
        return (directNext + wrapped)
            .filter { !it.isLocal && it.id != currentId }
            .distinctBy { it.id }
            .take(PREWARM_LOOKAHEAD)
    }

    companion object {
        private const val TAG = "QueuePreWarmer"
        private const val PREWARM_LOOKAHEAD = 2
        private const val PREWARM_SETTLE_DELAY_MS = 350L
    }
}
