package com.freewave.app.update

import com.freewave.app.data.remote.ytm.InnerTubeParsers
import kotlinx.serialization.json.JsonArray
import kotlinx.serialization.json.JsonObject
import kotlinx.serialization.json.JsonPrimitive
import kotlinx.serialization.json.booleanOrNull
import kotlinx.serialization.json.contentOrNull
import kotlinx.serialization.json.longOrNull
import java.io.File
import java.security.MessageDigest

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val title: String,
    val changelogMarkdown: String,
    val apkDownloadUrl: String,
    val apkSizeBytes: Long,
    val expectedSha256Hex: String? = null,
    val sha256AssetUrl: String? = null,
    val htmlUrl: String = "",
    val publishedAt: String = "",
)

enum class UpdatePhase {
    UP_TO_DATE,
    CHECKING,
    UPDATE_AVAILABLE,
    DOWNLOADING,
    PAUSED_WAITING_NETWORK,
    VERIFYING,
    READY_TO_INSTALL,
    INSTALLING,
    ERROR,
}

data class AppUpdateUiState(
    val phase: UpdatePhase = UpdatePhase.UP_TO_DATE,
    val currentVersionName: String = "0.1.0",
    val availableRelease: AppReleaseInfo? = null,
    val downloadedApkPath: String? = null,
    val downloadedBytes: Long = 0L,
    val totalBytes: Long = -1L,
    val progressFraction: Float = 0f,
    val speedBytesPerSec: Long = 0L,
    val errorMessage: String? = null,
    val statusMessage: String? = null,
    val lastCheckedAtMs: Long = 0L,
    val autoCheckEnabled: Boolean = true,
) {
    val hasAvailableUpdate: Boolean
        get() = availableRelease != null &&
            phase != UpdatePhase.UP_TO_DATE
}

object GitHubReleaseParser {
    private val SEMVER_REGEX = Regex("""(\d+(?:\.\d+)*)(?:-([0-9A-Za-z.-]+))?""")
    private val BODY_SHA256_REGEX = Regex("""sha-?256[:=\s`]+([0-9a-fA-F]{64})""", RegexOption.IGNORE_CASE)
    private val RAW_SHA256_REGEX = Regex("""\b([0-9a-fA-F]{64})\b""")

    fun normalizeVersion(tagOrVersion: String): String =
        tagOrVersion.trim().removePrefix("v").removePrefix("V")

    /**
     * Returns > 0 if [candidate] is newer than [current], 0 if equal, < 0 if older.
     */
    fun compareSemVer(candidate: String, current: String): Int {
        val candMatch = SEMVER_REGEX.find(normalizeVersion(candidate)) ?: return 0
        val currMatch = SEMVER_REGEX.find(normalizeVersion(current)) ?: return 0

        val candParts = candMatch.groupValues[1].split('.').map { it.toIntOrNull() ?: 0 }
        val currParts = currMatch.groupValues[1].split('.').map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(candParts.size, currParts.size)
        for (i in 0 until maxLen) {
            val c = candParts.getOrElse(i) { 0 }
            val r = currParts.getOrElse(i) { 0 }
            if (c != r) return c.compareTo(r)
        }

        val candPre = candMatch.groupValues[2]
        val currPre = currMatch.groupValues[2]
        return when {
            candPre.isEmpty() && currPre.isEmpty() -> 0
            candPre.isEmpty() -> 1
            currPre.isEmpty() -> -1
            else -> candPre.compareTo(currPre, ignoreCase = true)
        }
    }

    fun parseLatestRelease(rawJson: String, currentVersion: String): AppReleaseInfo? {
        val root = runCatching {
            InnerTubeParsers.json.parseToJsonElement(rawJson) as? JsonObject
        }.getOrNull() ?: return null

        val isDraft = (root["draft"] as? JsonPrimitive)?.booleanOrNull == true
        if (isDraft) return null

        val tagName = (root["tag_name"] as? JsonPrimitive)?.contentOrNull?.trim().orEmpty()
        if (tagName.isBlank()) return null

        val cleanVersion = normalizeVersion(tagName)
        if (compareSemVer(cleanVersion, currentVersion) <= 0) {
            return null
        }

        val assets = (root["assets"] as? JsonArray).orEmpty().mapNotNull { it as? JsonObject }
        val apkAsset = assets
            .filter { obj ->
                val name = (obj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                val url = (obj["browser_download_url"] as? JsonPrimitive)?.contentOrNull.orEmpty()
                name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://", ignoreCase = true)
            }
            .sortedByDescending { obj ->
                val name = (obj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty().lowercase()
                when {
                    name.contains("release") -> 2
                    name.contains("universal") -> 1
                    else -> 0
                }
            }
            .firstOrNull()
            ?: return null

        val apkUrl = (apkAsset["browser_download_url"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val apkSize = (apkAsset["size"] as? JsonPrimitive)?.longOrNull ?: -1L
        val apkName = (apkAsset["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()

        val shaAsset = assets.firstOrNull { obj ->
            val name = (obj["name"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            val url = (obj["browser_download_url"] as? JsonPrimitive)?.contentOrNull.orEmpty()
            url.startsWith("https://", ignoreCase = true) && (
                name.equals("$apkName.sha256", ignoreCase = true) ||
                    name.endsWith(".sha256", ignoreCase = true)
                )
        }
        val shaAssetUrl = (shaAsset?.get("browser_download_url") as? JsonPrimitive)?.contentOrNull

        val bodyText = (root["body"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val digestField = (apkAsset["digest"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val expectedSha256 = digestField
            .takeIf { it.startsWith("sha256:", ignoreCase = true) }
            ?.removePrefix("sha256:")
            ?.lowercase()
            ?.takeIf { it.length == 64 && it.all { c -> c in '0'..'9' || c in 'a'..'f' } }
            ?: BODY_SHA256_REGEX.find(bodyText)?.groupValues?.getOrNull(1)?.lowercase()

        val releaseTitle = (root["name"] as? JsonPrimitive)?.contentOrNull?.takeIf { it.isNotBlank() }
            ?: "FreeWave $cleanVersion"
        val htmlUrl = (root["html_url"] as? JsonPrimitive)?.contentOrNull.orEmpty()
        val publishedAt = (root["published_at"] as? JsonPrimitive)?.contentOrNull.orEmpty()

        return AppReleaseInfo(
            tagName = tagName,
            versionName = cleanVersion,
            title = releaseTitle,
            changelogMarkdown = bodyText.ifBlank { "Bug fixes, stability improvements, and latest audio updates." },
            apkDownloadUrl = apkUrl,
            apkSizeBytes = apkSize,
            expectedSha256Hex = expectedSha256,
            sha256AssetUrl = shaAssetUrl,
            htmlUrl = htmlUrl,
            publishedAt = publishedAt,
        )
    }

    fun parseSha256ChecksumText(raw: String): String? =
        RAW_SHA256_REGEX.find(raw)?.groupValues?.getOrNull(1)?.lowercase()

    fun computeFileSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        val buffer = ByteArray(32 * 1024)
        file.inputStream().use { input ->
            while (true) {
                val read = input.read(buffer)
                if (read <= 0) break
                digest.update(buffer, 0, read)
            }
        }
        return digest.digest().joinToString("") { "%02x".format(it) }
    }

    fun verifyFileSha256(file: File, expectedHex: String): Boolean {
        if (!file.exists() || !file.isFile) return false
        val normalizedExpected = expectedHex.trim().lowercase()
        if (normalizedExpected.length != 64) return false
        val actual = computeFileSha256(file)
        return MessageDigest.isEqual(
            actual.toByteArray(Charsets.US_ASCII),
            normalizedExpected.toByteArray(Charsets.US_ASCII),
        )
    }
}
