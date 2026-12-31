package app.tubestream.extension.nuvio

import android.content.Context
import android.util.Base64
import android.util.Log
import com.dokar.quickjs.QuickJs
import com.dokar.quickjs.binding.asyncFunction
import com.dokar.quickjs.binding.define
import com.dokar.quickjs.binding.function
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.SupervisorJob
import kotlinx.coroutines.async
import kotlinx.coroutines.awaitAll
import kotlinx.coroutines.cancel
import kotlinx.coroutines.coroutineScope
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.sync.Semaphore
import kotlinx.coroutines.sync.withPermit
import kotlinx.coroutines.withContext
import kotlinx.coroutines.withTimeout
import org.json.JSONArray
import org.json.JSONObject
import java.net.URI
import java.nio.charset.StandardCharsets
import java.security.MessageDigest
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import javax.crypto.Mac
import javax.crypto.spec.SecretKeySpec

/**
 * On-demand sandboxed QuickJS engine for executing Nuvio Local Plugin JavaScript scrapers.
 *
 * Lifecycle model:
 * - Zero idle memory or background daemons: each scraper starts a fresh QuickJS context
 *   only when streams are requested and immediately closes it in `finally`.
 * - Enforces explicit third-party user consent via [NuvioPluginStore.hasUserConsent].
 * - Uses [NuvioStreamCache] for instant L1 RAM + L2 SQLite stale-while-revalidate hits
 *   and coalesced in-flight deduplication.
 * - Executes enabled scrapers in parallel (capped concurrency) with per-scraper timeouts.
 */
class NuvioJsEngine private constructor(context: Context) {

    data class ResolveResult(
        val streams: List<NuvioCachedStream>,
        val fromCache: Boolean,
        val isStale: Boolean,
        val message: String = "",
        val scrapersRan: Int = 0,
        val scrapersFailed: Int = 0
    )

    private val appContext: Context = context.applicationContext
    private val store: NuvioPluginStore = NuvioPluginStore.getInstance(appContext)
    private val cache: NuvioStreamCache = NuvioStreamCache.getInstance(appContext)
    private val tmdbResolver: TmdbIdResolver = TmdbIdResolver.getInstance(appContext)

    private val bgScope = CoroutineScope(SupervisorJob() + Dispatchers.IO)
    private val activeRefreshes = ConcurrentHashMap.newKeySet<String>()
    private val stuckScrapers = ConcurrentHashMap.newKeySet<String>()

    /**
     * Java-friendly blocking entry point for Phase 3 virtual addon integration.
     */
    @JvmOverloads
    fun resolveStreamsBlocking(
        mediaType: String,
        itemId: String,
        season: Int = 0,
        episode: Int = 0,
        forceRefresh: Boolean = false
    ): ResolveResult {
        return runBlocking(Dispatchers.IO) {
            withTimeout(TOTAL_RESOLVE_TIMEOUT_MS) {
                resolveStreams(mediaType, itemId, season, episode, forceRefresh)
            }
        }
    }

    /**
     * Resolves streams across all enabled Nuvio scrapers with cache + SWR + coalescing.
     */
    suspend fun resolveStreams(
        mediaType: String,
        itemId: String,
        season: Int = 0,
        episode: Int = 0,
        forceRefresh: Boolean = false
    ): ResolveResult = withContext(Dispatchers.IO) {
        if (!store.hasUserConsent()) {
            return@withContext ResolveResult(
                streams = emptyList(),
                fromCache = false,
                isStale = false,
                message = "Third-party plugin consent has not been accepted."
            )
        }

        val normalizedType = NuvioScraper.normalizeMediaType(mediaType)
        val enabledScrapers = store.getEnabledScrapers(normalizedType)
            .filter { it.hasCachedScript }
        if (enabledScrapers.isEmpty()) {
            return@withContext ResolveResult(
                streams = emptyList(),
                fromCache = false,
                isStale = false,
                message = "No enabled Nuvio scrapers cached for $normalizedType."
            )
        }

        val fingerprint = store.enabledScraperFingerprint(normalizedType)
        val cacheKey = NuvioStreamCache.buildKey(normalizedType, itemId, season, episode, fingerprint)

        // Fast path: check L1 RAM / L2 SQLite before touching QuickJS or TMDB resolver.
        if (!forceRefresh) {
            cache.get(cacheKey)?.let { cached ->
                if (cached.isStale) {
                    scheduleBackgroundRefresh(
                        cacheKey = cacheKey,
                        mediaType = normalizedType,
                        itemId = itemId,
                        season = season,
                        episode = episode,
                        scrapers = enabledScrapers
                    )
                }
                return@withContext ResolveResult(
                    streams = cached.streams,
                    fromCache = true,
                    isStale = cached.isStale,
                    message = if (cached.isStale) "Served from cache (refreshing)." else "Served from cache."
                )
            }
        }

        val tmdbId = tmdbResolver.resolve(itemId, normalizedType)
            ?: return@withContext ResolveResult(
                streams = emptyList(),
                fromCache = false,
                isStale = false,
                message = "Could not resolve TMDB ID for $itemId."
            )

        var failedCount = 0
        val streams = try {
            cache.resolveCoalesced(cacheKey, normalizedType) {
                runBlocking(Dispatchers.IO) {
                    val outcome = runScrapersParallel(enabledScrapers, tmdbId, normalizedType, season, episode)
                    failedCount = outcome.second
                    outcome.first
                }
            }
        } catch (t: Throwable) {
            Log.w(TAG, "Coalesced Nuvio stream resolution failed", t)
            emptyList()
        }

        ResolveResult(
            streams = streams,
            fromCache = false,
            isStale = false,
            scrapersRan = enabledScrapers.size,
            scrapersFailed = failedCount,
            message = if (streams.isNotEmpty()) {
                "Found ${streams.size} stream${if (streams.size == 1) "" else "s"}."
            } else {
                "No streams returned by enabled Nuvio scrapers."
            }
        )
    }

    /**
     * Executes a single scraper inside a fresh, isolated QuickJS instance and closes
     * the runtime immediately when execution finishes or times out.
     */
    suspend fun runScraper(
        scraper: NuvioScraper,
        tmdbId: String,
        mediaType: String,
        season: Int = 0,
        episode: Int = 0,
        timeoutMs: Long = PER_SCRAPER_TIMEOUT_MS
    ): List<NuvioCachedStream> = withContext(Dispatchers.IO) {
        if (!store.hasUserConsent()) {
            throw SecurityException("Third-party plugin consent is required.")
        }
        val stuckKey = "${scraper.repoUrl}|${scraper.id}"
        if (stuckKey in stuckScrapers) {
            throw IllegalStateException("${scraper.name} is still stuck from an earlier search.")
        }
        val script = store.getCachedScript(scraper.repoUrl, scraper.id)
            ?: throw IllegalStateException("Cached script missing for ${scraper.name}.")

        val normalizedType = NuvioScraper.normalizeMediaType(mediaType)
        // Run detached: a script stuck in a loop cannot be interrupted, so only the waiting is cut off
        val job = bgScope.async {
            val httpBridge = NuvioJsHttpBridge()
            val cheerioBridge = NuvioJsCheerioBridge()
            val quickJs = QuickJs.create(Dispatchers.IO)
            val logCount = java.util.concurrent.atomic.AtomicInteger(0)
            try {
                quickJs.memoryLimit = SCRIPT_MEMORY_LIMIT_BYTES
                registerHostBindings(quickJs, scraper.name, httpBridge, cheerioBridge, logCount)

                val fullScript = buildString(
                    NuvioJsBootstrap.PRELUDE.length + script.length + 1024
                ) {
                    append(NuvioJsBootstrap.PRELUDE)
                    append("\n;\n")
                    append(script)
                    append("\n;\n")
                    append(NuvioJsBootstrap.buildInvokeScript(tmdbId, normalizedType, season, episode))
                }

                parseStreamsJson(quickJs.evaluate<String?>(fullScript).orEmpty(), scraper)
            } finally {
                cheerioBridge.clear()
                runCatching { quickJs.close() }
            }
        }

        try {
            withTimeout(timeoutMs) { job.await() }
        } finally {
            if (!job.isCompleted) {
                stuckScrapers.add(stuckKey)
                job.invokeOnCompletion { stuckScrapers.remove(stuckKey) }
                job.cancel()
            }
        }
    }

    fun shutdown() {
        bgScope.cancel()
    }

    private fun scheduleBackgroundRefresh(
        cacheKey: String,
        mediaType: String,
        itemId: String,
        season: Int,
        episode: Int,
        scrapers: List<NuvioScraper>
    ) {
        if (!activeRefreshes.add(cacheKey)) return
        bgScope.launch {
            try {
                val tmdbId = tmdbResolver.resolve(itemId, mediaType) ?: return@launch
                cache.resolveCoalesced(cacheKey, mediaType) {
                    runBlocking(Dispatchers.IO) {
                        runScrapersParallel(scrapers, tmdbId, mediaType, season, episode).first
                    }
                }
            } catch (t: Throwable) {
                Log.d(TAG, "Background SWR refresh skipped for $cacheKey", t)
            } finally {
                activeRefreshes.remove(cacheKey)
            }
        }
    }

    private suspend fun runScrapersParallel(
        scrapers: List<NuvioScraper>,
        tmdbId: String,
        mediaType: String,
        season: Int,
        episode: Int
    ): Pair<List<NuvioCachedStream>, Int> = coroutineScope {
        val semaphore = Semaphore(MAX_CONCURRENT_SCRAPERS)
        val deadline = System.currentTimeMillis() + ALL_SCRAPERS_BUDGET_MS
        val jobs = scrapers.map { scraper ->
            async(Dispatchers.IO) {
                semaphore.withPermit {
                    try {
                        val left = deadline - System.currentTimeMillis()
                        if (left < MIN_SCRAPER_TIME_MS) throw IllegalStateException("No time left.")
                        Result.success(
                            runScraper(scraper, tmdbId, mediaType, season, episode, minOf(left, PER_SCRAPER_TIMEOUT_MS))
                        )
                    } catch (t: Throwable) {
                        Log.w(TAG, "Scraper ${scraper.id} failed", t)
                        Result.failure<List<NuvioCachedStream>>(t)
                    }
                }
            }
        }
        val outcomes = jobs.awaitAll()
        val seenUrls = LinkedHashSet<String>()
        val merged = ArrayList<NuvioCachedStream>()
        var failures = 0
        for (outcome in outcomes) {
            outcome.onSuccess { list ->
                for (stream in list) {
                    if (seenUrls.add(stream.url)) {
                        merged.add(stream)
                    }
                }
            }.onFailure {
                failures++
            }
        }
        merged to failures
    }

    private fun registerHostBindings(
        quickJs: QuickJs,
        scraperName: String,
        httpBridge: NuvioJsHttpBridge,
        cheerioBridge: NuvioJsCheerioBridge,
        logCount: java.util.concurrent.atomic.AtomicInteger
    ) {
        quickJs.function("__nuvioLog") { args ->
            if (logCount.incrementAndGet() <= MAX_LOGS_PER_SCRAPE) {
                val level = args.getOrNull(0)?.toString().orEmpty()
                val msg = args.getOrNull(1)?.toString().orEmpty().take(MAX_LOG_LINE_LEN)
                when (level) {
                    "E" -> Log.e(TAG, "[$scraperName] $msg")
                    "W" -> Log.w(TAG, "[$scraperName] $msg")
                    "I" -> Log.i(TAG, "[$scraperName] $msg")
                    else -> Log.d(TAG, "[$scraperName] $msg")
                }
            }
            null
        }

        quickJs.asyncFunction("__nuvioFetch") { args ->
            val url = args.getOrNull(0)?.toString().orEmpty()
            val optionsJson = args.getOrNull(1)?.toString()
            withContext(Dispatchers.IO) {
                httpBridge.executeFetch(url, optionsJson)
            }
        }

        quickJs.asyncFunction("__nuvioDelay") { args ->
            val ms = ((args.getOrNull(0) as? Number)?.toLong() ?: 0L).coerceIn(0L, 5000L)
            if (ms > 0L) delay(ms)
            null
        }

        quickJs.function("__nuvioBase64Encode") { args ->
            val input = args.getOrNull(0)?.toString().orEmpty()
            Base64.encodeToString(input.toByteArray(StandardCharsets.UTF_8), Base64.NO_WRAP)
        }

        quickJs.function("__nuvioBase64Decode") { args ->
            val input = args.getOrNull(0)?.toString().orEmpty()
            runCatching {
                String(Base64.decode(input, Base64.DEFAULT), StandardCharsets.UTF_8)
            }.getOrDefault("")
        }

        quickJs.define("__nuvioCheerio") {
            function("load") { args ->
                cheerioBridge.load(args.getOrNull(0)?.toString().orEmpty())
            }
            function("select") { args ->
                cheerioBridge.select(
                    (args.getOrNull(0) as? Number)?.toInt() ?: 0,
                    args.getOrNull(1)?.toString().orEmpty()
                )
            }
            function("find") { args ->
                cheerioBridge.find(
                    (args.getOrNull(0) as? Number)?.toInt() ?: 0,
                    args.getOrNull(1)?.toString().orEmpty()
                )
            }
            function("children") { args ->
                cheerioBridge.children((args.getOrNull(0) as? Number)?.toInt() ?: 0)
            }
            function("parent") { args ->
                cheerioBridge.parent((args.getOrNull(0) as? Number)?.toInt() ?: 0)
            }
            function("closest") { args ->
                cheerioBridge.closest(
                    (args.getOrNull(0) as? Number)?.toInt() ?: 0,
                    args.getOrNull(1)?.toString().orEmpty()
                )
            }
            function("text") { args ->
                cheerioBridge.text((args.getOrNull(0) as? Number)?.toInt() ?: 0)
            }
            function("html") { args ->
                cheerioBridge.html((args.getOrNull(0) as? Number)?.toInt() ?: 0)
            }
            function("attr") { args ->
                cheerioBridge.attr(
                    (args.getOrNull(0) as? Number)?.toInt() ?: 0,
                    args.getOrNull(1)?.toString().orEmpty()
                )
            }
            function("hasClass") { args ->
                cheerioBridge.hasClass(
                    (args.getOrNull(0) as? Number)?.toInt() ?: 0,
                    args.getOrNull(1)?.toString().orEmpty()
                )
            }
        }

        quickJs.define("__nuvioCrypto") {
            function("digest") { args ->
                val algo = args.getOrNull(0)?.toString().orEmpty()
                val msg = args.getOrNull(1)?.toString().orEmpty()
                if (algo !in ALLOWED_DIGEST_ALGOS) return@function ""
                val digest = MessageDigest.getInstance(algo)
                    .digest(msg.toByteArray(StandardCharsets.UTF_8))
                bytesToHex(digest)
            }
            function("hmac") { args ->
                val algo = args.getOrNull(0)?.toString().orEmpty()
                val msg = args.getOrNull(1)?.toString().orEmpty()
                val key = args.getOrNull(2)?.toString().orEmpty()
                if (algo !in ALLOWED_HMAC_ALGOS) return@function ""
                val mac = Mac.getInstance(algo)
                mac.init(SecretKeySpec(key.toByteArray(StandardCharsets.UTF_8), algo))
                bytesToHex(mac.doFinal(msg.toByteArray(StandardCharsets.UTF_8)))
            }
            function("hexToBase64") { args ->
                val hex = args.getOrNull(0)?.toString().orEmpty()
                val bytes = hexToBytes(hex) ?: return@function ""
                Base64.encodeToString(bytes, Base64.NO_WRAP)
            }
            function("hexToUtf8") { args ->
                val hex = args.getOrNull(0)?.toString().orEmpty()
                val bytes = hexToBytes(hex) ?: return@function ""
                String(bytes, StandardCharsets.UTF_8)
            }
        }
    }

    private fun parseStreamsJson(rawJson: String, scraper: NuvioScraper): List<NuvioCachedStream> {
        if (rawJson.isBlank()) return emptyList()
        val arr = runCatching { JSONArray(rawJson) }.getOrNull() ?: return emptyList()
        val limit = arr.length().coerceAtMost(MAX_STREAMS_PER_SCRAPER)
        val out = ArrayList<NuvioCachedStream>(limit)

        for (i in 0 until limit) {
            val obj = arr.optJSONObject(i) ?: continue
            val url = validatePlaybackUrl(obj.optString("url", "")) ?: continue
            val name = obj.optString("name", scraper.name).trim().ifBlank { scraper.name }.take(80)
            val rawTitle = obj.optString("title", "").trim()
            val title = rawTitle.ifBlank { obj.optString("description", "").trim() }.take(240)
            val quality = obj.optString("quality", "").trim().take(48)
            val format = obj.optString("type", obj.optString("format", "")).trim().take(24)
            val hints = obj.optJSONObject("behaviorHints")
            val sizeBytes = obj.optLong(
                "sizeBytes",
                obj.optLong("size", hints?.optLong("videoSize", 0L) ?: 0L)
            ).coerceAtLeast(0L)
            val headersJson = obj.optJSONObject("headers")?.toString()
                ?: hints?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.toString()
                ?: ""
            val tags = obj.optString("tags", "").trim().take(120)
            val languages = extractLanguages(obj, scraper.contentLanguage)

            out.add(
                NuvioCachedStream(
                    addonName = if (store.isGroupByRepo()) {
                        store.getRepos().firstOrNull { it.manifestUrl == scraper.repoUrl }?.name ?: name
                    } else {
                        name
                    },
                    title = if (title.isNotEmpty()) title else listOf(scraper.name, quality).filter { it.isNotBlank() }.joinToString(" · "),
                    url = url,
                    quality = quality,
                    tags = tags,
                    sizeBytes = sizeBytes,
                    headersJson = headersJson,
                    languages = languages,
                    format = format
                )
            )
        }
        return out
    }

    private fun extractLanguages(obj: JSONObject, fallback: List<String>): List<String> {
        obj.optJSONArray("languages")?.let { arr ->
            val list = NuvioScraper.jsonArrayToStrings(arr)
            if (list.isNotEmpty()) return list.take(8)
        }
        val single = obj.optString("language", obj.optString("lang", "")).trim()
        if (single.isNotEmpty()) return listOf(single)
        return fallback.take(8)
    }

    private fun validatePlaybackUrl(raw: String?): String? {
        val candidate = raw?.trim().orEmpty()
        if (candidate.isEmpty() || candidate.contains("\u0000")) return null
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return null
        val scheme = uri.scheme?.lowercase(Locale.US).orEmpty()
        if (scheme != "https" && scheme != "http") return null
        if (uri.host.isNullOrBlank()) return null
        return candidate
    }

    private fun bytesToHex(bytes: ByteArray): String {
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(String.format(Locale.US, "%02x", b))
        return sb.toString()
    }

    private fun hexToBytes(hex: String): ByteArray? {
        val clean = hex.trim()
        if (clean.isEmpty() || clean.length % 2 != 0) return null
        return runCatching {
            val out = ByteArray(clean.length / 2)
            var i = 0
            while (i < clean.length) {
                out[i / 2] = clean.substring(i, i + 2).toInt(16).toByte()
                i += 2
            }
            out
        }.getOrNull()
    }

    companion object {
        private const val TAG = "NuvioJsEngine"
        private const val PER_SCRAPER_TIMEOUT_MS = 10_000L
        private const val TOTAL_RESOLVE_TIMEOUT_MS = 40_000L
        private const val ALL_SCRAPERS_BUDGET_MS = 20_000L
        private const val MIN_SCRAPER_TIME_MS = 1_000L
        private const val SCRIPT_MEMORY_LIMIT_BYTES = 64L * 1024L * 1024L
        private const val MAX_CONCURRENT_SCRAPERS = 3
        private const val MAX_STREAMS_PER_SCRAPER = 60
        private const val MAX_LOGS_PER_SCRAPE = 40
        private const val MAX_LOG_LINE_LEN = 400

        private val ALLOWED_DIGEST_ALGOS = setOf("MD5", "SHA-1", "SHA-256")
        private val ALLOWED_HMAC_ALGOS = setOf("HmacSHA1", "HmacSHA256")

        @Volatile
        private var instance: NuvioJsEngine? = null

        @JvmStatic
        fun getInstance(context: Context): NuvioJsEngine {
            return instance ?: synchronized(this) {
                instance ?: NuvioJsEngine(context.applicationContext).also { instance = it }
            }
        }
    }
}
