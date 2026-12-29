package app.tubestream.extension.cloudstream

import android.net.Uri
import android.util.Base64
import app.tubestream.extension.stremio.CloudstreamIdMapStore
import com.lagradost.cloudstream3.HomePageResponse
import com.lagradost.cloudstream3.MainAPI
import com.lagradost.cloudstream3.MainPageRequest
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.SubtitleFile
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.runBlocking
import kotlinx.coroutines.withTimeoutOrNull
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.ConcurrentHashMap

/**
 * Presents each installed CloudStream extension as a Stremio-style addon. Its manifest URL is a
 * reserved address that StremioClient answers from here instead of the network.
 */
object CloudStreamAddon {
    const val BASE = "https://cloudstream.invalid/"
    private const val TIMEOUT_MS = 30_000L
    private const val DETAIL_TTL_MS = 10L * 60L * 1000L

    private val details = ConcurrentHashMap<String, Pair<Long, CloudStreamDetail>>()
    private val pageSizes = ConcurrentHashMap<String, Int>()
    private val subtitleCache = ConcurrentHashMap<String, List<SubtitleFile>>()

    @JvmStatic
    fun isAddonUrl(url: String?): Boolean = url != null && url.startsWith(BASE)

    @JvmStatic
    fun manifestUrl(internalName: String): String = BASE + Uri.encode(internalName) + "/manifest.json"

    @JvmStatic
    fun extensionOf(url: String): String =
        Uri.decode(url.removePrefix(BASE).substringBefore('/').substringBefore('?'))

    /** Answers one addon request. Throws with a readable message when the extension cannot. */
    @JvmStatic
    fun handle(url: String): JSONObject {
        val parts = url.removePrefix(BASE).substringBefore('?').removeSuffix(".json").split('/')
        val name = Uri.decode(parts[0])
        return when (parts.getOrNull(1)) {
            "manifest" -> manifest(name)
            "catalog" -> catalog(name, Uri.decode(parts[3]), parts.drop(4).joinToString("/"))
            "meta" -> meta(name, Uri.decode(parts[3]))
            "stream" -> streams(name, Uri.decode(parts[2]), Uri.decode(parts[3]))
            "subtitles" -> subtitles(Uri.decode(parts[3]))
            else -> error("Unsupported addon request.")
        }
    }

    private fun manifest(name: String): JSONObject {
        val extension = CloudStreamBridge.installedExtensions().firstOrNull { it.internalName == name }
            ?: error("This extension is not installed.")
        val providers = CloudStreamBridge.providersOf(name)
        val types = linkedSetOf("movie", "series")
        val catalogs = JSONArray()
        providers.forEach { (_, api) ->
            val type = catalogType(api)
            types.add(type)
            val key = encode(api.name)
            if (api.hasMainPage) {
                api.mainPage.forEachIndexed { index, section ->
                    catalogs.put(JSONObject()
                        .put("type", type)
                        .put("id", "home.$key.$index")
                        .put("name", section.name.ifBlank { api.name })
                        .put("extra", JSONArray().put(JSONObject().put("name", "skip"))))
                }
            }
            catalogs.put(JSONObject()
                .put("type", type)
                .put("id", "search.$key")
                .put("name", api.name)
                .put("extra", JSONArray().put(JSONObject().put("name", "search").put("isRequired", true))))
        }
        val own = JSONArray().put("cs:${encode(name)}:")
        val typeArray = JSONArray(types.toList())
        fun resource(id: String, prefixes: JSONArray) =
            JSONObject().put("name", id).put("types", typeArray).put("idPrefixes", prefixes)
        return JSONObject()
            .put("id", "cloudstream.$name")
            .put("name", extension.name)
            .put("version", "1.0.${extension.installedVersion ?: extension.version}")
            .put("description", extension.description.ifBlank { "CloudStream extension" })
            .put("types", typeArray)
            .put("catalogs", catalogs)
            .put("resources", JSONArray()
                .put("catalog")
                .put(resource("meta", own))
                .put(resource("stream", JSONArray().put("tt").put(own.getString(0))))
                .put(resource("subtitles", own)))
    }

    private fun catalog(name: String, catalogId: String, extra: String): JSONObject {
        val pieces = catalogId.split('.')
        val api = provider(name, decode(pieces[1]))
        val args = extra.split('&').filter { it.contains('=') }
            .associate { it.substringBefore('=') to Uri.decode(it.substringAfter('=')) }
        val items: List<SearchResponse> = runBlocking(Dispatchers.IO) {
            withTimeoutOrNull(TIMEOUT_MS) {
                if (pieces[0] == "search") {
                    val query = args["search"].orEmpty()
                    if (query.isBlank()) emptyList() else api.search(query, 1)?.items.orEmpty()
                } else {
                    val section = api.mainPage[pieces[2].toInt()]
                    val request = MainPageRequest(section.name, section.data, section.horizontalImages)
                    val skip = args["skip"]?.toIntOrNull() ?: 0
                    val sizeKey = "$name/$catalogId"
                    var response: HomePageResponse? = null
                    var page = 1
                    if (skip > 0) {
                        val size = pageSizes[sizeKey] ?: api.getMainPage(1, request)
                            ?.items?.flatMap { it.list }?.size ?: 0
                        page = if (size > 0) skip / size + 1 else 2
                    }
                    response = api.getMainPage(page, request)
                    val list = response?.items?.flatMap { it.list }.orEmpty()
                    if (page == 1) pageSizes[sizeKey] = list.size
                    list
                }
            } ?: error("${api.name} took too long to answer.")
        }
        val metas = JSONArray()
        items.distinctBy { it.url }.forEach { item ->
            val meta = JSONObject()
                .put("id", metaId(name, api.name, item.url))
                .put("type", CloudStreamBridge.normalizeMediaType(item.type?.toString()))
                .put("name", item.name)
            item.posterUrl?.let { meta.put("poster", it) }
            metas.put(meta)
        }
        return JSONObject().put("metas", metas)
    }

    private fun meta(name: String, id: String): JSONObject {
        val (apiName, url) = parseMetaId(id)
        val detail = detail(name, apiName, url)
        val meta = JSONObject()
            .put("id", id)
            .put("type", detail.mediaType)
            .put("name", detail.title)
        detail.posterUrl?.let { meta.put("poster", it).put("background", it) }
        detail.description?.let { meta.put("description", it) }
        if (detail.mediaType == "series") {
            val videos = JSONArray()
            numbered(detail.episodes).distinctBy { it.season to it.episode }.forEach {
                videos.put(JSONObject()
                    .put("id", "$id:${it.season}:${it.episode}")
                    .put("title", it.label.substringAfter(" · "))
                    .put("season", it.season)
                    .put("episode", it.episode))
            }
            meta.put("videos", videos)
        }
        return JSONObject().put("meta", meta)
    }

    private fun streams(name: String, type: String, videoId: String): JSONObject {
        val subtitles = java.util.Collections.synchronizedList(mutableListOf<SubtitleFile>())
        val sources = if (videoId.startsWith("tt")) {
            // A title from another catalog: look its name up, then search this extension by title.
            val pieces = videoId.split(':')
            val cinemeta = CloudStreamBridge.fetchCinemeta(type, pieces[0])
                ?: error("Could not look up the title for this item.")
            val pinned = CloudStreamBridge.context()
                ?.let { CloudstreamIdMapStore.getInstance(it).getPinnedQueries(pieces[0]) }
            CloudStreamBridge.resolveStreamsByTitle(
                cinemeta.first, cinemeta.second, type,
                pieces.getOrNull(1)?.toIntOrNull(), pieces.getOrNull(2)?.toIntOrNull(),
                pinned, name, subtitles
            )
        } else {
            val (apiName, url) = parseMetaId(videoId)
            val api = provider(name, apiName)
            val episodes = numbered(detail(name, apiName, url).episodes)
            val pieces = videoId.split(':')
            val wanted = if (pieces.size >= 6) {
                val season = pieces[4].toInt()
                val episode = pieces[5].toInt()
                // Sub and dub versions share a number, so every match is resolved
                episodes.filter { it.season == season && it.episode == episode }
            } else episodes.take(1)
            if (wanted.isEmpty()) error("Episode not found.")
            wanted.take(3).flatMap {
                CloudStreamBridge.resolveStreams("$name::${api.name}", url, it.data, subtitles)
            }.distinctBy { it.url }
        }
        subtitleCache[videoId] = subtitles.toList()
        val streams = JSONArray()
        sources.forEach { source ->
            val entry = JSONObject()
                .put("name", "${source.providerName} ${source.quality}")
                .put("title", "${source.quality} · ${source.title}")
                .put("url", source.url)
            val headers = JSONObject(source.headersJson)
            if (headers.length() > 0) {
                entry.put("behaviorHints", JSONObject()
                    .put("proxyHeaders", JSONObject().put("request", headers)))
            }
            streams.put(entry)
        }
        return JSONObject().put("streams", streams)
    }

    private fun subtitles(videoId: String): JSONObject {
        val list = JSONArray()
        subtitleCache[videoId].orEmpty().forEach {
            list.put(JSONObject().put("lang", it.lang).put("url", it.url))
        }
        return JSONObject().put("subtitles", list)
    }

    private fun provider(name: String, apiName: String): MainAPI =
        CloudStreamBridge.providersOf(name).firstOrNull { it.second.name == apiName }?.second
            ?: error("Provider $apiName is not available.")

    private fun detail(name: String, apiName: String, url: String): CloudStreamDetail {
        val key = "$name::$apiName $url"
        details[key]?.let { if (System.currentTimeMillis() - it.first < DETAIL_TTL_MS) return it.second }
        provider(name, apiName)
        val loaded = CloudStreamBridge.loadDetails("$name::$apiName", url)
            ?: error("$apiName could not load this title.")
        if (details.size > 40) details.clear()
        details[key] = System.currentTimeMillis() to loaded
        return loaded
    }

    private fun numbered(episodes: List<CloudStreamEpisode>): List<CloudStreamEpisode> {
        if (episodes.all { it.episode != null }) return episodes.map { it.copy(season = it.season ?: 1) }
        return episodes.mapIndexed { i, it -> it.copy(season = it.season ?: 1, episode = it.episode ?: i + 1) }
    }

    private fun catalogType(api: MainAPI): String {
        val names = api.supportedTypes.map { it.name }
        return when {
            names.any { it.contains("Movie") } -> "movie"
            names.all { it == "Live" } -> "tv"
            else -> "series"
        }
    }

    private fun metaId(name: String, apiName: String, url: String) =
        "cs:${encode(name)}:${encode(apiName)}:${encode(url)}"

    private fun parseMetaId(id: String): Pair<String, String> {
        val pieces = id.split(':')
        require(pieces.size >= 4 && pieces[0] == "cs") { "Unknown item id." }
        return decode(pieces[2]) to decode(pieces[3])
    }

    private fun encode(value: String): String =
        Base64.encodeToString(value.toByteArray(), Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)

    private fun decode(value: String): String =
        String(Base64.decode(value, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING))
}
