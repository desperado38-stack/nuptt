package com.nuptt.app.data

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.provider.Settings
import androidx.core.content.FileProvider
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import java.io.File
import java.io.FileOutputStream

data class AppReleaseInfo(
    val tagName: String,
    val versionName: String,
    val apkUrl: String,
    val apkFileName: String
)

/**
 * Checks GitHub Releases for the newest semantic `v*` tag containing an `.apk` asset,
 * downloads it with progress reporting, and hands it to Android's package installer.
 */
object AppUpdateManager {

    private const val RELEASES_API_URL =
        "https://api.github.com/repos/desperado38-stack/nuptt/releases?per_page=15"

    private val SEMVER_TAG_REGEX = Regex("""^v?(\d+(?:\.\d+)*)$""", RegexOption.IGNORE_CASE)

    fun compareVersions(v1: String, v2: String): Int {
        val p1 = v1.trim().removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
        val p2 = v2.trim().removePrefix("v").removePrefix("V").split(".").map { it.toIntOrNull() ?: 0 }
        val maxLen = maxOf(p1.size, p2.size)
        for (i in 0 until maxLen) {
            val a = p1.getOrElse(i) { 0 }
            val b = p2.getOrElse(i) { 0 }
            if (a != b) return a.compareTo(b)
        }
        return 0
    }

    fun isNewerVersion(currentVersion: String, candidateVersion: String): Boolean {
        return compareVersions(candidateVersion, currentVersion) > 0
    }

    /**
     * Parses a GitHub Releases JSON array and returns the highest semantic `v*` release
     * that is neither draft nor prerelease and attaches an `.apk` asset.
     */
    fun findLatestApkRelease(releasesJson: String): AppReleaseInfo? {
        val arr = runCatching { JSONArray(releasesJson) }.getOrNull() ?: return null
        var best: AppReleaseInfo? = null

        for (i in 0 until arr.length()) {
            val obj = arr.optJSONObject(i) ?: continue
            if (obj.optBoolean("draft", false) || obj.optBoolean("prerelease", false)) continue

            val tagName = obj.optString("tag_name", "").trim()
            val match = SEMVER_TAG_REGEX.matchEntire(tagName) ?: continue
            val versionName = match.groupValues[1]

            val assets = obj.optJSONArray("assets") ?: continue
            var apkUrl: String? = null
            var apkFileName: String? = null
            for (j in 0 until assets.length()) {
                val asset = assets.optJSONObject(j) ?: continue
                val name = asset.optString("name", "").trim()
                val url = asset.optString("browser_download_url", "").trim()
                if (name.endsWith(".apk", ignoreCase = true) && url.startsWith("https://")) {
                    apkUrl = url
                    apkFileName = name
                    break
                }
            }
            if (apkUrl == null || apkFileName == null) continue

            if (best == null || compareVersions(versionName, best.versionName) > 0) {
                best = AppReleaseInfo(
                    tagName = tagName,
                    versionName = versionName,
                    apkUrl = apkUrl,
                    apkFileName = apkFileName
                )
            }
        }
        return best
    }

    suspend fun fetchLatestUpdate(
        httpClient: OkHttpClient,
        currentVersion: String
    ): Result<AppReleaseInfo?> = withContext(Dispatchers.IO) {
        runCatching {
            val req = Request.Builder()
                .url(RELEASES_API_URL)
                .header("Accept", "application/vnd.github+json")
                .header("User-Agent", "NuPTT-Android/$currentVersion")
                .build()
            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("檢查更新失敗（HTTP ${resp.code}）")
                }
                val body = resp.body?.string().orEmpty()
                val latest = findLatestApkRelease(body)
                if (latest != null && isNewerVersion(currentVersion, latest.versionName)) {
                    latest
                } else {
                    null
                }
            }
        }
    }

    suspend fun downloadApk(
        context: Context,
        httpClient: OkHttpClient,
        release: AppReleaseInfo,
        onProgress: (Int) -> Unit
    ): Result<File> = withContext(Dispatchers.IO) {
        runCatching {
            val updateDir = File(context.cacheDir, "updates").apply { mkdirs() }
            val safeName = release.apkFileName.replace(Regex("[^a-zA-Z0-9._-]"), "_")
            val targetFile = File(updateDir, safeName)
            val tempFile = File(updateDir, "$safeName.part")

            // Clean old cached APKs to avoid wasting space
            updateDir.listFiles()?.forEach { file ->
                if (file.absolutePath != tempFile.absolutePath) {
                    file.delete()
                }
            }

            val req = Request.Builder()
                .url(release.apkUrl)
                .header("User-Agent", "NuPTT-Android")
                .build()

            httpClient.newCall(req).execute().use { resp ->
                if (!resp.isSuccessful) {
                    error("下載失敗（HTTP ${resp.code}）")
                }
                val body = resp.body ?: error("下載內容為空")
                val totalBytes = body.contentLength()
                var downloaded = 0L
                var lastPct = -1

                body.byteStream().use { input ->
                    FileOutputStream(tempFile).use { output ->
                        val buffer = ByteArray(16 * 1024)
                        while (true) {
                            val read = input.read(buffer)
                            if (read <= 0) break
                            output.write(buffer, 0, read)
                            downloaded += read
                            if (totalBytes > 0L) {
                                val pct = ((downloaded * 100L) / totalBytes).toInt().coerceIn(0, 100)
                                if (pct != lastPct) {
                                    lastPct = pct
                                    onProgress(pct)
                                }
                            }
                        }
                        output.flush()
                    }
                }
            }

            if (targetFile.exists()) targetFile.delete()
            if (!tempFile.renameTo(targetFile)) {
                error("儲存更新檔失敗")
            }
            onProgress(100)
            targetFile
        }
    }

    /**
     * Launches Android's system package installer for [apkFile].
     * Returns `false` if the user still needs to grant "Install unknown apps" permission
     * (and opens the system settings page for them).
     */
    fun installApk(context: Context, apkFile: File): Boolean {
        if (!context.packageManager.canRequestPackageInstalls()) {
            val settingsIntent = Intent(
                Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES,
                Uri.parse("package:${context.packageName}")
            ).addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            context.startActivity(settingsIntent)
            return false
        }

        val uri = FileProvider.getUriForFile(
            context,
            "${context.packageName}.fileprovider",
            apkFile
        )
        val installIntent = Intent(Intent.ACTION_VIEW).apply {
            setDataAndType(uri, "application/vnd.android.package-archive")
            addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
            addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION)
        }
        context.startActivity(installIntent)
        return true
    }
}
