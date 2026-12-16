package com.freewave.app.data.remote.ytm

import java.security.MessageDigest

/**
 * Generates Google InnerTube `SAPISIDHASH` / `SAPISID1PHASH` / `SAPISID3PHASH`
 * authorization headers from a YouTube Music session cookie string.
 */
object SapisidHashUtil {

    const val YTM_ORIGIN = "https://music.youtube.com"

    fun parseCookies(rawCookieHeader: String?): Map<String, String> {
        if (rawCookieHeader.isNullOrBlank()) return emptyMap()
        val result = linkedMapOf<String, String>()
        for (segment in rawCookieHeader.split(';')) {
            val trimmed = segment.trim()
            val eqIdx = trimmed.indexOf('=')
            if (eqIdx > 0) {
                val key = trimmed.substring(0, eqIdx).trim()
                val value = trimmed.substring(eqIdx + 1).trim()
                if (key.isNotEmpty() && value.isNotEmpty()) {
                    result[key] = value
                }
            }
        }
        return result
    }

    fun hasAuthenticatedSession(rawCookieHeader: String?): Boolean {
        val cookies = parseCookies(rawCookieHeader)
        return !cookies["SAPISID"].isNullOrBlank() ||
            !cookies["__Secure-3PAPISID"].isNullOrBlank() ||
            !cookies["__Secure-1PAPISID"].isNullOrBlank()
    }

    fun computeHash(
        sapisid: String,
        origin: String = YTM_ORIGIN,
        timestampSeconds: Long = System.currentTimeMillis() / 1000L,
    ): String {
        val payload = "${timestampSeconds}_${sapisid}_$origin"
        val digest = MessageDigest.getInstance("SHA-1").digest(payload.toByteArray(Charsets.UTF_8))
        val hex = digest.joinToString("") { "%02x".format(it) }
        return "${timestampSeconds}_$hex"
    }

    fun buildAuthHeaders(
        rawCookieHeader: String?,
        origin: String = YTM_ORIGIN,
        timestampSeconds: Long = System.currentTimeMillis() / 1000L,
    ): Map<String, String> {
        if (rawCookieHeader.isNullOrBlank()) return emptyMap()
        val cookies = parseCookies(rawCookieHeader)
        val sapisid = cookies["SAPISID"]
        val p1 = cookies["__Secure-1PAPISID"]
        val p3 = cookies["__Secure-3PAPISID"]

        val authTokens = buildList {
            (sapisid ?: p3)?.let { add("SAPISIDHASH ${computeHash(it, origin, timestampSeconds)}") }
            p1?.let { add("SAPISID1PHASH ${computeHash(it, origin, timestampSeconds)}") }
            p3?.let { add("SAPISID3PHASH ${computeHash(it, origin, timestampSeconds)}") }
        }
        if (authTokens.isEmpty()) return emptyMap()

        return linkedMapOf(
            "Cookie" to rawCookieHeader.trim(),
            "Authorization" to authTokens.joinToString(" "),
            "X-Origin" to origin,
            "X-Goog-AuthUser" to "0",
        )
    }
}
