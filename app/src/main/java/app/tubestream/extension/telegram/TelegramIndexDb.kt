package app.tubestream.extension.telegram

import android.content.ContentValues
import android.content.Context
import android.database.Cursor
import android.database.sqlite.SQLiteDatabase
import android.database.sqlite.SQLiteOpenHelper
import java.util.Locale

/**
 * Local SQLite index for Telegram channels and indexed media items.
 *
 * Media rows are permanently keyed by `(chatId, messageId)` and deduplicated on `uniqueFileId`.
 * Tracks `lastAccessedAtMs` and `isDownloadComplete` so LRU eviction deletes only the oldest
 * unplayed/finished TDLib files (TDLib itself is the single disk cache).
 */
class TelegramIndexDb private constructor(context: Context) :
    SQLiteOpenHelper(context.applicationContext, DB_NAME, null, DB_VERSION) {

    companion object {
        private const val DB_NAME = "tubestream_telegram_index.db"
        private const val DB_VERSION = 1

        private const val TABLE_CHANNELS = "tg_channels"
        private const val TABLE_MEDIA = "tg_media"

        @Volatile
        private var instance: TelegramIndexDb? = null

        @JvmStatic
        fun getInstance(context: Context): TelegramIndexDb =
            instance ?: synchronized(this) {
                instance ?: TelegramIndexDb(context.applicationContext).also { instance = it }
            }
    }

    override fun onCreate(db: SQLiteDatabase) {
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_CHANNELS (
                chat_id INTEGER PRIMARY KEY,
                title TEXT NOT NULL,
                username TEXT NOT NULL DEFAULT '',
                is_channel INTEGER NOT NULL DEFAULT 1,
                is_private INTEGER NOT NULL DEFAULT 0,
                browse_enabled INTEGER NOT NULL DEFAULT 1,
                auto_match_enabled INTEGER NOT NULL DEFAULT 1,
                last_indexed_message_id INTEGER NOT NULL DEFAULT 0,
                source_mode TEXT NOT NULL
            )
            """.trimIndent()
        )
        db.execSQL(
            """
            CREATE TABLE IF NOT EXISTS $TABLE_MEDIA (
                chat_id INTEGER NOT NULL,
                message_id INTEGER NOT NULL,
                unique_file_id TEXT NOT NULL,
                current_file_id INTEGER NOT NULL DEFAULT 0,
                thumbnail_file_id INTEGER NOT NULL DEFAULT 0,
                chat_title TEXT NOT NULL DEFAULT '',
                file_name TEXT NOT NULL DEFAULT '',
                caption TEXT NOT NULL DEFAULT '',
                mime_type TEXT NOT NULL DEFAULT '',
                size_bytes INTEGER NOT NULL DEFAULT 0,
                duration_sec INTEGER NOT NULL DEFAULT 0,
                width INTEGER NOT NULL DEFAULT 0,
                height INTEGER NOT NULL DEFAULT 0,
                supports_streaming INTEGER NOT NULL DEFAULT 0,
                posted_at_sec INTEGER NOT NULL DEFAULT 0,
                clean_title TEXT NOT NULL DEFAULT '',
                year INTEGER NOT NULL DEFAULT 0,
                season INTEGER NOT NULL DEFAULT 0,
                episode INTEGER NOT NULL DEFAULT 0,
                quality TEXT NOT NULL DEFAULT '',
                tags TEXT NOT NULL DEFAULT '',
                languages TEXT NOT NULL DEFAULT '',
                last_accessed_at_ms INTEGER NOT NULL DEFAULT 0,
                is_download_complete INTEGER NOT NULL DEFAULT 0,
                source_mode TEXT NOT NULL,
                PRIMARY KEY (chat_id, message_id)
            )
            """.trimIndent()
        )
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tg_media_unique ON $TABLE_MEDIA(unique_file_id)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tg_media_clean ON $TABLE_MEDIA(clean_title)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tg_media_ep ON $TABLE_MEDIA(season, episode)")
        db.execSQL("CREATE INDEX IF NOT EXISTS idx_tg_media_lru ON $TABLE_MEDIA(last_accessed_at_ms)")
    }

    override fun onUpgrade(db: SQLiteDatabase, oldVersion: Int, newVersion: Int) {
        db.execSQL("DROP TABLE IF EXISTS $TABLE_MEDIA")
        db.execSQL("DROP TABLE IF EXISTS $TABLE_CHANNELS")
        onCreate(db)
    }

    fun upsertChannel(
        chatId: Long,
        title: String,
        username: String,
        isChannel: Boolean,
        isPrivate: Boolean,
        sourceMode: String,
        defaultEnabled: Boolean = true
    ) {
        val db = writableDatabase
        val existing = getChannel(chatId)
        val cv = ContentValues().apply {
            put("chat_id", chatId)
            put("title", title)
            put("username", username)
            put("is_channel", if (isChannel) 1 else 0)
            put("is_private", if (isPrivate) 1 else 0)
            put("source_mode", sourceMode)
            if (existing == null) {
                put("browse_enabled", if (defaultEnabled) 1 else 0)
                put("auto_match_enabled", if (defaultEnabled) 1 else 0)
                put("last_indexed_message_id", 0L)
            }
        }
        if (existing == null) {
            db.insertWithOnConflict(TABLE_CHANNELS, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
        } else {
            db.update(TABLE_CHANNELS, cv, "chat_id = ?", arrayOf(chatId.toString()))
        }
    }

    fun setChannelToggles(chatId: Long, browseEnabled: Boolean, autoMatchEnabled: Boolean) {
        val cv = ContentValues().apply {
            put("browse_enabled", if (browseEnabled) 1 else 0)
            put("auto_match_enabled", if (autoMatchEnabled) 1 else 0)
        }
        writableDatabase.update(TABLE_CHANNELS, cv, "chat_id = ?", arrayOf(chatId.toString()))
    }

    fun updateLastIndexedMessageId(chatId: Long, messageId: Long) {
        val cv = ContentValues().apply { put("last_indexed_message_id", messageId) }
        writableDatabase.update(TABLE_CHANNELS, cv, "chat_id = ?", arrayOf(chatId.toString()))
    }

    fun getChannel(chatId: Long): TelegramChannel? {
        readableDatabase.rawQuery(
            """
            SELECT c.*, (SELECT COUNT(*) FROM $TABLE_MEDIA m WHERE m.chat_id = c.chat_id) AS cnt
            FROM $TABLE_CHANNELS c
            WHERE c.chat_id = ?
            """.trimIndent(),
            arrayOf(chatId.toString())
        ).use { c ->
            return if (c.moveToFirst()) readChannel(c) else null
        }
    }

    fun getChannels(sourceMode: String? = null): List<TelegramChannel> {
        val args = if (sourceMode != null) arrayOf(sourceMode) else null
        val where = if (sourceMode != null) "WHERE c.source_mode = ?" else ""
        val out = ArrayList<TelegramChannel>()
        readableDatabase.rawQuery(
            """
            SELECT c.*, (SELECT COUNT(*) FROM $TABLE_MEDIA m WHERE m.chat_id = c.chat_id) AS cnt
            FROM $TABLE_CHANNELS c
            $where
            ORDER BY c.browse_enabled DESC, c.auto_match_enabled DESC, c.title COLLATE NOCASE ASC
            """.trimIndent(),
            args
        ).use { c ->
            while (c.moveToNext()) out.add(readChannel(c))
        }
        return out
    }

    fun upsertMedia(item: TelegramMediaItem) {
        val db = writableDatabase
        val cv = ContentValues().apply {
            put("chat_id", item.chatId)
            put("message_id", item.messageId)
            put("unique_file_id", item.uniqueFileId)
            put("current_file_id", item.currentFileId)
            put("thumbnail_file_id", item.thumbnailFileId)
            put("chat_title", item.chatTitle)
            put("file_name", item.fileName)
            put("caption", item.caption)
            put("mime_type", item.mimeType)
            put("size_bytes", item.sizeBytes)
            put("duration_sec", item.durationSec)
            put("width", item.width)
            put("height", item.height)
            put("supports_streaming", if (item.supportsStreaming) 1 else 0)
            put("posted_at_sec", item.postedAtSec)
            put("clean_title", item.cleanTitle)
            put("year", item.year)
            put("season", item.season)
            put("episode", item.episode)
            put("quality", item.quality)
            put("tags", item.tags)
            put("languages", item.languages)
            put("last_accessed_at_ms", item.lastAccessedAtMs)
            put("is_download_complete", if (item.isDownloadComplete) 1 else 0)
            put("source_mode", item.sourceMode)
        }
        // Preserve prior last_accessed_at_ms if updating metadata during re-index
        val existing = getMedia(item.chatId, item.messageId)
        if (existing != null && item.lastAccessedAtMs == 0L && existing.lastAccessedAtMs > 0L) {
            cv.put("last_accessed_at_ms", existing.lastAccessedAtMs)
        }
        if (existing != null && !item.isDownloadComplete && existing.isDownloadComplete) {
            cv.put("is_download_complete", 1)
        }
        db.insertWithOnConflict(TABLE_MEDIA, null, cv, SQLiteDatabase.CONFLICT_REPLACE)
    }

    fun updateFileRef(chatId: Long, messageId: Long, newFileId: Int, uniqueFileId: String? = null) {
        val cv = ContentValues().apply {
            put("current_file_id", newFileId)
            if (!uniqueFileId.isNullOrBlank()) put("unique_file_id", uniqueFileId)
        }
        writableDatabase.update(
            TABLE_MEDIA,
            cv,
            "chat_id = ? AND message_id = ?",
            arrayOf(chatId.toString(), messageId.toString())
        )
    }

    fun markAccessed(chatId: Long, messageId: Long, timestampMs: Long = System.currentTimeMillis()) {
        val cv = ContentValues().apply { put("last_accessed_at_ms", timestampMs) }
        writableDatabase.update(
            TABLE_MEDIA,
            cv,
            "chat_id = ? AND message_id = ?",
            arrayOf(chatId.toString(), messageId.toString())
        )
    }

    fun markDownloadComplete(chatId: Long, messageId: Long, complete: Boolean) {
        val cv = ContentValues().apply { put("is_download_complete", if (complete) 1 else 0) }
        writableDatabase.update(
            TABLE_MEDIA,
            cv,
            "chat_id = ? AND message_id = ?",
            arrayOf(chatId.toString(), messageId.toString())
        )
    }

    fun getMedia(chatId: Long, messageId: Long): TelegramMediaItem? {
        readableDatabase.rawQuery(
            "SELECT * FROM $TABLE_MEDIA WHERE chat_id = ? AND message_id = ? LIMIT 1",
            arrayOf(chatId.toString(), messageId.toString())
        ).use { c ->
            return if (c.moveToFirst()) readMedia(c) else null
        }
    }

    fun browseMedia(
        sourceMode: String,
        chatIdFilter: Long? = null,
        query: String = "",
        limit: Int = 150
    ): List<TelegramMediaItem> {
        val args = ArrayList<String>()
        val sb = StringBuilder(
            """
            SELECT m.* FROM $TABLE_MEDIA m
            INNER JOIN $TABLE_CHANNELS c ON c.chat_id = m.chat_id
            WHERE m.source_mode = ? AND c.browse_enabled = 1
            """.trimIndent()
        )
        args.add(sourceMode)
        if (chatIdFilter != null) {
            sb.append(" AND m.chat_id = ?")
            args.add(chatIdFilter.toString())
        }
        val trimmed = query.trim().lowercase(Locale.US)
        if (trimmed.isNotEmpty()) {
            val like = "%$trimmed%"
            sb.append(" AND (LOWER(m.clean_title) LIKE ? OR LOWER(m.file_name) LIKE ? OR LOWER(m.caption) LIKE ?)")
            args.add(like); args.add(like); args.add(like)
        }
        sb.append(" ORDER BY m.posted_at_sec DESC, m.message_id DESC LIMIT ?")
        args.add(limit.coerceIn(1, 500).toString())

        val raw = ArrayList<TelegramMediaItem>()
        readableDatabase.rawQuery(sb.toString(), args.toTypedArray()).use { c ->
            while (c.moveToNext()) raw.add(readMedia(c))
        }
        // Deduplicate by unique_file_id keeping the most recent posting
        val seen = HashSet<String>()
        return raw.filter { item ->
            if (item.uniqueFileId.isBlank()) true else seen.add(item.uniqueFileId)
        }
    }

    /**
     * Fetches candidate media items from auto-match-enabled channels for movie/episode matching.
     */
    fun findCandidatesForAutoMatch(
        sourceMode: String,
        titleQuery: String,
        isSeries: Boolean,
        season: Int,
        episode: Int,
        limit: Int = 200
    ): List<TelegramMediaItem> {
        val tokens = TelegramFilenameParser.normalizeForMatch(titleQuery)
            .split(' ')
            .filter { it.length >= 2 }
            .take(4)

        val args = ArrayList<String>()
        val sb = StringBuilder(
            """
            SELECT m.* FROM $TABLE_MEDIA m
            INNER JOIN $TABLE_CHANNELS c ON c.chat_id = m.chat_id
            WHERE m.source_mode = ? AND c.auto_match_enabled = 1
            """.trimIndent()
        )
        args.add(sourceMode)
        if (isSeries && season > 0 && episode > 0) {
            sb.append(" AND m.season = ? AND m.episode = ?")
            args.add(season.toString())
            args.add(episode.toString())
        }
        if (tokens.isNotEmpty()) {
            sb.append(" AND (")
            tokens.forEachIndexed { idx, token ->
                if (idx > 0) sb.append(" OR ")
                sb.append("LOWER(m.clean_title) LIKE ? OR LOWER(m.file_name) LIKE ?")
                val like = "%$token%"
                args.add(like); args.add(like)
            }
            sb.append(")")
        }
        sb.append(" ORDER BY m.posted_at_sec DESC LIMIT ?")
        args.add(limit.coerceIn(1, 500).toString())

        val out = ArrayList<TelegramMediaItem>()
        readableDatabase.rawQuery(sb.toString(), args.toTypedArray()).use { c ->
            while (c.moveToNext()) out.add(readMedia(c))
        }
        val seen = HashSet<String>()
        return out.filter { item ->
            if (item.uniqueFileId.isBlank()) true else seen.add(item.uniqueFileId)
        }
    }

    /** Returns LRU-ordered media items with a known `current_file_id` for cache eviction. */
    fun getLruEvictionCandidates(excludeChatId: Long, excludeMessageId: Long, limit: Int = 200): List<TelegramMediaItem> {
        val out = ArrayList<TelegramMediaItem>()
        readableDatabase.rawQuery(
            """
            SELECT * FROM $TABLE_MEDIA
            WHERE current_file_id > 0 AND last_accessed_at_ms > 0
              AND NOT (chat_id = ? AND message_id = ?)
            ORDER BY last_accessed_at_ms ASC
            LIMIT ?
            """.trimIndent(),
            arrayOf(excludeChatId.toString(), excludeMessageId.toString(), limit.toString())
        ).use { c ->
            while (c.moveToNext()) out.add(readMedia(c))
        }
        return out
    }

    fun getTotalIndexedCount(sourceMode: String): Int {
        readableDatabase.rawQuery(
            "SELECT COUNT(*) FROM $TABLE_MEDIA WHERE source_mode = ?",
            arrayOf(sourceMode)
        ).use { c ->
            return if (c.moveToFirst()) c.getInt(0) else 0
        }
    }

    fun clearMode(sourceMode: String) {
        val db = writableDatabase
        db.delete(TABLE_MEDIA, "source_mode = ?", arrayOf(sourceMode))
        db.delete(TABLE_CHANNELS, "source_mode = ?", arrayOf(sourceMode))
    }

    private fun readChannel(c: Cursor): TelegramChannel = TelegramChannel(
        chatId = c.getLong(c.getColumnIndexOrThrow("chat_id")),
        title = c.getString(c.getColumnIndexOrThrow("title")).orEmpty(),
        username = c.getString(c.getColumnIndexOrThrow("username")).orEmpty(),
        isChannel = c.getInt(c.getColumnIndexOrThrow("is_channel")) != 0,
        isPrivate = c.getInt(c.getColumnIndexOrThrow("is_private")) != 0,
        browseEnabled = c.getInt(c.getColumnIndexOrThrow("browse_enabled")) != 0,
        autoMatchEnabled = c.getInt(c.getColumnIndexOrThrow("auto_match_enabled")) != 0,
        lastIndexedMessageId = c.getLong(c.getColumnIndexOrThrow("last_indexed_message_id")),
        indexedCount = c.getInt(c.getColumnIndexOrThrow("cnt")),
        sourceMode = c.getString(c.getColumnIndexOrThrow("source_mode")).orEmpty()
    )

    private fun readMedia(c: Cursor): TelegramMediaItem = TelegramMediaItem(
        chatId = c.getLong(c.getColumnIndexOrThrow("chat_id")),
        messageId = c.getLong(c.getColumnIndexOrThrow("message_id")),
        uniqueFileId = c.getString(c.getColumnIndexOrThrow("unique_file_id")).orEmpty(),
        currentFileId = c.getInt(c.getColumnIndexOrThrow("current_file_id")),
        thumbnailFileId = c.getInt(c.getColumnIndexOrThrow("thumbnail_file_id")),
        chatTitle = c.getString(c.getColumnIndexOrThrow("chat_title")).orEmpty(),
        fileName = c.getString(c.getColumnIndexOrThrow("file_name")).orEmpty(),
        caption = c.getString(c.getColumnIndexOrThrow("caption")).orEmpty(),
        mimeType = c.getString(c.getColumnIndexOrThrow("mime_type")).orEmpty(),
        sizeBytes = c.getLong(c.getColumnIndexOrThrow("size_bytes")),
        durationSec = c.getInt(c.getColumnIndexOrThrow("duration_sec")),
        width = c.getInt(c.getColumnIndexOrThrow("width")),
        height = c.getInt(c.getColumnIndexOrThrow("height")),
        supportsStreaming = c.getInt(c.getColumnIndexOrThrow("supports_streaming")) != 0,
        postedAtSec = c.getLong(c.getColumnIndexOrThrow("posted_at_sec")),
        cleanTitle = c.getString(c.getColumnIndexOrThrow("clean_title")).orEmpty(),
        year = c.getInt(c.getColumnIndexOrThrow("year")),
        season = c.getInt(c.getColumnIndexOrThrow("season")),
        episode = c.getInt(c.getColumnIndexOrThrow("episode")),
        quality = c.getString(c.getColumnIndexOrThrow("quality")).orEmpty(),
        tags = c.getString(c.getColumnIndexOrThrow("tags")).orEmpty(),
        languages = c.getString(c.getColumnIndexOrThrow("languages")).orEmpty(),
        lastAccessedAtMs = c.getLong(c.getColumnIndexOrThrow("last_accessed_at_ms")),
        isDownloadComplete = c.getInt(c.getColumnIndexOrThrow("is_download_complete")) != 0,
        sourceMode = c.getString(c.getColumnIndexOrThrow("source_mode")).orEmpty()
    )
}
