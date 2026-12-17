package com.freewave.app.update

import android.app.Application
import android.content.Context
import androidx.datastore.preferences.core.PreferenceDataStoreFactory
import androidx.room.Room
import androidx.test.core.app.ApplicationProvider
import com.freewave.app.data.backup.SettingsBackupManager
import com.freewave.app.data.local.FreeWaveDatabase
import com.freewave.app.data.local.entity.EqBandCodec
import com.freewave.app.data.local.entity.EqPresetEntity
import com.freewave.app.data.local.entity.PlaylistEntity
import com.freewave.app.data.local.entity.PlaylistSource
import com.freewave.app.data.local.entity.SpatialProfile
import com.freewave.app.data.local.entity.TrackEntity
import com.freewave.app.data.local.entity.TrackSource
import com.freewave.app.data.preferences.DefaultMusicSource
import com.freewave.app.data.preferences.PreferencesRepository
import com.freewave.app.data.preferences.StreamingQuality
import com.freewave.app.data.repository.LibraryRepository
import com.freewave.app.playback.source.NetworkResilienceMonitor
import com.freewave.app.playback.source.UnconfiguredYtmStreamProvider
import kotlinx.coroutines.flow.first
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.test.TestScope
import kotlinx.coroutines.test.UnconfinedTestDispatcher
import kotlinx.coroutines.test.runTest
import okhttp3.Interceptor
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Protocol
import okhttp3.Response
import okhttp3.ResponseBody
import okhttp3.ResponseBody.Companion.toResponseBody
import okio.Buffer
import okio.BufferedSource
import okio.buffer
import org.junit.Assert.assertArrayEquals
import org.junit.Assert.assertEquals
import org.junit.Assert.assertFalse
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Assert.assertTrue
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TemporaryFolder
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner
import org.robolectric.annotation.Config
import java.io.IOException
import java.security.MessageDigest
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.atomic.AtomicInteger

@OptIn(kotlinx.coroutines.ExperimentalCoroutinesApi::class)
@RunWith(RobolectricTestRunner::class)
@Config(application = Application::class, sdk = [34])
class UpdaterAndBackupSafeguardTest {

    @get:Rule
    val tempFolder = TemporaryFolder()

    @Test
    fun semVerComparisonAndGitHubReleaseParsingHandlesAssetsAndSha256() {
        assertTrue(GitHubReleaseParser.compareSemVer("v0.2.0", "0.1.0") > 0)
        assertTrue(GitHubReleaseParser.compareSemVer("0.10.0", "0.2.0") > 0)
        assertEquals(0, GitHubReleaseParser.compareSemVer("v0.1.0", "0.1.0"))
        assertTrue(GitHubReleaseParser.compareSemVer("0.2.0-beta.1", "0.2.0") < 0)

        val validSha = "a".repeat(64)
        val releaseJson = """
            {
              "tag_name": "v0.2.0",
              "name": "FreeWave 0.2.0",
              "draft": false,
              "body": "### What's New\n- Faster playback\nSHA-256: $validSha",
              "html_url": "https://github.com/purshottamrakesh/FreeWave/releases/tag/v0.2.0",
              "assets": [
                {
                  "name": "app-release.apk",
                  "size": 18432000,
                  "browser_download_url": "https://github.com/purshottamrakesh/FreeWave/releases/download/v0.2.0/app-release.apk"
                },
                {
                  "name": "app-release.apk.sha256",
                  "size": 90,
                  "browser_download_url": "https://github.com/purshottamrakesh/FreeWave/releases/download/v0.2.0/app-release.apk.sha256"
                }
              ]
            }
        """.trimIndent()

        val parsed = GitHubReleaseParser.parseLatestRelease(releaseJson, "0.1.0")
        assertNotNull(parsed)
        assertEquals("0.2.0", parsed!!.versionName)
        assertEquals(validSha, parsed.expectedSha256Hex)
        assertEquals(18432000L, parsed.apkSizeBytes)
        assertTrue(parsed.sha256AssetUrl!!.endsWith(".sha256"))

        // Older/equal version returns null
        assertNull(GitHubReleaseParser.parseLatestRelease(releaseJson, "0.2.0"))

        // Draft release skipped cleanly
        val draftJson = releaseJson.replace("\"draft\": false", "\"draft\": true")
        assertNull(GitHubReleaseParser.parseLatestRelease(draftJson, "0.1.0"))
    }

    @Test
    fun resumableApkDownloaderResumesAcrossMidTransferDropAndVerifiesSha256() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val payload = ByteArray(64 * 1024) { idx -> ((idx * 31) and 0xFF).toByte() }
        val expectedSha = sha256Hex(payload)
        val firstCutoff = 24 * 1024
        val seenRanges = CopyOnWriteArrayList<String>()
        val attemptCounter = AtomicInteger(0)

        val client = OkHttpClient.Builder()
            .addInterceptor(
                Interceptor { chain ->
                    val req = chain.request()
                    val rangeHeader = req.header("Range").orEmpty()
                    seenRanges += rangeHeader
                    val attempt = attemptCounter.incrementAndGet()
                    if (attempt == 1) {
                        // Stream first 24 KB then throw mid-stream socket interruption (Wi-Fi -> 5G drop)
                        val partialBody = object : ResponseBody() {
                            override fun contentType() = "application/vnd.android.package-archive".toMediaType()
                            override fun contentLength() = payload.size.toLong()
                            override fun source(): BufferedSource {
                                val buffer = Buffer()
                                buffer.write(payload, 0, firstCutoff)
                                return object : okio.ForwardingSource(buffer) {
                                    var delivered = 0
                                    override fun read(sink: Buffer, byteCount: Long): Long {
                                        val n = super.read(sink, minOf(byteCount, 8192L))
                                        if (n == -1L || delivered >= firstCutoff) {
                                            throw IOException("Network switched mid-transfer")
                                        }
                                        delivered += n.toInt()
                                        return n
                                    }
                                }.buffer()
                            }
                        }
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(200)
                            .message("OK")
                            .body(partialBody)
                            .build()
                    } else {
                        val start = rangeHeader.removePrefix("bytes=").removeSuffix("-").toInt()
                        val remaining = payload.copyOfRange(start, payload.size)
                        Response.Builder()
                            .request(req)
                            .protocol(Protocol.HTTP_1_1)
                            .code(206)
                            .message("Partial Content")
                            .header("Content-Range", "bytes $start-${payload.size - 1}/${payload.size}")
                            .body(remaining.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                            .build()
                    }
                },
            )
            .build()

        val monitor = NetworkResilienceMonitor(context, client, UnconfiguredYtmStreamProvider())
        monitor.overrideConnectivityForTest(available = true, unmetered = false)
        val downloader = ResumableApkDownloader(client, monitor)
        val release = AppReleaseInfo(
            tagName = "v0.2.0",
            versionName = "0.2.0",
            title = "FreeWave 0.2.0",
            changelogMarkdown = "Changelog",
            apkDownloadUrl = "https://github.com/purshottamrakesh/FreeWave/releases/download/v0.2.0/app-release.apk",
            apkSizeBytes = payload.size.toLong(),
            expectedSha256Hex = expectedSha,
        )

        val outDir = tempFolder.newFolder("updates_resume")
        val result = downloader.downloadWithResume(context, release, targetDir = outDir)
        assertTrue(result.isSuccess)
        val downloadedFile = result.getOrThrow()
        assertArrayEquals(payload, downloadedFile.readBytes())
        assertTrue(seenRanges.any { it == "bytes=$firstCutoff-" })
    }

    @Test
    fun resumableApkDownloaderRejectsTamperedSha256AndDeletesCorruptFile() = runBlocking {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val payload = ByteArray(8192) { 0x42 }
        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                Response.Builder()
                    .request(chain.request())
                    .protocol(Protocol.HTTP_1_1)
                    .code(200)
                    .message("OK")
                    .body(payload.toResponseBody("application/vnd.android.package-archive".toMediaType()))
                    .build()
            }
            .build()

        val monitor = NetworkResilienceMonitor(context, client, UnconfiguredYtmStreamProvider())
        monitor.overrideConnectivityForTest(available = true, unmetered = true)
        val downloader = ResumableApkDownloader(client, monitor)
        val badRelease = AppReleaseInfo(
            tagName = "v0.2.0",
            versionName = "0.2.0",
            title = "Tampered",
            changelogMarkdown = "",
            apkDownloadUrl = "https://github.com/purshottamrakesh/FreeWave/releases/download/v0.2.0/bad.apk",
            apkSizeBytes = payload.size.toLong(),
            expectedSha256Hex = "0".repeat(64),
        )
        val outDir = tempFolder.newFolder("updates_bad")
        val res = downloader.downloadWithResume(context, badRelease, targetDir = outDir)
        assertTrue(res.isFailure)
        assertTrue(res.exceptionOrNull() is SecurityException)
        assertEquals(0, outDir.listFiles()?.size ?: 0)
    }

    @Test
    fun appUpdateManagerThrottlesLaunchChecksAndFetchesCompanionSha256() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val prefs = createPrefsRepo(this)
        val apiHits = AtomicInteger(0)
        val expectedDigest = "b".repeat(64)

        val client = OkHttpClient.Builder()
            .addInterceptor { chain ->
                val url = chain.request().url.toString()
                if (url.endsWith("/releases/latest")) {
                    apiHits.incrementAndGet()
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body(
                            """
                            {
                              "tag_name": "v9.9.0",
                              "name": "FreeWave 9.9.0",
                              "draft": false,
                              "body": "Performance release",
                              "assets": [
                                {
                                  "name": "app-release.apk",
                                  "size": 12000000,
                                  "browser_download_url": "https://github.com/purshottamrakesh/FreeWave/releases/download/v9.9.0/app-release.apk"
                                },
                                {
                                  "name": "app-release.apk.sha256",
                                  "size": 85,
                                  "browser_download_url": "https://github.com/purshottamrakesh/FreeWave/releases/download/v9.9.0/app-release.apk.sha256"
                                }
                              ]
                            }
                            """.trimIndent().toResponseBody("application/json".toMediaType()),
                        )
                        .build()
                } else {
                    Response.Builder()
                        .request(chain.request())
                        .protocol(Protocol.HTTP_1_1)
                        .code(200)
                        .message("OK")
                        .body("$expectedDigest  app-release.apk\n".toResponseBody("text/plain".toMediaType()))
                        .build()
                }
            }
            .build()

        val monitor = NetworkResilienceMonitor(context, client, UnconfiguredYtmStreamProvider())
        val manager = AppUpdateManager(context, client, ResumableApkDownloader(client, monitor), prefs)

        val release = manager.checkForUpdates(force = true)
        assertNotNull(release)
        assertEquals("9.9.0", release!!.versionName)
        assertEquals(expectedDigest, release.expectedSha256Hex)
        assertEquals(1, apiHits.get())
        assertEquals(UpdatePhase.UPDATE_AVAILABLE, manager.uiState.value.phase)

        // Immediate non-forced check respects 12h throttle
        manager.checkForUpdates(force = false)
        assertEquals(1, apiHits.get())
    }

    @Test
    fun settingsBackupManagerExportsAndRestoresUserDataWithoutLeakingTokens() = runTest {
        val context = ApplicationProvider.getApplicationContext<Context>()
        val sourceDb = Room.inMemoryDatabaseBuilder(context, FreeWaveDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        val destDb = Room.inMemoryDatabaseBuilder(context, FreeWaveDatabase::class.java)
            .allowMainThreadQueries()
            .build()
        try {
            val sourcePrefs = createPrefsRepo(this, "src_backup.preferences_pb")
            val destPrefs = createPrefsRepo(this, "dst_backup.preferences_pb")

            sourcePrefs.setDefaultMusicSource(DefaultMusicSource.SPOTIFY)
            sourcePrefs.setStreamingQuality(StreamingQuality.HIGH)
            sourcePrefs.setCrossfadeMs(4500)
            sourcePrefs.setPrewarmWifiOnly(true)
            sourcePrefs.setActiveEqPresetId("custom_studio")

            sourceDb.eqPresetDao().upsert(
                EqPresetEntity(
                    id = "custom_studio",
                    name = "Studio Warm",
                    isBuiltIn = false,
                    preAmpDb = -2.0f,
                    bandGainsJson = EqBandCodec.encode(List(15) { if (it < 3) 3f else 0f }),
                    stereoWidth = 1.35f,
                    crossfeedLevel = 0.25f,
                    compressorEnabled = true,
                    spatialProfile = SpatialProfile.CUSTOM,
                ),
            )

            val track1 = TrackEntity(
                id = "ytm:t1",
                source = TrackSource.YTM,
                ytmVideoId = "t1",
                title = "Midnight City",
                artist = "M83",
                durationMs = 243_000L,
                isLiked = true,
            )
            val libSrc = LibraryRepository(sourceDb.trackDao(), sourceDb.playlistDao(), sourceDb.historyDao())
            libSrc.upsertPlaylist(PlaylistEntity(id = "pl_1", name = "Night Drive", source = PlaylistSource.LOCAL))
            libSrc.replacePlaylistTracks("pl_1", listOf(track1))

            val exporter = SettingsBackupManager(
                sourcePrefs,
                sourceDb.eqPresetDao(),
                sourceDb.playlistDao(),
                sourceDb.trackDao(),
                libSrc,
            )
            val backupJson = exporter.exportBackupJson()
            assertFalse(backupJson.contains("sp_dc"))
            assertFalse(backupJson.contains("SAPISID"))

            val libDst = LibraryRepository(destDb.trackDao(), destDb.playlistDao(), destDb.historyDao())
            val importer = SettingsBackupManager(
                destPrefs,
                destDb.eqPresetDao(),
                destDb.playlistDao(),
                destDb.trackDao(),
                libDst,
            )
            val restoreRes = importer.importBackupJson(backupJson)
            assertTrue(restoreRes.isSuccess)
            val summary = restoreRes.getOrThrow()
            assertEquals(1, summary.restoredPresetsCount)
            assertEquals(1, summary.restoredPlaylistsCount)

            val restoredPrefs = destPrefs.preferences.first()
            assertEquals(DefaultMusicSource.SPOTIFY, restoredPrefs.defaultMusicSource)
            assertEquals(StreamingQuality.HIGH, restoredPrefs.streamingQuality)
            assertEquals(4500, restoredPrefs.crossfadeMs)
            assertTrue(restoredPrefs.prewarmWifiOnly)
            assertEquals("custom_studio", restoredPrefs.activeEqPresetId)

            val restoredTracks = destDb.playlistDao().getTracksInPlaylist("pl_1")
            assertEquals(1, restoredTracks.size)
            assertEquals("Midnight City", restoredTracks[0].title)
            assertEquals("Studio Warm", destDb.eqPresetDao().getById("custom_studio")?.name)
        } finally {
            sourceDb.close()
            destDb.close()
        }
    }

    private fun createPrefsRepo(scope: TestScope, fileName: String = "update_prefs_${System.nanoTime()}.preferences_pb") =
        PreferencesRepository(
            PreferenceDataStoreFactory.create(
                scope = TestScope(UnconfinedTestDispatcher(scope.testScheduler)),
                produceFile = { tempFolder.newFile(fileName) },
            ),
        )

    private fun sha256Hex(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }
}
