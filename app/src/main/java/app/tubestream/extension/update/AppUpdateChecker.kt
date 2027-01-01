package app.tubestream.extension.update

import android.content.Context
import android.content.Intent
import android.net.Uri
import android.util.Log
import androidx.core.content.FileProvider
import app.tubestream.nuvio.BuildConfig
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.io.IOException
import java.net.URI
import java.security.MessageDigest
import android.os.Build
import android.provider.Settings
import java.util.Locale
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.regex.Pattern

/**
 * Checks GitHub Releases for newer TubeStream APKs, verifies the downloaded file
 * against the release's companion .sha256 digest, and launches Android's installer
 * through a scoped FileProvider grant.
 */
object AppUpdateChecker {
    private const val TAG = "TubeStreamUpdater"
    private const val REPO_LATEST_URL = "https://api.github.com/repos/Rashedul0103/nuvio-in-youtube-app./releases/latest"
    private const val PREFS_NAME = "tubestream_updater_v1"
    private const val KEY_AUTO_CHECK = "auto_check_updates"
    private const val KEY_LAST_CHECK_MS = "last_check_ms"
    private const val KEY_IGNORED_TAG = "ignored_tag"
    private const val CHECK_INTERVAL_MS = 24L * 60L * 60L * 1000L
    private const val MAX_APK_BYTES = 150L * 1024L * 1024L
    private const val MAX_SHA_BYTES = 16L * 1024L
    private const val MAX_REDIRECTS = 5

    private val ALLOWED_HOSTS = setOf(
        "api.github.com",
        "github.com",
        "objects.githubusercontent.com",
        "release-assets.githubusercontent.com"
    )
    private val BUILD_TAG_PATTERN = Pattern.compile("^build-(\\d+)-([0-9a-fA-F]{6,12})$")
    private val APK_VER_PATTERN = Pattern.compile("v?(\\d+\\.\\d+(?:\\.\\d+)?)")
    private val SHA256_PATTERN = Pattern.compile("([0-9a-fA-F]{64})")

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(45, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    data class UpdateInfo(
        val tagName: String,
        val title: String,
        val versionName: String,
        val buildNumber: Int,
        val shortSha: String,
        val releaseNotes: String,
        val publishedDate: String,
        val apkUrl: String,
        val apkName: String,
        val apkSizeBytes: Long,
        val sha256Url: String,
        val releasePageUrl: String
    ) {
        fun formattedSize(): String {
            if (apkSizeBytes <= 0L) return ""
            val mb = apkSizeBytes / (1024.0 * 1024.0)
            return String.format(Locale.US, "%.1f MB", mb)
        }
    }

    data class CheckResult(
        val ok: Boolean,
        val update: UpdateInfo? = null,
        val message: String = ""
    )

    data class DownloadResult(
        val ok: Boolean,
        val apkFile: File? = null,
        val message: String = ""
    )

    interface ProgressListener {
        fun onProgress(percent: Int, label: String)
    }

    @JvmStatic
    fun currentBuildLabel(): String {
        val parts = mutableListOf("v${BuildConfig.VERSION_NAME}")
        if (BuildConfig.BUILD_NUMBER > 0) parts.add("Build #${BuildConfig.BUILD_NUMBER}")
        if (BuildConfig.GIT_SHORT_SHA.isNotBlank()) parts.add(BuildConfig.GIT_SHORT_SHA)
        return parts.joinToString(" · ")
    }

    @JvmStatic
    fun versionDisplay(): String =
        "v${BuildConfig.VERSION_NAME.substringBefore('-')}"

    @JvmStatic
    fun channelLabel(): String =
        if (BuildConfig.DEBUG) "DEBUG" else "RELEASE"

    @JvmStatic
    fun isDebugBuild(): Boolean = BuildConfig.DEBUG

    @JvmStatic
    fun buildNumberLabel(): String =
        if (BuildConfig.BUILD_NUMBER > 0) "#${BuildConfig.BUILD_NUMBER}" else "#${BuildConfig.VERSION_CODE}"

    @JvmStatic
    fun shortShaLabel(): String =
        BuildConfig.GIT_SHORT_SHA.trim().ifBlank { "local" }

    @JvmStatic
    fun hasRealSha(): Boolean = BuildConfig.GIT_SHORT_SHA.isNotBlank()

    @JvmStatic
    fun copyableBuildInfo(): String =
        "TubeStream ${currentBuildLabel()}"

    @JvmStatic
    fun isAutoCheckEnabled(context: Context): Boolean =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getBoolean(KEY_AUTO_CHECK, true)

    @JvmStatic
    fun setAutoCheckEnabled(context: Context, enabled: Boolean) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putBoolean(KEY_AUTO_CHECK, enabled).apply()
    }

    @JvmStatic
    fun getLastCheckMs(context: Context): Long =
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).getLong(KEY_LAST_CHECK_MS, 0L)

    @JvmStatic
    fun ignoreTag(context: Context, tag: String) {
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE).edit().putString(KEY_IGNORED_TAG, tag).apply()
    }

    @JvmStatic
    fun shouldRunSilentCheck(context: Context): Boolean {
        if (!isAutoCheckEnabled(context)) return false
        return System.currentTimeMillis() - getLastCheckMs(context) >= CHECK_INTERVAL_MS
    }

    @JvmStatic
    fun checkForUpdate(context: Context, includeIgnored: Boolean): CheckResult {
        val prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
        val ignored = if (includeIgnored) "" else prefs.getString(KEY_IGNORED_TAG, "").orEmpty()
        return try {
            val resp = executeWithValidatedRedirects(REPO_LATEST_URL, "application/vnd.github+json")
            resp.use { res ->
                prefs.edit().putLong(KEY_LAST_CHECK_MS, System.currentTimeMillis()).apply()
                if (res.code == 404) return CheckResult(true, null, "No releases published yet.")
                if (res.code == 403 || res.code == 429) {
                    return CheckResult(false, null, "GitHub rate limit reached. Try again later.")
                }
                if (!res.isSuccessful) {
                    return CheckResult(false, null, "Could not check updates (HTTP ${res.code}).")
                }
                val rawBody = res.body?.string().orEmpty()
                val json = JSONObject(rawBody)
                val info = parseRelease(json)
                    ?: return CheckResult(true, null, "Latest release has no APK or checksum yet.")
                if (ignored.isNotEmpty() && ignored == info.tagName) {
                    return CheckResult(true, null, "Up to date (latest ignored).")
                }
                if (isNewer(info)) {
                    CheckResult(true, info, "Update available: ${info.title}")
                } else {
                    CheckResult(true, null, "You're on the latest build (${currentBuildLabel()}).")
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Update check failed", t)
            CheckResult(false, null, "Network error checking for updates.")
        }
    }

    @JvmStatic
    fun downloadAndVerify(context: Context, info: UpdateInfo, listener: ProgressListener?): DownloadResult =
        downloadAndVerify(context, info, listener, null)

    @JvmStatic
    fun downloadAndVerify(
        context: Context,
        info: UpdateInfo,
        listener: ProgressListener?,
        cancelled: AtomicBoolean?
    ): DownloadResult {
        val updatesDir = File(context.cacheDir, "updates").apply { mkdirs() }
        // Clean up older cached APKs before downloading.
        updatesDir.listFiles()?.forEach { f ->
            if (f.isFile && f.name.endsWith(".apk")) runCatching { f.delete() }
        }

        val safeName = info.apkName.replace(Regex("[^A-Za-z0-9._-]"), "_")
            .takeIf { it.endsWith(".apk") && it.length in 5..120 }
            ?: "TubeStream-update.apk"
        val targetFile = File(updatesDir, safeName)
        if (!targetFile.canonicalPath.startsWith(updatesDir.canonicalPath + File.separator)) {
            return DownloadResult(false, null, "Invalid update destination path.")
        }

        return try {
            listener?.onProgress(2, "Fetching checksum…")
            if (cancelled?.get() == true) {
                return DownloadResult(false, null, "Download cancelled.")
            }
            val expectedSha = fetchExpectedSha256(info.sha256Url)
                ?: return DownloadResult(false, null, "Could not read release SHA-256 checksum. Update cancelled for safety.")

            if (cancelled?.get() == true) {
                return DownloadResult(false, null, "Download cancelled.")
            }
            listener?.onProgress(6, "Downloading APK…")
            executeWithValidatedRedirects(info.apkUrl, "application/octet-stream").use { res ->
                if (!res.isSuccessful) {
                    return DownloadResult(false, null, "Download failed (HTTP ${res.code}).")
                }
                val body = res.body ?: return DownloadResult(false, null, "Empty update response.")
                val contentLength = body.contentLength()
                if (contentLength > MAX_APK_BYTES) {
                    return DownloadResult(false, null, "APK exceeds safe download size limit.")
                }
                val total = if (contentLength > 0L) contentLength else info.apkSizeBytes
                var copied = 0L
                var lastPct = -1
                body.byteStream().use { input ->
                    FileOutputStream(targetFile).use { output ->
                        val buf = ByteArray(16 * 1024)
                        while (true) {
                            if (cancelled?.get() == true) {
                                runCatching { targetFile.delete() }
                                return DownloadResult(false, null, "Download cancelled.")
                            }
                            val n = input.read(buf)
                            if (n < 0) break
                            copied += n
                            if (copied > MAX_APK_BYTES) {
                                runCatching { targetFile.delete() }
                                return DownloadResult(false, null, "APK exceeds safe download size limit.")
                            }
                            output.write(buf, 0, n)
                            if (total > 0L) {
                                val pct = ((copied * 88L) / total).toInt().coerceIn(0, 88) + 6
                                if (pct != lastPct) {
                                    lastPct = pct
                                    listener?.onProgress(pct, "Downloading ${pct}%")
                                }
                            }
                        }
                        output.flush()
                    }
                }
            }

            listener?.onProgress(96, "Verifying SHA-256…")
            val actualSha = computeSha256(targetFile)
            if (!actualSha.equals(expectedSha, ignoreCase = true)) {
                runCatching { targetFile.delete() }
                return DownloadResult(false, null, "Checksum mismatch — downloaded file was discarded.")
            }

            listener?.onProgress(100, "Verified. Ready to install.")
            DownloadResult(true, targetFile, "Update verified.")
        } catch (t: Throwable) {
            Log.w(TAG, "Update download failed", t)
            runCatching { targetFile.delete() }
            DownloadResult(false, null, "Could not download update. Check your connection.")
        }
    }

    @JvmStatic
    fun canInstallPackages(context: Context): Boolean {
        return if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            runCatching { context.packageManager.canRequestPackageInstalls() }.getOrDefault(false)
        } else {
            true
        }
    }

    @JvmStatic
    fun openInstallPermissionSettings(context: Context): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
                val intent = Intent(Settings.ACTION_MANAGE_UNKNOWN_APP_SOURCES).apply {
                    data = Uri.parse("package:${context.packageName}")
                    addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                }
                context.startActivity(intent)
                true
            } else {
                false
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Could not open install unknown apps settings", t)
            false
        }
    }

    @JvmStatic
    fun launchInstaller(context: Context, apkFile: File): Boolean {
        return try {
            val uri: Uri = FileProvider.getUriForFile(context, "${context.packageName}.fileprovider", apkFile)
            val intent = Intent(Intent.ACTION_VIEW).apply {
                setDataAndType(uri, "application/vnd.android.package-archive")
                addFlags(Intent.FLAG_ACTIVITY_NEW_TASK or Intent.FLAG_GRANT_READ_URI_PERMISSION)
            }
            context.startActivity(intent)
            true
        } catch (t: Throwable) {
            Log.w(TAG, "Could not launch package installer", t)
            false
        }
    }

    private fun parseRelease(json: JSONObject): UpdateInfo? {
        val tag = json.optString("tag_name", "").trim()
        val title = json.optString("name", tag).ifBlank { tag }
        val body = json.optString("body", "").trim().take(1200)
        val published = json.optString("published_at", "").take(10)
        val pageUrl = validateGitHubHttps(json.optString("html_url", "")) ?: "https://github.com/Rashedul0103/nuvio-in-youtube-app./releases"
        val assets = json.optJSONArray("assets") ?: JSONArray()

        var apkUrl: String? = null
        var apkName = ""
        var apkSize = 0L
        var shaUrl: String? = null

        for (i in 0 until assets.length()) {
            val a = assets.optJSONObject(i) ?: continue
            val name = a.optString("name", "")
            val url = validateGitHubHttps(a.optString("browser_download_url", "")) ?: continue
            if (name.endsWith(".apk", ignoreCase = true)) {
                if (apkUrl == null || name.startsWith("TubeStream", ignoreCase = true)) {
                    apkUrl = url
                    apkName = name
                    apkSize = a.optLong("size", 0L)
                }
            } else if (name.endsWith(".apk.sha256", ignoreCase = true) || name.endsWith(".sha256", ignoreCase = true)) {
                if (shaUrl == null || name.startsWith("TubeStream", ignoreCase = true)) {
                    shaUrl = url
                }
            }
        }
        if (apkUrl == null || shaUrl == null) return null

        var buildNum = 0
        var shortSha = ""
        val tagMatcher = BUILD_TAG_PATTERN.matcher(tag)
        if (tagMatcher.matches()) {
            buildNum = tagMatcher.group(1)?.toIntOrNull() ?: 0
            shortSha = tagMatcher.group(2)?.lowercase(Locale.US).orEmpty()
        }

        val verMatcher = APK_VER_PATTERN.matcher("$apkName $tag $title")
        val versionName = if (verMatcher.find()) verMatcher.group(1).orEmpty() else ""

        return UpdateInfo(
            tagName = tag,
            title = title,
            versionName = versionName,
            buildNumber = buildNum,
            shortSha = shortSha,
            releaseNotes = body,
            publishedDate = published,
            apkUrl = apkUrl,
            apkName = apkName,
            apkSizeBytes = apkSize,
            sha256Url = shaUrl,
            releasePageUrl = pageUrl
        )
    }

    private fun isNewer(info: UpdateInfo): Boolean {
        val localSha = BuildConfig.GIT_SHORT_SHA.trim().lowercase(Locale.US)
        if (localSha.isNotEmpty() && info.shortSha.isNotEmpty() && info.shortSha == localSha) {
            return false
        }
        if (info.versionName.isNotEmpty()) {
            val cmp = compareSemver(info.versionName, BuildConfig.VERSION_NAME)
            if (cmp > 0) return true
            if (cmp < 0) return false
        }
        if (info.buildNumber > 0 && BuildConfig.BUILD_NUMBER > 0) {
            return info.buildNumber > BuildConfig.BUILD_NUMBER
        }
        return info.shortSha.isNotEmpty() && info.shortSha != localSha
    }

    private fun compareSemver(a: String, b: String): Int {
        // Drop suffixes such as "-debug", or the last number would read as 0
        val ap = a.substringBefore('-').split(".").map { it.toIntOrNull() ?: 0 }
        val bp = b.substringBefore('-').split(".").map { it.toIntOrNull() ?: 0 }
        val max = maxOf(ap.size, bp.size)
        for (i in 0 until max) {
            val av = ap.getOrElse(i) { 0 }
            val bv = bp.getOrElse(i) { 0 }
            if (av != bv) return av.compareTo(bv)
        }
        return 0
    }

    private fun fetchExpectedSha256(url: String): String? {
        executeWithValidatedRedirects(url, "text/plain").use { res ->
            if (!res.isSuccessful) return null
            val bytes = res.body?.bytes() ?: return null
            if (bytes.size > MAX_SHA_BYTES) return null
            val text = String(bytes, Charsets.UTF_8)
            val m = SHA256_PATTERN.matcher(text)
            return if (m.find()) m.group(1)?.lowercase(Locale.US) else null
        }
    }

    private fun computeSha256(file: File): String {
        val digest = MessageDigest.getInstance("SHA-256")
        FileInputStream(file).use { input ->
            val buf = ByteArray(16 * 1024)
            while (true) {
                val n = input.read(buf)
                if (n < 0) break
                digest.update(buf, 0, n)
            }
        }
        return digest.digest().joinToString("") { String.format(Locale.US, "%02x", it) }
    }

    private fun validateGitHubHttps(raw: String?): String? {
        val candidate = raw?.trim().orEmpty()
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
        val host = uri.host?.lowercase(Locale.US).orEmpty()
        return if (scheme == "https" && host in ALLOWED_HOSTS) uri.toASCIIString() else null
    }

    private fun executeWithValidatedRedirects(startUrl: String, accept: String): Response {
        var current = validateGitHubHttps(startUrl) ?: throw IOException("Untrusted update host.")
        repeat(MAX_REDIRECTS + 1) {
            val req = Request.Builder()
                .url(current)
                .header("Accept", accept)
                .header("User-Agent", "TubeStream/${BuildConfig.VERSION_NAME}")
                .get()
                .build()
            val res = http.newCall(req).execute()
            if (res.code in 300..399) {
                val location = res.header("Location").orEmpty()
                res.close()
                val next = runCatching { URI(current).resolve(location).toASCIIString() }.getOrNull()
                current = validateGitHubHttps(next) ?: throw IOException("Untrusted redirect host.")
            } else {
                return res
            }
        }
        throw IOException("Too many redirects while fetching update.")
    }
}
