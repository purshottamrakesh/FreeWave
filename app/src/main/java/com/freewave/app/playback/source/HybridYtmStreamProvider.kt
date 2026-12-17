package com.freewave.app.playback.source

import android.net.Uri
import android.util.Log
import androidx.annotation.VisibleForTesting
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.StreamingQuality
import com.freewave.app.data.remote.ytm.InnerTubeApi
import com.freewave.app.data.remote.ytm.InnerTubeClientProfile
import com.freewave.app.data.remote.ytm.InnerTubeParsers
import com.freewave.app.data.remote.ytm.SapisidHashUtil
import kotlinx.coroutines.CancellationException
import kotlinx.coroutines.Job
import kotlinx.coroutines.async
import kotlinx.coroutines.channels.Channel
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.launch
import kotlinx.coroutines.supervisorScope
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import kotlinx.coroutines.withTimeoutOrNull
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ConcurrentLinkedQueue
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton

class YtmStreamResolutionException(
    message: String,
    val isUnplayable: Boolean = false,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Multi-client YouTube Music audio stream resolver optimized for `< 2s` startup:
 * 1. Coalesces duplicate concurrent resolves per `(videoId, quality)`
 * 2. Gives the healthy primary client (`VISIONOS`) a fast `220ms` head-start, then races
 *    all remaining direct InnerTube clients (`IOS`, `ANDROID`, `ANDROID_VR`) + `NewPipeExtractor`
 *    in parallel with concurrent `OkHttpStreamUrlProber` checks
 * 3. Falls back to refreshed `WebView` `poToken` + `visitorData` challenge (`WEB_REMIX` + `NewPipe`)
 * 4. Flags `UNPLAYABLE` / gated Art Tracks explicitly so `UnplayableTrackHealer` can auto-heal
 */
@Singleton
class HybridYtmStreamProvider private constructor(
    private val innerTubeApi: InnerTubeApi,
    private val poTokenSource: PoTokenSource,
    private val fallbackExtractor: AudioFallbackExtractor,
    private val preferencesRepository: PreferencesRepository,
    private val streamUrlProber: StreamUrlProber,
    private val primaryHedgeDelayMs: Long,
) : YtmStreamProvider {

    @Inject
    constructor(
        innerTubeApi: InnerTubeApi,
        poTokenSource: PoTokenSource,
        fallbackExtractor: AudioFallbackExtractor,
        preferencesRepository: PreferencesRepository,
        streamUrlProber: StreamUrlProber = StreamUrlProber { _, _ -> true },
    ) : this(
        innerTubeApi = innerTubeApi,
        poTokenSource = poTokenSource,
        fallbackExtractor = fallbackExtractor,
        preferencesRepository = preferencesRepository,
        streamUrlProber = streamUrlProber,
        primaryHedgeDelayMs = DEFAULT_PRIMARY_HEDGE_DELAY_MS,
    )

    private data class CachedStream(
        val resolved: ResolvedYtmStream,
        val expiresAtMs: Long,
    )

    private sealed interface RaceWinner {
        data class Direct(val profile: InnerTubeClientProfile, val candidate: AudioStreamCandidate) : RaceWinner
        data class NewPipe(val candidate: AudioStreamCandidate) : RaceWinner
    }

    private val cache = ConcurrentHashMap<Pair<String, StreamingQuality>, CachedStream>()
    private val inFlightMutexes = ConcurrentHashMap<Pair<String, StreamingQuality>, Mutex>()
    private val demotedProfilesUntilMs = ConcurrentHashMap<InnerTubeClientProfile, Long>()

    override suspend fun resolveStreamUri(videoId: String): Uri =
        resolveStream(videoId, forceHighQuality = false).uri

    override suspend fun resolveStreamUri(videoId: String, forceHighQuality: Boolean): Uri =
        resolveStream(videoId, forceHighQuality).uri

    override suspend fun resolveStream(videoId: String, forceHighQuality: Boolean): ResolvedYtmStream {
        val quality = if (forceHighQuality) {
            StreamingQuality.HIGH
        } else {
            runCatching { preferencesRepository.preferences.first().streamingQuality }
                .getOrDefault(StreamingQuality.AUTO)
        }

        val cacheKey = videoId to quality
        val now = System.currentTimeMillis()
        cache[cacheKey]?.let { entry ->
            if (now < entry.expiresAtMs) {
                return entry.resolved
            }
            cache.remove(cacheKey)
        }

        val mutex = inFlightMutexes.computeIfAbsent(cacheKey) { Mutex() }
        return mutex.withLock {
            val recheckNow = System.currentTimeMillis()
            cache[cacheKey]?.let { entry ->
                if (recheckNow < entry.expiresAtMs) {
                    return@withLock entry.resolved
                }
                cache.remove(cacheKey)
            }
            resolveUncached(videoId, quality, cacheKey, recheckNow)
        }
    }

    private suspend fun resolveUncached(
        videoId: String,
        quality: StreamingQuality,
        cacheKey: Pair<String, StreamingQuality>,
        now: Long,
    ): ResolvedYtmStream {
        val errors = ConcurrentLinkedQueue<String>()
        val unplayableSeen = AtomicBoolean(false)

        val baseDirect = listOf(
            InnerTubeClientProfile.VISIONOS,
            InnerTubeClientProfile.IOS,
            InnerTubeClientProfile.ANDROID,
            InnerTubeClientProfile.ANDROID_VR,
        )
        val nonDemoted = baseDirect.filter { now >= (demotedProfilesUntilMs[it] ?: 0L) }
        val demoted = baseDirect.filter { now < (demotedProfilesUntilMs[it] ?: 0L) }
        val primaryProfile = nonDemoted.firstOrNull()

        // Stage 1 + 2: Try healthy primary client with a short hedge, then concurrently race
        // all remaining direct InnerTube clients + NewPipeExtractor + still-running primary.
        val directOrNewPipeWinner: RaceWinner? = supervisorScope {
            val primaryDeferred = primaryProfile?.let { profile ->
                async {
                    attemptAndProbeClient(
                        videoId = videoId,
                        profile = profile,
                        poToken = null,
                        fallbackVisitorData = null,
                        quality = quality,
                        errors = errors,
                        unplayableSeen = unplayableSeen,
                    )
                }
            }

            if (primaryDeferred != null) {
                val fastWin = withTimeoutOrNull(primaryHedgeDelayMs) {
                    primaryDeferred.await()
                }
                if (fastWin != null) {
                    return@supervisorScope fastWin
                }
            }

            val fallbackProfiles = if (primaryProfile != null) {
                nonDemoted.drop(1) + demoted
            } else {
                demoted
            }
            val contenders = buildList<suspend () -> RaceWinner?> {
                if (primaryDeferred != null && !primaryDeferred.isCompleted) {
                    add { primaryDeferred.await() }
                }
                fallbackProfiles.forEach { profile ->
                    add {
                        attemptAndProbeClient(
                            videoId = videoId,
                            profile = profile,
                            poToken = null,
                            fallbackVisitorData = null,
                            quality = quality,
                            errors = errors,
                            unplayableSeen = unplayableSeen,
                        )
                    }
                }
                add { attemptAndProbeNewPipe(videoId, quality, errors) }
            }

            val waveWinner = raceFirstWinner(contenders)
            if (primaryDeferred?.isActive == true) {
                primaryDeferred.cancel()
            }
            waveWinner
        }

        if (directOrNewPipeWinner != null) {
            return recordWinnerAndCache(videoId, cacheKey, directOrNewPipeWinner)
        }

        // Stage 3: Generate / refresh BotGuard poToken + visitorData and race WEB_REMIX + NewPipe.
        val bundle = runCatching { poTokenSource.getPoToken(forceRefresh = true) }.getOrNull()
        if (bundle != null) {
            val poTokenWinner = raceFirstWinner(
                listOf(
                    {
                        attemptAndProbeClient(
                            videoId = videoId,
                            profile = InnerTubeClientProfile.WEB_REMIX,
                            poToken = bundle.poToken,
                            fallbackVisitorData = bundle.visitorData.takeIf { it.isNotBlank() },
                            quality = quality,
                            errors = errors,
                            unplayableSeen = unplayableSeen,
                        )
                    },
                    { attemptAndProbeNewPipe(videoId, quality, errors) },
                ),
            )
            if (poTokenWinner != null) {
                return recordWinnerAndCache(videoId, cacheKey, poTokenWinner)
            }
        } else {
            errors += "poTokenSource: unavailable"
        }

        val summary = errors.joinToString(" | ").ifBlank { "No playable audio formats returned" }
        Log.w(TAG, "Stream resolution failed for $videoId: $summary")
        throw YtmStreamResolutionException(
            message = "Failed to resolve YouTube Music audio stream for $videoId ($summary)",
            isUnplayable = unplayableSeen.get(),
        )
    }

    private suspend fun raceFirstWinner(
        contenders: List<suspend () -> RaceWinner?>,
    ): RaceWinner? {
        if (contenders.isEmpty()) return null
        return supervisorScope {
            val winnerChannel = Channel<RaceWinner>(Channel.UNLIMITED)
            // Start pending guard at 1 so fast synchronous contenders cannot close the channel mid-launch.
            val pending = AtomicInteger(1)
            val jobs = ArrayList<Job>(contenders.size)

            contenders.forEach { contender ->
                pending.incrementAndGet()
                jobs += launch {
                    try {
                        contender()?.let { winnerChannel.trySend(it) }
                    } catch (ce: CancellationException) {
                        throw ce
                    } catch (_: Throwable) {
                    } finally {
                        if (pending.decrementAndGet() == 0) {
                            winnerChannel.close()
                        }
                    }
                }
            }
            if (pending.decrementAndGet() == 0) {
                winnerChannel.close()
            }

            val winner = runCatching { winnerChannel.receive() }.getOrNull()
            jobs.forEach { it.cancel() }
            winnerChannel.close()
            winner
        }
    }

    private suspend fun attemptAndProbeClient(
        videoId: String,
        profile: InnerTubeClientProfile,
        poToken: String?,
        fallbackVisitorData: String?,
        quality: StreamingQuality,
        errors: ConcurrentLinkedQueue<String>,
        unplayableSeen: AtomicBoolean,
    ): RaceWinner.Direct? {
        val profileVisitorData = fallbackVisitorData
            ?: runCatching { innerTubeApi.getOrFetchVisitorData(profile) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
        return when (
            val direct = tryInnerTubePlayer(
                videoId = videoId,
                profile = profile,
                visitorData = profileVisitorData,
                poToken = poToken,
                quality = quality,
            )
        ) {
            is AttemptResult.Success -> {
                val candidate = direct.candidate
                if (streamUrlProber.isPlayable(candidate.url, candidate.requestHeaders)) {
                    RaceWinner.Direct(profile, candidate)
                } else {
                    demotedProfilesUntilMs[profile] = System.currentTimeMillis() + PROFILE_DEMOTE_MS
                    errors += "${profile.clientName}: URL rejected on HTTP probe"
                    null
                }
            }
            is AttemptResult.Failure -> {
                if (direct.isUnplayable) {
                    unplayableSeen.set(true)
                }
                errors += "${profile.clientName}: ${direct.reason}"
                null
            }
        }
    }

    private suspend fun attemptAndProbeNewPipe(
        videoId: String,
        quality: StreamingQuality,
        errors: ConcurrentLinkedQueue<String>,
    ): RaceWinner.NewPipe? {
        val candidate = tryNewPipe(videoId, quality, errors) ?: return null
        return if (streamUrlProber.isPlayable(candidate.url, candidate.requestHeaders)) {
            RaceWinner.NewPipe(candidate)
        } else {
            errors += "NewPipeExtractor: URL rejected on HTTP probe"
            null
        }
    }

    private fun recordWinnerAndCache(
        videoId: String,
        cacheKey: Pair<String, StreamingQuality>,
        winner: RaceWinner,
    ): ResolvedYtmStream = when (winner) {
        is RaceWinner.Direct -> {
            demotedProfilesUntilMs.remove(winner.profile)
            Log.i(TAG, "Resolved $videoId via ${winner.profile.clientName} (${winner.candidate.bitrateKbps} kbps)")
            cacheAndReturn(cacheKey, winner.candidate)
        }
        is RaceWinner.NewPipe -> {
            Log.i(TAG, "Resolved $videoId via NewPipeExtractor (${winner.candidate.bitrateKbps} kbps)")
            cacheAndReturn(cacheKey, winner.candidate)
        }
    }

    override fun invalidate(videoId: String) {
        StreamingQuality.entries.forEach { quality ->
            cache.remove(videoId to quality)
        }
    }

    override fun clearAllCached() {
        cache.clear()
    }

    private suspend fun tryInnerTubePlayer(
        videoId: String,
        profile: InnerTubeClientProfile,
        visitorData: String?,
        poToken: String?,
        quality: StreamingQuality,
    ): AttemptResult {
        return runCatching {
            val raw = innerTubeApi.player(
                videoId = videoId,
                profile = profile,
                visitorData = visitorData,
                poToken = poToken,
            )
            val headers = buildMap {
                put("User-Agent", profile.userAgent)
                if (profile.sendBrowserOrigin) {
                    put("Origin", SapisidHashUtil.YTM_ORIGIN)
                    put("Referer", "${SapisidHashUtil.YTM_ORIGIN}/")
                }
            }
            when (
                val parsed = InnerTubeParsers.parsePlayerAudioCandidates(
                    rawJson = raw,
                    sourceLabel = profile.clientName,
                    quality = quality,
                    requestHeaders = headers,
                )
            ) {
                is InnerTubeParsers.PlayerParseResult.Success -> AttemptResult.Success(parsed.selected)
                is InnerTubeParsers.PlayerParseResult.CipherRequired ->
                    AttemptResult.Failure(parsed.reason, isUnplayable = false)
                is InnerTubeParsers.PlayerParseResult.Error ->
                    AttemptResult.Failure(
                        reason = "${parsed.status}: ${parsed.reason}",
                        isUnplayable = parsed.status.uppercase() in UNPLAYABLE_STATUSES,
                    )
            }
        }.getOrElse { err ->
            if (err is CancellationException) throw err
            AttemptResult.Failure(err.message ?: err::class.simpleName.orEmpty(), isUnplayable = false)
        }
    }

    private suspend fun tryNewPipe(
        videoId: String,
        quality: StreamingQuality,
        errors: ConcurrentLinkedQueue<String>,
    ): AudioStreamCandidate? {
        return runCatching {
            val candidates = fallbackExtractor.extractCandidates(videoId)
            val selected = StreamFormatSelector.selectBest(candidates, quality)
            if (selected == null) {
                errors += "NewPipeExtractor: empty audioStreams"
            }
            selected
        }.onFailure { err ->
            if (err is CancellationException) throw err
            errors += "NewPipeExtractor: ${err.message ?: err::class.simpleName}"
        }.getOrNull()
    }

    private fun cacheAndReturn(
        key: Pair<String, StreamingQuality>,
        candidate: AudioStreamCandidate,
    ): ResolvedYtmStream {
        val resolved = ResolvedYtmStream(
            uri = Uri.parse(candidate.url),
            requestHeaders = candidate.requestHeaders,
        )
        val expiresAtMs = StreamFormatSelector.computeExpirationMs(
            url = candidate.url,
            explicitExpiresAtMs = candidate.expiresAtMs,
        )
        cache[key] = CachedStream(resolved = resolved, expiresAtMs = expiresAtMs)
        return resolved
    }

    private sealed interface AttemptResult {
        data class Success(val candidate: AudioStreamCandidate) : AttemptResult
        data class Failure(val reason: String, val isUnplayable: Boolean) : AttemptResult
    }

    companion object {
        private const val TAG = "HybridYtmStreamProvider"
        private const val PROFILE_DEMOTE_MS = 5 * 60 * 1000L
        const val DEFAULT_PRIMARY_HEDGE_DELAY_MS = 220L

        private val UNPLAYABLE_STATUSES = setOf(
            "UNPLAYABLE",
            "LOGIN_REQUIRED",
            "VIDEO_NOT_AVAILABLE",
            "UNAVAILABLE",
            "ERROR",
            "AGE_CHECK_REQUIRED",
        )

        @VisibleForTesting
        fun withHedgeDelayForTest(
            innerTubeApi: InnerTubeApi,
            poTokenSource: PoTokenSource,
            fallbackExtractor: AudioFallbackExtractor,
            preferencesRepository: PreferencesRepository,
            streamUrlProber: StreamUrlProber = StreamUrlProber { _, _ -> true },
            primaryHedgeDelayMs: Long = DEFAULT_PRIMARY_HEDGE_DELAY_MS,
        ): HybridYtmStreamProvider = HybridYtmStreamProvider(
            innerTubeApi = innerTubeApi,
            poTokenSource = poTokenSource,
            fallbackExtractor = fallbackExtractor,
            preferencesRepository = preferencesRepository,
            streamUrlProber = streamUrlProber,
            primaryHedgeDelayMs = primaryHedgeDelayMs,
        )
    }
}
