package com.freewave.app.data.remote.spotify

import com.freewave.app.data.remote.ytm.YtmItemKind
import com.freewave.app.data.remote.ytm.YtmRepository
import com.freewave.app.data.remote.ytm.YtmSearchFilter
import com.freewave.app.data.remote.ytm.YtmTrackItem
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import java.util.concurrent.atomic.AtomicInteger
import javax.inject.Inject
import javax.inject.Singleton
import kotlin.math.abs

@Singleton
class SpotifyToYtmMatcher @Inject constructor(
    private val ytmRepository: YtmRepository,
) {
    suspend fun matchCollection(
        collection: SpotifyCollection,
        onProgress: (matchedCount: Int, totalCount: Int) -> Unit = { _, _ -> },
    ): List<SpotifyMatchEntry> {
        val tracks = collection.tracks
        if (tracks.isEmpty()) return emptyList()

        val total = tracks.size
        val completed = AtomicInteger(0)
        val semaphore = Semaphore(CONCURRENT_SEARCHES)

        return coroutineScope {
            tracks.map { source ->
                async {
                    val entry = semaphore.withPermit {
                        matchSingleTrack(source)
                    }
                    onProgress(completed.incrementAndGet(), total)
                    entry
                }
            }.awaitAll()
        }
    }

    suspend fun matchSingleTrack(source: SpotifyTrackItem): SpotifyMatchEntry {
        val cleanTitle = cleanSearchTitle(source.title)
        val primaryArtist = primaryArtist(source.artists)
        val query = listOf(cleanTitle, primaryArtist).filter { it.isNotBlank() }.joinToString(" ")
        if (query.isBlank()) {
            return SpotifyMatchEntry(sourceTrack = source, matchedTrack = null, status = MatchStatus.UNMATCHED)
        }

        val songSearch = ytmRepository.search(query, YtmSearchFilter.SONGS, recordHistory = false).getOrNull()
        val candidates = if (!songSearch?.tracks.isNullOrEmpty()) {
            songSearch.tracks
        } else {
            ytmRepository.search(query, YtmSearchFilter.ALL, recordHistory = false).getOrNull()?.tracks.orEmpty()
        }

        if (candidates.isEmpty()) {
            return SpotifyMatchEntry(sourceTrack = source, matchedTrack = null, status = MatchStatus.UNMATCHED)
        }

        val ranked = candidates
            .map { it to scoreCandidate(source, it) }
            .sortedByDescending { it.second }

        val top = ranked.firstOrNull()
        if (top == null || top.second < MINIMUM_ACCEPTABLE_SCORE) {
            return SpotifyMatchEntry(
                sourceTrack = source,
                matchedTrack = null,
                alternates = ranked.take(4).map { it.first },
                score = top?.second ?: 0,
                status = MatchStatus.UNMATCHED,
            )
        }

        val status = if (top.second >= EXACT_SCORE_THRESHOLD) MatchStatus.EXACT else MatchStatus.PROBABLE
        return SpotifyMatchEntry(
            sourceTrack = source,
            matchedTrack = top.first,
            alternates = ranked.drop(1).take(4).map { it.first },
            score = top.second,
            status = status,
        )
    }

    companion object {
        private const val CONCURRENT_SEARCHES = 4
        private const val MINIMUM_ACCEPTABLE_SCORE = 35
        private const val EXACT_SCORE_THRESHOLD = 75

        private val PAREN_NOISE_REGEX = Regex(
            """\s*[\(\[](feat\.?|ft\.?|with|remastered|remaster|single version|album version|explicit|clean|official\s*(?:audio|video|lyric\s*video)?)[^)\]]*[\)\]]""",
            RegexOption.IGNORE_CASE,
        )
        private val DASH_REMASTER_REGEX = Regex(
            """\s*-\s*(?:remaster(?:ed)?(?:\s*\d{4})?|radio edit|single version|bonus track).*$""",
            RegexOption.IGNORE_CASE,
        )
        private val NON_ALNUM_REGEX = Regex("""[^a-z0-9\s]""")
        private val MULTISPACE_REGEX = Regex("""\s+""")

        private val UNWANTED_VARIANT_TOKENS = listOf(
            "cover",
            "karaoke",
            "nightcore",
            "8d audio",
            "slowed",
            "instrumental",
            "tribute",
            "live at",
        )

        fun cleanSearchTitle(title: String): String =
            title.replace(PAREN_NOISE_REGEX, "")
                .replace(DASH_REMASTER_REGEX, "")
                .trim()
                .ifBlank { title.trim() }

        fun primaryArtist(artists: String): String =
            artists.split(',', '&', ';')
                .firstOrNull { it.isNotBlank() }
                ?.trim()
                .orEmpty()

        fun normalizeTokenText(raw: String): String =
            cleanSearchTitle(raw)
                .lowercase()
                .replace(NON_ALNUM_REGEX, " ")
                .replace(MULTISPACE_REGEX, " ")
                .trim()

        fun scoreCandidate(source: SpotifyTrackItem, candidate: YtmTrackItem): Int {
            var score = 0

            val srcTitle = normalizeTokenText(source.title)
            val candTitle = normalizeTokenText(candidate.title)

            if (srcTitle.isNotEmpty() && candTitle.isNotEmpty()) {
                when {
                    srcTitle == candTitle -> score += 55
                    candTitle.startsWith(srcTitle) || srcTitle.startsWith(candTitle) -> score += 40
                    candTitle.contains(srcTitle) || srcTitle.contains(candTitle) -> score += 32
                    else -> {
                        val overlap = jaccard(srcTitle.split(' '), candTitle.split(' '))
                        score += (overlap * 40f).toInt()
                    }
                }
            }

            val srcPrimaryArtist = normalizeTokenText(primaryArtist(source.artists))
            val candArtist = normalizeTokenText(candidate.artist)
            if (srcPrimaryArtist.isNotEmpty() && candArtist.isNotEmpty()) {
                when {
                    srcPrimaryArtist == candArtist -> score += 30
                    candArtist.contains(srcPrimaryArtist) || srcPrimaryArtist.contains(candArtist) -> score += 24
                    else -> {
                        val overlap = jaccard(srcPrimaryArtist.split(' '), candArtist.split(' '))
                        score += (overlap * 25f).toInt()
                    }
                }
            }

            if (source.durationMs > 0L && candidate.durationMs > 0L) {
                val delta = abs(source.durationMs - candidate.durationMs)
                score += when {
                    delta <= 3_000L -> 20
                    delta <= 5_000L -> 14
                    delta <= 12_000L -> 5
                    delta > 25_000L -> -20
                    else -> 0
                }
            }

            if (candidate.kind == YtmItemKind.SONG) {
                score += 10
            }

            val srcLower = source.title.lowercase()
            val candLower = candidate.title.lowercase()
            for (badWord in UNWANTED_VARIANT_TOKENS) {
                if (badWord in candLower && badWord !in srcLower) {
                    score -= 18
                }
            }

            return score
        }

        private fun jaccard(a: List<String>, b: List<String>): Float {
            val setA = a.filter { it.length > 1 }.toSet()
            val setB = b.filter { it.length > 1 }.toSet()
            if (setA.isEmpty() || setB.isEmpty()) return 0f
            val intersection = setA.intersect(setB).size.toFloat()
            val union = setA.union(setB).size.toFloat()
            return if (union == 0f) 0f else intersection / union
        }
    }
}
