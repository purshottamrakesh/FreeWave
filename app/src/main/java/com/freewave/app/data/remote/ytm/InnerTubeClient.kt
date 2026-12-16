package com.freewave.app.data.remote.ytm

import android.util.Log
import com.freewave.app.data.preferences.TokenCredentialStore
import io.ktor.client.HttpClient
import io.ktor.client.request.headers
import io.ktor.client.request.parameter
import io.ktor.client.request.post
import io.ktor.client.request.setBody
import io.ktor.client.statement.bodyAsText
import io.ktor.http.ContentType
import io.ktor.http.HttpHeaders
import io.ktor.http.contentType
import kotlinx.coroutines.sync.Mutex
import kotlinx.coroutines.sync.withLock
import java.util.concurrent.ConcurrentHashMap
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.buildJsonObject
import kotlinx.serialization.json.put
import kotlinx.serialization.json.putJsonObject
import javax.inject.Inject
import javax.inject.Singleton

enum class InnerTubeClientProfile(
    val clientName: String,
    val clientVersion: String,
    val xClientNameId: String,
    val baseUrl: String,
    val userAgent: String,
    val deviceMake: String? = null,
    val deviceModel: String? = null,
    val osName: String? = null,
    val osVersion: String? = null,
    val androidSdkVersion: Int? = null,
    val embedUrl: String? = null,
    val sendBrowserOrigin: Boolean = false,
    val clientScreen: String? = null,
    val platform: String? = null,
    val apiFormatVersion: String? = null,
    val sendClientHeaders: Boolean = true,
) {
    WEB_REMIX(
        clientName = "WEB_REMIX",
        clientVersion = "1.20260401.01.00",
        xClientNameId = "67",
        baseUrl = "https://music.youtube.com/youtubei/v1",
        userAgent = "Mozilla/5.0 (Windows NT 10.0; Win64; x64) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/135.0.0.0 Safari/537.36",
        sendBrowserOrigin = true,
    ),
    VISIONOS(
        clientName = "VISIONOS",
        clientVersion = "1.04",
        xClientNameId = "101",
        baseUrl = "https://www.youtube.com/youtubei/v1",
        userAgent = "com.google.visionos.youtube/1.04(RealityDevice17,1; U; CPU visionOS 26_6_0 like Mac OS X; en)",
        deviceMake = "Apple",
        deviceModel = "RealityDevice17,1",
        osName = "visionOS",
        osVersion = "26.6.0.23O770",
        clientScreen = "WATCH",
        platform = "MOBILE",
        apiFormatVersion = "2",
        sendClientHeaders = false,
    ),
    IOS(
        clientName = "IOS",
        clientVersion = "20.10.4",
        xClientNameId = "5",
        baseUrl = "https://youtubei.googleapis.com/youtubei/v1",
        userAgent = "com.google.ios.youtube/20.10.4 (iPhone16,2; U; CPU iOS 18_3_2 like Mac OS X;)",
        deviceMake = "Apple",
        deviceModel = "iPhone16,2",
        osName = "iPhone",
        osVersion = "18.3.2.22D82",
    ),
    ANDROID(
        clientName = "ANDROID",
        clientVersion = "20.10.38",
        xClientNameId = "3",
        baseUrl = "https://youtubei.googleapis.com/youtubei/v1",
        userAgent = "com.google.android.youtube/20.10.38 (Linux; U; Android 11) gzip",
        osName = "Android",
        osVersion = "11",
        androidSdkVersion = 30,
    ),
    ANDROID_VR(
        clientName = "ANDROID_VR",
        clientVersion = "1.62.27",
        xClientNameId = "28",
        baseUrl = "https://youtubei.googleapis.com/youtubei/v1",
        userAgent = "com.google.android.apps.youtube.vr.oculus/1.62.27 (Linux; U; Android 12L; eureka-user Build/SQ3A.220605.009.A1) gzip",
        deviceMake = "Oculus",
        deviceModel = "Quest 3",
        osName = "Android",
        osVersion = "12L",
        androidSdkVersion = 32,
    ),
    TVHTML5_SIMPLY_EMBEDDED_PLAYER(
        clientName = "TVHTML5_SIMPLY_EMBEDDED_PLAYER",
        clientVersion = "2.0",
        xClientNameId = "85",
        baseUrl = "https://www.youtube.com/youtubei/v1",
        userAgent = "Mozilla/5.0 (ChromiumStylePlatform) Cobalt/Version",
        embedUrl = "https://www.youtube.com/",
    ),
}

interface InnerTubeApi {
    suspend fun getOrFetchVisitorData(): String?
    suspend fun getOrFetchVisitorData(profile: InnerTubeClientProfile): String? = getOrFetchVisitorData()
    suspend fun browse(browseId: String, params: String? = null, continuation: String? = null): String
    suspend fun search(query: String, params: String? = null, continuation: String? = null): String
    suspend fun next(videoId: String? = null, playlistId: String? = null, continuation: String? = null): String
    suspend fun player(
        videoId: String,
        profile: InnerTubeClientProfile,
        visitorData: String? = null,
        poToken: String? = null,
    ): String
}

@Singleton
class InnerTubeClient @Inject constructor(
    private val httpClient: HttpClient,
    private val tokenStore: TokenCredentialStore,
) : InnerTubeApi {

    private val visitorMutex = Mutex()
    private val visitorCache = ConcurrentHashMap<InnerTubeClientProfile, String>()

    override suspend fun getOrFetchVisitorData(): String? =
        getOrFetchVisitorData(InnerTubeClientProfile.WEB_REMIX)

    override suspend fun getOrFetchVisitorData(profile: InnerTubeClientProfile): String? {
        visitorCache[profile]?.let { return it }
        return visitorMutex.withLock {
            visitorCache[profile]?.let { return@withLock it }
            runCatching {
                val body = buildJsonObject {
                    put("context", buildContext(profile, visitorData = null))
                }.toString()
                val raw = postRaw(
                    profile = profile,
                    endpoint = "visitor_id",
                    body = body,
                )
                InnerTubeParsers.parseVisitorData(raw)
            }.onFailure {
                Log.w(TAG, "Failed to fetch InnerTube visitorData for ${profile.clientName}: ${it.message}")
            }.getOrNull()?.also { visitorCache[profile] = it }
        }
    }

    override suspend fun browse(
        browseId: String,
        params: String?,
        continuation: String?,
    ): String {
        val visitorData = getOrFetchVisitorData()
        val body = buildJsonObject {
            put("context", buildContext(InnerTubeClientProfile.WEB_REMIX, visitorData))
            if (continuation == null) {
                put("browseId", browseId)
                params?.let { put("params", it) }
            }
        }.toString()
        return postRaw(
            profile = InnerTubeClientProfile.WEB_REMIX,
            endpoint = "browse",
            body = body,
            continuation = continuation,
        )
    }

    override suspend fun search(
        query: String,
        params: String?,
        continuation: String?,
    ): String {
        val visitorData = getOrFetchVisitorData()
        val body = buildJsonObject {
            put("context", buildContext(InnerTubeClientProfile.WEB_REMIX, visitorData))
            if (continuation == null) {
                put("query", query)
                params?.let { put("params", it) }
            }
        }.toString()
        return postRaw(
            profile = InnerTubeClientProfile.WEB_REMIX,
            endpoint = "search",
            body = body,
            continuation = continuation,
        )
    }

    override suspend fun next(
        videoId: String?,
        playlistId: String?,
        continuation: String?,
    ): String {
        val visitorData = getOrFetchVisitorData()
        val body = buildJsonObject {
            put("context", buildContext(InnerTubeClientProfile.WEB_REMIX, visitorData))
            if (continuation == null) {
                videoId?.let { put("videoId", it) }
                playlistId?.let { put("playlistId", it) }
                put("isAudioOnly", true)
                put("enablePersistentPlaylistPanel", true)
            }
        }.toString()
        return postRaw(
            profile = InnerTubeClientProfile.WEB_REMIX,
            endpoint = "next",
            body = body,
            continuation = continuation,
        )
    }

    override suspend fun player(
        videoId: String,
        profile: InnerTubeClientProfile,
        visitorData: String?,
        poToken: String?,
    ): String {
        val body = buildJsonObject {
            put("context", buildContext(profile, visitorData))
            put("videoId", videoId)
            put("contentCheckOk", true)
            put("racyCheckOk", true)
            if (!poToken.isNullOrBlank()) {
                putJsonObject("serviceIntegrityDimensions") {
                    put("poToken", poToken)
                }
            }
        }.toString()

        return postRaw(
            profile = profile,
            endpoint = "player",
            body = body,
            extraParams = if (profile == InnerTubeClientProfile.VISIONOS) {
                mapOf("id" to videoId)
            } else {
                emptyMap()
            },
        )
    }

    private suspend fun postRaw(
        profile: InnerTubeClientProfile,
        endpoint: String,
        body: String,
        continuation: String? = null,
        extraParams: Map<String, String> = emptyMap(),
    ): String {
        val response = httpClient.post("${profile.baseUrl}/$endpoint") {
            parameter("prettyPrint", "false")
            extraParams.forEach { (k, v) -> parameter(k, v) }
            if (!continuation.isNullOrBlank()) {
                parameter("continuation", continuation)
                parameter("ctoken", continuation)
                parameter("type", "next")
            }
            contentType(ContentType.Application.Json)
            headers {
                append(HttpHeaders.UserAgent, profile.userAgent)
                if (profile.sendClientHeaders) {
                    append("X-YouTube-Client-Name", profile.xClientNameId)
                    append("X-YouTube-Client-Version", profile.clientVersion)
                }
                profile.apiFormatVersion?.let { append("X-Goog-Api-Format-Version", it) }
                if (profile.sendBrowserOrigin) {
                    append(HttpHeaders.Origin, SapisidHashUtil.YTM_ORIGIN)
                    append(HttpHeaders.Referrer, "${SapisidHashUtil.YTM_ORIGIN}/")
                    SapisidHashUtil.buildAuthHeaders(tokenStore.getYtmCookieHeader())
                        .forEach { (key, value) -> append(key, value) }
                }
                append("Accept-Language", "en-US,en;q=0.9")
            }
            setBody(body)
        }
        return response.bodyAsText()
    }

    companion object {
        private const val TAG = "InnerTubeClient"

        fun buildContext(
            profile: InnerTubeClientProfile,
            visitorData: String?,
        ): JsonObject = buildJsonObject {
            putJsonObject("client") {
                put("clientName", profile.clientName)
                put("clientVersion", profile.clientVersion)
                profile.clientScreen?.let { put("clientScreen", it) }
                profile.platform?.let { put("platform", it) }
                put("hl", "en")
                put("gl", "US")
                visitorData?.let { put("visitorData", it) }
                profile.deviceMake?.let { put("deviceMake", it) }
                profile.deviceModel?.let { put("deviceModel", it) }
                profile.osName?.let { put("osName", it) }
                profile.osVersion?.let { put("osVersion", it) }
                profile.androidSdkVersion?.let { put("androidSdkVersion", it) }
            }
            profile.embedUrl?.let { embedUrl ->
                putJsonObject("thirdParty") {
                    put("embedUrl", embedUrl)
                }
            }
        }
    }
}
