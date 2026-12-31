package app.tubestream.extension.nuvio

import android.content.Context
import app.tubestream.extension.stremio.AddonStore
import app.tubestream.extension.stremio.StremioClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicLong

/**
 * Virtual Stremio addon bridge exposing installed Nuvio Local Plugin scrapers
 * inside TubeStream's standard addon & stream picker pipeline.
 *
 * Uses the exact same virtual manifest pattern as CloudStreamBridge:
 *   tubestream://nuvio-plugins/manifest.json
 */
object NuvioPluginBridge {
    const val VIRTUAL_MANIFEST_URL: String = NuvioPluginStore.VIRTUAL_MANIFEST_URL
    private const val VIRTUAL_ADDON_ID = "app.tubestream.nuvio.localplugins"
    private const val VIRTUAL_ADDON_NAME = "Plugins"
    private const val VIRTUAL_ADDON_VERSION = "1.0.0"

    private val forceRefreshEpoch = AtomicLong(0L)
    private val refreshedAtEpoch = ConcurrentHashMap<String, Long>()

    /**
     * Marks all cached Nuvio plugin lookups to bypass the cache once on their next fetch
     * (triggered by Retry / Reload / pull-to-refresh in the stream picker).
     */
    /**
     * "Test Provider": runs one source against a known movie (The Matrix) or first episode,
     * skipping the cache. Returns "title" + newline + "url" per result. Blocks; call off the UI thread.
     */
    @JvmStatic
    fun testProvider(context: Context, repoUrl: String, scraperId: String): List<String> {
        val store = NuvioPluginStore.getInstance(context)
        val scraper = store.getRepos().firstOrNull { it.manifestUrl == repoUrl }
            ?.scrapers?.firstOrNull { it.id == scraperId }
            ?: throw IllegalStateException("Provider not found.")
        val movie = scraper.supportsType("movie")
        val streams = kotlinx.coroutines.runBlocking {
            NuvioJsEngine.getInstance(context).runScraper(
                scraper, "603", if (movie) "movie" else "tv", 1, 1, 20_000L
            )
        }
        return streams.map { "${it.title.ifBlank { it.addonName }}\n${it.url}" }
    }

    @JvmStatic
    fun requestForceRefresh() {
        forceRefreshEpoch.incrementAndGet()
        refreshedAtEpoch.clear()
    }

    @JvmStatic
    fun isVirtualManifestUrl(rawUrl: String?): Boolean {
        val clean = rawUrl?.trim()?.lowercase(Locale.US).orEmpty()
        return clean == VIRTUAL_MANIFEST_URL.lowercase(Locale.US) ||
            clean == "tubestream://nuvio-plugins" ||
            clean == "tubestream://nuvio-plugins/"
    }

    /**
     * Ensures the virtual Nuvio Local Plugins addon entry is registered in [AddonStore]
     * whenever the user installs a plugin repo, and enables it if currently missing.
     */
    @JvmStatic
    fun ensureRegisteredInAddonStore(context: Context) {
        val store = AddonStore.getInstance(context.applicationContext)
        if (!store.manifestUrls.contains(VIRTUAL_MANIFEST_URL)) {
            store.addManifestUrl(VIRTUAL_MANIFEST_URL)
        }
    }

    /**
     * Builds the virtual Stremio v3 manifest describing enabled Nuvio local plugins.
     */
    @JvmStatic
    fun buildVirtualManifest(context: Context?): JSONObject {
        val manifest = JSONObject()
        val ctx = context?.applicationContext
        val pluginStore = ctx?.let { NuvioPluginStore.getInstance(it) }
        val consented = pluginStore?.hasUserConsent() == true
        val enabledCount = pluginStore?.getEnabledScrapers()?.size ?: 0
        val cachedCount = pluginStore?.getEnabledScrapers()?.count { it.hasCachedScript } ?: 0

        val description = when {
            !consented -> "Local JS plugin runner (accept third-party plugin notice in Settings)."
            enabledCount == 0 -> "Built-in Nuvio local plugin runner. Add a manifest.json repo in Settings."
            cachedCount == 0 -> "$enabledCount scraper(s) enabled — refresh repo in Settings to cache scripts."
            else -> "$cachedCount local JS scraper(s) active with RAM + SQLite fast caching."
        }

        val types = JSONArray().apply {
            put("movie")
            put("series")
            put("anime")
        }
        val idPrefixes = JSONArray().apply {
            put("tt")
            put("tmdb:")
        }
        val streamResource = JSONObject().apply {
            put("name", "stream")
            put("types", types)
            put("idPrefixes", idPrefixes)
        }

        manifest.put("id", VIRTUAL_ADDON_ID)
        manifest.put("version", VIRTUAL_ADDON_VERSION)
        manifest.put("name", VIRTUAL_ADDON_NAME)
        manifest.put("description", description)
        manifest.put("types", types)
        manifest.put("resources", JSONArray().put(streamResource))
        manifest.put("catalogs", JSONArray())
        manifest.put("idPrefixes", idPrefixes)
        return manifest
    }

    /**
     * Fetches streams from enabled Nuvio local plugins for a Stremio request `(type, videoId)`.
     */
    @JvmStatic
    fun fetchStreamsBatch(
        context: Context?,
        type: String?,
        videoId: String?
    ): StremioClient.Result<StremioClient.StreamBatch> =
        fetchStreamsBatch(context, type, videoId, false)

    /**
     * Fetches streams with optional cache bypass for explicit Retry/Reload actions.
     */
    @JvmStatic
    fun fetchStreamsBatch(
        context: Context?,
        type: String?,
        videoId: String?,
        forceRefresh: Boolean
    ): StremioClient.Result<StremioClient.StreamBatch> {
        val ctx = context?.applicationContext
            ?: return StremioClient.Result.fail("Nuvio plugin bridge not initialized.")
        val pluginStore = NuvioPluginStore.getInstance(ctx)
        if (!pluginStore.hasUserConsent()) {
            return StremioClient.Result.fail("Accept the third-party Nuvio plugin notice in Settings first.")
        }

        pluginStore.refreshStaleReposInBackground()

        val enabledScrapers = pluginStore.getEnabledScrapers(type).filter { it.hasCachedScript }
        if (enabledScrapers.isEmpty()) {
            return StremioClient.Result.ok(StremioClient.StreamBatch())
        }

        val parsed = parseVideoId(type, videoId)
            ?: return StremioClient.Result.ok(StremioClient.StreamBatch())

        val refreshKey = "${parsed.mediaType}:${parsed.baseId}:${parsed.season}:${parsed.episode}"
        val epoch = forceRefreshEpoch.get()
        val effectiveForce = forceRefresh || (epoch > 0L && refreshedAtEpoch.put(refreshKey, epoch) != epoch)

        return try {
            val outcome = NuvioJsEngine.getInstance(ctx).resolveStreamsBlocking(
                mediaType = parsed.mediaType,
                itemId = parsed.baseId,
                season = parsed.season,
                episode = parsed.episode,
                forceRefresh = effectiveForce
            )
            val batch = StremioClient.StreamBatch()
            for (stream in outcome.streams) {
                val candidate = toStreamCandidate(stream) ?: continue
                batch.httpStreams.add(candidate)
            }
            StremioClient.Result.ok(batch)
        } catch (t: Throwable) {
            StremioClient.Result.fail("Nuvio plugin error: ${t.message ?: "execution failed"}")
        }
    }

    /**
     * Clears both the two-tier stream cache and IMDb-to-TMDB ID cache.
     */
    @JvmStatic
    fun clearAllCaches(context: Context?) {
        val ctx = context?.applicationContext ?: return
        NuvioStreamCache.getInstance(ctx).clearAll()
        TmdbIdResolver.getInstance(ctx).clearCache()
    }

    internal data class ParsedVideoId(
        val baseId: String,
        val mediaType: String,
        val season: Int,
        val episode: Int
    )

    internal fun parseVideoId(rawType: String?, rawVideoId: String?): ParsedVideoId? {
        val cleanId = rawVideoId?.trim().orEmpty()
        if (cleanId.isEmpty()) return null
        val mediaType = NuvioScraper.normalizeMediaType(rawType)

        // Support "tmdb:1396:1:2" and "tmdb:27205"
        if (cleanId.startsWith("tmdb:", ignoreCase = true)) {
            val rest = cleanId.substring(5).split(":")
            val numeric = rest.getOrNull(0)?.trim().orEmpty()
            if (numeric.isEmpty()) return null
            val s = rest.getOrNull(1)?.toIntOrNull() ?: 0
            val e = rest.getOrNull(2)?.toIntOrNull() ?: 0
            return ParsedVideoId("tmdb:$numeric", mediaType, s, e)
        }

        // Standard Stremio IMDb format: "tt1375666" or "tt0903747:1:2"
        val parts = cleanId.split(":")
        val baseId = parts.getOrNull(0)?.trim().orEmpty()
        if (baseId.isEmpty()) return null
        val s = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val e = parts.getOrNull(2)?.toIntOrNull() ?: 0
        return ParsedVideoId(baseId, mediaType, s, e)
    }

    private fun toStreamCandidate(stream: NuvioCachedStream): StremioClient.StreamCandidate? {
        val url = stream.url.trim()
        if (!url.startsWith("https://", ignoreCase = true) &&
            !url.startsWith("http://", ignoreCase = true)
        ) {
            return null
        }

        val combinedMeta = listOf(stream.title, stream.addonName, stream.quality, stream.tags, stream.format)
            .filter { it.isNotBlank() }
            .joinToString(" ")

        val quality = stream.quality.trim()
            .takeIf { it.isNotEmpty() && !it.equals("auto", ignoreCase = true) }
            ?: StremioClient.detectQuality(combinedMeta)

        val baseTags = stream.tags.trim().ifBlank { StremioClient.detectMediaTags(combinedMeta) }
        val fmtUpper = stream.format.trim().uppercase(Locale.US)
        val tags = when {
            fmtUpper.isEmpty() -> baseTags
            baseTags.uppercase(Locale.US).contains(fmtUpper) -> baseTags
            fmtUpper in setOf("HLS", "M3U8", "MP4", "MKV", "DASH") -> {
                if (baseTags.isEmpty()) fmtUpper else "$baseTags · $fmtUpper"
            }
            else -> baseTags
        }

        val languages = if (stream.languages.isNotEmpty()) {
            stream.languages.joinToString(",") { it.trim().lowercase(Locale.US) }
        } else {
            StremioClient.detectLanguages(combinedMeta)
        }

        val displayTitle = stream.title.replace("\n", " · ").trim()
            .ifBlank { "Nuvio Plugin Stream" }

        return StremioClient.StreamCandidate(
            stream.addonName.ifBlank { VIRTUAL_ADDON_NAME },
            displayTitle,
            url,
            quality,
            tags,
            stream.sizeBytes.coerceAtLeast(0L),
            stream.headersJson,
            languages
        )
    }
}
