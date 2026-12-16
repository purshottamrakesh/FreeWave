package com.freewave.app.playback.source

import android.net.Uri
import android.util.Log
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.StreamingQuality
import com.freewave.app.data.remote.ytm.InnerTubeApi
import com.freewave.app.data.remote.ytm.InnerTubeClientProfile
import com.freewave.app.data.remote.ytm.InnerTubeParsers
import com.freewave.app.data.remote.ytm.SapisidHashUtil
import kotlinx.coroutines.flow.first
import java.io.IOException
import java.util.concurrent.ConcurrentHashMap
import javax.inject.Inject
import javax.inject.Singleton

class YtmStreamResolutionException(
    message: String,
    cause: Throwable? = null,
) : IOException(message, cause)

/**
 * Multi-client YouTube Music audio stream resolver:
 * 1. Direct InnerTube players (`IOS` -> `ANDROID` -> `ANDROID_VR`) with pre-flight HTTP 206 verification
 * 2. `NewPipeExtractor v0.27.0` cipher & throttling `n`-parameter deciphering fallback
 * 3. Refreshed `WebView` `poToken` + `visitorData` challenge retry (`WEB_REMIX` + `NewPipeExtractor`)
 */
@Singleton
class HybridYtmStreamProvider @Inject constructor(
    private val innerTubeApi: InnerTubeApi,
    private val poTokenSource: PoTokenSource,
    private val fallbackExtractor: AudioFallbackExtractor,
    private val preferencesRepository: PreferencesRepository,
    private val streamUrlProber: StreamUrlProber = StreamUrlProber { _, _ -> true },
) : YtmStreamProvider {

    private data class CachedStream(
        val resolved: ResolvedYtmStream,
        val expiresAtMs: Long,
    )

    private val cache = ConcurrentHashMap<Pair<String, StreamingQuality>, CachedStream>()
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

        val errors = mutableListOf<String>()
        val visitorData = runCatching { innerTubeApi.getOrFetchVisitorData() }.getOrNull()

        // Stage 1: Direct InnerTube clients (VISIONOS first — serves full streams past 1 MiB without poToken;
        // prefer non-demoted profiles first, keeping demoted as fallback).
        val baseDirect = listOf(
            InnerTubeClientProfile.VISIONOS,
            InnerTubeClientProfile.IOS,
            InnerTubeClientProfile.ANDROID,
            InnerTubeClientProfile.ANDROID_VR,
        )
        val orderedDirect = baseDirect.sortedBy { profile ->
            val until = demotedProfilesUntilMs[profile] ?: 0L
            if (now < until) 1 else 0
        }

        for (profile in orderedDirect) {
            val profileVisitorData = runCatching { innerTubeApi.getOrFetchVisitorData(profile) }
                .getOrNull()
                ?.takeIf { it.isNotBlank() }
                ?: visitorData
            val direct = tryInnerTubePlayer(
                videoId = videoId,
                profile = profile,
                visitorData = profileVisitorData,
                poToken = null,
                quality = quality,
            )
            when (direct) {
                is AttemptResult.Success -> {
                    val candidate = direct.candidate
                    if (streamUrlProber.isPlayable(candidate.url, candidate.requestHeaders)) {
                        demotedProfilesUntilMs.remove(profile)
                        Log.i(TAG, "Resolved $videoId via ${profile.clientName} (${candidate.bitrateKbps} kbps)")
                        return cacheAndReturn(cacheKey, candidate)
                    } else {
                        demotedProfilesUntilMs[profile] = System.currentTimeMillis() + PROFILE_DEMOTE_MS
                        errors += "${profile.clientName}: URL rejected on HTTP probe"
                    }
                }
                is AttemptResult.Failure -> errors += "${profile.clientName}: ${direct.reason}"
            }
        }

        // Stage 2: NewPipeExtractor (handles signatureCipher + Rhino JS `n`-param deciphering).
        val newPipeCandidate = tryNewPipe(videoId, quality, errors)
        if (newPipeCandidate != null &&
            streamUrlProber.isPlayable(newPipeCandidate.url, newPipeCandidate.requestHeaders)
        ) {
            Log.i(TAG, "Resolved $videoId via NewPipeExtractor (${newPipeCandidate.bitrateKbps} kbps)")
            return cacheAndReturn(cacheKey, newPipeCandidate)
        } else if (newPipeCandidate != null) {
            errors += "NewPipeExtractor: URL rejected on HTTP probe"
        }

        // Stage 3: Generate / refresh BotGuard poToken + visitorData and retry WEB_REMIX + NewPipe.
        val bundle = runCatching { poTokenSource.getPoToken(forceRefresh = true) }.getOrNull()
        if (bundle != null) {
            val webAttempt = tryInnerTubePlayer(
                videoId = videoId,
                profile = InnerTubeClientProfile.WEB_REMIX,
                visitorData = bundle.visitorData.ifBlank { visitorData },
                poToken = bundle.poToken,
                quality = quality,
            )
            when (webAttempt) {
                is AttemptResult.Success -> {
                    val candidate = webAttempt.candidate
                    if (streamUrlProber.isPlayable(candidate.url, candidate.requestHeaders)) {
                        Log.i(TAG, "Resolved $videoId via WEB_REMIX+poToken")
                        return cacheAndReturn(cacheKey, candidate)
                    } else {
                        errors += "WEB_REMIX+poToken: URL rejected on HTTP probe"
                    }
                }
                is AttemptResult.Failure -> errors += "WEB_REMIX+poToken: ${webAttempt.reason}"
            }

            val newPipeRetry = tryNewPipe(videoId, quality, errors)
            if (newPipeRetry != null &&
                streamUrlProber.isPlayable(newPipeRetry.url, newPipeRetry.requestHeaders)
            ) {
                return cacheAndReturn(cacheKey, newPipeRetry)
            }
        } else {
            errors += "poTokenSource: unavailable"
        }

        val summary = errors.joinToString(" | ").ifBlank { "No playable audio formats returned" }
        Log.w(TAG, "Stream resolution failed for $videoId: $summary")
        throw YtmStreamResolutionException("Failed to resolve YouTube Music audio stream for $videoId ($summary)")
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
                is InnerTubeParsers.PlayerParseResult.CipherRequired -> AttemptResult.Failure(parsed.reason)
                is InnerTubeParsers.PlayerParseResult.Error -> AttemptResult.Failure("${parsed.status}: ${parsed.reason}")
            }
        }.getOrElse { err ->
            AttemptResult.Failure(err.message ?: err::class.simpleName.orEmpty())
        }
    }

    private suspend fun tryNewPipe(
        videoId: String,
        quality: StreamingQuality,
        errors: MutableList<String>,
    ): AudioStreamCandidate? {
        return runCatching {
            val candidates = fallbackExtractor.extractCandidates(videoId)
            val selected = StreamFormatSelector.selectBest(candidates, quality)
            if (selected == null) {
                errors += "NewPipeExtractor: empty audioStreams"
            }
            selected
        }.onFailure { err ->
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
        data class Failure(val reason: String) : AttemptResult
    }

    companion object {
        private const val TAG = "HybridYtmStreamProvider"
        private const val PROFILE_DEMOTE_MS = 5 * 60 * 1000L
    }
}
