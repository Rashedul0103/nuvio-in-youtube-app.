package app.tubestream.extension.nuvio

import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale

/**
 * Metadata for a single scraper inside a Nuvio Local Plugin repository.
 * Note: Raw JS source code is cached separately on app-private internal storage
 * so SharedPreferences stays small and backups never include executable scripts.
 */
data class NuvioScraper(
    val id: String,
    val repoUrl: String,
    val name: String,
    val description: String = "",
    val version: String = "",
    val author: String = "",
    val supportedTypes: List<String> = emptyList(),
    val filename: String = "",
    val resolvedScriptUrl: String = "",
    val enabled: Boolean = true,
    val formats: List<String> = emptyList(),
    val logo: String = "",
    val contentLanguage: List<String> = emptyList(),
    val cachedAtMs: Long = 0L,
    val scriptSha256: String = "",
    val hasCachedScript: Boolean = false,
    val lastError: String = ""
) {
    /**
     * Checks whether this scraper supports the given Stremio/Nuvio media type
     * ("movie", "series" / "tv", or "anime").
     */
    fun supportsType(rawType: String): Boolean {
        if (supportedTypes.isEmpty()) return true
        val normalized = normalizeMediaType(rawType)
        return supportedTypes.any { candidate ->
            val c = normalizeMediaType(candidate)
            c == normalized || (normalized == "anime" && c == "tv")
        }
    }

    fun toJson(): JSONObject = JSONObject().apply {
        put("id", id)
        put("repoUrl", repoUrl)
        put("name", name)
        put("description", description)
        put("version", version)
        put("author", author)
        put("supportedTypes", JSONArray(supportedTypes))
        put("filename", filename)
        put("resolvedScriptUrl", resolvedScriptUrl)
        put("enabled", enabled)
        put("formats", JSONArray(formats))
        put("logo", logo)
        put("contentLanguage", JSONArray(contentLanguage))
        put("cachedAtMs", cachedAtMs)
        put("scriptSha256", scriptSha256)
        put("hasCachedScript", hasCachedScript)
        put("lastError", lastError)
    }

    companion object {
        @JvmStatic
        fun normalizeMediaType(raw: String?): String {
            val t = raw.orEmpty().trim().lowercase(Locale.US)
            return when (t) {
                "series", "show", "tvshow", "tv_show", "tv" -> "tv"
                "anime" -> "anime"
                else -> "movie"
            }
        }

        @JvmStatic
        fun fromJson(obj: JSONObject): NuvioScraper? {
            val id = obj.optString("id", "").trim()
            val repoUrl = obj.optString("repoUrl", "").trim()
            if (id.isEmpty() || repoUrl.isEmpty()) return null
            return NuvioScraper(
                id = id,
                repoUrl = repoUrl,
                name = obj.optString("name", id).ifBlank { id },
                description = obj.optString("description", ""),
                version = obj.optString("version", ""),
                author = obj.optString("author", ""),
                supportedTypes = jsonArrayToStrings(obj.optJSONArray("supportedTypes")),
                filename = obj.optString("filename", ""),
                resolvedScriptUrl = obj.optString("resolvedScriptUrl", ""),
                enabled = obj.optBoolean("enabled", true),
                formats = jsonArrayToStrings(obj.optJSONArray("formats")),
                logo = obj.optString("logo", ""),
                contentLanguage = jsonArrayToStrings(obj.optJSONArray("contentLanguage")),
                cachedAtMs = obj.optLong("cachedAtMs", 0L),
                scriptSha256 = obj.optString("scriptSha256", ""),
                hasCachedScript = obj.optBoolean("hasCachedScript", false),
                lastError = obj.optString("lastError", "")
            )
        }

        internal fun jsonArrayToStrings(arr: JSONArray?): List<String> {
            if (arr == null || arr.length() == 0) return emptyList()
            val out = ArrayList<String>(arr.length())
            for (i in 0 until arr.length()) {
                val value = arr.optString(i, "").trim()
                if (value.isNotEmpty()) out.add(value)
            }
            return out
        }
    }
}

/**
 * A subscribed Nuvio Local Plugin repository parsed from its manifest.json.
 */
data class NuvioRepo(
    val manifestUrl: String,
    val name: String,
    val version: String = "",
    val author: String = "",
    val enabled: Boolean = true,
    val lastUpdatedMs: Long = 0L,
    val lastError: String = "",
    val scrapers: List<NuvioScraper> = emptyList()
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("manifestUrl", manifestUrl)
        put("name", name)
        put("version", version)
        put("author", author)
        put("enabled", enabled)
        put("lastUpdatedMs", lastUpdatedMs)
        put("lastError", lastError)
        val arr = JSONArray()
        scrapers.forEach { arr.put(it.toJson()) }
        put("scrapers", arr)
    }

    /** Metadata-only summary suitable for Google Drive backup snapshots (no JS code). */
    fun toBackupSummaryJson(): JSONObject = JSONObject().apply {
        put("manifestUrl", manifestUrl)
        put("name", name)
        put("enabled", enabled)
        val enabledIds = JSONArray()
        val disabledIds = JSONArray()
        scrapers.forEach { s ->
            if (s.enabled) enabledIds.put(s.id) else disabledIds.put(s.id)
        }
        put("enabledScrapers", enabledIds)
        put("disabledScrapers", disabledIds)
    }

    companion object {
        @JvmStatic
        fun fromJson(obj: JSONObject): NuvioRepo? {
            val manifestUrl = obj.optString("manifestUrl", "").trim()
            if (manifestUrl.isEmpty()) return null
            val scrapersArr = obj.optJSONArray("scrapers")
            val scrapers = ArrayList<NuvioScraper>(scrapersArr?.length() ?: 0)
            if (scrapersArr != null) {
                for (i in 0 until scrapersArr.length()) {
                    val sObj = scrapersArr.optJSONObject(i) ?: continue
                    val parsed = NuvioScraper.fromJson(sObj) ?: continue
                    scrapers.add(parsed)
                }
            }
            return NuvioRepo(
                manifestUrl = manifestUrl,
                name = obj.optString("name", manifestUrl).ifBlank { manifestUrl },
                version = obj.optString("version", ""),
                author = obj.optString("author", ""),
                enabled = obj.optBoolean("enabled", true),
                lastUpdatedMs = obj.optLong("lastUpdatedMs", 0L),
                lastError = obj.optString("lastError", ""),
                scrapers = scrapers
            )
        }
    }
}

/**
 * Normalized stream item stored in RAM and SQLite cache tiers.
 * Mirrors the fields needed to construct Stremio StreamCandidate entries in Phase 3.
 */
data class NuvioCachedStream(
    val addonName: String,
    val title: String,
    val url: String,
    val quality: String = "",
    val tags: String = "",
    val sizeBytes: Long = 0L,
    val headersJson: String = "",
    val languages: List<String> = emptyList(),
    val format: String = ""
) {
    fun toJson(): JSONObject = JSONObject().apply {
        put("addonName", addonName)
        put("title", title)
        put("url", url)
        put("quality", quality)
        put("tags", tags)
        put("sizeBytes", sizeBytes)
        put("headersJson", headersJson)
        put("languages", JSONArray(languages))
        put("format", format)
    }

    companion object {
        @JvmStatic
        fun fromJson(obj: JSONObject): NuvioCachedStream? {
            val url = obj.optString("url", "").trim()
            if (url.isEmpty()) return null
            return NuvioCachedStream(
                addonName = obj.optString("addonName", "Nuvio Plugin"),
                title = obj.optString("title", ""),
                url = url,
                quality = obj.optString("quality", ""),
                tags = obj.optString("tags", ""),
                sizeBytes = obj.optLong("sizeBytes", 0L),
                headersJson = obj.optString("headersJson", ""),
                languages = NuvioScraper.jsonArrayToStrings(obj.optJSONArray("languages")),
                format = obj.optString("format", "")
            )
        }

        @JvmStatic
        fun listToJsonString(streams: List<NuvioCachedStream>): String {
            val arr = JSONArray()
            streams.forEach { arr.put(it.toJson()) }
            return arr.toString()
        }

        @JvmStatic
        fun listFromJsonString(raw: String?): List<NuvioCachedStream> {
            if (raw.isNullOrBlank()) return emptyList()
            return runCatching {
                val arr = JSONArray(raw)
                val out = ArrayList<NuvioCachedStream>(arr.length())
                for (i in 0 until arr.length()) {
                    val obj = arr.optJSONObject(i) ?: continue
                    val stream = fromJson(obj) ?: continue
                    out.add(stream)
                }
                out
            }.getOrDefault(emptyList())
        }
    }
}

/**
 * Result wrapper returned by [NuvioStreamCache] for stale-while-revalidate lookups.
 */
data class NuvioCacheResult(
    val streams: List<NuvioCachedStream>,
    val fromCache: Boolean,
    val isStale: Boolean,
    val ageMs: Long,
    val tier: String
)

/**
 * Cached mapping between an IMDb identifier (e.g., "tt1375666") and a numeric TMDB ID.
 */
data class TmdbMapping(
    val imdbId: String,
    val mediaType: String,
    val tmdbId: String,
    val resolvedAtMs: Long
) {
    val isHit: Boolean get() = tmdbId.isNotEmpty()
}
