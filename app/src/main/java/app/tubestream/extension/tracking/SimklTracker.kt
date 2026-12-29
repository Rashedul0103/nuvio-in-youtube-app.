package app.tubestream.extension.tracking

import android.content.Context
import android.util.Log
import app.tubestream.extension.account.SecureTokenStore
import app.tubestream.extension.stremio.LibraryStore
import app.tubestream.nuvio.BuildConfig
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONArray
import org.json.JSONObject
import java.net.URLEncoder
import java.util.concurrent.TimeUnit

/**
 * SIMKL API adapter using PIN OAuth (no redirect URI needed on sideloaded APKs).
 *
 * Covers movies, TV shows, AND anime with cross-service IDs (IMDb, TMDB, MAL, AniList, Kitsu),
 * generous free-tier watchlists (500 API req/day), scrobbling, and 1-10 ratings.
 */
class SimklTracker(private val context: Context) : MediaTracker {
    override val id: TrackerId = TrackerId.SIMKL

    companion object {
        private const val TAG = "TubeStreamSimkl"
        private const val API_BASE = "https://api.simkl.com"
        private const val FALLBACK_VERIFY_URL = "https://simkl.com/pin"
        private const val K_ACCESS = "simkl_access_token"
        private const val K_USER = "simkl_username"
        private const val K_CLIENT_ID = "simkl_custom_client_id"
        private const val K_LAST_SYNC = "simkl_last_sync_ms"
        private const val K_LAST_ACTIVITIES = "simkl_last_activities"
        private const val K_SCROBBLE = "simkl_opt_scrobble"
        private const val K_HISTORY = "simkl_opt_history"
        private const val K_RATINGS = "simkl_opt_ratings"
        private const val K_LAST_ERROR = "simkl_last_error"
        private const val K_LAST_ERROR_CODE = "simkl_last_error_code"
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    private fun clientId(): String =
        SecureTokenStore.getEncrypted(K_CLIENT_ID, context).ifBlank { BuildConfig.SIMKL_CLIENT_ID }.trim()

    fun setCustomClientId(id: String) {
        SecureTokenStore.putEncrypted(K_CLIENT_ID, id.trim(), context)
    }

    override fun isConfigured(): Boolean = clientId().isNotEmpty()

    override fun isConnected(): Boolean =
        SecureTokenStore.getEncrypted(K_ACCESS, context).isNotEmpty()

    fun getUsername(): String = SecureTokenStore.getString(K_USER, "", context)
    fun getLastSyncMs(): Long = SecureTokenStore.getLong(K_LAST_SYNC, 0L, context)
    fun getLastError(): String = SecureTokenStore.getString(K_LAST_ERROR, "", context)
    fun getLastErrorCode(): Int = SecureTokenStore.getLong(K_LAST_ERROR_CODE, 0L, context).toInt()
    fun isScrobbleEnabled(): Boolean = SecureTokenStore.getBoolean(K_SCROBBLE, true, context)
    fun isHistorySyncEnabled(): Boolean = SecureTokenStore.getBoolean(K_HISTORY, true, context)
    fun isRatingsSyncEnabled(): Boolean = SecureTokenStore.getBoolean(K_RATINGS, true, context)

    fun setFeatureToggle(feature: String, enabled: Boolean) {
        when (feature) {
            "scrobble" -> SecureTokenStore.putBoolean(K_SCROBBLE, enabled, context)
            "history" -> SecureTokenStore.putBoolean(K_HISTORY, enabled, context)
            "ratings" -> SecureTokenStore.putBoolean(K_RATINGS, enabled, context)
        }
    }

    override fun startDevicePairing(): DeviceCodeSession? {
        val cid = clientId()
        if (cid.isEmpty()) return null
        return runCatching {
            val req = Request.Builder()
                .url(buildUrl("/oauth/pin"))
                .header("User-Agent", "tubestream/${BuildConfig.VERSION_NAME}")
                .get()
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    recordError(res.code, "Could not start SIMKL pairing (HTTP ${res.code}).")
                    return null
                }
                val json = JSONObject(res.body?.string().orEmpty())
                val userCode = json.optString("user_code")
                if (userCode.isBlank()) return null
                val verifyUrl = TrackerSecurity.safeVerificationUrl(json.optString("verification_url"), FALLBACK_VERIFY_URL)
                val interval = json.optInt("interval", 5).coerceIn(3, 30)
                val expiresIn = json.optLong("expires_in", 900L).coerceIn(60L, 1800L)
                DeviceCodeSession(
                    provider = TrackerId.SIMKL,
                    userCode = userCode,
                    deviceCode = userCode,
                    verificationUrl = verifyUrl,
                    intervalSec = interval,
                    expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
                )
            }
        }.onFailure {
            Log.w(TAG, "PIN start failed", it)
            recordError(0, "Network error while starting SIMKL pairing.")
        }.getOrNull()
    }

    override fun pollDevicePairing(session: DeviceCodeSession): PollOutcome {
        if (!isConfigured()) return PollOutcome(PollOutcome.State.ERROR, message = "SIMKL client ID is missing.")
        if (System.currentTimeMillis() >= session.expiresAtMs) {
            return PollOutcome(PollOutcome.State.EXPIRED, message = "PIN expired. Try again.")
        }
        return runCatching {
            val safeCode = URLEncoder.encode(session.userCode, "UTF-8")
            val req = Request.Builder()
                .url(buildUrl("/oauth/pin/$safeCode"))
                .header("User-Agent", "tubestream/${BuildConfig.VERSION_NAME}")
                .get()
                .build()
            http.newCall(req).execute().use { res ->
                if (res.code == 429) return PollOutcome(PollOutcome.State.SLOW_DOWN)
                if (!res.isSuccessful) return PollOutcome(PollOutcome.State.ERROR, message = "SIMKL returned HTTP ${res.code}.")
                val json = JSONObject(res.body?.string().orEmpty())
                val result = json.optString("result", "")
                val token = json.optString("access_token", "")
                if (result.equals("OK", true) && token.isNotBlank()) {
                    SecureTokenStore.putEncrypted(K_ACCESS, token, context)
                    val username = fetchUsername(token)
                    if (username.isNotBlank()) SecureTokenStore.putString(K_USER, username, context)
                    clearError()
                    PollOutcome(PollOutcome.State.AUTHORIZED, username = username.ifBlank { "SIMKL user" })
                } else {
                    val msg = json.optString("message", "").lowercase()
                    if (msg.contains("expired")) PollOutcome(PollOutcome.State.EXPIRED, message = "PIN expired. Try again.")
                    else PollOutcome(PollOutcome.State.PENDING)
                }
            }
        }.getOrElse {
            PollOutcome(PollOutcome.State.ERROR, message = "Network error while checking SIMKL PIN.")
        }
    }

    override fun scrobble(action: String, media: MediaRef, progressPct: Double): TrackerCallResult {
        if (!isConnected() || !isScrobbleEnabled() || !media.ids.hasAny()) return TrackerCallResult(true)
        val clamped = progressPct.coerceIn(0.0, 100.0)
        if (action == "stop" && clamped < 1.0) return TrackerCallResult(true)

        val body = JSONObject().apply {
            put("progress", Math.round(clamped * 100.0) / 100.0)
            if (media.isEpisode()) {
                put("show", buildItemObject(media))
                put("episode", JSONObject().put("season", media.season).put("number", media.episode))
            } else {
                put("movie", buildItemObject(media))
            }
        }
        return authorizedPost("/scrobble/$action", body)
    }

    override fun pushWatched(media: MediaRef, watched: Boolean): TrackerCallResult {
        if (!isConnected() || !isHistorySyncEnabled() || !media.ids.hasAny()) return TrackerCallResult(true)
        val path = if (watched) "/sync/history" else "/sync/history/remove"
        return authorizedPost(path, buildSyncContainer(media, toWatchlist = false))
    }

    override fun pushWatchlist(media: MediaRef, saved: Boolean): TrackerCallResult {
        if (!isConnected() || !isHistorySyncEnabled() || !media.ids.hasAny()) return TrackerCallResult(true)
        val path = if (saved) "/sync/add-to-list" else "/sync/history/remove"
        return authorizedPost(path, buildSyncContainer(media, toWatchlist = saved))
    }

    override fun pushRating(media: MediaRef, rating: Int): TrackerCallResult {
        if (!isConnected() || !isRatingsSyncEnabled() || !media.ids.hasAny()) return TrackerCallResult(true)
        val remove = rating <= 0
        val path = if (remove) "/sync/ratings/remove" else "/sync/ratings"
        return authorizedPost(path, buildSyncContainer(media, rating = if (remove) null else rating.coerceIn(1, 10)))
    }

    override fun pullAndMerge(): TrackerSyncResult {
        if (!isConnected()) return TrackerSyncResult(false, message = "SIMKL is not connected.")
        val lib = LibraryStore.getInstance(context)
        var pulledWatched = 0
        var pulledWatchlist = 0
        var pulledRatings = 0
        var pushed = 0

        // Check lightweight /sync/activities first to save the 500 req/day quota.
        val actRes = authorizedGet("/sync/activities")
        if (actRes.code == 401) return failSync(401, "SIMKL session expired. Please reconnect.")
        val prevAct = SecureTokenStore.getString(K_LAST_ACTIVITIES, "", context)
        val actChanged = actRes.code != 200 || actRes.body != prevAct

        if (isHistorySyncEnabled() && actChanged) {
            for (bucket in listOf("movies", "shows", "anime")) {
                val res = authorizedGet("/sync/all-items/$bucket?extended=full")
                if (res.code == 429) return failSync(429, "SIMKL rate limit reached. Try again later.")
                if (res.code != 200) continue
                runCatching {
                    val root = JSONObject(res.body)
                    val arr = root.optJSONArray(bucket) ?: return@runCatching
                    for (i in 0 until arr.length()) {
                        val row = arr.optJSONObject(i) ?: continue
                        val status = row.optString("status", "")
                        val mediaKey = when (bucket) {
                            "movies" -> "movie"
                            "anime" -> "show"
                            else -> "show"
                        }
                        val item = row.optJSONObject(mediaKey) ?: continue
                        val ids = item.optJSONObject("ids") ?: continue
                        val metaId = preferredIdFromSimkl(ids)
                        if (metaId.isBlank()) continue
                        val title = item.optString("title", "")
                        val year = item.optInt("year", 0).takeIf { it > 0 }?.toString() ?: ""
                        val updatedMs = TrackerSecurity.parseIsoMs(row.optString("last_watched_at").ifBlank { row.optString("added_to_watchlist_at") })
                        val localType = if (bucket == "movies") "movie" else if (bucket == "anime") "anime" else "series"

                        if (status == "completed") {
                            if (lib.applyRemoteWatched(metaId, true, updatedMs)) pulledWatched++
                        } else if (status == "plantowatch" || status == "watching" || status == "hold") {
                            val si = LibraryStore.SavedItem().apply {
                                this.id = metaId
                                this.type = localType
                                this.name = title
                                this.year = year
                                this.savedAt = updatedMs
                            }
                            lib.putSavedItemDirectly(si)
                            pulledWatchlist++
                        }
                    }
                }
            }
        }

        if (isRatingsSyncEnabled() && actChanged) {
            for (bucket in listOf("movies", "shows", "anime")) {
                val res = authorizedGet("/sync/ratings/$bucket")
                if (res.code != 200) continue
                runCatching {
                    val root = JSONObject(res.body)
                    val arr = root.optJSONArray(bucket) ?: return@runCatching
                    for (i in 0 until arr.length()) {
                        val row = arr.optJSONObject(i) ?: continue
                        val mediaKey = if (bucket == "movies") "movie" else "show"
                        val item = row.optJSONObject(mediaKey) ?: continue
                        val ids = item.optJSONObject("ids") ?: continue
                        val metaId = preferredIdFromSimkl(ids)
                        if (metaId.isBlank()) continue
                        val rating = row.optInt("user_rating", row.optInt("rating", 0))
                        val updatedMs = TrackerSecurity.parseIsoMs(row.optString("user_rated_at"))
                        val year = item.optInt("year", 0).takeIf { it > 0 }?.toString() ?: ""
                        val localType = if (bucket == "movies") "movie" else if (bucket == "anime") "anime" else "series"
                        if (lib.applyRemoteRating(metaId, localType, item.optString("title", ""), year, rating, updatedMs, false)) {
                            pulledRatings++
                        }
                    }
                }
            }
        }

        if (isRatingsSyncEnabled()) {
            val lastSync = getLastSyncMs()
            lib.allUserRatings.filter { it.updatedAt > lastSync }.forEach { r ->
                val ref = MediaRef.parse(r.metaId, null, r.type, r.title, r.year, null)
                if (ref.ids.hasAny()) {
                    val res = pushRating(ref, if (r.deleted) 0 else r.rating)
                    if (res.ok) pushed++
                }
            }
        }

        if (actRes.code == 200) SecureTokenStore.putString(K_LAST_ACTIVITIES, actRes.body, context)
        SecureTokenStore.putLong(K_LAST_SYNC, System.currentTimeMillis(), context)
        clearError()
        return TrackerSyncResult(
            ok = true,
            pulledWatched = pulledWatched,
            pulledWatchlist = pulledWatchlist,
            pulledRatings = pulledRatings,
            pushed = pushed,
            message = "SIMKL synced · $pulledWatched watched · $pulledWatchlist saved · $pulledRatings rated."
        )
    }

    override fun disconnect(clearCursor: Boolean) {
        SecureTokenStore.remove(K_ACCESS, K_USER, K_LAST_ERROR, K_LAST_ERROR_CODE, context = context)
        if (clearCursor) {
            SecureTokenStore.remove(K_LAST_SYNC, K_LAST_ACTIVITIES, context = context)
        }
    }

    private fun preferredIdFromSimkl(ids: JSONObject): String {
        val imdb = ids.optString("imdb", "")
        if (imdb.startsWith("tt")) return imdb
        val mal = ids.optInt("mal", 0)
        if (mal > 0) return "mal:$mal"
        val anilist = ids.optInt("anilist", 0)
        if (anilist > 0) return "anilist:$anilist"
        val kitsu = ids.optInt("kitsu", 0)
        if (kitsu > 0) return "kitsu:$kitsu"
        val tmdb = ids.optInt("tmdb", 0)
        if (tmdb > 0) return "tmdb:$tmdb"
        val simkl = ids.optInt("simkl", 0)
        if (simkl > 0) return "simkl:$simkl"
        return ""
    }

    private fun buildItemObject(media: MediaRef): JSONObject = JSONObject().apply {
        if (media.title.isNotBlank()) put("title", media.title)
        if (media.year != null) put("year", media.year)
        val ids = JSONObject()
        media.ids.simkl?.let { ids.put("simkl", it) }
        media.ids.imdb?.let { ids.put("imdb", it) }
        media.ids.tmdb?.let { ids.put("tmdb", it) }
        media.ids.mal?.let { ids.put("mal", it) }
        media.ids.anilist?.let { ids.put("anilist", it) }
        media.ids.kitsu?.let { ids.put("kitsu", it) }
        put("ids", ids)
    }

    private fun buildSyncContainer(media: MediaRef, toWatchlist: Boolean = false, rating: Int? = null): JSONObject {
        val obj = buildItemObject(media)
        if (toWatchlist) obj.put("to", "plantowatch")
        if (rating != null && !media.isEpisode()) obj.put("rating", rating)

        return JSONObject().apply {
            if (media.isEpisode()) {
                val ep = JSONObject().put("number", media.episode)
                if (rating != null) ep.put("rating", rating)
                val season = JSONObject()
                    .put("number", media.season)
                    .put("episodes", JSONArray().put(ep))
                obj.put("seasons", JSONArray().put(season))
                put("shows", JSONArray().put(obj))
            } else if (media.type == "series" || media.type == "anime") {
                put("shows", JSONArray().put(obj))
            } else {
                put("movies", JSONArray().put(obj))
            }
        }
    }

    private fun fetchUsername(token: String): String {
        return runCatching {
            val req = Request.Builder()
                .url(buildUrl("/users/settings"))
                .header("Content-Type", "application/json")
                .header("User-Agent", "tubestream/${BuildConfig.VERSION_NAME}")
                .header("simkl-api-key", clientId())
                .header("Authorization", "Bearer $token")
                .post("{}".toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return ""
                val root = JSONObject(res.body?.string().orEmpty())
                root.optJSONObject("user")?.optString("name").orEmpty()
            }
        }.getOrDefault("")
    }

    private fun buildUrl(path: String): String {
        val sep = if (path.contains("?")) "&" else "?"
        val cid = URLEncoder.encode(clientId(), "UTF-8")
        return "$API_BASE$path${sep}client_id=$cid&app-name=tubestream&app-version=${URLEncoder.encode(BuildConfig.VERSION_NAME, "UTF-8")}"
    }

    private data class RawResponse(val code: Int, val body: String, val retryAfterSec: Long)

    private fun authorizedGet(path: String): RawResponse {
        val token = SecureTokenStore.getEncrypted(K_ACCESS, context)
        if (token.isEmpty()) return RawResponse(401, "", 0L)
        return runCatching {
            val req = Request.Builder()
                .url(buildUrl(path))
                .header("Content-Type", "application/json")
                .header("User-Agent", "tubestream/${BuildConfig.VERSION_NAME}")
                .header("simkl-api-key", clientId())
                .header("Authorization", "Bearer $token")
                .get()
                .build()
            http.newCall(req).execute().use { res ->
                val retryAfter = res.header("Retry-After")?.toLongOrNull() ?: 0L
                RawResponse(res.code, res.body?.string().orEmpty(), retryAfter)
            }
        }.getOrDefault(RawResponse(0, "", 0L))
    }

    private fun authorizedPost(path: String, body: JSONObject): TrackerCallResult {
        val token = SecureTokenStore.getEncrypted(K_ACCESS, context)
        if (token.isEmpty()) return TrackerCallResult(false, 401, message = "SIMKL is disconnected.")
        return runCatching {
            val req = Request.Builder()
                .url(buildUrl(path))
                .header("Content-Type", "application/json")
                .header("User-Agent", "tubestream/${BuildConfig.VERSION_NAME}")
                .header("simkl-api-key", clientId())
                .header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { res ->
                val retryAfter = res.header("Retry-After")?.toLongOrNull() ?: 0L
                when (res.code) {
                    in 200..299 -> TrackerCallResult(true, res.code)
                    429 -> {
                        val msg = "SIMKL daily/rate limit reached. Retrying later."
                        recordError(429, msg)
                        TrackerCallResult(false, 429, retryAfterSec = retryAfter.coerceAtLeast(60L), message = msg)
                    }
                    401 -> {
                        val msg = "SIMKL session expired. Please reconnect."
                        recordError(401, msg)
                        TrackerCallResult(false, 401, message = msg)
                    }
                    else -> {
                        val msg = "SIMKL returned HTTP ${res.code}."
                        recordError(res.code, msg)
                        TrackerCallResult(false, res.code, message = msg)
                    }
                }
            }
        }.getOrElse {
            TrackerCallResult(false, 0, message = "Network error reaching SIMKL.")
        }
    }

    private fun failSync(code: Int, message: String): TrackerSyncResult {
        recordError(code, message)
        return TrackerSyncResult(false, errorCode = code, message = message)
    }

    private fun recordError(code: Int, message: String) {
        SecureTokenStore.putLong(K_LAST_ERROR_CODE, code.toLong(), context)
        SecureTokenStore.putString(K_LAST_ERROR, message.take(200), context)
    }

    private fun clearError() {
        SecureTokenStore.putLong(K_LAST_ERROR_CODE, 0L, context)
        SecureTokenStore.putString(K_LAST_ERROR, "", context)
    }
}
