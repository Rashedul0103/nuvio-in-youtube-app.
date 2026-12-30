package app.tubestream.extension.account

import android.content.Context
import android.os.Build
import android.os.Handler
import android.os.Looper
import android.util.Log
import app.tubestream.extension.cloudstream.CloudStreamBridge
import app.tubestream.extension.nuvio.NuvioPluginStore
import app.tubestream.extension.stremio.AddonStore
import app.tubestream.extension.stremio.CloudstreamIdMapStore
import app.tubestream.extension.stremio.CloudstreamRepoStore
import app.tubestream.extension.stremio.LibraryStore
import app.tubestream.nuvio.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.util.concurrent.Executors

/**
 * Builds and applies versioned v4 backup snapshots for Google Drive appDataFolder.
 *
 * Strictly excludes:
 * - All Google, Trakt, and SIMKL OAuth access/refresh tokens
 * - Executable CloudStream .cs3 plugin binaries and Nuvio JS plugin scripts
 */
object BackupManager {
    private const val TAG = "TubeStreamBackup"
    const val MAX_BACKUP_BYTES = 8 * 1024 * 1024
    private const val AUTO_BACKUP_DEBOUNCE_MS = 15_000L

    enum class RestoreMode {
        REPLACE,
        MERGE
    }

    data class SnapshotSummary(
        val schemaVersion: Int,
        val exportedAtMs: Long,
        val deviceLabel: String,
        val savedCount: Int,
        val watchedCount: Int,
        val ratingsCount: Int,
        val addonCount: Int,
        val extensionDescriptorCount: Int
    )

    data class RestoreOutcome(
        val ok: Boolean,
        val message: String,
        val missingExtensions: List<JSONObject> = emptyList(),
        val savedCount: Int = 0,
        val watchedCount: Int = 0,
        val ratingsCount: Int = 0
    )

    private val handler = Handler(Looper.getMainLooper())
    private val bgPool = Executors.newSingleThreadExecutor()

    @Volatile
    private var appContext: Context? = null

    private val autoBackupRunnable = Runnable {
        val ctx = appContext ?: return@Runnable
        if (!SecureTokenStore.isGoogleConnected(ctx) || !SecureTokenStore.isDriveAutoBackupEnabled(ctx)) return@Runnable
        bgPool.execute {
            runCatching {
                val res = GoogleDriveBackupClient.performBackupNow(ctx)
                if (!res.ok) Log.d(TAG, "Auto-backup skipped: ${res.message}")
            }.onFailure {
                Log.w(TAG, "Auto-backup failed", it)
            }
        }
    }

    @JvmStatic
    fun initialize(context: Context) {
        val ctx = context.applicationContext
        appContext = ctx
        SecureTokenStore.initialize(ctx)
        LibraryStore.getInstance(ctx).setOnDataChangedListener {
            scheduleAutoBackup(ctx)
        }
    }

    @JvmStatic
    fun scheduleAutoBackup(context: Context) {
        appContext = context.applicationContext
        if (!SecureTokenStore.isGoogleConnected(context) || !SecureTokenStore.isDriveAutoBackupEnabled(context)) return
        handler.removeCallbacks(autoBackupRunnable)
        handler.postDelayed(autoBackupRunnable, AUTO_BACKUP_DEBOUNCE_MS)
    }

    @JvmStatic
    fun deviceLabel(): String {
        val mfg = Build.MANUFACTURER.orEmpty().trim()
        val model = Build.MODEL.orEmpty().trim()
        val raw = if (model.startsWith(mfg, ignoreCase = true)) model else "$mfg $model".trim()
        return raw.ifBlank { "Android device" }.take(64)
    }

    @JvmStatic
    fun exportFullSnapshot(context: Context): String {
        val ctx = context.applicationContext
        val lib = LibraryStore.getInstance(ctx)
        val addons = AddonStore.getInstance(ctx)
        val baseJson = lib.exportBackupJson(addons.manifestUrls, addons.disabledUrls)
        val root = runCatching { JSONObject(baseJson) }.getOrElse { JSONObject() }

        root.put("version", 4)
        root.put("exportedAt", System.currentTimeMillis())
        root.put("deviceLabel", deviceLabel())
        root.put("appVersion", BuildConfig.VERSION_NAME)

        // CloudStream metadata only (no .cs3 binaries!)
        val csRepoUrls = JSONArray()
        CloudStreamBridge.exportRepoUrls().forEach { csRepoUrls.put(it) }
        root.put("cloudstreamRepoUrls", csRepoUrls)
        root.put("cloudstreamRepos", CloudstreamRepoStore.getInstance(ctx).exportSummaryJson())
        root.put("cloudstreamDescriptors", CloudStreamBridge.exportInstalledDescriptorsJson())
        root.put("cloudstreamIdOverrides", CloudstreamIdMapStore.getInstance(ctx).exportOverridesJson())

        // Nuvio local plugin metadata only (manifest URLs & enabled flags, never JS scripts!)
        root.put("nuvioPlugins", NuvioPluginStore.getInstance(ctx).exportSummaryJson())

        return root.toString()
    }

    @JvmStatic
    fun parseSummary(rawJson: String): SnapshotSummary? {
        if (rawJson.length > MAX_BACKUP_BYTES) return null
        return runCatching {
            val root = JSONObject(rawJson)
            val savedObj = root.optJSONObject("saved")
            val savedCount = savedObj?.length() ?: root.optJSONArray("library")?.length() ?: 0
            val watchedCount = root.optJSONArray("watched")?.length() ?: 0
            val ratingsObj = root.optJSONObject("ratings")
            var activeRatings = 0
            if (ratingsObj != null) {
                val keys = ratingsObj.keys()
                while (keys.hasNext()) {
                    val item = ratingsObj.optJSONObject(keys.next())
                    if (item != null && !item.optBoolean("deleted", false) && item.optInt("rating", 0) > 0) {
                        activeRatings++
                    }
                }
            }
            val addonCount = root.optJSONArray("addons")?.length() ?: 0
            val descCount = root.optJSONArray("cloudstreamDescriptors")?.length() ?: 0
            SnapshotSummary(
                schemaVersion = root.optInt("version", 1),
                exportedAtMs = root.optLong("exportedAt", 0L),
                deviceLabel = root.optString("deviceLabel", ""),
                savedCount = savedCount,
                watchedCount = watchedCount,
                ratingsCount = activeRatings,
                addonCount = addonCount,
                extensionDescriptorCount = descCount
            )
        }.getOrNull()
    }

    @JvmStatic
    fun applySnapshot(context: Context, rawJson: String, mode: RestoreMode): RestoreOutcome {
        if (rawJson.isBlank() || rawJson.length > MAX_BACKUP_BYTES) {
            return RestoreOutcome(false, "Backup file is empty or too large.")
        }
        val ctx = context.applicationContext
        val lib = LibraryStore.getInstance(ctx)
        val addons = AddonStore.getInstance(ctx)

        return try {
            val root = JSONObject(rawJson)
            val replace = mode == RestoreMode.REPLACE

            if (replace) {
                val ok = lib.importBackupJson(rawJson, addons)
                if (!ok) return RestoreOutcome(false, "Could not parse backup contents.")
            } else {
                mergeLibraryData(root, lib, addons)
            }

            // Restore CloudStream user-pinned ID map overrides
            root.optJSONArray("cloudstreamIdOverrides")?.let { overrides ->
                CloudstreamIdMapStore.getInstance(ctx).mergeOverridesJson(overrides, replace)
            }

            // Restore CloudStream repo URLs (NEVER auto-executes .cs3 binaries)
            val repoUrls = mutableListOf<String>()
            root.optJSONArray("cloudstreamRepoUrls")?.let { arr ->
                for (i in 0 until arr.length()) {
                    val u = arr.optString(i, "").trim()
                    if (u.startsWith("https://") || u.startsWith("http://")) repoUrls.add(u)
                }
            }
            if (repoUrls.isEmpty()) {
                root.optJSONArray("cloudstreamRepos")?.let { arr ->
                    for (i in 0 until arr.length()) {
                        val u = arr.optJSONObject(i)?.optString("repoUrl", "")?.trim().orEmpty()
                        if (u.startsWith("https://") || u.startsWith("http://")) repoUrls.add(u)
                    }
                }
            }
            if (repoUrls.isNotEmpty()) {
                runCatching { CloudStreamBridge.mergeRepositoryUrls(repoUrls, replace) }
            }

            // Restore Nuvio plugin repo metadata only (NEVER auto-downloads or executes JS scripts)
            root.optJSONArray("nuvioPlugins")?.let { nuvioArr ->
                runCatching { NuvioPluginStore.getInstance(ctx).importSummaryJson(nuvioArr, replace) }
            }

            val descriptors = root.optJSONArray("cloudstreamDescriptors") ?: JSONArray()
            val missing = CloudStreamBridge.findMissingDescriptors(descriptors)

            val savedCount = lib.savedCount
            val watchedCount = lib.watchedCount
            val ratingsCount = lib.activeRatingCount
            val msg = if (replace) {
                "Restored $savedCount saved · $watchedCount watched · $ratingsCount rated."
            } else {
                "Merged backup · $savedCount saved · $watchedCount watched · $ratingsCount rated."
            }
            RestoreOutcome(true, msg, missing, savedCount, watchedCount, ratingsCount)
        } catch (t: Throwable) {
            Log.e(TAG, "Failed to apply backup snapshot", t)
            RestoreOutcome(false, "Backup restore failed: ${t.message ?: "invalid data"}")
        }
    }

    private fun mergeLibraryData(root: JSONObject, lib: LibraryStore, addons: AddonStore) {
        // 1. Saved library (last-write-wins by savedAt)
        root.optJSONObject("saved")?.let { savedObj ->
            val keys = savedObj.keys()
            while (keys.hasNext()) {
                val o = savedObj.optJSONObject(keys.next()) ?: continue
                val id = o.optString("id", "").trim()
                if (id.isEmpty()) continue
                val si = LibraryStore.SavedItem().apply {
                    this.id = id
                    this.type = o.optString("type", "movie")
                    this.name = o.optString("name", "")
                    this.poster = o.optString("poster", "")
                    this.year = o.optString("year", "")
                    this.rating = o.optString("rating", "")
                    this.savedAt = o.optLong("savedAt", 0L)
                }
                lib.putSavedItemDirectly(si)
            }
        }

        // 2. Continue watching progress (last-write-wins by updatedAt)
        root.optJSONObject("progress")?.let { progObj ->
            val keys = progObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val o = progObj.optJSONObject(k) ?: continue
                val videoId = o.optString("videoId", k).trim()
                if (videoId.isEmpty()) continue
                val pi = LibraryStore.ProgressItem().apply {
                    this.metaId = o.optString("metaId", videoId)
                    this.videoId = videoId
                    this.type = o.optString("type", "movie")
                    this.name = o.optString("name", "")
                    this.poster = o.optString("poster", "")
                    this.episodeLabel = o.optString("episodeLabel", "")
                    this.positionMs = o.optLong("positionMs", 0L)
                    this.durationMs = o.optLong("durationMs", 0L)
                    this.updatedAt = o.optLong("updatedAt", 0L)
                }
                lib.applyRemoteProgress(pi)
            }
        }

        // 3. Watched flags (last-write-wins using watchedTimestamps when available)
        val stampsObj = root.optJSONObject("watchedTimestamps")
        if (stampsObj != null) {
            val keys = stampsObj.keys()
            while (keys.hasNext()) {
                val videoId = keys.next()
                val o = stampsObj.optJSONObject(videoId) ?: continue
                lib.applyRemoteWatched(videoId, o.optBoolean("w", false), o.optLong("t", 0L))
            }
        } else {
            root.optJSONArray("watched")?.let { wArr ->
                val list = mutableListOf<String>()
                for (i in 0 until wArr.length()) {
                    val id = wArr.optString(i, "").trim()
                    if (id.isNotEmpty() && !lib.isWatched(id)) list.add(id)
                }
                if (list.isNotEmpty()) lib.setManyWatched(list, true)
            }
        }

        // 4. User 1-10 ratings (last-write-wins by updatedAt, honors deleted tombstones)
        root.optJSONObject("ratings")?.let { ratingsObj ->
            val keys = ratingsObj.keys()
            while (keys.hasNext()) {
                val k = keys.next()
                val o = ratingsObj.optJSONObject(k) ?: continue
                lib.applyRemoteRating(
                    o.optString("metaId", k),
                    o.optString("type", "movie"),
                    o.optString("title", ""),
                    o.optString("year", ""),
                    o.optInt("rating", 0),
                    o.optLong("updatedAt", 0L),
                    o.optBoolean("deleted", false)
                )
            }
        }

        // 5. Union of addons (preserve existing order and enable flags)
        val existingAddons = addons.manifestUrls.toSet()
        root.optJSONArray("addons")?.let { arr ->
            for (i in 0 until arr.length()) {
                val raw = arr.optString(i, "").trim()
                if ((raw.startsWith("https://") || raw.startsWith("http://")) && raw !in existingAddons) {
                    addons.addManifestUrl(raw)
                }
            }
        }

        // 6. Imported collection groups (deduped by group id inside LibraryStore)
        root.optJSONArray("importedCollections")?.let { icArr ->
            val parsed = LibraryStore.parseNuvioCollectionsJson(icArr.toString(), "Imported Collections", "", "imported")
            if (parsed.isNotEmpty()) lib.addImportedCollectionGroups(parsed)
        }
    }
}
