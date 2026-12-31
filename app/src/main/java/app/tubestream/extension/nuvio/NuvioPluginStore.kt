package app.tubestream.extension.nuvio

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.Response
import org.json.JSONArray
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.File
import java.io.IOException
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.TimeUnit

/**
 * Private on-device store for Nuvio Local Plugin repositories, scraper descriptors,
 * per-scraper enable/disable toggles, cached JS scripts, and third-party consent.
 *
 * Security guarantees:
 * - Strict HTTPS-only fetching for manifests, scripts, and redirects.
 * - Rejects credentials in URLs, local file/content schemes, and path traversal.
 * - Hard size caps on manifests (512 KB) and scripts (1 MB).
 * - Scripts stored in app-private filesDir under SHA-256 hex filenames (never in backups).
 */
class NuvioPluginStore private constructor(context: Context) {

    data class RepoOperationResult(
        val ok: Boolean,
        val repo: NuvioRepo? = null,
        val message: String = "",
        val scriptsCached: Int = 0,
        val scriptsFailed: Int = 0
    )

    private val appContext: Context = context.applicationContext
    private val prefs: SharedPreferences =
        appContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val scriptsDir: File = File(appContext.filesDir, SCRIPTS_DIR_NAME).apply { mkdirs() }
    private val stateLock = Any()

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(12, TimeUnit.SECONDS)
        .readTimeout(20, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    fun hasUserConsent(): Boolean = prefs.getBoolean(KEY_CONSENT, false)

    fun setUserConsent(accepted: Boolean) {
        prefs.edit().putBoolean(KEY_CONSENT, accepted).apply()
    }

    fun getRepos(): List<NuvioRepo> {
        synchronized(stateLock) {
            return loadReposInternal()
        }
    }

    fun getManifestUrls(): List<String> = getRepos().map { it.manifestUrl }

    @JvmOverloads
    fun getEnabledScrapers(mediaType: String? = null): List<NuvioScraper> {
        if (!isPluginsEnabled()) return emptyList()
        val repos = getRepos()
        val out = ArrayList<NuvioScraper>()
        for (repo in repos) {
            if (!repo.enabled) continue
            for (scraper in repo.scrapers) {
                if (!scraper.enabled) continue
                if (mediaType.isNullOrBlank() || scraper.supportsType(mediaType)) {
                    out.add(scraper)
                }
            }
        }
        return out
    }

    /**
     * Fetches a remote Nuvio manifest.json over HTTPS, parses its scrapers, and caches
     * each scraper's JS script into app-private storage.
     *
     * Existing repo/scraper enable toggles are preserved when refreshing the same URL.
     */
    @JvmOverloads
    @Synchronized
    fun fetchAndInstallRepo(rawManifestUrl: String, automatic: Boolean = false): RepoOperationResult {
        val manifestUrl = validateRemoteHttpsUrl(rawManifestUrl)
            ?: return RepoOperationResult(
                ok = false,
                message = "Invalid manifest URL. Use a valid https:// URL."
            )

        val existingRepo = getRepos().firstOrNull { it.manifestUrl == manifestUrl }
        val existingEnabledById = existingRepo?.scrapers?.associate { it.id to it.enabled }.orEmpty()
        val existingById = existingRepo?.scrapers?.associateBy { it.id }.orEmpty()

        val manifestText = try {
            fetchTextWithCaps(manifestUrl, MAX_MANIFEST_BYTES, "application/json, text/plain")
        } catch (t: Throwable) {
            Log.w(TAG, "Failed fetching Nuvio manifest: $manifestUrl", t)
            return RepoOperationResult(
                ok = false,
                message = t.message ?: "Could not download plugin manifest."
            )
        }

        val parsedJson = runCatching { JSONObject(manifestText) }.getOrNull()
            ?: return RepoOperationResult(
                ok = false,
                message = "Manifest is not valid JSON."
            )

        val repoName = parsedJson.optString("name", "").trim()
            .ifBlank { deriveNameFromUrl(manifestUrl) }
            .take(80)
        val repoVersion = parsedJson.optString("version", "").trim().take(32)
        val repoAuthor = parsedJson.optString("author", "").trim().take(64)
        val scrapersArr = parsedJson.optJSONArray("scrapers")
            ?: return RepoOperationResult(
                ok = false,
                message = "Manifest has no \"scrapers\" list."
            )

        if (scrapersArr.length() == 0) {
            return RepoOperationResult(
                ok = false,
                message = "Manifest contains zero scrapers."
            )
        }

        val now = System.currentTimeMillis()
        val count = scrapersArr.length().coerceAtMost(MAX_SCRAPERS_PER_REPO)
        val newScrapers = ArrayList<NuvioScraper>(count)
        var cachedCount = 0
        var failedCount = 0

        for (i in 0 until count) {
            val sObj = scrapersArr.optJSONObject(i) ?: continue
            val id = sObj.optString("id", "").trim().take(80)
            if (id.isEmpty()) continue
            val name = sObj.optString("name", id).trim().ifBlank { id }.take(80)
            val description = sObj.optString("description", "").trim().take(240)
            val version = sObj.optString("version", "").trim().take(32)
            val author = sObj.optString("author", repoAuthor).trim().take(64)
            val filename = sObj.optString("filename", "").trim()
            val supportedTypes = parseStringList(sObj.optJSONArray("supportedTypes"))
            val formats = parseStringList(sObj.optJSONArray("formats"))
            val contentLanguage = parseStringList(sObj.optJSONArray("contentLanguage"))
            val logoUrl = validateRemoteHttpsUrl(sObj.optString("logo", "")).orEmpty()
            // A scraper that appears during an automatic update stays off until the user turns it on
            val defaultEnabled = !automatic && sObj.optBoolean("enabled", true)
            val effectiveEnabled = existingEnabledById[id] ?: defaultEnabled

            val prev = existingById[id]
            val resolvedUrl = resolveScriptUrl(manifestUrl, filename)
            if (resolvedUrl == null) {
                failedCount++
                newScrapers.add(
                    NuvioScraper(
                        id = id,
                        repoUrl = manifestUrl,
                        name = name,
                        description = description,
                        version = version,
                        author = author,
                        supportedTypes = supportedTypes,
                        filename = filename,
                        resolvedScriptUrl = "",
                        enabled = effectiveEnabled,
                        formats = formats,
                        logo = logoUrl,
                        contentLanguage = contentLanguage,
                        cachedAtMs = prev?.cachedAtMs ?: 0L,
                        scriptSha256 = prev?.scriptSha256.orEmpty(),
                        hasCachedScript = hasScriptFile(manifestUrl, id),
                        lastError = "Invalid or insecure script path."
                    )
                )
                continue
            }

            var scriptSha = prev?.scriptSha256.orEmpty()
            var cachedAt = prev?.cachedAtMs ?: 0L
            var hasCached = hasScriptFile(manifestUrl, id)
            var lastErr = ""

            try {
                val scriptText = fetchTextWithCaps(
                    resolvedUrl,
                    MAX_SCRIPT_BYTES,
                    "application/javascript, text/javascript, text/plain"
                )
                if (scriptText.isBlank()) {
                    throw IOException("Downloaded script is empty.")
                }
                val bytes = scriptText.toByteArray(StandardCharsets.UTF_8)
                scriptSha = sha256Hex(bytes)
                writeScriptBytes(manifestUrl, id, bytes)
                cachedAt = now
                hasCached = true
                cachedCount++
            } catch (t: Throwable) {
                failedCount++
                lastErr = (t.message ?: "Failed to cache script.").take(160)
                Log.w(TAG, "Failed caching scraper script $id from $resolvedUrl", t)
            }

            newScrapers.add(
                NuvioScraper(
                    id = id,
                    repoUrl = manifestUrl,
                    name = name,
                    description = description,
                    version = version,
                    author = author,
                    supportedTypes = supportedTypes,
                    filename = filename,
                    resolvedScriptUrl = resolvedUrl,
                    enabled = effectiveEnabled,
                    formats = formats,
                    logo = logoUrl,
                    contentLanguage = contentLanguage,
                    cachedAtMs = cachedAt,
                    scriptSha256 = scriptSha,
                    hasCachedScript = hasCached,
                    lastError = lastErr
                )
            )
        }

        if (newScrapers.isEmpty()) {
            return RepoOperationResult(
                ok = false,
                message = "Manifest did not contain any valid scrapers."
            )
        }

        // Remove orphaned scripts belonging to scrapers dropped from this repo.
        val activeIds = newScrapers.map { it.id }.toSet()
        existingById.keys.filter { it !in activeIds }.forEach { droppedId ->
            deleteScriptFile(manifestUrl, droppedId)
        }

        val updatedRepo = NuvioRepo(
            manifestUrl = manifestUrl,
            name = repoName,
            version = repoVersion,
            author = repoAuthor,
            enabled = existingRepo?.enabled ?: true,
            lastUpdatedMs = now,
            lastError = if (failedCount > 0 && cachedCount == 0) {
                "Could not download plugin scripts."
            } else {
                ""
            },
            scrapers = newScrapers
        )

        synchronized(stateLock) {
            val current = loadReposInternal().toMutableList()
            val idx = current.indexOfFirst { it.manifestUrl == manifestUrl }
            if (idx >= 0) {
                // Keep switches the user flipped while the download was running
                val live = current[idx]
                val liveEnabled = live.scrapers.associate { it.id to it.enabled }
                current[idx] = updatedRepo.copy(
                    enabled = live.enabled,
                    scrapers = updatedRepo.scrapers.map { it.copy(enabled = liveEnabled[it.id] ?: it.enabled) }
                )
            } else if (existingRepo != null) {
                newScrapers.forEach { deleteScriptFile(manifestUrl, it.id) }
                return RepoOperationResult(ok = false, message = "Repository was removed.")
            } else {
                current.add(updatedRepo)
            }
            saveReposInternal(current)
        }

        val msg = if (failedCount == 0) {
            "Installed ${updatedRepo.name} ($cachedCount scraper${if (cachedCount == 1) "" else "s"} cached)."
        } else {
            "Installed ${updatedRepo.name}: $cachedCount cached, $failedCount failed."
        }
        return RepoOperationResult(
            ok = true,
            repo = updatedRepo,
            message = msg,
            scriptsCached = cachedCount,
            scriptsFailed = failedCount
        )
    }

    fun refreshRepo(manifestUrl: String): RepoOperationResult = fetchAndInstallRepo(manifestUrl)

    fun isPluginsEnabled(): Boolean = prefs.getBoolean(KEY_ENABLED, true)

    fun setPluginsEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_ENABLED, enabled).apply()
    }

    fun isGroupByRepo(): Boolean = prefs.getBoolean(KEY_GROUP_BY_REPO, false)

    fun setGroupByRepo(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_GROUP_BY_REPO, enabled).apply()
    }

    /**
     * The switch on a provider row. Turning one on inside a switched-off repo turns the repo
     * on with only that provider, so its siblings don't come back unasked.
     */
    fun setProviderEnabled(manifestUrl: String, scraperId: String, enabled: Boolean) {
        val repo = getRepos().firstOrNull { it.manifestUrl == manifestUrl } ?: return
        if (enabled && !repo.enabled) {
            repo.scrapers.filter { it.id != scraperId }.forEach { setScraperEnabled(manifestUrl, it.id, false) }
            setRepoEnabled(manifestUrl, true)
        }
        setScraperEnabled(manifestUrl, scraperId, enabled)
    }

    fun isAutoUpdateEnabled(): Boolean = prefs.getBoolean(KEY_AUTO_UPDATE, true)

    fun setAutoUpdateEnabled(enabled: Boolean) {
        prefs.edit().putBoolean(KEY_AUTO_UPDATE, enabled).apply()
    }

    /**
     * Refreshes, in the background, repos last updated more than a day ago. Repos restored from
     * a backup and never downloaded here (lastUpdatedMs = 0) wait for a manual refresh.
     */
    fun refreshStaleReposInBackground() {
        if (!hasUserConsent() || !isAutoUpdateEnabled()) return
        val now = System.currentTimeMillis()
        if (now - prefs.getLong(KEY_AUTO_ATTEMPT, 0L) < AUTO_RETRY_MS) return
        val stale = getRepos().filter {
            it.enabled && it.lastUpdatedMs > 0L && now - it.lastUpdatedMs > AUTO_UPDATE_AGE_MS
        }
        if (stale.isEmpty()) return
        prefs.edit().putLong(KEY_AUTO_ATTEMPT, now).apply()
        Thread({
            stale.forEach { repo ->
                runCatching { fetchAndInstallRepo(repo.manifestUrl, automatic = true) }
                    .onFailure { Log.w(TAG, "Automatic plugin update failed", it) }
            }
        }, "NuvioPluginUpdate").start()
    }

    fun refreshAllRepos(): List<RepoOperationResult> {
        val urls = getManifestUrls()
        return urls.map { refreshRepo(it) }
    }

    fun setRepoEnabled(manifestUrl: String, enabled: Boolean) {
        synchronized(stateLock) {
            val list = loadReposInternal().map { repo ->
                if (repo.manifestUrl == manifestUrl) repo.copy(enabled = enabled) else repo
            }
            saveReposInternal(list)
        }
    }

    fun setScraperEnabled(manifestUrl: String, scraperId: String, enabled: Boolean) {
        synchronized(stateLock) {
            val list = loadReposInternal().map { repo ->
                if (repo.manifestUrl != manifestUrl) {
                    repo
                } else {
                    repo.copy(
                        scrapers = repo.scrapers.map { scraper ->
                            if (scraper.id == scraperId) scraper.copy(enabled = enabled) else scraper
                        }
                    )
                }
            }
            saveReposInternal(list)
        }
    }

    fun removeRepo(manifestUrl: String) {
        val removedScrapers = synchronized(stateLock) {
            val current = loadReposInternal()
            val target = current.firstOrNull { it.manifestUrl == manifestUrl }
            val filtered = current.filterNot { it.manifestUrl == manifestUrl }
            saveReposInternal(filtered)
            target?.scrapers.orEmpty()
        }
        removedScrapers.forEach { deleteScriptFile(manifestUrl, it.id) }
    }

    fun getCachedScript(repoUrl: String, scraperId: String): String? {
        val file = scriptFile(repoUrl, scraperId)
        if (!file.isFile || file.length() > MAX_SCRIPT_BYTES) return null
        return runCatching {
            file.readText(StandardCharsets.UTF_8)
        }.onFailure {
            Log.w(TAG, "Failed reading cached script $scraperId", it)
        }.getOrNull()
    }

    /**
     * Computes a compact fingerprint representing the currently enabled scraper set + script hashes.
     * Used by [NuvioStreamCache.buildKey] so cache entries automatically bust when plugins change.
     */
    @JvmOverloads
    fun enabledScraperFingerprint(mediaType: String? = null): String {
        val enabled = getEnabledScrapers(mediaType)
            .sortedBy { "${it.repoUrl}|${it.id}" }
        if (enabled.isEmpty()) return "none"
        val material = enabled.joinToString(";") { s ->
            "${s.repoUrl}|${s.id}|${s.scriptSha256.take(12)}"
        }
        return sha256Hex(material.toByteArray(StandardCharsets.UTF_8)).take(12)
    }

    /**
     * Exports metadata-only plugin repository summaries for Google Drive backup snapshots.
     * Strictly excludes cached JS source code.
     */
    fun exportSummaryJson(): JSONArray {
        val arr = JSONArray()
        getRepos().forEach { repo -> arr.put(repo.toBackupSummaryJson()) }
        return arr
    }

    /**
     * Restores repository subscriptions and enabled toggles from a backup summary array.
     * Never downloads or executes scripts automatically on restore.
     */
    fun importSummaryJson(summaryArray: JSONArray?, replace: Boolean) {
        if (summaryArray == null) return
        synchronized(stateLock) {
            val baseList = if (replace) mutableListOf() else loadReposInternal().toMutableList()
            val indexByUrl = baseList.mapIndexed { idx, repo -> repo.manifestUrl to idx }.toMap().toMutableMap()

            if (replace) {
                // Keep script files cleaned up when replacing with a fresh set.
                val keepUrls = HashSet<String>()
                for (i in 0 until summaryArray.length()) {
                    val o = summaryArray.optJSONObject(i) ?: continue
                    val u = validateRemoteHttpsUrl(o.optString("manifestUrl", "")) ?: continue
                    keepUrls.add(u)
                }
                loadReposInternal().filter { it.manifestUrl !in keepUrls }.forEach { oldRepo ->
                    oldRepo.scrapers.forEach { deleteScriptFile(oldRepo.manifestUrl, it.id) }
                }
            }

            for (i in 0 until summaryArray.length()) {
                val obj = summaryArray.optJSONObject(i) ?: continue
                val url = validateRemoteHttpsUrl(obj.optString("manifestUrl", "")) ?: continue
                val name = obj.optString("name", "").trim()
                    .ifBlank { deriveNameFromUrl(url) }
                    .take(80)
                val enabled = obj.optBoolean("enabled", true)
                val enabledIds = NuvioScraper.jsonArrayToStrings(obj.optJSONArray("enabledScrapers")).toSet()
                val disabledIds = NuvioScraper.jsonArrayToStrings(obj.optJSONArray("disabledScrapers")).toSet()

                val existingIdx = indexByUrl[url]
                if (existingIdx != null) {
                    val prev = baseList[existingIdx]
                    val updatedScrapers = prev.scrapers.map { s ->
                        when (s.id) {
                            in disabledIds -> s.copy(enabled = false)
                            in enabledIds -> s.copy(enabled = true)
                            else -> s
                        }
                    }
                    baseList[existingIdx] = prev.copy(
                        name = prev.name.ifBlank { name },
                        enabled = enabled,
                        scrapers = updatedScrapers
                    )
                } else {
                    val stubScrapers = ArrayList<NuvioScraper>()
                    enabledIds.forEach { id ->
                        stubScrapers.add(NuvioScraper(id = id, repoUrl = url, name = id, enabled = true))
                    }
                    disabledIds.forEach { id ->
                        stubScrapers.add(NuvioScraper(id = id, repoUrl = url, name = id, enabled = false))
                    }
                    val stub = NuvioRepo(
                        manifestUrl = url,
                        name = name,
                        enabled = enabled,
                        lastUpdatedMs = 0L,
                        scrapers = stubScrapers
                    )
                    indexByUrl[url] = baseList.size
                    baseList.add(stub)
                }
            }
            saveReposInternal(baseList)
        }
    }

    private fun loadReposInternal(): List<NuvioRepo> {
        val raw = prefs.getString(KEY_REPOS, "[]").orEmpty()
        return runCatching {
            val arr = JSONArray(raw)
            val out = ArrayList<NuvioRepo>(arr.length())
            for (i in 0 until arr.length()) {
                val obj = arr.optJSONObject(i) ?: continue
                val repo = NuvioRepo.fromJson(obj) ?: continue
                out.add(repo)
            }
            out
        }.getOrDefault(emptyList())
    }

    private fun saveReposInternal(repos: List<NuvioRepo>) {
        val arr = JSONArray()
        repos.forEach { arr.put(it.toJson()) }
        prefs.edit().putString(KEY_REPOS, arr.toString()).apply()
    }

    private fun scriptFile(repoUrl: String, scraperId: String): File {
        val key = sha256Hex("$repoUrl|$scraperId".toByteArray(StandardCharsets.UTF_8))
        return File(scriptsDir, "$key.js")
    }

    private fun hasScriptFile(repoUrl: String, scraperId: String): Boolean {
        val f = scriptFile(repoUrl, scraperId)
        return f.isFile && f.length() > 0L
    }

    private fun writeScriptBytes(repoUrl: String, scraperId: String, bytes: ByteArray) {
        val target = scriptFile(repoUrl, scraperId)
        if (!target.canonicalPath.startsWith(scriptsDir.canonicalPath + File.separator)) {
            throw IOException("Invalid script cache destination.")
        }
        val tmp = File(scriptsDir, "${target.name}.tmp")
        tmp.writeBytes(bytes)
        if (!tmp.renameTo(target)) {
            target.writeBytes(bytes)
            runCatching { tmp.delete() }
        }
    }

    private fun deleteScriptFile(repoUrl: String, scraperId: String) {
        runCatching {
            val f = scriptFile(repoUrl, scraperId)
            if (f.exists()) f.delete()
        }
    }

    private fun fetchTextWithCaps(startUrl: String, maxBytes: Int, accept: String): String {
        executeWithValidatedRedirects(startUrl, accept).use { res ->
            if (!res.isSuccessful) {
                throw IOException("HTTP ${res.code} while fetching plugin resource.")
            }
            val body = res.body ?: throw IOException("Empty response body.")
            val declaredLength = body.contentLength()
            if (declaredLength > maxBytes) {
                throw IOException("Plugin resource exceeds safe size limit.")
            }
            val out = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buf = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > maxBytes) {
                        throw IOException("Plugin resource exceeds safe size limit.")
                    }
                    out.write(buf, 0, n)
                }
            }
            return out.toString(StandardCharsets.UTF_8.name())
        }
    }

    private fun executeWithValidatedRedirects(startUrl: String, accept: String): Response {
        var current = validateRemoteHttpsUrl(startUrl)
            ?: throw IOException("Only public https:// URLs are allowed.")
        repeat(MAX_REDIRECTS + 1) {
            val req = Request.Builder()
                .url(current)
                .header("Accept", accept)
                .header("User-Agent", "TubeStream-NuvioPlugin/1.0")
                .get()
                .build()
            val res = http.newCall(req).execute()
            if (res.code in 300..399) {
                val location = res.header("Location").orEmpty()
                res.close()
                if (location.isBlank()) throw IOException("Redirect missing Location header.")
                val next = runCatching { URI(current).resolve(location).toASCIIString() }.getOrNull()
                current = validateRemoteHttpsUrl(next)
                    ?: throw IOException("Blocked redirect to untrusted URL.")
            } else {
                return res
            }
        }
        throw IOException("Too many redirects while fetching plugin resource.")
    }

    companion object {
        private const val TAG = "NuvioPluginStore"
        private const val PREFS_NAME = "tubestream_nuvio_plugins_v1"
        private const val KEY_REPOS = "nuvio_repos_v1"
        private const val KEY_CONSENT = "nuvio_third_party_consent_v1"
        private const val KEY_ENABLED = "nuvio_plugins_enabled"
        private const val KEY_GROUP_BY_REPO = "nuvio_group_by_repo"
        private const val KEY_AUTO_UPDATE = "nuvio_auto_update"
        private const val KEY_AUTO_ATTEMPT = "nuvio_auto_update_attempt_ms"
        private const val AUTO_UPDATE_AGE_MS = 24L * 60L * 60L * 1000L
        private const val AUTO_RETRY_MS = 60L * 60L * 1000L
        private const val SCRIPTS_DIR_NAME = "nuvio_scripts"

        private const val MAX_MANIFEST_BYTES = 512 * 1024
        private const val MAX_SCRIPT_BYTES = 1024 * 1024
        private const val MAX_SCRAPERS_PER_REPO = 64
        private const val MAX_REDIRECTS = 5

        const val MOVIEBOX_MANIFEST_URL =
            "https://raw.githubusercontent.com/Boss17536/moviebox-nuvio-plugin/main/manifest.json"
        const val VIRTUAL_MANIFEST_URL = "tubestream://nuvio-plugins/manifest.json"

        @Volatile
        private var instance: NuvioPluginStore? = null

        @JvmStatic
        fun getInstance(context: Context): NuvioPluginStore {
            return instance ?: synchronized(this) {
                instance ?: NuvioPluginStore(context.applicationContext).also { instance = it }
            }
        }

        /**
         * Validates that a remote URL uses HTTPS, has a valid non-local host, and omits credentials.
         */
        @JvmStatic
        fun validateRemoteHttpsUrl(raw: String?): String? {
            val candidate = raw?.trim().orEmpty()
            if (candidate.isEmpty() || candidate.contains("\\")) return null
            val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
            val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
            if (scheme != "https") return null
            if (!uri.rawUserInfo.isNullOrEmpty()) return null
            val host = uri.host?.lowercase(Locale.US).orEmpty()
            if (host.isEmpty() || !host.contains(".")) return null
            if (host == "localhost" || host.endsWith(".localhost") || host == "0.0.0.0" || host.startsWith("127.")) {
                return null
            }
            return uri.toASCIIString()
        }

        /**
         * Resolves a scraper `filename` relative to its manifest URL while blocking path traversal
         * and non-HTTPS schemes.
         */
        @JvmStatic
        fun resolveScriptUrl(manifestUrl: String, filename: String?): String? {
            val cleanFile = filename?.trim().orEmpty()
            if (cleanFile.isEmpty() || cleanFile.contains("\\") || cleanFile.contains("\u0000")) {
                return null
            }
            // Reject explicit traversal segments in relative filenames.
            val segments = cleanFile.split("/")
            if (segments.any { it == ".." }) return null

            val resolved = if (cleanFile.startsWith("https://", ignoreCase = true)) {
                cleanFile
            } else if (cleanFile.contains("://")) {
                return null
            } else {
                val baseUri = runCatching { URI(manifestUrl) }.getOrNull() ?: return null
                runCatching { baseUri.resolve(cleanFile).toASCIIString() }.getOrNull() ?: return null
            }
            return validateRemoteHttpsUrl(resolved)
        }

        private fun parseStringList(arr: JSONArray?): List<String> =
            NuvioScraper.jsonArrayToStrings(arr).take(16)

        private fun deriveNameFromUrl(url: String): String {
            return runCatching {
                val uri = URI(url)
                val parts = uri.path.split("/").filter { it.isNotBlank() && it != "main" && it != "manifest.json" }
                parts.lastOrNull() ?: uri.host ?: "Nuvio Plugin"
            }.getOrDefault("Nuvio Plugin")
        }

        private fun sha256Hex(bytes: ByteArray): String {
            val digest = MessageDigest.getInstance("SHA-256").digest(bytes)
            val sb = StringBuilder(digest.size * 2)
            for (b in digest) {
                sb.append(String.format(Locale.US, "%02x", b))
            }
            return sb.toString()
        }
    }
}
