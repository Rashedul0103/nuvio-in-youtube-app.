package app.tubestream.extension.tracking

import android.app.job.JobInfo
import android.app.job.JobScheduler
import android.content.ComponentName
import android.content.Context
import android.net.ConnectivityManager
import android.net.NetworkCapabilities
import android.util.Log
import app.tubestream.extension.account.SecureTokenStore
import app.tubestream.extension.stremio.LibraryStore
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Coordinates Trakt and SIMKL behind a single interface with a bounded persistent
 * offline retry queue that coalesces duplicate mutations per (provider, mediaId, action).
 */
object TrackerSyncManager {
    private const val TAG = "TubeStreamTrackSync"
    private const val KEY_QUEUE = "tracker_pending_queue_v1"
    private const val MAX_QUEUE_ITEMS = 200
    private const val MAX_RETRIES = 6
    private const val AUTO_SYNC_JOB_ID = 4107

    private val worker = Executors.newSingleThreadExecutor()

    @Volatile
    private var appContext: Context? = null

    @Volatile
    private var trakt: TraktTracker? = null

    @Volatile
    private var simkl: SimklTracker? = null

    @JvmStatic
    fun initialize(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        SecureTokenStore.initialize(ctx)
        if (trakt == null) trakt = TraktTracker(ctx)
        if (simkl == null) simkl = SimklTracker(ctx)
    }

    private fun ensure(): Context {
        return checkNotNull(appContext) { "TrackerSyncManager.initialize(context) was not called." }
    }

    private fun trackerOf(id: TrackerId): MediaTracker {
        ensure()
        return when (id) {
            TrackerId.TRAKT -> trakt!!
            TrackerId.SIMKL -> simkl!!
        }
    }

    @JvmStatic
    fun hasAnyConnected(): Boolean {
        if (appContext == null) return false
        return (trakt?.isConnected() == true) || (simkl?.isConnected() == true)
    }

    @JvmStatic
    fun connectedSummary(): String {
        if (appContext == null) return "Not connected"
        val names = mutableListOf<String>()
        if (trakt?.isConnected() == true) names.add("Trakt")
        if (simkl?.isConnected() == true) names.add("SIMKL")
        return if (names.isEmpty()) "Not connected" else names.joinToString(" · ")
    }

    @JvmStatic
    fun getStatus(id: TrackerId): TrackerStatus {
        val ctx = ensure()
        val pending = countQueueFor(id.key)
        return when (id) {
            TrackerId.TRAKT -> {
                val t = trakt!!
                TrackerStatus(
                    id = id,
                    configured = t.isConfigured(),
                    connected = t.isConnected(),
                    username = t.getUsername(),
                    lastSyncAtMs = t.getLastSyncMs(),
                    scrobbleEnabled = t.isScrobbleEnabled(),
                    syncHistoryEnabled = t.isHistorySyncEnabled(),
                    syncRatingsEnabled = t.isRatingsSyncEnabled(),
                    lastError = t.getLastError(),
                    lastErrorCode = t.getLastErrorCode(),
                    pendingQueueCount = pending
                )
            }
            TrackerId.SIMKL -> {
                val s = simkl!!
                TrackerStatus(
                    id = id,
                    configured = s.isConfigured(),
                    connected = s.isConnected(),
                    username = s.getUsername(),
                    lastSyncAtMs = s.getLastSyncMs(),
                    scrobbleEnabled = s.isScrobbleEnabled(),
                    syncHistoryEnabled = s.isHistorySyncEnabled(),
                    syncRatingsEnabled = s.isRatingsSyncEnabled(),
                    lastError = s.getLastError(),
                    lastErrorCode = s.getLastErrorCode(),
                    pendingQueueCount = pending
                )
            }
        }
    }

    @JvmStatic
    fun setCustomCredentials(id: TrackerId, clientId: String, clientSecret: String) {
        ensure()
        when (id) {
            TrackerId.TRAKT -> trakt?.setCustomCredentials(clientId, clientSecret)
            TrackerId.SIMKL -> simkl?.setCustomClientId(clientId)
        }
    }

    @JvmStatic
    fun setFeatureToggle(id: TrackerId, feature: String, enabled: Boolean) {
        ensure()
        when (id) {
            TrackerId.TRAKT -> trakt?.setFeatureToggle(feature, enabled)
            TrackerId.SIMKL -> simkl?.setFeatureToggle(feature, enabled)
        }
    }

    /** Titles the service links to this one; null when it could not be asked. */
    internal fun relatedTo(id: TrackerId, imdb: String, movie: Boolean): List<Candidate>? {
        ensure()
        return if (id == TrackerId.TRAKT) trakt!!.relatedTo(imdb, movie) else simkl!!.relatedTo(imdb, movie)
    }

    internal fun imdbOf(id: TrackerId, serviceId: String, movie: Boolean): String {
        ensure()
        return if (id == TrackerId.SIMKL) simkl!!.imdbOf(serviceId, movie) else ""
    }

    @JvmStatic
    fun buildBrowserAuthUrl(id: TrackerId): String? = trackerOf(id).buildBrowserAuthUrl()

    @JvmStatic
    fun completeBrowserAuth(id: TrackerId, code: String, state: String): PollOutcome {
        val out = trackerOf(id).completeBrowserAuth(code, state)
        if (out.state == PollOutcome.State.AUTHORIZED) {
            appContext?.let { rescheduleAutoSync(it) }
        }
        return out
    }

    @JvmStatic
    fun startPairing(id: TrackerId): DeviceCodeSession? = trackerOf(id).startDevicePairing()

    @JvmStatic
    fun pollPairing(session: DeviceCodeSession): PollOutcome {
        val out = trackerOf(session.provider).pollDevicePairing(session)
        if (out.state == PollOutcome.State.AUTHORIZED) {
            appContext?.let { rescheduleAutoSync(it) }
        }
        return out
    }

    @JvmStatic
    fun disconnect(id: TrackerId, clearCursor: Boolean) {
        val ctx = ensure()
        trackerOf(id).disconnect(clearCursor)
        Recommendations.clear(ctx, id)
        clearQueueFor(id.key)
        rescheduleAutoSync(ctx)
    }

    @JvmStatic
    fun scrobbleAsync(action: String, media: MediaRef, progressPct: Double) {
        if (!hasAnyConnected() || !media.ids.hasAny()) return
        worker.execute {
            for (t in activeTrackers()) {
                val res = t.scrobble(action, media, progressPct)
                if (!res.ok && shouldQueue(res.httpCode)) {
                    val payload = JSONObject()
                        .put("media", media.toJson())
                        .put("action", action)
                        .put("progressPct", progressPct)
                    enqueue(t.id.key, "scrobble_$action", media.videoId ?: media.metaId, payload, res.retryAfterSec)
                }
            }
        }
    }

    @JvmStatic
    fun pushWatchedAsync(media: MediaRef, watched: Boolean) {
        if (!hasAnyConnected() || !media.ids.hasAny()) return
        worker.execute {
            for (t in activeTrackers()) {
                val res = t.pushWatched(media, watched)
                if (!res.ok && shouldQueue(res.httpCode)) {
                    val payload = JSONObject()
                        .put("media", media.toJson())
                        .put("watched", watched)
                    enqueue(t.id.key, "watched", media.videoId ?: media.metaId, payload, res.retryAfterSec)
                }
            }
        }
    }

    @JvmStatic
    fun pushWatchlistAsync(media: MediaRef, saved: Boolean) {
        if (!hasAnyConnected() || !media.ids.hasAny()) return
        worker.execute {
            for (t in activeTrackers()) {
                val res = t.pushWatchlist(media, saved)
                if (!res.ok && shouldQueue(res.httpCode)) {
                    val payload = JSONObject()
                        .put("media", media.toJson())
                        .put("saved", saved)
                    enqueue(t.id.key, "watchlist", media.metaId, payload, res.retryAfterSec)
                }
            }
        }
    }

    @JvmStatic
    fun pushRatingAsync(media: MediaRef, rating: Int) {
        if (!hasAnyConnected() || !media.ids.hasAny()) return
        worker.execute {
            for (t in activeTrackers()) {
                val res = t.pushRating(media, rating)
                if (!res.ok && shouldQueue(res.httpCode)) {
                    val payload = JSONObject()
                        .put("media", media.toJson())
                        .put("rating", rating)
                    enqueue(t.id.key, "rating", media.metaId, payload, res.retryAfterSec)
                }
            }
        }
    }

    @JvmStatic
    fun flushQueueAsync() {
        if (!hasAnyConnected()) return
        worker.execute { flushQueueInternal(null) }
    }

    @JvmStatic
    fun syncNow(id: TrackerId): TrackerSyncResult {
        flushQueueInternal(id)
        return trackerOf(id).pullAndMerge()
    }

    @JvmStatic
    fun rescheduleAutoSync(context: Context) {
        val ctx = context.applicationContext
        initialize(ctx)
        val scheduler = ctx.getSystemService(Context.JOB_SCHEDULER_SERVICE) as? JobScheduler ?: return
        val store = LibraryStore.getInstance(ctx)
        if (!store.getTrackingAutoSync() || !hasAnyConnected()) {
            scheduler.cancel(AUTO_SYNC_JOB_ID)
            return
        }
        val intervalMs = intervalMsFor(store.getTrackingAutoSyncFreq())
        val flexMs = (intervalMs / 5L).coerceAtLeast(5L * 60L * 1000L)
        val networkType = if (store.getTrackingAutoSyncWifiOnly()) {
            JobInfo.NETWORK_TYPE_UNMETERED
        } else {
            JobInfo.NETWORK_TYPE_ANY
        }
        val job = JobInfo.Builder(AUTO_SYNC_JOB_ID, ComponentName(ctx, TrackerAutoSyncJobService::class.java))
            .setRequiredNetworkType(networkType)
            .setPeriodic(intervalMs, flexMs)
            .setPersisted(false)
            .build()
        scheduler.schedule(job)
    }

    @JvmStatic
    fun runAutoSyncIfDueAsync(context: Context) {
        val ctx = context.applicationContext
        initialize(ctx)
        if (!hasAnyConnected()) return
        worker.execute {
            runAutoSyncInternal(ctx, respectSchedule = true)
        }
    }

    internal fun runAutoSyncFromJob(context: Context, onDone: () -> Unit) {
        val ctx = context.applicationContext
        initialize(ctx)
        worker.execute {
            try {
                runAutoSyncInternal(ctx, respectSchedule = false)
            } finally {
                onDone()
            }
        }
    }

    @Synchronized
    private fun runAutoSyncInternal(ctx: Context, respectSchedule: Boolean) {
        val store = LibraryStore.getInstance(ctx)
        if (!store.getTrackingAutoSync() || !hasAnyConnected()) return
        if (!isNetworkSuitableForAutoSync(ctx, store.getTrackingAutoSyncWifiOnly())) return

        val now = System.currentTimeMillis()
        if (respectSchedule) {
            val intervalMs = intervalMsFor(store.getTrackingAutoSyncFreq())
            val lastRun = store.getTrackingAutoSyncLastRunMs()
            if (lastRun > 0L && now - lastRun < intervalMs) return
        }
        store.setTrackingAutoSyncLastRunMs(now)

        trakt?.takeIf { it.isConnected() }?.let { t ->
            val err = t.getLastErrorCode()
            if (err !in listOf(401, 403, 420)) {
                runCatching {
                    flushQueueInternal(TrackerId.TRAKT)
                    t.pullAndMerge()
                }.onFailure { Log.w(TAG, "Auto sync Trakt failed", it) }
            }
        }
        simkl?.takeIf { it.isConnected() }?.let { s ->
            val err = s.getLastErrorCode()
            if (err !in listOf(401, 403, 420)) {
                runCatching {
                    flushQueueInternal(TrackerId.SIMKL)
                    s.pullAndMerge()
                }.onFailure { Log.w(TAG, "Auto sync SIMKL failed", it) }
            }
        }
    }

    private fun intervalMsFor(freq: String): Long = when (freq) {
        "15m" -> 15L * 60L * 1000L
        "6h" -> 6L * 60L * 60L * 1000L
        "daily" -> 24L * 60L * 60L * 1000L
        else -> 60L * 60L * 1000L
    }

    private fun isNetworkSuitableForAutoSync(ctx: Context, wifiOnly: Boolean): Boolean {
        val cm = ctx.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return true
        val net = cm.activeNetwork ?: return false
        val caps = cm.getNetworkCapabilities(net) ?: return false
        if (!caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET)) return false
        return !wifiOnly || caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
    }

    private fun activeTrackers(): List<MediaTracker> {
        val list = mutableListOf<MediaTracker>()
        trakt?.takeIf { it.isConnected() }?.let { list.add(it) }
        simkl?.takeIf { it.isConnected() }?.let { list.add(it) }
        return list
    }

    private fun shouldQueue(httpCode: Int): Boolean =
        httpCode == 0 || httpCode == 429 || httpCode in 500..599

    @Synchronized
    private fun enqueue(provider: String, action: String, targetId: String, payload: JSONObject, retryAfterSec: Long) {
        val ctx = appContext ?: return
        val key = "$provider::$action::$targetId"
        val existing = loadQueue(ctx)
        val filtered = JSONArray()
        val delayMs = (retryAfterSec.coerceAtLeast(30L)) * 1000L
        filtered.put(
            JSONObject()
                .put("key", key)
                .put("provider", provider)
                .put("action", action)
                .put("payload", payload)
                .put("retries", 0)
                .put("nextAttemptAtMs", System.currentTimeMillis() + delayMs)
                .put("updatedAtMs", System.currentTimeMillis())
        )
        for (i in 0 until existing.length()) {
            if (filtered.length() >= MAX_QUEUE_ITEMS) break
            val item = existing.optJSONObject(i) ?: continue
            if (item.optString("key") != key) filtered.put(item)
        }
        saveQueue(ctx, filtered)
    }

    @Synchronized
    private fun flushQueueInternal(onlyProvider: TrackerId?) {
        val ctx = appContext ?: return
        val queue = loadQueue(ctx)
        if (queue.length() == 0) return
        val now = System.currentTimeMillis()
        val remaining = JSONArray()

        for (i in 0 until queue.length()) {
            val item = queue.optJSONObject(i) ?: continue
            val providerId = TrackerId.fromKey(item.optString("provider")) ?: continue
            if (onlyProvider != null && providerId != onlyProvider) {
                remaining.put(item)
                continue
            }
            val tracker = trackerOf(providerId)
            if (!tracker.isConnected()) continue
            if (item.optLong("nextAttemptAtMs", 0L) > now && onlyProvider == null) {
                remaining.put(item)
                continue
            }

            val payload = item.optJSONObject("payload") ?: continue
            val media = payload.optJSONObject("media")?.let { MediaRef.fromJson(it) } ?: continue
            val action = item.optString("action")
            val res = runCatching {
                when {
                    action.startsWith("scrobble_") ->
                        tracker.scrobble(action.removePrefix("scrobble_"), media, payload.optDouble("progressPct", 0.0))
                    action == "watched" -> tracker.pushWatched(media, payload.optBoolean("watched", true))
                    action == "watchlist" -> tracker.pushWatchlist(media, payload.optBoolean("saved", true))
                    action == "rating" -> tracker.pushRating(media, payload.optInt("rating", 0))
                    else -> TrackerCallResult(true)
                }
            }.getOrElse {
                Log.w(TAG, "Queued action failed", it)
                TrackerCallResult(false, 0)
            }

            if (res.ok || res.httpCode == 420 || res.httpCode == 401 || res.httpCode == 404) {
                continue // Completed or non-retryable terminal status
            }

            val retries = item.optInt("retries", 0) + 1
            if (retries < MAX_RETRIES) {
                val backoffMs = (res.retryAfterSec.coerceAtLeast(30L * retries)) * 1000L
                item.put("retries", retries)
                item.put("nextAttemptAtMs", now + backoffMs)
                remaining.put(item)
            }
        }
        saveQueue(ctx, remaining)
    }

    private fun countQueueFor(providerKey: String): Int {
        val ctx = appContext ?: return 0
        val q = loadQueue(ctx)
        var count = 0
        for (i in 0 until q.length()) {
            if (q.optJSONObject(i)?.optString("provider") == providerKey) count++
        }
        return count
    }

    @Synchronized
    private fun clearQueueFor(providerKey: String) {
        val ctx = appContext ?: return
        val q = loadQueue(ctx)
        val kept = JSONArray()
        for (i in 0 until q.length()) {
            val item = q.optJSONObject(i) ?: continue
            if (item.optString("provider") != providerKey) kept.put(item)
        }
        saveQueue(ctx, kept)
    }

    private fun loadQueue(ctx: Context): JSONArray =
        runCatching { JSONArray(SecureTokenStore.getString(KEY_QUEUE, "[]", ctx)) }.getOrElse { JSONArray() }

    private fun saveQueue(ctx: Context, arr: JSONArray) {
        SecureTokenStore.putString(KEY_QUEUE, arr.toString(), ctx)
    }
}
