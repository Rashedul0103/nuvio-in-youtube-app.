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
 * Trakt API v2 adapter using Device Code OAuth (no custom redirect URI needed on sideloaded APKs).
 *
 * Key Trakt behaviors handled:
 * - Auth host: https://auth.trakt.tv, API host: https://api.trakt.tv
 * - 7-day access tokens with atomic single-use refresh token rotation
 * - /scrobble/start|pause|stop (ignores stops < 1%)
 * - Two-way /sync/watched, /sync/watchlist, and /sync/ratings
 * - HTTP 429 Retry-After backoff, HTTP 420 free-tier cap notice, and 1 write/sec pacing
 */
class TraktTracker(private val context: Context) : MediaTracker {
    override val id: TrackerId = TrackerId.TRAKT

    companion object {
        private const val TAG = "TubeStreamTrakt"
        private const val API_BASE = "https://api.trakt.tv"
        private const val AUTH_BASE = "https://auth.trakt.tv"
        private const val FALLBACK_VERIFY_URL = "https://trakt.tv/activate"
        private const val K_ACCESS = "trakt_access_token"
        private const val K_REFRESH = "trakt_refresh_token"
        private const val K_EXPIRES = "trakt_expires_at_ms"
        private const val K_USER = "trakt_username"
        private const val K_CLIENT_ID = "trakt_custom_client_id"
        private const val K_CLIENT_SECRET = "trakt_custom_client_secret"
        private const val K_LAST_SYNC = "trakt_last_sync_ms"
        private const val K_SCROBBLE = "trakt_opt_scrobble"
        private const val K_HISTORY = "trakt_opt_history"
        private const val K_RATINGS = "trakt_opt_ratings"
        private const val K_LAST_ERROR = "trakt_last_error"
        private const val K_LAST_ERROR_CODE = "trakt_last_error_code"
        private const val K_PKCE_VERIFIER = "trakt_pkce_verifier"
        private const val K_OAUTH_STATE = "trakt_oauth_state"
        private const val K_OAUTH_STARTED_MS = "trakt_oauth_started_ms"
        private const val REFRESH_LEAD_MS = 12L * 60L * 60L * 1000L
        private const val WRITE_PACE_MS = 1_050L
    }

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(25, TimeUnit.SECONDS)
        .writeTimeout(25, TimeUnit.SECONDS)
        .build()

    @Volatile
    private var lastWriteMs = 0L

    private fun clientId(): String =
        SecureTokenStore.getEncrypted(K_CLIENT_ID, context).ifBlank { BuildConfig.TRAKT_CLIENT_ID }.trim()

    private fun clientSecret(): String =
        SecureTokenStore.getEncrypted(K_CLIENT_SECRET, context).ifBlank { BuildConfig.TRAKT_CLIENT_SECRET }.trim()

    fun setCustomCredentials(id: String, secret: String) {
        SecureTokenStore.putEncrypted(K_CLIENT_ID, id.trim(), context)
        SecureTokenStore.putEncrypted(K_CLIENT_SECRET, secret.trim(), context)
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

    override fun buildBrowserAuthUrl(): String? {
        val cid = clientId()
        if (cid.isEmpty()) return null
        val verifier = OAuthPkce.generateVerifier()
        val challenge = OAuthPkce.challengeS256(verifier)
        val state = OAuthPkce.generateState()
        SecureTokenStore.putEncrypted(K_PKCE_VERIFIER, verifier, context)
        SecureTokenStore.putEncrypted(K_OAUTH_STATE, state, context)
        SecureTokenStore.putLong(K_OAUTH_STARTED_MS, System.currentTimeMillis(), context)
        fun enc(v: String) = URLEncoder.encode(v, "UTF-8")
        val url = "$AUTH_BASE/oauth/authorize" +
            "?response_type=code" +
            "&client_id=${enc(cid)}" +
            "&redirect_uri=${enc(id.redirectUri)}" +
            "&state=${enc(state)}" +
            "&code_challenge=${enc(challenge)}" +
            "&code_challenge_method=S256"
        return TrackerSecurity.safeVerificationUrl(url, FALLBACK_VERIFY_URL)
    }

    override fun completeBrowserAuth(code: String, state: String): PollOutcome {
        val verifier = SecureTokenStore.getEncrypted(K_PKCE_VERIFIER, context)
        val expectedState = SecureTokenStore.getEncrypted(K_OAUTH_STATE, context)
        val startedAt = SecureTokenStore.getLong(K_OAUTH_STARTED_MS, 0L, context)
        SecureTokenStore.remove(K_PKCE_VERIFIER, K_OAUTH_STATE, K_OAUTH_STARTED_MS, context = context)

        val cid = clientId()
        if (cid.isEmpty()) return PollOutcome(PollOutcome.State.ERROR, message = "Trakt client ID is missing.")
        if (code.isBlank() || verifier.isEmpty()) {
            return PollOutcome(PollOutcome.State.ERROR, message = "Trakt authorization expired. Please try again.")
        }
        if (startedAt <= 0L || System.currentTimeMillis() - startedAt > TrackerSecurity.OAUTH_STATE_TTL_MS) {
            return PollOutcome(PollOutcome.State.EXPIRED, message = "Trakt login timed out. Please try again.")
        }
        if (!OAuthPkce.equalsConstantTime(expectedState, state)) {
            return PollOutcome(PollOutcome.State.ERROR, message = "Trakt login verification failed. Please try again.")
        }

        return runCatching {
            val payload = JSONObject()
                .put("code", code)
                .put("client_id", cid)
                .put("redirect_uri", id.redirectUri)
                .put("grant_type", "authorization_code")
                .put("code_verifier", verifier)
            val req = Request.Builder()
                .url("$AUTH_BASE/oauth/token")
                .header("Content-Type", "application/json")
                .header("User-Agent", "TubeStream/${BuildConfig.VERSION_NAME}")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    recordError(res.code, "Could not complete Trakt sign-in (HTTP ${res.code}).")
                    return PollOutcome(PollOutcome.State.ERROR, message = "Could not complete Trakt sign-in (HTTP ${res.code}).")
                }
                val json = JSONObject(res.body.string())
                saveTokenResponse(json)
                val username = fetchUsername(json.optString("access_token"))
                if (username.isNotBlank()) SecureTokenStore.putString(K_USER, username, context)
                clearError()
                PollOutcome(PollOutcome.State.AUTHORIZED, username = username.ifBlank { "Trakt user" })
            }
        }.getOrElse {
            Log.w(TAG, "Browser OAuth token exchange failed", it)
            PollOutcome(PollOutcome.State.ERROR, message = "Network error completing Trakt sign-in.")
        }
    }

    override fun startDevicePairing(): DeviceCodeSession? {
        val cid = clientId()
        if (cid.isEmpty()) return null
        return runCatching {
            val body = JSONObject().put("client_id", cid).toString()
            val req = Request.Builder()
                .url("$AUTH_BASE/oauth/device/code")
                .header("Content-Type", "application/json")
                .header("User-Agent", "TubeStream/${BuildConfig.VERSION_NAME}")
                .post(body.toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    recordError(res.code, "Could not start Trakt pairing (HTTP ${res.code}).")
                    return null
                }
                val json = JSONObject(res.body?.string().orEmpty())
                val deviceCode = json.optString("device_code")
                val userCode = json.optString("user_code")
                if (deviceCode.isBlank() || userCode.isBlank()) return null
                val verifyUrl = TrackerSecurity.safeVerificationUrl(json.optString("verification_url"), FALLBACK_VERIFY_URL)
                val interval = json.optInt("interval", 5).coerceIn(3, 30)
                val expiresIn = json.optLong("expires_in", 600L).coerceIn(60L, 1800L)
                DeviceCodeSession(
                    provider = TrackerId.TRAKT,
                    userCode = userCode,
                    deviceCode = deviceCode,
                    verificationUrl = verifyUrl,
                    intervalSec = interval,
                    expiresAtMs = System.currentTimeMillis() + expiresIn * 1000L
                )
            }
        }.onFailure {
            Log.w(TAG, "Device code start failed", it)
            recordError(0, "Network error while starting Trakt pairing.")
        }.getOrNull()
    }

    override fun pollDevicePairing(session: DeviceCodeSession): PollOutcome {
        val cid = clientId()
        if (cid.isEmpty()) return PollOutcome(PollOutcome.State.ERROR, message = "Trakt client ID is missing.")
        if (System.currentTimeMillis() >= session.expiresAtMs) {
            return PollOutcome(PollOutcome.State.EXPIRED, message = "Pairing code expired. Try again.")
        }
        return runCatching {
            val payload = JSONObject()
                .put("code", session.deviceCode)
                .put("client_id", cid)
            val secret = clientSecret()
            if (secret.isNotEmpty()) payload.put("client_secret", secret)

            val req = Request.Builder()
                .url("$AUTH_BASE/oauth/device/token")
                .header("Content-Type", "application/json")
                .header("User-Agent", "TubeStream/${BuildConfig.VERSION_NAME}")
                .post(payload.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { res ->
                when (res.code) {
                    200 -> {
                        val json = JSONObject(res.body?.string().orEmpty())
                        saveTokenResponse(json)
                        val username = fetchUsername(json.optString("access_token"))
                        if (username.isNotBlank()) SecureTokenStore.putString(K_USER, username, context)
                        clearError()
                        PollOutcome(PollOutcome.State.AUTHORIZED, username = username.ifBlank { "Trakt user" })
                    }
                    400 -> PollOutcome(PollOutcome.State.PENDING)
                    429 -> PollOutcome(PollOutcome.State.SLOW_DOWN)
                    404, 410, 418 -> PollOutcome(PollOutcome.State.EXPIRED, message = "Pairing code expired or denied.")
                    409 -> PollOutcome(PollOutcome.State.EXPIRED, message = "Code was already used.")
                    else -> PollOutcome(PollOutcome.State.ERROR, message = "Trakt returned HTTP ${res.code}.")
                }
            }
        }.getOrElse {
            PollOutcome(PollOutcome.State.ERROR, message = "Network error while checking approval.")
        }
    }

    override fun scrobble(action: String, media: MediaRef, progressPct: Double): TrackerCallResult {
        if (!isConnected() || !isScrobbleEnabled()) return TrackerCallResult(true)
        if (!media.ids.hasAny()) return TrackerCallResult(true)
        val clamped = progressPct.coerceIn(0.0, 100.0)
        // Trakt drops stop scrobbles below 1%.
        if (action == "stop" && clamped < 1.0) return TrackerCallResult(true)

        val body = JSONObject().apply {
            put("progress", Math.round(clamped * 100.0) / 100.0)
            put("app_version", BuildConfig.VERSION_NAME)
            if (media.isEpisode()) {
                put("show", buildItemObject(media, includeYear = true))
                put("episode", JSONObject().put("season", media.season).put("number", media.episode))
            } else {
                put("movie", buildItemObject(media, includeYear = true))
            }
        }
        return authorizedPost("/scrobble/$action", body)
    }

    override fun pushWatched(media: MediaRef, watched: Boolean): TrackerCallResult {
        if (!isConnected() || !isHistorySyncEnabled() || !media.ids.hasAny()) return TrackerCallResult(true)
        val payload = buildSyncContainer(media, watchedAt = if (watched) TrackerSecurity.formatIsoUtc(System.currentTimeMillis()) else null)
        val path = if (watched) "/sync/history" else "/sync/history/remove"
        return authorizedPost(path, payload)
    }

    override fun pushWatchlist(media: MediaRef, saved: Boolean): TrackerCallResult {
        if (!isConnected() || !isHistorySyncEnabled() || !media.ids.hasAny()) return TrackerCallResult(true)
        val payload = buildSyncContainer(media, watchedAt = null)
        val path = if (saved) "/sync/watchlist" else "/sync/watchlist/remove"
        return authorizedPost(path, payload)
    }

    override fun pushRating(media: MediaRef, rating: Int): TrackerCallResult {
        if (!isConnected() || !isRatingsSyncEnabled() || !media.ids.hasAny()) return TrackerCallResult(true)
        val remove = rating <= 0
        val payload = buildSyncContainer(media, rating = if (remove) null else rating.coerceIn(1, 10))
        val path = if (remove) "/sync/ratings/remove" else "/sync/ratings"
        return authorizedPost(path, payload)
    }

    override fun pullAndMerge(): TrackerSyncResult {
        if (!isConnected()) return TrackerSyncResult(false, message = "Trakt is not connected.")
        val lib = LibraryStore.getInstance(context)
        var pulledWatched = 0
        var pulledWatchlist = 0
        var pulledRatings = 0
        var pushed = 0

        if (isHistorySyncEnabled()) {
            val finished = mutableListOf<LibraryStore.SavedItem>()
            var readAll = true

            // Pull watched movies
            val movies = allPages("/sync/watched/movies")
            if (movies.code == 401) return failSync(401, "Trakt session expired. Please reconnect.")
            if (movies.rows == null) readAll = false
            movies.rows?.forEach { entry ->
                val movie = entry.optJSONObject("movie") ?: return@forEach
                val imdb = movie.optJSONObject("ids")?.optString("imdb").orEmpty()
                if (imdb.isBlank()) return@forEach
                val updatedMs = TrackerSecurity.parseIsoMs(entry.optString("last_watched_at"))
                if (lib.applyRemoteWatched(imdb, true, updatedMs)) pulledWatched++
                finished.add(finishedItem(imdb, "movie", movie, updatedMs))
            }

            // Watched episodes come with extended=progress; the aired count comes without it
            val shows = allPages("/sync/watched/shows")
            val progress = allPages("/sync/watched/shows?extended=progress")
            if (shows.rows == null || progress.rows == null) readAll = false
            val aired = HashMap<String, Int>()
            shows.rows?.forEach { entry ->
                val show = entry.optJSONObject("show") ?: return@forEach
                val imdb = show.optJSONObject("ids")?.optString("imdb").orEmpty()
                if (imdb.isNotBlank()) aired[imdb] = show.optInt("aired_episodes", 0)
            }
            progress.rows?.forEach { entry ->
                val show = entry.optJSONObject("show") ?: return@forEach
                val imdb = show.optJSONObject("ids")?.optString("imdb").orEmpty()
                if (imdb.isBlank()) return@forEach
                val seasons = entry.optJSONArray("seasons") ?: return@forEach
                var seen = 0
                for (sIdx in 0 until seasons.length()) {
                    val sObj = seasons.optJSONObject(sIdx) ?: continue
                    val sNum = sObj.optInt("number", -1)
                    if (sNum < 0) continue
                    val eps = sObj.optJSONArray("episodes") ?: continue
                    for (eIdx in 0 until eps.length()) {
                        val epObj = eps.optJSONObject(eIdx) ?: continue
                        val eNum = epObj.optInt("number", -1)
                        if (eNum <= 0) continue
                        if (sNum > 0) seen++ // specials don't count towards finishing
                        val ts = TrackerSecurity.parseIsoMs(epObj.optString("last_watched_at"))
                        if (lib.applyRemoteWatched("$imdb:$sNum:$eNum", true, ts)) pulledWatched++
                    }
                }
                val total = aired[imdb] ?: show.optInt("aired_episodes", 0)
                if (total > 0 && seen >= total) {
                    val updatedMs = TrackerSecurity.parseIsoMs(entry.optString("last_watched_at"))
                    finished.add(finishedItem(imdb, "series", show, updatedMs))
                }
            }
            if (readAll) lib.replaceFinished("trakt", finished)

            // Pull watchlist
            val wl = authorizedGet("/sync/watchlist")
            if (wl.code == 200) {
                runCatching {
                    val arr = JSONArray(wl.body)
                    for (i in 0 until arr.length()) {
                        val entry = arr.optJSONObject(i) ?: continue
                        val itemType = entry.optString("type", "")
                        val media = when (itemType) {
                            "movie" -> entry.optJSONObject("movie")
                            "show" -> entry.optJSONObject("show")
                            else -> null
                        } ?: continue
                        val imdb = media.optJSONObject("ids")?.optString("imdb").orEmpty()
                        if (imdb.isBlank()) continue
                        val si = LibraryStore.SavedItem().apply {
                            this.id = imdb
                            this.type = if (itemType == "show") "series" else "movie"
                            this.name = media.optString("title", "")
                            this.year = media.optInt("year", 0).takeIf { it > 0 }?.toString() ?: ""
                            this.savedAt = TrackerSecurity.parseIsoMs(entry.optString("listed_at"))
                            this.list = "plantowatch"
                        }
                        lib.putSavedItemDirectly(si)
                        lib.setSavedList(si.id, si.type, "plantowatch")
                        pulledWatchlist++
                    }
                }
            }
        }

        if (isRatingsSyncEnabled()) {
            val rt = authorizedGet("/sync/ratings")
            if (rt.code == 200) {
                runCatching {
                    val arr = JSONArray(rt.body)
                    for (i in 0 until arr.length()) {
                        val entry = arr.optJSONObject(i) ?: continue
                        val itemType = entry.optString("type", "")
                        val media = when (itemType) {
                            "movie" -> entry.optJSONObject("movie")
                            "show" -> entry.optJSONObject("show")
                            else -> null
                        } ?: continue
                        val imdb = media.optJSONObject("ids")?.optString("imdb").orEmpty()
                        if (imdb.isBlank()) continue
                        val rating = entry.optInt("rating", 0)
                        val updatedMs = TrackerSecurity.parseIsoMs(entry.optString("rated_at"))
                        val year = media.optInt("year", 0).takeIf { it > 0 }?.toString() ?: ""
                        if (lib.applyRemoteRating(imdb, if (itemType == "show") "series" else "movie", media.optString("title", ""), year, rating, updatedMs, false)) {
                            pulledRatings++
                        }
                    }
                }
            }

            // Push newer local ratings
            val lastSync = getLastSyncMs()
            lib.allUserRatings.filter { it.updatedAt > lastSync }.forEach { r ->
                val ref = MediaRef.parse(r.metaId, null, r.type, r.title, r.year, null)
                if (ref.ids.hasAny()) {
                    val res = pushRating(ref, if (r.deleted) 0 else r.rating)
                    if (res.ok) pushed++
                    else if (res.httpCode == 420 || res.httpCode == 429) {
                        return failSync(res.httpCode, res.message)
                    }
                }
            }
        }

        SecureTokenStore.putLong(K_LAST_SYNC, System.currentTimeMillis(), context)
        clearError()
        return TrackerSyncResult(
            ok = true,
            pulledWatched = pulledWatched,
            pulledWatchlist = pulledWatchlist,
            pulledRatings = pulledRatings,
            pushed = pushed,
            message = "Trakt synced · $pulledWatched watched · $pulledWatchlist saved · $pulledRatings rated."
        )
    }

    override fun disconnect(clearCursor: Boolean) {
        LibraryStore.getInstance(context).replaceFinished("trakt", emptyList())
        SecureTokenStore.remove(K_ACCESS, K_REFRESH, K_EXPIRES, K_USER, K_LAST_ERROR, K_LAST_ERROR_CODE, context = context)
        if (clearCursor) SecureTokenStore.remove(K_LAST_SYNC, context = context)
    }

    private fun buildItemObject(media: MediaRef, includeYear: Boolean): JSONObject = JSONObject().apply {
        if (media.title.isNotBlank()) put("title", media.title)
        if (includeYear && media.year != null) put("year", media.year)
        val ids = JSONObject()
        media.ids.trakt?.let { ids.put("trakt", it) }
        media.ids.imdb?.let { ids.put("imdb", it) }
        media.ids.tmdb?.let { ids.put("tmdb", it) }
        put("ids", ids)
    }

    private fun buildSyncContainer(media: MediaRef, watchedAt: String? = null, rating: Int? = null): JSONObject {
        val obj = buildItemObject(media, includeYear = true)
        if (watchedAt != null && !media.isEpisode()) obj.put("watched_at", watchedAt)
        if (rating != null && !media.isEpisode()) obj.put("rating", rating)

        return JSONObject().apply {
            if (media.isEpisode()) {
                val ep = JSONObject()
                    .put("number", media.episode)
                if (watchedAt != null) ep.put("watched_at", watchedAt)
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

    private fun ensureValidAccessToken(): String? {
        val current = SecureTokenStore.getEncrypted(K_ACCESS, context)
        if (current.isEmpty()) return null
        val expiresAt = SecureTokenStore.getLong(K_EXPIRES, 0L, context)
        if (expiresAt > 0L && System.currentTimeMillis() >= expiresAt - REFRESH_LEAD_MS) {
            return refreshTokenAtomic() ?: current
        }
        return current
    }

    @Synchronized
    private fun refreshTokenAtomic(): String? {
        val refresh = SecureTokenStore.getEncrypted(K_REFRESH, context)
        val cid = clientId()
        if (refresh.isEmpty() || cid.isEmpty()) return null
        return runCatching {
            val body = JSONObject()
                .put("refresh_token", refresh)
                .put("client_id", cid)
                .put("grant_type", "refresh_token")
            val secret = clientSecret()
            if (secret.isNotEmpty()) body.put("client_secret", secret)

            val req = Request.Builder()
                .url("$AUTH_BASE/oauth/token")
                .header("Content-Type", "application/json")
                .header("User-Agent", "TubeStream/${BuildConfig.VERSION_NAME}")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    if (res.code == 400 || res.code == 401) {
                        recordError(401, "Trakt session expired. Please reconnect.")
                    }
                    return null
                }
                val json = JSONObject(res.body?.string().orEmpty())
                // Single-use refresh tokens: persist the new pair immediately before retrying.
                saveTokenResponse(json)
                json.optString("access_token").ifBlank { null }
            }
        }.getOrNull()
    }

    private fun saveTokenResponse(json: JSONObject) {
        val access = json.optString("access_token")
        val refresh = json.optString("refresh_token")
        val createdAtSec = json.optLong("created_at", System.currentTimeMillis() / 1000L)
        val expiresInSec = json.optLong("expires_in", 7L * 24L * 3600L)
        if (access.isNotBlank()) SecureTokenStore.putEncrypted(K_ACCESS, access, context)
        if (refresh.isNotBlank()) SecureTokenStore.putEncrypted(K_REFRESH, refresh, context)
        SecureTokenStore.putLong(K_EXPIRES, (createdAtSec + expiresInSec) * 1000L, context)
    }

    private fun fetchUsername(accessToken: String): String {
        if (accessToken.isBlank()) return ""
        return runCatching {
            val req = Request.Builder()
                .url("$API_BASE/users/me")
                .header("Content-Type", "application/json")
                .header("User-Agent", "TubeStream/${BuildConfig.VERSION_NAME}")
                .header("trakt-api-version", "2")
                .header("trakt-api-key", clientId())
                .header("Authorization", "Bearer $accessToken")
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return ""
                val json = JSONObject(res.body?.string().orEmpty())
                json.optString("username").ifBlank { json.optString("name") }
            }
        }.getOrDefault("")
    }

    private data class RawResponse(val code: Int, val body: String, val retryAfterSec: Long)

    fun relatedTo(imdb: String, movie: Boolean): List<Candidate>? {
        val kind = if (movie) "movies" else "shows"
        val res = authorizedGet("/$kind/$imdb/related?extended=full&limit=15")
        if (res.code != 200) return null
        val arr = runCatching { JSONArray(res.body) }.getOrNull() ?: return null
        return (0 until arr.length()).mapNotNull { i ->
            val item = arr.optJSONObject(i) ?: return@mapNotNull null
            val id = item.optJSONObject("ids")?.optString("imdb").orEmpty()
            if (!id.startsWith("tt")) return@mapNotNull null
            val year = item.optInt("year", 0).takeIf { it > 0 }?.toString() ?: ""
            Candidate(id, "", movie, item.optString("title", ""), year, "")
        }
    }

    /** rows is null when any page failed, so a partial list never replaces a full one. */
    private class Pages(val code: Int, val rows: List<JSONObject>?)

    private fun allPages(path: String): Pages {
        val rows = mutableListOf<JSONObject>()
        val join = if (path.contains('?')) "&" else "?"
        for (page in 1..100) {
            val res = authorizedGet("$path${join}page=$page&limit=100")
            if (res.code != 200) return Pages(res.code, null)
            val arr = runCatching { JSONArray(res.body) }.getOrNull() ?: return Pages(res.code, null)
            for (i in 0 until arr.length()) arr.optJSONObject(i)?.let { rows.add(it) }
            if (arr.length() < 100) return Pages(200, rows)
        }
        return Pages(200, rows)
    }

    private fun finishedItem(imdb: String, kind: String, media: JSONObject, at: Long) =
        LibraryStore.SavedItem().apply {
            this.id = imdb
            this.type = kind
            this.name = media.optString("title", "")
            this.year = media.optInt("year", 0).takeIf { it > 0 }?.toString() ?: ""
            this.savedAt = at
        }

    private fun authorizedGet(path: String): RawResponse {
        val token = ensureValidAccessToken() ?: return RawResponse(401, "", 0L)
        val resp = executeGet(path, token)
        if (resp.code == 401) {
            val refreshed = refreshTokenAtomic()
            if (refreshed != null) return executeGet(path, refreshed)
        }
        return resp
    }

    private fun executeGet(path: String, token: String): RawResponse {
        return runCatching {
            val req = Request.Builder()
                .url("$API_BASE$path")
                .header("Content-Type", "application/json")
                .header("User-Agent", "TubeStream/${BuildConfig.VERSION_NAME}")
                .header("trakt-api-version", "2")
                .header("trakt-api-key", clientId())
                .header("Authorization", "Bearer $token")
                .build()
            http.newCall(req).execute().use { res ->
                val retryAfter = res.header("Retry-After")?.toLongOrNull() ?: 0L
                RawResponse(res.code, res.body?.string().orEmpty(), retryAfter)
            }
        }.getOrDefault(RawResponse(0, "", 0L))
    }

    private fun authorizedPost(path: String, body: JSONObject): TrackerCallResult {
        paceWrite()
        val token = ensureValidAccessToken() ?: return TrackerCallResult(false, 401, message = "Trakt is disconnected.")
        var res = executePost(path, body, token)
        if (res.httpCode == 401) {
            val refreshed = refreshTokenAtomic()
            if (refreshed != null) {
                res = executePost(path, body, refreshed)
            }
        }
        if (!res.ok) recordError(res.httpCode, res.message)
        return res
    }

    private fun executePost(path: String, body: JSONObject, token: String): TrackerCallResult {
        return runCatching {
            val req = Request.Builder()
                .url("$API_BASE$path")
                .header("Content-Type", "application/json")
                .header("User-Agent", "TubeStream/${BuildConfig.VERSION_NAME}")
                .header("trakt-api-version", "2")
                .header("trakt-api-key", clientId())
                .header("Authorization", "Bearer $token")
                .post(body.toString().toRequestBody("application/json".toMediaType()))
                .build()
            http.newCall(req).execute().use { res ->
                val retryAfter = res.header("Retry-After")?.toLongOrNull() ?: 0L
                when (res.code) {
                    in 200..299 -> TrackerCallResult(true, res.code)
                    420 -> TrackerCallResult(
                        false, 420,
                        message = "Trakt free-tier limit reached (HTTP 420). List/watchlist updates are paused."
                    )
                    429 -> TrackerCallResult(
                        false, 429, retryAfterSec = retryAfter.coerceAtLeast(30L),
                        message = "Trakt rate limit reached. Retrying shortly."
                    )
                    401 -> TrackerCallResult(false, 401, message = "Trakt session expired. Please reconnect.")
                    else -> TrackerCallResult(false, res.code, message = "Trakt returned HTTP ${res.code}.")
                }
            }
        }.getOrElse {
            TrackerCallResult(false, 0, message = "Network error reaching Trakt.")
        }
    }

    private fun paceWrite() {
        val elapsed = System.currentTimeMillis() - lastWriteMs
        if (elapsed in 0 until WRITE_PACE_MS) {
            runCatching { Thread.sleep(WRITE_PACE_MS - elapsed) }
        }
        lastWriteMs = System.currentTimeMillis()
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
