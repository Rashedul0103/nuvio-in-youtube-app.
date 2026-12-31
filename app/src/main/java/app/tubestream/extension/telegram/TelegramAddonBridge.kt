package app.tubestream.extension.telegram

import android.content.Context
import app.tubestream.extension.cloudstream.CloudStreamBridge
import app.tubestream.extension.stremio.AddonStore
import app.tubestream.extension.stremio.StremioClient
import org.json.JSONArray
import org.json.JSONObject
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap

/**
 * Virtual Stremio addon bridge (`tubestream://telegram/manifest.json`) that automatically exposes
 * matching Telegram videos inside TubeStream Details alongside Stremio, CloudStream, and Nuvio.
 */
object TelegramAddonBridge {
    const val VIRTUAL_MANIFEST_URL = "tubestream://telegram/manifest.json"

    private data class TitleMeta(val title: String, val year: Int)

    private val cinemetaCache = ConcurrentHashMap<String, TitleMeta>()
    private val pinnedQueryOverrides = ConcurrentHashMap<String, String>()

    @JvmStatic
    fun isVirtualManifestUrl(rawUrl: String?): Boolean {
        if (rawUrl == null) return false
        val clean = rawUrl.trim().lowercase(Locale.US)
        return clean == VIRTUAL_MANIFEST_URL
            || clean == "tubestream://telegram"
            || clean == "tubestream://telegram/"
    }

    @JvmStatic
    fun ensureRegisteredInAddonStore(context: Context) {
        val store = AddonStore.getInstance(context.applicationContext)
        if (!store.manifestUrls.contains(VIRTUAL_MANIFEST_URL)) {
            store.addManifestUrl(VIRTUAL_MANIFEST_URL)
        }
    }

    @JvmStatic
    fun removeFromAddonStore(context: Context) {
        val store = AddonStore.getInstance(context.applicationContext)
        if (store.manifestUrls.contains(VIRTUAL_MANIFEST_URL)) {
            store.removeManifestUrl(VIRTUAL_MANIFEST_URL)
        }
    }

    @JvmStatic
    fun setCustomMatchQuery(imdbOrMetaId: String, query: String) {
        if (query.isBlank()) pinnedQueryOverrides.remove(imdbOrMetaId)
        else pinnedQueryOverrides[imdbOrMetaId] = query.trim()
    }

    @JvmStatic
    fun buildVirtualManifest(context: Context?): JSONObject {
        val ctx = context?.applicationContext
        val mode = if (ctx != null) TelegramSessionManager.getInstance(ctx).getActiveMode() else TelegramMode.NONE
        val count = if (ctx != null && mode != TelegramMode.NONE) {
            TelegramIndexDb.getInstance(ctx).getTotalIndexedCount(mode.id)
        } else 0
        val desc = if (mode == TelegramMode.NONE) {
            "Connect Telegram in Settings → Telegram for zero-host direct MTProto streaming."
        } else {
            "In-app Telegram (${mode.label}) · $count indexed files"
        }
        return JSONObject()
            .put("id", "app.tubestream.telegram.direct")
            .put("version", "1.0.0")
            .put("name", "Telegram (Direct)")
            .put("description", desc)
            .put("types", JSONArray().put("movie").put("series"))
            .put("catalogs", JSONArray())
            .put(
                "resources",
                JSONArray().put(
                    JSONObject()
                        .put("name", "stream")
                        .put("types", JSONArray().put("movie").put("series"))
                        .put("idPrefixes", JSONArray().put("tt"))
                )
            )
    }

    @JvmStatic
    fun fetchStreamsBatch(
        context: Context?,
        type: String?,
        videoId: String?
    ): StremioClient.Result<StremioClient.StreamBatch> {
        val ctx = context?.applicationContext
            ?: return StremioClient.Result.ok(StremioClient.StreamBatch())
        val mgr = TelegramSessionManager.getInstance(ctx)
        val mode = mgr.getActiveMode()
        if (mode == TelegramMode.NONE || !mgr.hasCredentials()) {
            return StremioClient.Result.ok(StremioClient.StreamBatch())
        }
        val parsed = parseVideoId(type, videoId)
            ?: return StremioClient.Result.ok(StremioClient.StreamBatch())

        val customQuery = pinnedQueryOverrides[parsed.imdbId].orEmpty()
        val meta = if (customQuery.isNotEmpty()) {
            TitleMeta(customQuery, 0)
        } else {
            resolveCinemetaTitle(parsed.mediaType, parsed.imdbId)
                ?: return StremioClient.Result.ok(StremioClient.StreamBatch())
        }

        val isSeries = parsed.mediaType == "series"
        val candidates = mgr.indexDb.findCandidatesForAutoMatch(
            sourceMode = mode.id,
            titleQuery = meta.title,
            isSeries = isSeries,
            season = parsed.season,
            episode = parsed.episode
        )

        val scored = candidates.mapNotNull { item ->
            val score = TelegramFilenameParser.scoreMatch(
                item = item,
                targetTitle = meta.title,
                targetYear = meta.year,
                isSeries = isSeries,
                targetSeason = parsed.season,
                targetEpisode = parsed.episode,
                customQuery = customQuery
            )
            if (score > 0) score to item else null
        }.sortedByDescending { it.first }
            .take(15)

        val batch = StremioClient.StreamBatch()
        for ((_, item) in scored) {
            val tagParts = ArrayList<String>()
            if (item.tags.isNotBlank()) tagParts.add(item.tags)
            if (item.chatTitle.isNotBlank()) tagParts.add(item.chatTitle)
            if (mode == TelegramMode.BOT) tagParts.add("Bot")
            val tags = tagParts.joinToString(" · ")
            val qualityLabel = item.quality.ifBlank { "Telegram" }
            val displayLabel = item.fileName.ifBlank { item.displayTitle }
            batch.httpStreams.add(
                StremioClient.StreamCandidate(
                    "Telegram",
                    displayLabel,
                    item.streamUri,
                    qualityLabel,
                    tags,
                    item.sizeBytes,
                    "",
                    item.languages
                )
            )
        }
        return StremioClient.Result.ok(batch)
    }

    private data class ParsedId(val mediaType: String, val imdbId: String, val season: Int, val episode: Int)

    private fun parseVideoId(rawType: String?, rawVideoId: String?): ParsedId? {
        val vid = rawVideoId?.trim().orEmpty()
        if (!vid.startsWith("tt")) return null
        val parts = vid.split(':')
        val imdb = parts[0]
        if (imdb.length < 4) return null
        val season = parts.getOrNull(1)?.toIntOrNull() ?: 0
        val episode = parts.getOrNull(2)?.toIntOrNull() ?: 0
        val mediaType = if (rawType.equals("series", true) || (season > 0 && episode > 0)) "series" else "movie"
        return ParsedId(mediaType, imdb, season, episode)
    }

    private fun resolveCinemetaTitle(mediaType: String, imdbId: String): TitleMeta? {
        val key = "$mediaType:$imdbId"
        cinemetaCache[key]?.let { return it }
        val (name, yearRaw) = CloudStreamBridge.fetchCinemeta(mediaType, imdbId) ?: return null
        val cleanName = name.trim()
        if (cleanName.isEmpty()) return null
        val year = yearRaw?.let { Regex("(19\\d{2}|20\\d{2})").find(it)?.value?.toIntOrNull() } ?: 0
        return TitleMeta(cleanName, year).also { cinemetaCache[key] = it }
    }
}
