package com.freewave.app.playback.dsp

import com.freewave.app.data.local.entity.EqBandCodec
import com.freewave.app.data.local.entity.SpatialProfile
import com.freewave.app.data.local.entity.decodedBandGains
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class AutoEqParserTest {

    @Test
    fun parsesGraphicEqFormatAcrossAll15IsoBands() {
        val raw = """
            GraphicEQ: 25 -2.0; 100 3.0; 1000 6.0; 16000 -4.0
        """.trimIndent()

        val result = AutoEqParser.parse("Sony_WH1000XM5.txt", raw)
        assertTrue(result.isSuccess)
        val profile = result.getOrThrow()
        assertEquals("Sony WH1000XM5", profile.name)
        assertEquals("GraphicEQ", profile.sourceFormat)
        assertEquals(EqBandCodec.BAND_FREQUENCIES_HZ.size, profile.bandGains.size)
        assertEquals(-2.0f, profile.bandGains[0], 0.01f)   // 25 Hz
        assertEquals(3.0f, profile.bandGains[3], 0.01f)    // 100 Hz
        assertEquals(6.0f, profile.bandGains[8], 0.01f)    // 1000 Hz
        assertEquals(-4.0f, profile.bandGains[14], 0.01f)  // 16000 Hz
        assertEquals(-6.0f, profile.preAmpDb, 0.01f)

        val entity = profile.toEntity()
        assertEquals(SpatialProfile.CUSTOM, entity.spatialProfile)
        assertFalse(entity.isBuiltIn)
        assertEquals(profile.bandGains.size, entity.decodedBandGains().size)
    }

    @Test
    fun parsesParametricFiltersUsingBiquadEvaluation() {
        val raw = """
            Preamp: -4.5 dB
            Filter 1: ON LS Fc 80 Hz Gain 4.0 dB Q 0.71
            Filter 2: ON PK Fc 1000 Hz Gain 6.0 dB Q 1.41
            Filter 3: OFF PK Fc 5000 Hz Gain -8.0 dB Q 2.00
        """.trimIndent()

        val result = AutoEqParser.parse("Sennheiser HD650", raw)
        assertTrue(result.isSuccess)
        val profile = result.getOrThrow()
        assertEquals("ParametricEQ", profile.sourceFormat)
        assertEquals(-4.5f, profile.preAmpDb, 0.01f)

        // 25 Hz boosted by LS 80 Hz (+4 dB)
        assertTrue(profile.bandGains[0] > 3.0f)
        // 1000 Hz peaked at ~+6.0 dB
        assertEquals(6.0f, profile.bandGains[8], 0.5f)
        // 6300 Hz unaffected because Filter 3 is OFF
        assertTrue(kotlin.math.abs(profile.bandGains[12]) < 1.0f)
    }

    @Test
    fun invalidAutoEqContentReturnsFailure() {
        val result = AutoEqParser.parse("broken.txt", "Not an EQ file at all\nJust plain notes")
        assertTrue(result.isFailure)
    }
}
