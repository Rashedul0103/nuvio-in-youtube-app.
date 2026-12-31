@file:Suppress("unused", "MemberVisibilityCanBePrivate")

package app.tubestream.extension.cloudstream

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.content.res.AssetManager
import android.content.res.Resources
import android.util.Log
import com.lagradost.cloudstream3.APIHolder
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.SubtitleFile
import com.lagradost.cloudstream3.app
import com.lagradost.cloudstream3.plugins.BasePlugin
import com.lagradost.cloudstream3.plugins.Plugin
import com.lagradost.cloudstream3.utils.ExtractorLink
import com.lagradost.cloudstream3.utils.extractorApis
import dalvik.system.DexClassLoader
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withTimeoutOrNull
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONArray
import org.json.JSONObject
import java.io.File
import java.net.URI
import java.security.MessageDigest
import java.util.Collections
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.TimeUnit
import java.util.zip.ZipFile

private const val TAG = "TubeStreamCloudStream"
private const val MAX_REPO_BYTES = 5 * 1024 * 1024
private const val MAX_EXTENSION_BYTES = 30 * 1024 * 1024
private const val PROVIDER_SEARCH_TIMEOUT_MS = 14_000L
private const val PROVIDER_LOAD_TIMEOUT_MS = 30_000L
private const val PROVIDER_LINK_TIMEOUT_MS = 60_000L

data class CloudStreamRepository(
    val name: String,
    val url: String,
    val description: String?
)

data class CloudStreamExtension(
    val name: String,
    val internalName: String,
    val description: String,
    val version: Int,
    val apiVersion: Int,
    val repositoryUrl: String,
    val downloadUrl: String,
    val iconUrl: String?,
    val fileHash: String?,
    val installed: Boolean,
    val enabled: Boolean,
    val installedVersion: Int?,
    val tvTypes: List<String> = emptyList(),
    val language: String = "",
    val fileSize: Long = 0L
)

data class CloudStreamSearchResult(
    val providerId: String,
    val providerName: String,
    val url: String,
    val title: String,
    val posterUrl: String?,
    val mediaType: String,
    val year: Int?
)

data class CloudStreamEpisode(
    val label: String,
    val data: String,
    val season: Int?,
    val episode: Int?
)

data class CloudStreamDetail(
    val title: String,
    val posterUrl: String?,
    val description: String?,
    val mediaType: String,
    val episodes: List<CloudStreamEpisode>
)

data class CloudStreamSource(
    val providerName: String,
    val title: String,
    val url: String,
    val quality: String,
    val headersJson: String
)

/**
 * TubeStream's in-process adapter for CloudStream .cs3 extensions.
 *
 * CloudStream search identities remain provider-specific: the extension key and exact
 * SearchResponse.url are carried through to load() and loadLinks(). No title/IMDb matching
 * is used to resolve a CloudStream result.
 *
 * Extensions are executable code. The UI must obtain affirmative user consent before
 * calling installExtension(). A .cs3 file is not sandboxed once loaded into the process.
 */
object CloudStreamBridge {
    private const val PREFS = "tubestream_cloudstream"
    private const val KEY_REPO_URLS = "repo_urls"
    private const val KEY_REPOS = "repos"
    private const val KEY_AVAILABLE = "available_extensions"
    private const val KEY_INSTALLED = "installed_extensions"

    private lateinit var appContext: Context
    private val loadedApis = ConcurrentHashMap<String, MainAPI>()
    private val classLoaders = ConcurrentHashMap<String, DexClassLoader>()
    private val pluginInstances = ConcurrentHashMap<String, BasePlugin>()
    private val loadedExtensions = ConcurrentHashMap.newKeySet<String>()
    private val loadErrors = ConcurrentHashMap<String, String>()
    private val http = OkHttpClient.Builder()
        .connectTimeout(20, TimeUnit.SECONDS)
        .readTimeout(35, TimeUnit.SECONDS)
        .writeTimeout(20, TimeUnit.SECONDS)
        .followRedirects(true)
        .followSslRedirects(true)
        .build()

    @JvmStatic
    fun initialize(context: Context) {
        appContext = context.applicationContext
        CloudStreamRuntimeContext.initialize(appContext)
    }

    @JvmStatic
    fun setActivity(activity: Activity?) {
        CloudStreamRuntimeContext.setActivity(activity)
    }

    @JvmStatic
    fun hasEnabledExtensions(): Boolean =
        ::appContext.isInitialized && installedEntries().any { it.optBoolean("enabled", true) }

    @JvmStatic
    fun addRepository(rawUrl: String): String = runBlocking(Dispatchers.IO) {
        ensureInitialized()
        val url = normalizeHttpUrl(rawUrl)
        val urls = readStringArray(KEY_REPO_URLS)
        if (urls.contains(url)) return@runBlocking "Repository is already added."
        urls.add(url)
        writeStringArray(KEY_REPO_URLS, urls)
        val refreshed = refreshRepositoriesInternal()
        if (refreshed < 0) {
            urls.remove(url)
            writeStringArray(KEY_REPO_URLS, urls)
            return@runBlocking "Could not read this repository. Check the URL and repository format."
        }
        val repo = repositories().firstOrNull { it.url == url }
        "Added ${repo?.name ?: "repository"} · ${refreshed} extensions indexed."
    }

    @JvmStatic
    fun refreshRepositories(): String = runBlocking(Dispatchers.IO) {
        ensureInitialized()
        val refreshed = refreshRepositoriesInternal()
        if (refreshed < 0) "No repository could be refreshed. Check your connection and repository URLs."
        else "Repository index refreshed · $refreshed extensions available."
    }

    @JvmStatic
    fun removeRepository(url: String) {
        ensureInitialized()
        val normalized = runCatching { normalizeHttpUrl(url) }.getOrNull() ?: return
        val urls = readStringArray(KEY_REPO_URLS).filterNot { it == normalized }
        writeStringArray(KEY_REPO_URLS, urls)
        runBlocking(Dispatchers.IO) { refreshRepositoriesInternal() }
    }

    @JvmStatic
    fun repositories(): List<CloudStreamRepository> {
        ensureInitialized()
        val array = prefs().getString(KEY_REPOS, "[]") ?: "[]"
        return runCatching {
            val json = JSONArray(array)
            (0 until json.length()).mapNotNull { i ->
                json.optJSONObject(i)?.let {
                    CloudStreamRepository(
                        it.optString("name", "External repository"),
                        it.optString("url"),
                        it.optString("description").ifBlank { null }
                    )
                }
            }
        }.getOrDefault(emptyList())
    }

    @JvmStatic
    fun availableExtensions(): List<CloudStreamExtension> {
        ensureInitialized()
        val installed = installedEntries().associateBy { it.optString("internalName") }
        val raw = prefs().getString(KEY_AVAILABLE, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { i ->
                val entry = array.optJSONObject(i) ?: return@mapNotNull null
                val id = entry.optString("internalName")
                if (id.isBlank()) return@mapNotNull null
                val installedEntry = installed[id]
                extensionFromJson(entry, installedEntry)
            }
        }.getOrDefault(emptyList())
    }

    @JvmStatic
    fun installedExtensions(): List<CloudStreamExtension> {
        ensureInitialized()
        return installedEntries().mapNotNull { entry ->
            extensionFromJson(entry, entry)
        }
    }

    @JvmStatic
    fun setExtensionEnabled(internalName: String, enabled: Boolean) {
        ensureInitialized()
        val entries = installedEntries()
        entries.forEach { if (it.optString("internalName") == internalName) it.put("enabled", enabled) }
        writeJsonArray(KEY_INSTALLED, entries)
        // A loaded API stays in memory; search fan-out checks the enabled flag each time.
    }

    /** Export only repository URLs for cloud backup (never executable .cs3 files). */
    @JvmStatic
    fun exportRepoUrls(): List<String> {
        if (!::appContext.isInitialized) return emptyList()
        return readStringArray(KEY_REPO_URLS)
    }

    /** Export metadata descriptors of installed extensions so restore can ask before re-downloading. */
    @JvmStatic
    fun exportInstalledDescriptorsJson(): JSONArray {
        val out = JSONArray()
        if (!::appContext.isInitialized) return out
        installedEntries().forEach { entry ->
            out.put(
                JSONObject()
                    .put("name", entry.optString("name", entry.optString("internalName")))
                    .put("internalName", entry.optString("internalName"))
                    .put("version", entry.optInt("version", 1))
                    .put("repositoryUrl", entry.optString("repositoryUrl"))
                    .put("fileHash", entry.optString("fileHash").takeIf { it.isNotBlank() && it != "null" } ?: JSONObject.NULL)
                    .put("enabled", entry.optBoolean("enabled", true))
            )
        }
        return out
    }

    /** Register restored repository URLs and refresh their indexes without executing any .cs3 binaries. */
    @JvmStatic
    fun mergeRepositoryUrls(urls: List<String>, replaceExisting: Boolean): Int {
        if (!::appContext.isInitialized) return 0
        val current = if (replaceExisting) mutableListOf() else readStringArray(KEY_REPO_URLS)
        urls.forEach { raw ->
            runCatching { normalizeHttpUrl(raw) }.getOrNull()?.let { normalized ->
                if (!current.contains(normalized)) current.add(normalized)
            }
        }
        writeStringArray(KEY_REPO_URLS, current)
        if (current.isEmpty()) return 0
        return runBlocking(Dispatchers.IO) { refreshRepositoriesInternal() }
    }

    /** Return restored plugin descriptors that are not currently installed locally. */
    @JvmStatic
    fun findMissingDescriptors(descriptors: JSONArray): List<JSONObject> {
        if (!::appContext.isInitialized) return emptyList()
        val installedNames = installedEntries().map { it.optString("internalName") }.toSet()
        val missing = mutableListOf<JSONObject>()
        for (i in 0 until descriptors.length()) {
            val d = descriptors.optJSONObject(i) ?: continue
            val internalName = d.optString("internalName").trim()
            if (internalName.isNotEmpty() && internalName !in installedNames) {
                missing.add(d)
            }
        }
        return missing
    }

    @JvmStatic
    fun uninstallExtension(internalName: String) {
        ensureInitialized()
        val entries = installedEntries()
        val removed = entries.filter { it.optString("internalName") == internalName }
        removed.forEach { entry ->
            val file = extensionFile(internalName)
            runCatching { file.setWritable(true); file.delete() }
            unload(internalName, file.absolutePath)
        }
        writeJsonArray(KEY_INSTALLED, entries.filterNot { it.optString("internalName") == internalName })
    }

    @Synchronized
    private fun unload(internalName: String, path: String) {
        loadedExtensions.remove(internalName)
        val plugin = pluginInstances.remove(internalName)
        runCatching { plugin?.beforeUnload() }
        loadedApis.entries.removeIf { it.key.startsWith("$internalName::") }
        classLoaders.remove(internalName)
        runCatching {
            synchronized(APIHolder.allProviders) {
                val matching = APIHolder.allProviders.filter { it.sourcePlugin == path }
                matching.forEach { APIHolder.removePluginMapping(it) }
                APIHolder.allProviders.removeAll { it.sourcePlugin == path }
            }
            synchronized(extractorApis) {
                extractorApis.removeAll { it.sourcePlugin == path }
            }
        }
    }

    /**
     * Loads the enabled extensions and returns those that offer a settings screen.
     * Runs extension code, so call it off the main thread.
     */
    @JvmStatic
    fun extensionsWithSettings(): java.util.HashSet<String> {
        ensureInitialized()
        val result = java.util.HashSet<String>()
        installedEntries().filter { it.optBoolean("enabled", true) }.forEach { entry ->
            val name = entry.optString("internalName")
            if (name.isBlank()) return@forEach
            loadExtension(name)
            if (settingsHook(name) != null) result.add(name)
        }
        return result
    }

    internal fun settingsHook(internalName: String): ((Context) -> Unit)? =
        (pluginInstances[internalName] as? Plugin)?.openSettings

    @JvmStatic
    fun openExtensionSettings(activity: Activity, internalName: String) {
        activity.startActivity(
            Intent(activity, CloudStreamSettingsActivity::class.java)
                .putExtra(CloudStreamSettingsActivity.EXTRA_EXTENSION, internalName)
        )
    }

    /** Loads the extension again so that changed settings take effect. Call off the main thread. */
    @JvmStatic
    fun reloadExtension(internalName: String) {
        ensureInitialized()
        unload(internalName, extensionFile(internalName).absolutePath)
        loadExtension(internalName)
    }

    /**
     * Installs one indexed extension. The caller must show the untrusted-code warning
     * and wait for an explicit positive action before invoking this method.
     */
    @JvmStatic
    fun installExtension(internalName: String): String = runBlocking(Dispatchers.IO) {
        ensureInitialized()
        val entry = availableEntries().firstOrNull { it.optString("internalName") == internalName }
            ?: return@runBlocking "Extension is no longer in the repository index. Refresh and try again."

        val downloadUrl = entry.optString("downloadUrl")
        if (downloadUrl.isBlank()) return@runBlocking "This extension has no download URL."

        val bytes = fetchBytes(downloadUrl, MAX_EXTENSION_BYTES)
            ?: return@runBlocking "Download failed or the extension is larger than 30 MB."

        val expectedHash = entry.optString("fileHash").trim().lowercase()
            .removePrefix("sha256-").removePrefix("sha256:").ifBlank { null }
        val actualHash = sha256(bytes)
        if (expectedHash != null && expectedHash != actualHash) {
            return@runBlocking "Integrity check failed. The downloaded file hash does not match the repository."
        }

        val target = extensionFile(internalName)
        val temp = File(target.parentFile, target.name + ".part")
        runCatching {
            target.parentFile?.mkdirs()
            temp.writeBytes(bytes)
            validateCs3(temp)
            if (target.exists()) {
                target.setWritable(true)
                target.delete()
            }
            if (!temp.renameTo(target)) throw IllegalStateException("Could not move extension into private storage.")
            if (android.os.Build.VERSION.SDK_INT >= 28) target.setReadOnly()
        }.onFailure {
            temp.delete()
            return@runBlocking "Invalid extension package: ${it.message ?: "validation failed"}"
        }

        val installed = installedEntries().filterNot { it.optString("internalName") == internalName }.toMutableList()
        installed.add(JSONObject(entry.toString()).put("enabled", true).put("installedAt", System.currentTimeMillis()))
        writeJsonArray(KEY_INSTALLED, installed)
        val label = entry.optString("name", internalName)
        // Load now, so a broken extension is reported here instead of silently giving no sources later.
        loadExtension(internalName)
        val failure = loadErrors[internalName]
        val count = loadedApis.keys.count { it.startsWith("$internalName::") }
        when {
            failure != null -> "Installed $label, but it could not load: $failure"
            count == 0 -> "Installed $label, but it registered no providers."
            else -> "Installed $label. $count provider(s) ready."
        }
    }

    @JvmStatic
    fun loadDetails(providerId: String, providerUrl: String): CloudStreamDetail? {
        ensureInitialized()
        val api = getProvider(providerId) ?: return null
        return runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(PROVIDER_LOAD_TIMEOUT_MS) {
                val loaded = runCatching { api.load(providerUrl) }.getOrNull() ?: return@withTimeoutOrNull null
                val episodes = mutableListOf<CloudStreamEpisode>()
                val episodeValue = readProperty(loaded, "episodes")
                val rawEpisodes = (episodeValue as? Map<*, *>)?.values?.flatMap { (it as? List<*>).orEmpty() }
                    ?: episodeValue as? List<*>
                if (!rawEpisodes.isNullOrEmpty()) {
                    rawEpisodes.forEachIndexed { index, rawEpisode ->
                        if (rawEpisode == null) return@forEachIndexed
                        val data = readProperty(rawEpisode, "data") as? String ?: return@forEachIndexed
                        if (data.isBlank()) return@forEachIndexed
                        val season = readIntProperty(rawEpisode, "season")
                        val episode = readIntProperty(rawEpisode, "episode")
                        val epName = (readProperty(rawEpisode, "name") as? String).orEmpty()
                        val prefix = buildString {
                            if (season != null) append("S").append(season.toString().padStart(2, '0'))
                            if (episode != null) append("E").append(episode.toString().padStart(2, '0'))
                            if (isNotEmpty()) append(" · ")
                        }
                        episodes.add(CloudStreamEpisode(
                            label = prefix + epName.ifBlank { "Episode ${index + 1}" },
                            data = data,
                            season = season,
                            episode = episode
                        ))
                    }
                } else {
                    val data = readProperty(loaded, "dataUrl") as? String
                        ?: readProperty(loaded, "data") as? String
                    if (!data.isNullOrBlank()) {
                        episodes.add(CloudStreamEpisode("Play", data, null, null))
                    }
                }

                CloudStreamDetail(
                    title = loaded.name.ifBlank { providerUrl },
                    posterUrl = loaded.posterUrl,
                    description = loaded.plot,
                    mediaType = normalizeMediaType(loaded.type.toString()),
                    episodes = episodes
                )
            }
        }
    }

    @JvmStatic
    fun resolveStreams(
        providerId: String,
        providerUrl: String,
        data: String,
        subtitleSink: MutableList<SubtitleFile>? = null
    ): List<CloudStreamSource> {
        ensureInitialized()
        val api = getProvider(providerId) ?: return emptyList()
        return runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(PROVIDER_LINK_TIMEOUT_MS) {
                val links = Collections.synchronizedList(mutableListOf<ExtractorLink>())
                val subtitles = Collections.synchronizedList(mutableListOf<SubtitleFile>())
                val linkResult = runCatching {
                    api.loadLinks(
                        data = data,
                        isCasting = false,
                        subtitleCallback = { subtitles.add(it); subtitleSink?.add(it) },
                        callback = { links.add(it) }
                    )
                }
                if (links.isEmpty()) linkResult.getOrThrow()
                links.mapNotNull { link ->
                    val url = link.url.trim()
                    if (!url.startsWith("https://", true) && !url.startsWith("http://", true)) return@mapNotNull null
                    val headers = JSONObject()
                    link.headers.forEach { (key, value) -> headers.put(key, value) }
                    if (link.referer.isNotBlank() && link.headers.keys.none { it.equals("referer", true) }) {
                        headers.put("Referer", link.referer)
                    }
                    CloudStreamSource(
                        providerName = api.name,
                        title = link.name.ifBlank { link.source },
                        url = url,
                        quality = qualityLabel(link.quality),
                        headersJson = headers.toString()
                    )
                }.distinctBy { it.url }
            }.orEmpty()
        }
    }

    /**
     * Searches enabled .cs3 providers by title (supporting pinned override queries from
     * Refine Match), selects the best match per provider, picks the matching movie or
     * series episode, and resolves playable HTTP/HTTPS streams with headers preserved.
     */
    @JvmStatic
    fun resolveStreamsByTitle(
        title: String,
        year: String?,
        mediaType: String,
        season: Int?,
        episode: Int?,
        queries: List<String>?,
        onlyExtension: String? = null,
        subtitleSink: MutableList<SubtitleFile>? = null
    ): List<CloudStreamSource> {
        ensureInitialized()
        val providers = activeProviders()
            .filter { onlyExtension == null || it.first.substringBefore("::") == onlyExtension }
        if (providers.isEmpty()) {
            val failed = loadErrors.entries.joinToString("; ") { "${it.key}: ${it.value}" }
            check(failed.isEmpty()) { "Extension did not load. $failed" }
            return emptyList()
        }
        val problems = ConcurrentHashMap<String, String>()

        val searchQueries = LinkedHashSet<String>()
        queries?.forEach { q ->
            val trimmed = q.trim()
            if (trimmed.isNotEmpty()) searchQueries.add(trimmed)
        }
        val baseTitle = title.trim()
        if (baseTitle.isNotEmpty()) searchQueries.add(baseTitle)
        if (searchQueries.isEmpty()) return emptyList()

        val targetYear = year?.trim()?.take(4)?.toIntOrNull()
        val targetType = canonicalMatchType(mediaType)
        val primaryQueryList = searchQueries.take(3)
        val sem = Semaphore(3)

        val found = runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(45_000L) {
                coroutineScope {
                    providers.map { (providerId, api) ->
                        async {
                            sem.withPermit {
                                val candidates = mutableListOf<CloudStreamSearchResult>()
                                for (q in primaryQueryList) {
                                    val found = withTimeoutOrNull(PROVIDER_SEARCH_TIMEOUT_MS) {
                                        runCatching { api.search(q, 1)?.items.orEmpty() }
                                            .onFailure { problems["${api.name}"] = "search failed: " + describe(it) }
                                            .getOrDefault(emptyList())
                                    }.orEmpty()
                                    found.take(12).forEach { resp ->
                                        val url = resp.url.trim()
                                        if (url.isNotEmpty()) {
                                            candidates.add(
                                                CloudStreamSearchResult(
                                                    providerId = providerId,
                                                    providerName = api.name,
                                                    url = url,
                                                    title = resp.name.ifBlank { url },
                                                    posterUrl = resp.posterUrl,
                                                    mediaType = normalizeMediaType(resp.type?.toString()),
                                                    year = readIntProperty(resp, "year")
                                                )
                                            )
                                        }
                                    }
                                    if (candidates.any { scoreCandidate(baseTitle, targetYear, targetType, it) >= 80 }) {
                                        break
                                    }
                                }

                                val best = candidates
                                    .distinctBy { it.url }
                                    .maxByOrNull { cand ->
                                        maxOf(
                                            scoreCandidate(baseTitle, targetYear, targetType, cand),
                                            primaryQueryList.maxOfOrNull { q ->
                                                scoreCandidate(q, targetYear, targetType, cand)
                                            } ?: 0
                                        )
                                    } ?: run {
                                        problems.putIfAbsent(api.name, "no search results")
                                        return@withPermit emptyList<CloudStreamSource>()
                                    }

                                val bestScore = maxOf(
                                    scoreCandidate(baseTitle, targetYear, targetType, best),
                                    primaryQueryList.maxOfOrNull { q ->
                                        scoreCandidate(q, targetYear, targetType, best)
                                    } ?: 0
                                )
                                if (bestScore < 45) {
                                    problems[api.name] = "no close title match (closest: ${best.title})"
                                    return@withPermit emptyList<CloudStreamSource>()
                                }

                                val detail = loadDetails(providerId, best.url) ?: run {
                                    problems[api.name] = "details did not load"
                                    return@withPermit emptyList<CloudStreamSource>()
                                }
                                val episodes = detail.episodes
                                if (episodes.isEmpty()) {
                                    problems[api.name] = "no playable item"
                                    return@withPermit emptyList<CloudStreamSource>()
                                }

                                val pickedEpisode = if (targetType != "series" || episodes.size == 1) {
                                    episodes.firstOrNull()
                                } else {
                                    episodes.firstOrNull { ep ->
                                        (season == null || ep.season == season || (ep.season == null && season == 1)) && episode != null && ep.episode == episode
                                    } ?: if (season == null && episode != null) {
                                        episodes.firstOrNull { ep -> ep.episode == episode }
                                    } else {
                                        null
                                    }
                                } ?: run {
                                    problems[api.name] = "episode not found"
                                    return@withPermit emptyList<CloudStreamSource>()
                                }

                                runCatching { resolveStreams(providerId, best.url, pickedEpisode.data, subtitleSink) }
                                    .onFailure { problems[api.name] = "links failed: " + describe(it) }
                                    .getOrDefault(emptyList())
                                    .also { if (it.isEmpty()) problems.putIfAbsent(api.name, "returned no links") }
                            }
                        }
                    }.awaitAll().flatten().distinctBy { it.url }
                }
            }.orEmpty()
        }
        if (found.isEmpty()) {
            error(problems.entries.joinToString("; ") { "${it.key}: ${it.value}" }.ifEmpty { "Timed out." }.take(400))
        }
        return found
    }

    private fun canonicalMatchType(raw: String?): String {
        val low = raw.orEmpty().lowercase()
        return when {
            low.contains("series") || low.contains("tv") || low.contains("anime") || low.contains("show") -> "series"
            low.contains("live") || low.contains("iptv") -> "live"
            else -> "movie"
        }
    }

    private fun normalizeTitleKey(raw: String): String {
        val decomposed = java.text.Normalizer.normalize(raw, java.text.Normalizer.Form.NFKD)
        return decomposed
            .replace(Regex("\\p{InCombiningDiacriticalMarks}+"), "")
            .replace("&", " and ")
            .replace(Regex("(?i)\\b(extended|unrated|director'?s?\\s*cut|remastered|imax|uhd|4k|hdr|1080p|720p)\\b"), " ")
            .replace(Regex("[:\\-–—_./\\\\|()\\[\\]{}'\"`!?,;]+"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
            .lowercase()
    }

    private fun scoreCandidate(targetTitle: String, targetYear: Int?, targetType: String, cand: CloudStreamSearchResult): Int {
        val normTarget = normalizeTitleKey(targetTitle)
        val normCand = normalizeTitleKey(cand.title)
        if (normTarget.isEmpty() || normCand.isEmpty()) return 0

        var score = if (normTarget == normCand) {
            70
        } else {
            val ta = normTarget.split(" ").filter { it.isNotEmpty() }
            val tb = normCand.split(" ").filter { it.isNotEmpty() }.toSet()
            val hits = ta.count { it in tb }
            val f1 = if (hits == 0 || ta.isEmpty() || tb.isEmpty()) 0.0
            else {
                val p = hits.toDouble() / tb.size
                val r = hits.toDouble() / ta.size
                (2.0 * p * r) / (p + r)
            }
            var s = Math.round(f1 * 62.0).toInt()
            if (normCand.contains(normTarget) || normTarget.contains(normCand)) {
                s = maxOf(s, 52)
            }
            s
        }

        val candYear = cand.year
        score += when {
            targetYear != null && candYear != null && targetYear == candYear -> 20
            targetYear != null && candYear != null && kotlin.math.abs(targetYear - candYear) == 1 -> 10
            targetYear != null && candYear != null -> -10
            else -> 5
        }

        score += if (canonicalMatchType(cand.mediaType) == targetType) 10 else -8
        return score.coerceIn(0, 100)
    }

    internal fun context(): Context? = if (::appContext.isInitialized) appContext else null

    /** The loaded providers of one installed extension, or a readable error. */
    internal fun providersOf(internalName: String): List<Pair<String, MainAPI>> {
        ensureInitialized()
        loadExtension(internalName)
        val found = loadedApis.entries
            .filter { it.key.substringBefore("::") == internalName }
            .map { it.key to it.value }
            .sortedBy { it.first }
        check(found.isNotEmpty()) {
            loadErrors[internalName]?.let { "Extension did not load. $it" } ?: "Extension has no providers."
        }
        return found
    }

    /** Title and year of an IMDb id, from the public Cinemeta addon. */
    internal fun fetchCinemeta(type: String, imdbId: String): Pair<String, String?>? {
        val kind = if (type == "series") "series" else "movie"
        val body = fetchText("https://v3-cinemeta.strem.io/meta/$kind/$imdbId.json") ?: return null
        return runCatching {
            val meta = JSONObject(body).getJSONObject("meta")
            val year = meta.optString("year").ifBlank { meta.optString("releaseInfo") }.take(4)
            meta.getString("name") to year.ifBlank { null }
        }.getOrNull()
    }

    private fun getProvider(providerId: String): MainAPI? {
        loadedApis[providerId]?.let { return it }
        activeProviders()
        return loadedApis[providerId]
    }

    private fun activeProviders(): List<Pair<String, MainAPI>> {
        ensureInitialized()
        installedEntries().filter { it.optBoolean("enabled", true) }.forEach { entry ->
            val internalName = entry.optString("internalName")
            if (internalName.isNotBlank()) loadExtension(internalName)
        }
        val enabledNames = installedEntries()
            .filter { it.optBoolean("enabled", true) }
            .map { it.optString("internalName") }
            .toSet()
        return loadedApis.entries
            .filter { entry -> entry.key.substringBefore("::") in enabledNames }
            .map { it.key to it.value }
            .sortedBy { it.second.name.lowercase() }
    }

    @Synchronized
    private fun loadExtension(internalName: String) {
        val extension = installedEntries().firstOrNull { it.optString("internalName") == internalName } ?: return
        val file = extensionFile(internalName)
        if (!file.exists()) return
        val currentPath = file.absolutePath
        if (internalName in loadedExtensions) return

        runCatching {
            val manifest = readManifest(file)
            val className = manifest.optString("pluginClassName")
            require(className.isNotBlank()) { "manifest.json has no pluginClassName" }

            if (android.os.Build.VERSION.SDK_INT >= 28 && file.canWrite()) file.setReadOnly()
            val optimized = File(appContext.codeCacheDir, "cloudstream-dex").apply { mkdirs() }
            val loader = DexClassLoader(currentPath, optimized.absolutePath, null, appContext.classLoader)
            classLoaders[internalName] = loader
            val before = synchronized(APIHolder.allProviders) { APIHolder.allProviders.toSet() }

            val pluginClass = loader.loadClass(className)
            val plugin = pluginClass.getDeclaredConstructor().newInstance()
            when (plugin) {
                is Plugin -> {
                    plugin.filename = currentPath
                    if (manifest.optBoolean("requiresResources", false)) {
                        plugin.resources = loadPluginResources(file)
                    }
                    plugin.load(CloudStreamRuntimeContext.activity() ?: appContext)
                }
                is BasePlugin -> {
                    plugin.filename = currentPath
                    plugin.load()
                }
                else -> error("Unsupported CloudStream plugin class: it must extend BasePlugin.")
            }

            val newlyRegistered = synchronized(APIHolder.allProviders) {
                APIHolder.allProviders.filter { it !in before && (it.sourcePlugin == currentPath || it.sourcePlugin == file.path) }
            }
            pluginInstances[internalName] = plugin as? BasePlugin
                ?: error("CloudStream entry class must extend BasePlugin.")
            newlyRegistered.forEach { api ->
                runCatching { api.init() }
                loadedApis["$internalName::${api.name}"] = api
            }

            // A few older extensions keep their API objects on the plugin instance rather
            // than registering them globally. Support the common getter as a fallback.
            if (newlyRegistered.isEmpty()) {
                val getter = plugin.javaClass.methods.firstOrNull {
                    it.name == "getRegisteredMainAPIs" && it.parameterCount == 0
                }
                val apis = runCatching { getter?.invoke(plugin) as? List<*> }.getOrNull().orEmpty()
                apis.filterIsInstance<MainAPI>().forEach { api ->
                    loadedApis["$internalName::${api.name}"] = api
                }
            }

            loadedExtensions.add(internalName)
            loadErrors.remove(internalName)
            Log.i(TAG, "Loaded $internalName with ${newlyRegistered.size} CloudStream provider(s)")
        }.onFailure {
            loadErrors[internalName] = describe(it)
            Log.e(TAG, "Could not load CloudStream extension $internalName", it)
        }
    }


    private fun describe(error: Throwable): String {
        var cause = error
        while (cause is java.lang.reflect.InvocationTargetException) cause = cause.cause ?: break
        return (cause.javaClass.simpleName + (cause.message?.let { ": $it" } ?: "")).take(200)
    }

    private fun loadPluginResources(file: File): Resources? = runCatching {
        val constructor = AssetManager::class.java.getDeclaredConstructor()
        constructor.isAccessible = true
        val assets = constructor.newInstance()
        val addAssetPath = AssetManager::class.java.getMethod("addAssetPath", String::class.java)
        addAssetPath.invoke(assets, file.absolutePath)
        Resources(assets, appContext.resources.displayMetrics, appContext.resources.configuration)
    }.getOrNull()

    private fun refreshRepositoriesInternal(): Int {
        val urls = readStringArray(KEY_REPO_URLS)
        if (urls.isEmpty()) {
            writeJsonArray(KEY_REPOS, emptyList())
            writeJsonArray(KEY_AVAILABLE, emptyList())
            return 0
        }

        val repoRows = mutableListOf<JSONObject>()
        val allPlugins = linkedMapOf<String, JSONObject>()
        var successCount = 0

        for (repoUrl in urls) {
            val body = fetchText(repoUrl) ?: continue
            try {
                val trimmed = body.trim()
                var repoName = inferRepoName(repoUrl)
                var repoDescription: String? = null
                val pluginListUrls = mutableListOf<String>()

                if (trimmed.startsWith("[")) {
                    val pluginArray = JSONArray(trimmed)
                    for (entry in parsePluginArray(pluginArray, repoUrl, repoUrl)) {
                        val key = entry.optString("internalName") + "@" + entry.optString("repositoryUrl")
                        allPlugins[key] = entry
                    }
                } else {
                    val manifest = JSONObject(trimmed)
                    repoName = manifest.optString("name", repoName)
                    repoDescription = manifest.optString("description").ifBlank { null }
                    val lists = manifest.optJSONArray("pluginLists") ?: JSONArray()
                    for (i in 0 until lists.length()) {
                        val item = lists.optString(i).trim()
                        if (item.isNotBlank()) pluginListUrls.add(resolveUrl(repoUrl, item))
                    }

                    if (pluginListUrls.isEmpty() && manifest.optJSONArray("plugins") != null) {
                        val pluginArray = manifest.getJSONArray("plugins")
                        for (entry in parsePluginArray(pluginArray, repoUrl, repoUrl)) {
                            val key = entry.optString("internalName") + "@" + entry.optString("repositoryUrl")
                            allPlugins[key] = entry
                        }
                    }

                    for (listUrl in pluginListUrls) {
                        val listBody = fetchText(listUrl) ?: continue
                        val pluginArray = JSONArray(listBody)
                        for (entry in parsePluginArray(pluginArray, repoUrl, listUrl)) {
                            val key = entry.optString("internalName") + "@" + entry.optString("repositoryUrl")
                            allPlugins[key] = entry
                        }
                    }
                }

                repoRows.add(JSONObject()
                    .put("name", repoName)
                    .put("url", repoUrl)
                    .put("description", repoDescription ?: JSONObject.NULL))
                successCount++
            } catch (t: Throwable) {
                Log.w(TAG, "Repository parse failed: " + repoUrl, t)
            }
        }

        if (successCount == 0) return -1
        writeJsonArray(KEY_REPOS, repoRows)
        writeJsonArray(KEY_AVAILABLE, allPlugins.values.toList())
        return allPlugins.size
    }

    private fun parsePluginArray(array: JSONArray, repoUrl: String, listUrl: String): List<JSONObject> {
        val result = mutableListOf<JSONObject>()
        for (i in 0 until array.length()) {
            val raw = array.optJSONObject(i) ?: continue
            val internalName = raw.optString("internalName").trim()
            if (internalName.isBlank()) continue
            val name = raw.optString("name").ifBlank { internalName }
            val relative = raw.optString("url", raw.optString("file")).trim()
            if (relative.isBlank()) continue
            result.add(JSONObject()
                .put("name", name)
                .put("internalName", internalName)
                .put("description", raw.optString("description"))
                .put("version", raw.optInt("version", 1))
                .put("apiVersion", raw.optInt("apiVersion", 1))
                .put("tvTypes", raw.optJSONArray("tvTypes") ?: JSONArray())
                .put("language", raw.optString("language"))
                .put("fileSize", raw.optLong("fileSize", 0L))
                .put("repositoryUrl", repoUrl)
                .put("downloadUrl", resolveUrl(listUrl, relative))
                .put("iconUrl", raw.optString("iconUrl").let { if (it.isBlank()) JSONObject.NULL else it })
                .put("fileHash", raw.optString("fileHash").let { if (it.isBlank()) JSONObject.NULL else it }))
        }
        return result
    }

    private fun availableEntries(): List<JSONObject> {
        val raw = prefs().getString(KEY_AVAILABLE, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { array.optJSONObject(it) }
        }.getOrDefault(emptyList())
    }

    private fun installedEntries(): MutableList<JSONObject> {
        val raw = prefs().getString(KEY_INSTALLED, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { array.optJSONObject(it)?.let { row -> JSONObject(row.toString()) } }.toMutableList()
        }.getOrDefault(mutableListOf())
    }

    private fun extensionFromJson(entry: JSONObject, installed: JSONObject?): CloudStreamExtension {
        val isInstalled = installed != null
        return CloudStreamExtension(
            name = entry.optString("name", entry.optString("internalName")),
            internalName = entry.optString("internalName"),
            description = entry.optString("description"),
            version = entry.optInt("version", 1),
            apiVersion = entry.optInt("apiVersion", 1),
            repositoryUrl = entry.optString("repositoryUrl"),
            downloadUrl = entry.optString("downloadUrl"),
            iconUrl = entry.optString("iconUrl").ifBlank { null },
            fileHash = entry.optString("fileHash").ifBlank { null },
            installed = isInstalled,
            enabled = installed?.optBoolean("enabled", true) ?: false,
            installedVersion = installed?.optInt("version"),
            tvTypes = entry.optJSONArray("tvTypes")?.let { types ->
                (0 until types.length()).map { types.optString(it) }.filter { it.isNotBlank() }
            }.orEmpty(),
            language = entry.optString("language").takeIf { it != "null" }.orEmpty(),
            fileSize = entry.optLong("fileSize", 0L)
        )
    }

    private fun validateCs3(file: File) {
        ZipFile(file).use { zip ->
            require(zip.getEntry("classes.dex") != null) { "classes.dex is missing" }
            val manifest = zip.getEntry("manifest.json") ?: error("manifest.json is missing")
            val body = zip.getInputStream(manifest).bufferedReader().use { it.readText() }
            require(JSONObject(body).optString("pluginClassName").isNotBlank()) {
                "pluginClassName is missing from manifest.json"
            }
        }
    }

    private fun readManifest(file: File): JSONObject =
        ZipFile(file).use { zip ->
            val entry = zip.getEntry("manifest.json") ?: error("manifest.json is missing")
            JSONObject(zip.getInputStream(entry).bufferedReader().use { it.readText() })
        }

    private fun fetchText(url: String): String? {
        val bytes = fetchBytes(url, MAX_REPO_BYTES) ?: return null
        return runCatching { bytes.toString(Charsets.UTF_8) }.getOrNull()
    }

    private fun fetchBytes(url: String, maxBytes: Int): ByteArray? {
        return runCatching {
            val request = Request.Builder()
                .url(normalizeHttpUrl(url))
                .header("User-Agent", "TubeStream/1.0 CloudStreamBridge")
                .header("Cache-Control", "no-cache")
                .build()
            http.newCall(request).execute().use { response ->
                if (!response.isSuccessful) return null
                val body = response.body ?: return null
                val announced = body.contentLength()
                if (announced > maxBytes) return null
                body.byteStream().use { input ->
                    val output = java.io.ByteArrayOutputStream()
                    val buffer = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val count = input.read(buffer)
                        if (count < 0) break
                        total += count
                        if (total > maxBytes) return null
                        output.write(buffer, 0, count)
                    }
                    output.toByteArray()
                }
            }
        }.onFailure { Log.w(TAG, "HTTP fetch failed: $url", it) }.getOrNull()
    }

    private fun normalizeHttpUrl(raw: String): String {
        val uri = URI(raw.trim())
        require(uri.scheme.equals("https", true) || uri.scheme.equals("http", true)) {
            "Only HTTP(S) repository URLs are supported."
        }
        require(!uri.host.isNullOrBlank()) { "The URL has no valid host." }
        return uri.toASCIIString()
    }

    private fun resolveUrl(base: String, relative: String): String =
        runCatching { URI(base).resolve(relative).toASCIIString() }.getOrDefault(relative)

    private fun inferRepoName(url: String): String =
        url.substringAfter("://").substringBefore("?").substringAfterLast('/').removeSuffix(".json")
            .ifBlank { "External repository" }

    private fun readIntProperty(value: Any, name: String): Int? =
        (readProperty(value, name) as? Number)?.toInt()

    private fun readProperty(value: Any, name: String): Any? {
        val suffix = name.replaceFirstChar { it.uppercase() }
        val getter = value.javaClass.methods.firstOrNull {
            it.name == "get$suffix" && it.parameterCount == 0
        } ?: value.javaClass.methods.firstOrNull {
            it.name == "is$suffix" && it.parameterCount == 0
        }
        return runCatching { getter?.invoke(value) }.getOrNull()
    }

    internal fun normalizeMediaType(raw: String?): String {
        val type = raw.orEmpty().lowercase()
        return if (type.contains("series") || type.contains("anime") ||
            type.contains("cartoon") || type == "ova" || type == "tv") "series" else "movie"
    }

    private fun qualityLabel(quality: Int): String =
        if (quality > 0 && quality <= 4320) "${quality}p" else "Unknown"

    private fun sha256(bytes: ByteArray): String =
        MessageDigest.getInstance("SHA-256").digest(bytes).joinToString("") { "%02x".format(it) }

    private fun extensionFile(internalName: String): File {
        val safe = internalName.replace(Regex("[^A-Za-z0-9._-]"), "_").take(120)
        return File(appContext.filesDir, "cs_extensions/$safe.cs3")
    }

    private fun prefs() = appContext.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    private fun readStringArray(key: String): MutableList<String> {
        val raw = prefs().getString(key, "[]") ?: "[]"
        return runCatching {
            val array = JSONArray(raw)
            (0 until array.length()).mapNotNull { array.optString(it).takeIf(String::isNotBlank) }.toMutableList()
        }.getOrDefault(mutableListOf())
    }

    private fun writeStringArray(key: String, values: List<String>) {
        val array = JSONArray()
        values.forEach(array::put)
        prefs().edit().putString(key, array.toString()).apply()
    }

    private fun writeJsonArray(key: String, values: List<JSONObject>) {
        val array = JSONArray()
        values.forEach(array::put)
        prefs().edit().putString(key, array.toString()).apply()
    }

    private fun ensureInitialized() {
        check(::appContext.isInitialized) { "CloudStreamBridge.initialize(context) was not called." }
    }
}
