package com.freewave.app.data.remote.ytm

import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class SapisidHashUtilTest {

    @Test
    fun parsesCookiesWithEmbeddedEqualsAndDetectsSession() {
        val raw = "PREF=tz=Asia.Kolkata&f6=400; SAPISID=abc_123/xyz; __Secure-3PAPISID=p3_tok=="
        val parsed = SapisidHashUtil.parseCookies(raw)

        assertEquals("tz=Asia.Kolkata&f6=400", parsed["PREF"])
        assertEquals("abc_123/xyz", parsed["SAPISID"])
        assertEquals("p3_tok==", parsed["__Secure-3PAPISID"])
        assertTrue(SapisidHashUtil.hasAuthenticatedSession(raw))
        assertFalse(SapisidHashUtil.hasAuthenticatedSession("PREF=1; YSC=anon"))
        assertFalse(SapisidHashUtil.hasAuthenticatedSession(null))
    }

    @Test
    fun buildsDeterministicSapisidHashAuthHeaders() {
        val raw = "SAPISID=test_sapisid; __Secure-1PAPISID=p1_secret; __Secure-3PAPISID=p3_secret"
        val headers = SapisidHashUtil.buildAuthHeaders(
            rawCookieHeader = raw,
            origin = "https://music.youtube.com",
            timestampSeconds = 1_700_000_000L,
        )

        val expectedMain = SapisidHashUtil.computeHash("test_sapisid", "https://music.youtube.com", 1_700_000_000L)
        val expectedP1 = SapisidHashUtil.computeHash("p1_secret", "https://music.youtube.com", 1_700_000_000L)
        val expectedP3 = SapisidHashUtil.computeHash("p3_secret", "https://music.youtube.com", 1_700_000_000L)

        assertEquals(raw, headers["Cookie"])
        assertEquals("https://music.youtube.com", headers["X-Origin"])
        assertEquals("0", headers["X-Goog-AuthUser"])
        assertEquals(
            "SAPISIDHASH $expectedMain SAPISID1PHASH $expectedP1 SAPISID3PHASH $expectedP3",
            headers["Authorization"],
        )
        assertTrue(expectedMain.startsWith("1700000000_"))
        assertEquals(1_700_000_000L.toString().length + 1 + 40, expectedMain.length)
    }
}
