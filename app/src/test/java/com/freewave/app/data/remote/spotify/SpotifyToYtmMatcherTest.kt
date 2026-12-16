package com.freewave.app.data.remote.spotify

import com.freewave.app.data.remote.ytm.YtmItemKind
import com.freewave.app.data.remote.ytm.YtmTrackItem
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class SpotifyToYtmMatcherTest {

    @Test
    fun cleansFeaturedArtistsAndRemasterTags() {
        assertEquals(
            "Instant Crush",
            SpotifyToYtmMatcher.cleanSearchTitle("Instant Crush (feat. Julian Casablancas)"),
        )
        assertEquals(
            "Dreams",
            SpotifyToYtmMatcher.cleanSearchTitle("Dreams - Remastered 2004"),
        )
        assertEquals(
            "Daft Punk",
            SpotifyToYtmMatcher.primaryArtist("Daft Punk, Julian Casablancas"),
        )
    }

    @Test
    fun prefersOfficialSongMatchingDurationOverKaraokeOrCover() {
        val source = SpotifyTrackItem(
            spotifyId = "sp_1",
            title = "Blinding Lights (feat. Someone)",
            artists = "The Weeknd",
            durationMs = 200_000L,
        )

        val officialSong = YtmTrackItem(
            videoId = "yt_official",
            title = "Blinding Lights",
            artist = "The Weeknd",
            durationMs = 200_500L,
            kind = YtmItemKind.SONG,
        )
        val karaokeCover = YtmTrackItem(
            videoId = "yt_karaoke",
            title = "Blinding Lights (Karaoke Cover)",
            artist = "Karaoke Stars",
            durationMs = 201_000L,
            kind = YtmItemKind.VIDEO,
        )
        val wrongLengthRemix = YtmTrackItem(
            videoId = "yt_long",
            title = "Blinding Lights (Slowed + Reverb)",
            artist = "The Weeknd",
            durationMs = 260_000L,
            kind = YtmItemKind.VIDEO,
        )

        val officialScore = SpotifyToYtmMatcher.scoreCandidate(source, officialSong)
        val karaokeScore = SpotifyToYtmMatcher.scoreCandidate(source, karaokeCover)
        val slowedScore = SpotifyToYtmMatcher.scoreCandidate(source, wrongLengthRemix)

        assertTrue(officialScore >= 90)
        assertTrue(officialScore > karaokeScore)
        assertTrue(officialScore > slowedScore)
        assertEquals("yt_official", listOf(karaokeCover, wrongLengthRemix, officialSong).maxBy {
            SpotifyToYtmMatcher.scoreCandidate(source, it)
        }.videoId)
    }
}
