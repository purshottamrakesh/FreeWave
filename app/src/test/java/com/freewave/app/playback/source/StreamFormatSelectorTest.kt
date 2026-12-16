package com.freewave.app.playback.source

import com.freewave.app.data.preferences.StreamingQuality
import org.junit.Assert.assertEquals
import org.junit.Assert.assertNull
import org.junit.Test

class StreamFormatSelectorTest {

    private val candidates = listOf(
        AudioStreamCandidate(
            url = "https://rr.example.com/249?expire=2000000000",
            bitrateKbps = 54,
            mimeType = "audio/webm; codecs=\"opus\"",
            itag = 249,
        ),
        AudioStreamCandidate(
            url = "https://rr.example.com/140?expire=2000000000",
            bitrateKbps = 130,
            mimeType = "audio/mp4; codecs=\"mp4a.40.2\"",
            itag = 140,
        ),
        AudioStreamCandidate(
            url = "https://rr.example.com/251?expire=2000000000",
            bitrateKbps = 158,
            mimeType = "audio/webm; codecs=\"opus\"",
            itag = 251,
        ),
        AudioStreamCandidate(
            url = "https://rr.example.com/774?expire=2000000000",
            bitrateKbps = 256,
            mimeType = "audio/webm; codecs=\"opus\"",
            itag = 774,
        ),
    )

    @Test
    fun highQualitySelectsMaximumBitrateSupportedStream() {
        val picked = StreamFormatSelector.selectBest(candidates, StreamingQuality.HIGH)
        assertEquals(774, picked?.itag)
    }

    @Test
    fun lowQualitySelectsHighestUnderDataSaverCap() {
        val picked = StreamFormatSelector.selectBest(candidates, StreamingQuality.LOW)
        assertEquals(249, picked?.itag)
    }

    @Test
    fun autoQualityPrefersOpusInSweetSpotRange() {
        val picked = StreamFormatSelector.selectBest(candidates, StreamingQuality.AUTO)
        assertEquals(251, picked?.itag)
    }

    @Test
    fun ignoresBlankUrlsAndExtractsExpireMargin() {
        assertNull(StreamFormatSelector.selectBest(listOf(AudioStreamCandidate("", 128, "audio/mp4")), StreamingQuality.HIGH))

        val now = 1_000_000_000L * 1000L
        val expireSec = 1_000_003_600L // +1h
        val url = "https://rr.example.com/videoplayback?mime=audio%2Fwebm&expire=$expireSec&itag=251"
        val parsed = StreamFormatSelector.extractExpireEpochMs(url)
        assertEquals(expireSec * 1000L, parsed)

        val computed = StreamFormatSelector.computeExpirationMs(url = url, nowMs = now)
        assertEquals(expireSec * 1000L - 10 * 60 * 1000L, computed)
    }
}
