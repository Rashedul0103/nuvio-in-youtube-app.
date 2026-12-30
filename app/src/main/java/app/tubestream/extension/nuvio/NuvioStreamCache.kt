package app.tubestream.extension.nuvio

import android.content.ContentValues
import android.content.Context
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import android.util.Log
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.ExecutionException

/**
 * Two-tier stream cache for Nuvio local plugins inspired by fast Rust addons:
 * - L1: Bounded in-memory LRU cache for instant repeated lookups.
 * - L2: Persistent SQLite disk cache with fresh + stale TTL windows (stale-while-revalidate).
 * - Coalescing: Deduplicates concurrent in-flight scrapes for the same cache key.
 *
 * All SQLite operations strictly use parameterized placeholders and ContentValues.
 */
class NuvioStreamCache private constructor(context: Context) {

    private class CacheEntry(
        val streams: List<NuvioCachedStream>,
        val fetchedAtMs: Long,
        val freshTtlMs: Long,
        val staleTtlMs: Long
    ) {
        fun ageMs(now: Long): Long = (now - fetchedAtMs).coerceAtLeast(0L)
        fun isExpired(now: Long): Boolean = ageMs(now) > staleTtlMs
        fun isStale(now: Long): Boolean = ageMs(now) > freshTtlMs
    }

    private class CacheDbHelper(context: Context) :
        SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

        override fun onCreate(db: SQLiteDatabase) {
            db.execSQL(
                """
                CREATE TABLE IF NOT EXISTS $TABLE_NAME (
                    $COL_KEY TEXT PRIMARY KEY,
                    $COL_PAYLOAD TEXT NOT NULL,
                    $COL_FETCHED_AT INTEGER NOT NULL,
                    $COL_FRESH_TTL INTEGER NOT NULL,
                    $COL_STALE_TTL INTEGER NOT NULL
                )
                """.trimIndent()
            )
            db.execSQL(
                "CREATE INDEX IF NOT EXISTS idx_nuvio_cache_fetched ON $TABLE_NAME ($COL_FETCHED_AT)"
            )
        }

        override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
            db.execSQL("DROP TABLE IF EXISTS $TABLE_NAME")
            onCreate(db)
        }
    }

    private val dbHelper = CacheDbHelper(context)
    private val ramLock = Any()
    private val ramCache = object : LinkedHashMap<String, CacheEntry>(MAX_RAM_ENTRIES, 0.75f, true) {
        override fun removeEldestEntry(eldest: MutableMap.MutableEntry<String, CacheEntry>?): Boolean {
            return size > MAX_RAM_ENTRIES
        }
    }
    private val inFlight = ConcurrentHashMap<String, CompletableFuture<List<NuvioCachedStream>>>()

    /**
     * Reads from L1 RAM then L2 SQLite without performing network I/O.
     * Returns null if missing or past the stale TTL window.
     */
    @JvmOverloads
    fun get(cacheKey: String, nowMs: Long = System.currentTimeMillis()): NuvioCacheResult? {
        if (cacheKey.isBlank()) return null

        // L1 lookup
        synchronized(ramLock) {
            val hit = ramCache[cacheKey]
            if (hit != null) {
                if (hit.isExpired(nowMs)) {
                    ramCache.remove(cacheKey)
                } else {
                    return NuvioCacheResult(
                        streams = hit.streams,
                        fromCache = true,
                        isStale = hit.isStale(nowMs),
                        ageMs = hit.ageMs(nowMs),
                        tier = "ram"
                    )
                }
            }
        }

        // L2 lookup
        val diskEntry = readFromDisk(cacheKey) ?: return null
        if (diskEntry.isExpired(nowMs)) {
            deleteFromDisk(cacheKey)
            return null
        }

        synchronized(ramLock) {
            ramCache[cacheKey] = diskEntry
        }
        return NuvioCacheResult(
            streams = diskEntry.streams,
            fromCache = true,
            isStale = diskEntry.isStale(nowMs),
            ageMs = diskEntry.ageMs(nowMs),
            tier = "disk"
        )
    }

    /**
     * Stores normalized streams into both L1 RAM and L2 SQLite tiers.
     * Empty results receive a shorter TTL so transient provider outages recover quickly.
     */
    @JvmOverloads
    fun put(
        cacheKey: String,
        streams: List<NuvioCachedStream>,
        mediaType: String = "movie",
        freshTtlMs: Long? = null,
        staleTtlMs: Long? = null,
        nowMs: Long = System.currentTimeMillis()
    ) {
        if (cacheKey.isBlank()) return
        val normalizedType = NuvioScraper.normalizeMediaType(mediaType)
        val effectiveFresh = freshTtlMs ?: if (streams.isEmpty()) {
            EMPTY_FRESH_TTL_MS
        } else {
            DEFAULT_FRESH_TTL_MS
        }
        val effectiveStale = (staleTtlMs ?: if (streams.isEmpty()) {
            EMPTY_STALE_TTL_MS
        } else if (normalizedType == "movie") {
            DEFAULT_MOVIE_STALE_TTL_MS
        } else {
            DEFAULT_SERIES_STALE_TTL_MS
        }).coerceAtLeast(effectiveFresh)

        val safeList = ArrayList(streams)
        val entry = CacheEntry(
            streams = safeList,
            fetchedAtMs = nowMs,
            freshTtlMs = effectiveFresh,
            staleTtlMs = effectiveStale
        )

        synchronized(ramLock) {
            ramCache[cacheKey] = entry
        }
        writeToDisk(cacheKey, entry)
    }

    /**
     * Deduplicates concurrent scrapes for the exact same [cacheKey].
     * Only the first caller invokes [loader]; simultaneous callers await its result.
     */
    @Throws(Throwable::class)
    fun resolveCoalesced(
        cacheKey: String,
        mediaType: String,
        loader: () -> List<NuvioCachedStream>
    ): List<NuvioCachedStream> {
        if (cacheKey.isBlank()) return loader()

        val created = CompletableFuture<List<NuvioCachedStream>>()
        val existing = inFlight.putIfAbsent(cacheKey, created)
        if (existing != null) {
            return try {
                existing.get()
            } catch (e: ExecutionException) {
                throw e.cause ?: e
            }
        }

        return try {
            val result = loader()
            put(cacheKey, result, mediaType)
            created.complete(result)
            result
        } catch (t: Throwable) {
            created.completeExceptionally(t)
            throw t
        } finally {
            inFlight.remove(cacheKey, created)
        }
    }

    /**
     * Removes a single key from L1 and L2 caches.
     */
    fun invalidate(cacheKey: String) {
        if (cacheKey.isBlank()) return
        synchronized(ramLock) {
            ramCache.remove(cacheKey)
        }
        deleteFromDisk(cacheKey)
    }

    /**
     * Clears all cached streams from both L1 RAM and L2 SQLite.
     */
    fun clearAll() {
        synchronized(ramLock) {
            ramCache.clear()
        }
        runCatching {
            val db = dbHelper.writableDatabase
            db.delete(TABLE_NAME, null, null)
        }.onFailure {
            Log.w(TAG, "Failed to clear stream cache", it)
        }
    }

    /**
     * Removes expired entries and enforces the maximum disk row cap.
     */
    @JvmOverloads
    fun pruneExpired(nowMs: Long = System.currentTimeMillis()) {
        runCatching {
            val db = dbHelper.writableDatabase
            db.delete(
                TABLE_NAME,
                "(? - $COL_FETCHED_AT) > $COL_STALE_TTL",
                arrayOf(nowMs.toString())
            )
            val count = db.rawQuery("SELECT COUNT(*) FROM $TABLE_NAME", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
            if (count > MAX_DISK_ENTRIES) {
                val excess = count - MAX_DISK_ENTRIES
                db.execSQL(
                    "DELETE FROM $TABLE_NAME WHERE $COL_KEY IN (" +
                        "SELECT $COL_KEY FROM $TABLE_NAME ORDER BY $COL_FETCHED_AT ASC LIMIT ?" +
                        ")",
                    arrayOf<Any>(excess)
                )
            }
        }.onFailure {
            Log.w(TAG, "Failed to prune stream cache", it)
        }
    }

    fun diskEntryCount(): Int {
        return runCatching {
            val db = dbHelper.readableDatabase
            db.rawQuery("SELECT COUNT(*) FROM $TABLE_NAME", null).use { c ->
                if (c.moveToFirst()) c.getInt(0) else 0
            }
        }.getOrDefault(0)
    }

    private fun readFromDisk(cacheKey: String): CacheEntry? {
        return runCatching {
            val db = dbHelper.readableDatabase
            db.query(
                TABLE_NAME,
                arrayOf(COL_PAYLOAD, COL_FETCHED_AT, COL_FRESH_TTL, COL_STALE_TTL),
                "$COL_KEY = ?",
                arrayOf(cacheKey),
                null,
                null,
                null,
                "1"
            ).use { cursor ->
                if (!cursor.moveToFirst()) return@use null
                val payload = cursor.getString(0)
                val fetchedAt = cursor.getLong(1)
                val freshTtl = cursor.getLong(2)
                val staleTtl = cursor.getLong(3)
                val streams = NuvioCachedStream.listFromJsonString(payload)
                CacheEntry(streams, fetchedAt, freshTtl, staleTtl)
            }
        }.onFailure {
            Log.w(TAG, "Failed reading disk cache entry", it)
        }.getOrNull()
    }

    private fun writeToDisk(cacheKey: String, entry: CacheEntry) {
        runCatching {
            val db = dbHelper.writableDatabase
            val payload = NuvioCachedStream.listToJsonString(entry.streams)
            val values = ContentValues().apply {
                put(COL_KEY, cacheKey)
                put(COL_PAYLOAD, payload)
                put(COL_FETCHED_AT, entry.fetchedAtMs)
                put(COL_FRESH_TTL, entry.freshTtlMs)
                put(COL_STALE_TTL, entry.staleTtlMs)
            }
            db.insertWithOnConflict(TABLE_NAME, null, values, SQLiteDatabase.CONFLICT_REPLACE)

            // Periodically prune without blocking every write.
            if ((entry.fetchedAtMs % 16L) == 0L) {
                pruneExpired(entry.fetchedAtMs)
            }
        }.onFailure {
            Log.w(TAG, "Failed writing disk cache entry", it)
        }
    }

    private fun deleteFromDisk(cacheKey: String) {
        runCatching {
            val db = dbHelper.writableDatabase
            db.delete(TABLE_NAME, "$COL_KEY = ?", arrayOf(cacheKey))
        }.onFailure {
            Log.w(TAG, "Failed deleting disk cache entry", it)
        }
    }

    companion object {
        private const val TAG = "NuvioStreamCache"
        private const val DB_NAME = "tubestream_nuvio_cache.db"
        private const val DB_VERSION = 1
        private const val TABLE_NAME = "stream_cache"
        private const val COL_KEY = "cache_key"
        private const val COL_PAYLOAD = "payload"
        private const val COL_FETCHED_AT = "fetched_at_ms"
        private const val COL_FRESH_TTL = "fresh_ttl_ms"
        private const val COL_STALE_TTL = "stale_ttl_ms"

        private const val MAX_RAM_ENTRIES = 256
        private const val MAX_DISK_ENTRIES = 500

        const val DEFAULT_FRESH_TTL_MS = 15L * 60L * 1000L
        const val DEFAULT_MOVIE_STALE_TTL_MS = 6L * 60L * 60L * 1000L
        const val DEFAULT_SERIES_STALE_TTL_MS = 4L * 60L * 60L * 1000L
        const val EMPTY_FRESH_TTL_MS = 2L * 60L * 1000L
        const val EMPTY_STALE_TTL_MS = 5L * 60L * 1000L

        @Volatile
        private var instance: NuvioStreamCache? = null

        @JvmStatic
        fun getInstance(context: Context): NuvioStreamCache {
            return instance ?: synchronized(this) {
                instance ?: NuvioStreamCache(context.applicationContext).also { instance = it }
            }
        }

        /**
         * Builds a deterministic cache key scoped to media, episode, and enabled scraper set.
         */
        @JvmStatic
        fun buildKey(
            mediaType: String,
            itemId: String,
            season: Int = 0,
            episode: Int = 0,
            scraperFingerprint: String = "all"
        ): String {
            val type = NuvioScraper.normalizeMediaType(mediaType)
            val cleanId = itemId.trim().lowercase(Locale.US)
            val cleanFp = scraperFingerprint.trim().lowercase(Locale.US).ifBlank { "all" }
            return if (type == "movie") {
                "v1:$type:$cleanId:$cleanFp"
            } else {
                "v1:$type:$cleanId:s${season.coerceAtLeast(0)}e${episode.coerceAtLeast(0)}:$cleanFp"
            }
        }
    }
}
