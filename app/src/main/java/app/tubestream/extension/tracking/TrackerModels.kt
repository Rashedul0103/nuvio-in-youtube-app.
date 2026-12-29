package app.tubestream.extension.tracking

import android.util.Base64
import org.json.JSONObject
import java.net.URI
import java.security.MessageDigest
import java.security.SecureRandom
import java.time.Instant

enum class TrackerId(val key: String, val displayName: String, val redirectUri: String) {
    TRAKT("trakt", "Trakt", "tubestream://oauth/trakt"),
    SIMKL("simkl", "SIMKL", "tubestream://oauth/simkl");

    companion object {
        @JvmStatic
        fun fromKey(key: String?): TrackerId? = values().firstOrNull { it.key.equals(key, ignoreCase = true) }
    }
}

data class MediaIds(
    val imdb: String? = null,
    val tmdb: Int? = null,
    val trakt: Int? = null,
    val simkl: Int? = null,
    val mal: Int? = null,
    val anilist: Int? = null,
    val kitsu: Int? = null
) {
    fun hasAny(): Boolean =
        !imdb.isNullOrBlank() || tmdb != null || trakt != null || simkl != null || mal != null || anilist != null || kitsu != null

    fun toJson(): JSONObject = JSONObject().apply {
        if (!imdb.isNullOrBlank()) put("imdb", imdb)
        if (tmdb != null) put("tmdb", tmdb)
        if (trakt != null) put("trakt", trakt)
        if (simkl != null) put("simkl", simkl)
        if (mal != null) put("mal", mal)
        if (anilist != null) put("anilist", anilist)
        if (kitsu != null) put("kitsu", kitsu)
    }

    fun preferredMetaId(): String = when {
        !imdb.isNullOrBlank() -> imdb
        kitsu != null -> "kitsu:$kitsu"
        mal != null -> "mal:$mal"
        anilist != null -> "anilist:$anilist"
        tmdb != null -> "tmdb:$tmdb"
        simkl != null -> "simkl:$simkl"
        trakt != null -> "trakt:$trakt"
        else -> ""
    }

    companion object {
        fun fromJson(obj: JSONObject?): MediaIds {
            if (obj == null) return MediaIds()
            return MediaIds(
                imdb = obj.optString("imdb").takeIf { it.isNotBlank() && it != "null" },
                tmdb = obj.optInt("tmdb", 0).takeIf { it > 0 },
                trakt = obj.optInt("trakt", 0).takeIf { it > 0 },
                simkl = obj.optInt("simkl", 0).takeIf { it > 0 },
                mal = obj.optInt("mal", 0).takeIf { it > 0 },
                anilist = obj.optInt("anilist", 0).takeIf { it > 0 },
                kitsu = obj.optInt("kitsu", 0).takeIf { it > 0 }
            )
        }
    }
}

data class MediaRef(
    val metaId: String,
    val videoId: String?,
    val type: String, // "movie" | "series" | "anime"
    val title: String,
    val year: Int?,
    val season: Int?,
    val episode: Int?,
    val ids: MediaIds
) {
    fun isEpisode(): Boolean = season != null && episode != null && season >= 0 && episode > 0
    fun isAnime(): Boolean = type.equals("anime", true) || ids.mal != null || ids.anilist != null || ids.kitsu != null

    fun toJson(): JSONObject = JSONObject().apply {
        put("metaId", metaId)
        put("videoId", videoId.orEmpty())
        put("type", type)
        put("title", title)
        if (year != null) put("year", year)
        if (season != null) put("season", season)
        if (episode != null) put("episode", episode)
        put("ids", ids.toJson())
    }

    companion object {
        fun fromJson(obj: JSONObject): MediaRef = MediaRef(
            metaId = obj.optString("metaId"),
            videoId = obj.optString("videoId").takeIf { it.isNotBlank() },
            type = obj.optString("type", "movie"),
            title = obj.optString("title"),
            year = obj.optInt("year", 0).takeIf { it > 0 },
            season = if (obj.has("season") && !obj.isNull("season")) obj.optInt("season") else null,
            episode = if (obj.has("episode") && !obj.isNull("episode")) obj.optInt("episode") else null,
            ids = MediaIds.fromJson(obj.optJSONObject("ids"))
        )

        @JvmStatic
        fun parse(
            metaId: String?,
            videoId: String?,
            rawType: String?,
            title: String?,
            yearStr: String?,
            imdbOverride: String?
        ): MediaRef {
            val safeMeta = metaId.orEmpty().trim()
            val safeVideo = videoId?.trim()?.takeIf { it.isNotEmpty() }
            val partsSource = safeVideo ?: safeMeta
            val parts = partsSource.split(":")

            var imdb: String? = imdbOverride?.trim()?.takeIf { it.startsWith("tt") }
            var tmdb: Int? = null
            var mal: Int? = null
            var anilist: Int? = null
            var kitsu: Int? = null
            var simkl: Int? = null
            var trakt: Int? = null
            var season: Int? = null
            var episode: Int? = null

            val head = safeMeta.split(":")
            if (head.isNotEmpty()) {
                when {
                    head[0].startsWith("tt") && imdb == null -> imdb = head[0]
                    head[0].equals("tmdb", true) && head.size >= 2 -> tmdb = head[1].toIntOrNull()
                    head[0].equals("mal", true) && head.size >= 2 -> mal = head[1].toIntOrNull()
                    head[0].equals("anilist", true) && head.size >= 2 -> anilist = head[1].toIntOrNull()
                    head[0].equals("kitsu", true) && head.size >= 2 -> kitsu = head[1].toIntOrNull()
                    head[0].equals("simkl", true) && head.size >= 2 -> simkl = head[1].toIntOrNull()
                    head[0].equals("trakt", true) && head.size >= 2 -> trakt = head[1].toIntOrNull()
                }
            }

            if (parts.isNotEmpty()) {
                if (parts[0].startsWith("tt") && imdb == null) imdb = parts[0]
                if (parts[0].equals("kitsu", true) || parts[0].equals("mal", true) || parts[0].equals("anilist", true)) {
                    if (parts.size >= 3) {
                        season = 1
                        episode = parts[2].toIntOrNull()
                    }
                } else if (parts[0].startsWith("tt") && parts.size >= 3) {
                    season = parts[1].toIntOrNull()
                    episode = parts[2].toIntOrNull()
                } else if (parts[0].equals("tmdb", true) && parts.size >= 4) {
                    season = parts[2].toIntOrNull()
                    episode = parts[3].toIntOrNull()
                }
            }

            val normType = when {
                rawType.equals("anime", true) || mal != null || anilist != null || kitsu != null -> "anime"
                rawType.equals("series", true) || rawType.equals("tv", true) || season != null -> "series"
                else -> "movie"
            }

            val parsedYear = yearStr?.trim()?.take(4)?.toIntOrNull()?.takeIf { it in 1888..2100 }
            val ids = MediaIds(imdb = imdb, tmdb = tmdb, trakt = trakt, simkl = simkl, mal = mal, anilist = anilist, kitsu = kitsu)
            return MediaRef(safeMeta, safeVideo, normType, title.orEmpty().trim(), parsedYear, season, episode, ids)
        }
    }
}

data class DeviceCodeSession(
    val provider: TrackerId,
    val userCode: String,
    val deviceCode: String,
    val verificationUrl: String,
    val intervalSec: Int,
    val expiresAtMs: Long
)

data class PollOutcome(
    val state: State,
    val username: String = "",
    val message: String = ""
) {
    enum class State { PENDING, SLOW_DOWN, AUTHORIZED, EXPIRED, ERROR }
}

data class TrackerCallResult(
    val ok: Boolean,
    val httpCode: Int = 0,
    val retryAfterSec: Long = 0L,
    val message: String = ""
)

data class TrackerSyncResult(
    val ok: Boolean,
    val pulledWatched: Int = 0,
    val pulledWatchlist: Int = 0,
    val pulledRatings: Int = 0,
    val pushed: Int = 0,
    val errorCode: Int = 0,
    val message: String = ""
)

data class TrackerStatus(
    val id: TrackerId,
    val configured: Boolean,
    val connected: Boolean,
    val username: String,
    val lastSyncAtMs: Long,
    val scrobbleEnabled: Boolean,
    val syncHistoryEnabled: Boolean,
    val syncRatingsEnabled: Boolean,
    val lastError: String,
    val lastErrorCode: Int,
    val pendingQueueCount: Int
)

interface MediaTracker {
    val id: TrackerId
    fun isConfigured(): Boolean
    fun isConnected(): Boolean
    fun buildBrowserAuthUrl(): String?
    fun completeBrowserAuth(code: String, state: String): PollOutcome
    fun startDevicePairing(): DeviceCodeSession?
    fun pollDevicePairing(session: DeviceCodeSession): PollOutcome
    fun scrobble(action: String, media: MediaRef, progressPct: Double): TrackerCallResult
    fun pushWatched(media: MediaRef, watched: Boolean): TrackerCallResult
    fun pushWatchlist(media: MediaRef, saved: Boolean): TrackerCallResult
    fun pushRating(media: MediaRef, rating: Int): TrackerCallResult
    fun pullAndMerge(): TrackerSyncResult
    fun disconnect(clearCursor: Boolean)
}

object OAuthPkce {
    private val rng = SecureRandom()

    fun generateVerifier(): String {
        val bytes = ByteArray(48)
        rng.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun challengeS256(verifier: String): String {
        val digest = MessageDigest.getInstance("SHA-256").digest(verifier.toByteArray(Charsets.US_ASCII))
        return Base64.encodeToString(digest, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun generateState(): String {
        val bytes = ByteArray(24)
        rng.nextBytes(bytes)
        return Base64.encodeToString(bytes, Base64.URL_SAFE or Base64.NO_WRAP or Base64.NO_PADDING)
    }

    fun equalsConstantTime(expected: String, actual: String): Boolean {
        if (expected.isEmpty() || actual.isEmpty()) return false
        return MessageDigest.isEqual(expected.toByteArray(Charsets.UTF_8), actual.toByteArray(Charsets.UTF_8))
    }
}

object TrackerSecurity {
    private val ALLOWED_VERIFY_HOSTS = setOf("trakt.tv", "www.trakt.tv", "auth.trakt.tv", "simkl.com", "www.simkl.com")
    const val OAUTH_STATE_TTL_MS = 10L * 60L * 1000L

    @JvmStatic
    fun safeVerificationUrl(raw: String?, fallback: String): String {
        val candidate = raw?.trim().orEmpty()
        val uri = runCatching { URI(candidate) }.getOrNull() ?: return fallback
        val scheme = uri.scheme?.lowercase().orEmpty()
        val host = uri.host?.lowercase().orEmpty()
        return if (scheme == "https" && host in ALLOWED_VERIFY_HOSTS) uri.toASCIIString() else fallback
    }

    fun parseIsoMs(raw: String?): Long {
        if (raw.isNullOrBlank()) return 0L
        return runCatching { Instant.parse(raw).toEpochMilli() }.getOrDefault(0L)
    }

    fun formatIsoUtc(ms: Long): String {
        val safe = if (ms > 0L) ms else System.currentTimeMillis()
        return Instant.ofEpochMilli(safe).toString()
    }
}
