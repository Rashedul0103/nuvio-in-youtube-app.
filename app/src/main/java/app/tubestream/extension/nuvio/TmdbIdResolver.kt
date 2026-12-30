package app.tubestream.extension.nuvio

import android.content.Context
import android.content.SharedPreferences
import android.util.Log
import okhttp3.OkHttpClient
import okhttp3.Request
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.io.IOException
import java.nio.charset.StandardCharsets
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException
import java.util.concurrent.TimeUnit
import java.util.regex.Pattern

/**
 * Resolves Stremio IMDb IDs (e.g. "tt1375666") to numeric TMDB IDs required by
 * Nuvio Local Plugin scrapers (`getStreams(tmdbId, mediaType, season, episode)`).
 *
 * Uses Cinemeta's public keyless HTTPS metadata endpoint with:
 * - L1 RAM LRU cache
 * - L2 SharedPreferences persistent cache (30d TTL for hits, 6h TTL for misses)
 * - In-flight request coalescing to avoid duplicate network lookups
 */
class TmdbIdResolver private constructor(context: Context) {

    private val prefs: SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
    private val cacheLock = Any()
    private val ramCache = object : LinkedHashMap<String, TmdbMapping>(MAX_RAM_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, TmdbMapping>?): Boolean {
            return size > MAX_RAM_ENTRIES
        }
    }
    private val inFlight = ConcurrentHashMap<String, CompletableFuture<String?>>()

    private val http: OkHttpClient = OkHttpClient.Builder()
        .connectTimeout(8, TimeUnit.SECONDS)
        .readTimeout(8, TimeUnit.SECONDS)
        .followRedirects(false)
        .followSslRedirects(false)
        .build()

    init {
        loadDiskCacheIntoRam()
    }

    /**
     * Resolves [rawId] to a numeric TMDB ID string, or null if not found.
     * Supports direct `tmdb:<id>`, raw numeric IDs, and IMDb IDs (`tt...`).
     */
    fun resolve(rawId: String?, mediaType: String?): String? {
        val cleaned = rawId?.trim().orEmpty()
        if (cleaned.isEmpty()) return null

        // Direct TMDB ID shortcuts (zero network cost)
        if (cleaned.startsWith("tmdb:", ignoreCase = true)) {
            val candidate = cleaned.substring(5).substringBefore(":").trim()
            return if (NUMERIC_ID_PATTERN.matcher(candidate).matches()) candidate else null
        }
        if (NUMERIC_ID_PATTERN.matcher(cleaned).matches()) {
            return cleaned
        }

        // Strip episode suffixes if passed (e.g. "tt0903747:1:1" -> "tt0903747")
        val imdbId = cleaned.substringBefore(":").lowercase(Locale.US)
        if (!IMDB_ID_PATTERN.matcher(imdbId).matches()) {
            return null
        }

        val normalizedType = NuvioScraper.normalizeMediaType(mediaType)
        val cacheKey = "$normalizedType:$imdbId"
        val now = System.currentTimeMillis()

        // Fast cache hit check
        getCachedMapping(cacheKey, now)?.let { mapping ->
            return mapping.tmdbId.takeIf { it.isNotEmpty() }
        }

        // Coalesce concurrent requests for the same title
        val created = CompletableFuture<String?>()
        val existing = inFlight.putIfAbsent(cacheKey, created)
        if (existing != null) {
            return try {
                existing.get()
            } catch (e: ExecutionException) {
                null
            } catch (_: InterruptedException) {
                Thread.currentThread().interrupt()
                null
            }
        }

        return try {
            val resolved = fetchFromCinemeta(imdbId, normalizedType)
            val mapping = TmdbMapping(
                imdbId = imdbId,
                mediaType = normalizedType,
                tmdbId = resolved.orEmpty(),
                resolvedAtMs = System.currentTimeMillis()
            )
            saveMapping(cacheKey, mapping)
            created.complete(resolved)
            resolved
        } catch (t: Throwable) {
            Log.w(TAG, "TMDB ID lookup failed for $cacheKey", t)
            created.complete(null)
            null
        } finally {
            inFlight.remove(cacheKey, created)
        }
    }

    /**
     * Clears both RAM and persisted TMDB mappings.
     */
    fun clearCache() {
        synchronized(cacheLock) {
            ramCache.clear()
            prefs.edit().remove(KEY_MAP).apply()
        }
    }

    private fun getCachedMapping(cacheKey: String, nowMs: Long): TmdbMapping? {
        synchronized(cacheLock) {
            val entry = ramCache[cacheKey] ?: return null
            val ttl = if (entry.isHit) HIT_TTL_MS else MISS_TTL_MS
            if ((nowMs - entry.resolvedAtMs) > ttl) {
                ramCache.remove(cacheKey)
                return null
            }
            return entry
        }
    }

    private fun saveMapping(cacheKey: String, mapping: TmdbMapping) {
        synchronized(cacheLock) {
            ramCache[cacheKey] = mapping
            persistRamCache()
        }
    }

    private fun loadDiskCacheIntoRam() {
        val raw = prefs.getString(KEY_MAP, "{}").orEmpty()
        runCatching {
            val root = JSONObject(raw)
            val keys = root.keys()
            val now = System.currentTimeMillis()
            synchronized(cacheLock) {
                while (keys.hasNext()) {
                    val key = keys.next()
                    val obj = root.optJSONObject(key) ?: continue
                    val tmdbId = obj.optString("t", "")
                    val resolvedAt = obj.optLong("ts", 0L)
                    val ttl = if (tmdbId.isNotEmpty()) HIT_TTL_MS else MISS_TTL_MS
                    if ((now - resolvedAt) > ttl) continue
                    val parts = key.split(":", limit = 2)
                    if (parts.size != 2) continue
                    ramCache[key] = TmdbMapping(
                        imdbId = parts[1],
                        mediaType = parts[0],
                        tmdbId = tmdbId,
                        resolvedAtMs = resolvedAt
                    )
                }
            }
        }.onFailure {
            Log.w(TAG, "Failed loading TMDB cache from disk", it)
        }
    }

    private fun persistRamCache() {
        runCatching {
            val root = JSONObject()
            val entries = ramCache.entries.toList()
                .sortedByDescending { it.value.resolvedAtMs }
                .take(MAX_DISK_ENTRIES)
            for ((k, v) in entries) {
                val obj = JSONObject()
                obj.put("t", v.tmdbId)
                obj.put("ts", v.resolvedAtMs)
                root.put(k, obj)
            }
            prefs.edit().putString(KEY_MAP, root.toString()).apply()
        }.onFailure {
            Log.w(TAG, "Failed persisting TMDB cache", it)
        }
    }

    private fun fetchFromCinemeta(imdbId: String, normalizedType: String): String? {
        val cinemetaType = if (normalizedType == "movie") "movie" else "series"
        val url = "https://v3-cinemeta.strem.io/meta/$cinemetaType/$imdbId.json"
        val req = Request.Builder()
            .url(url)
            .header("Accept", "application/json")
            .header("User-Agent", "TubeStream-NuvioPlugin/1.0")
            .get()
            .build()

        http.newCall(req).execute().use { res ->
            if (!res.isSuccessful) {
                if (res.code == 404) return null
                throw IOException("Cinemeta HTTP ${res.code}")
            }
            val body = res.body ?: return null
            if (body.contentLength() > MAX_RESPONSE_BYTES) {
                throw IOException("Cinemeta response exceeded safe size limit.")
            }
            val out = ByteArrayOutputStream()
            body.byteStream().use { input ->
                val buf = ByteArray(8 * 1024)
                var total = 0
                while (true) {
                    val n = input.read(buf)
                    if (n < 0) break
                    total += n
                    if (total > MAX_RESPONSE_BYTES) {
                        throw IOException("Cinemeta response exceeded safe size limit.")
                    }
                    out.write(buf, 0, n)
                }
            }
            val json = JSONObject(out.toString(StandardCharsets.UTF_8.name()))
            val meta = json.optJSONObject("meta") ?: return null
            val rawMoviedb = meta.opt("moviedb_id") ?: return null
            val candidate = rawMoviedb.toString().trim()
            return if (NUMERIC_ID_PATTERN.matcher(candidate).matches()) candidate else null
        }
    }

    companion object {
        private const val TAG = "TmdbIdResolver"
        private const val PREFS_NAME = "tubestream_nuvio_tmdb_map_v1"
        private const val KEY_MAP = "imdb_to_tmdb_v1"
        private const val MAX_RAM_ENTRIES = 512
        private const val MAX_DISK_ENTRIES = 1000
        private const val MAX_RESPONSE_BYTES = 256 * 1024

        private const val HIT_TTL_MS = 30L * 24L * 60L * 60L * 1000L
        private const val MISS_TTL_MS = 6L * 60L * 60L * 1000L

        private val IMDB_ID_PATTERN = Pattern.compile("^tt\\d{5,12}$")
        private val NUMERIC_ID_PATTERN = Pattern.compile("^\\d{1,12}$")

        @Volatile
        private var instance: TmdbIdResolver? = null

        @JvmStatic
        fun getInstance(context: Context): TmdbIdResolver {
            return instance ?: synchronized(this) {
                instance ?: TmdbIdResolver(context.applicationContext).also { instance = it }
            }
        }
    }
}
