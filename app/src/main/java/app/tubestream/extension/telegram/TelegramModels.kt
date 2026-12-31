package app.tubestream.extension.telegram

import java.util.Locale
import java.util.regex.Pattern

/** Active Telegram connection mode. Strictly mutually exclusive: only one TDLib client runs at a time. */
enum class TelegramMode(val id: String, val label: String) {
    NONE("none", "Disconnected"),
    ACCOUNT("account", "Account Login"),
    BOT("bot", "Bot Token");

    companion object {
        @JvmStatic
        fun fromId(raw: String?): TelegramMode = when (raw?.lowercase(Locale.US)) {
            "account" -> ACCOUNT
            "bot" -> BOT
            else -> NONE
        }
    }
}

/** Cache storage cap presets enforced by TDLib DeleteFile LRU eviction (no secondary Media3 SimpleCache). */
enum class TelegramCacheCap(val id: String, val bytes: Long, val label: String) {
    SMALL("512m", 512L * 1024L * 1024L, "512 MB"),
    MEDIUM("1.5g", 1536L * 1024L * 1024L, "1.5 GB"),
    LARGE("3g", 3072L * 1024L * 1024L, "3 GB");

    companion object {
        @JvmStatic
        fun fromId(raw: String?): TelegramCacheCap = when (raw?.lowercase(Locale.US)) {
            "512m" -> SMALL
            "3g" -> LARGE
            else -> MEDIUM
        }
    }
}

/** Observable state of the single TDLib client session. */
data class TelegramAuthState(
    val mode: TelegramMode = TelegramMode.NONE,
    val step: Step = Step.DISCONNECTED,
    val displayName: String = "",
    val username: String = "",
    val passwordHint: String = "",
    val statusMessage: String = "",
    val errorMessage: String = "",
    val floodWaitUntilMs: Long = 0L
) {
    enum class Step {
        DISCONNECTED,
        INITIALIZING,
        NEEDS_CREDENTIALS,
        WAIT_PHONE,
        WAIT_CODE,
        WAIT_PASSWORD,
        WAIT_BOT_TOKEN,
        READY,
        ERROR
    }

    val isReady: Boolean get() = step == Step.READY
    val floodWaitRemainingSec: Long
        get() = ((floodWaitUntilMs - System.currentTimeMillis()) / 1000L).coerceAtLeast(0L)
}

/** Channel/chat configured for browsing and/or automatic Details source matching. */
data class TelegramChannel(
    val chatId: Long,
    val title: String,
    val username: String,
    val isChannel: Boolean,
    val isPrivate: Boolean,
    val browseEnabled: Boolean,
    val autoMatchEnabled: Boolean,
    val lastIndexedMessageId: Long,
    val indexedCount: Int,
    val sourceMode: String
)

/**
 * Indexed Telegram video/document entry.
 *
 * Permanently keyed by `(chatId, messageId)` (with `uniqueFileId` used for deduplication) rather
 * than transient TDLib `fileId` so expired file references can always be refreshed via GetMessage.
 */
data class TelegramMediaItem(
    val chatId: Long,
    val messageId: Long,
    val uniqueFileId: String,
    val currentFileId: Int,
    val thumbnailFileId: Int,
    val chatTitle: String,
    val fileName: String,
    val caption: String,
    val mimeType: String,
    val sizeBytes: Long,
    val durationSec: Int,
    val width: Int,
    val height: Int,
    val supportsStreaming: Boolean,
    val postedAtSec: Long,
    val cleanTitle: String,
    val year: Int,
    val season: Int,
    val episode: Int,
    val quality: String,
    val tags: String,
    val languages: String,
    val lastAccessedAtMs: Long,
    val isDownloadComplete: Boolean,
    val sourceMode: String
) {
    val streamUri: String get() = TelegramUri.build(chatId, messageId)

    val displayTitle: String
        get() {
            val base = cleanTitle.ifBlank { fileName.ifBlank { caption.lineSequence().firstOrNull().orEmpty() } }
            return base.ifBlank { "Telegram Video" }
        }

    val isEpisode: Boolean get() = season > 0 && episode > 0
}

/** Parsed movie/episode attributes derived from Telegram filenames and captions. */
data class ParsedTelegramMeta(
    val cleanTitle: String,
    val year: Int,
    val season: Int,
    val episode: Int,
    val quality: String,
    val tags: String,
    val languages: String
)

/** Canonical `tg://stream/<chatId>/<messageId>` URI builder and parser. */
object TelegramUri {
    const val SCHEME = "tg"
    const val HOST = "stream"

    @JvmStatic
    fun isTelegramUri(raw: String?): Boolean =
        raw != null && raw.startsWith("$SCHEME://$HOST/", ignoreCase = true)

    @JvmStatic
    fun build(chatId: Long, messageId: Long): String = "$SCHEME://$HOST/$chatId/$messageId"

    /** Returns `(chatId, messageId)` or null if malformed. */
    @JvmStatic
    fun parse(raw: String?): Pair<Long, Long>? {
        if (raw == null || !isTelegramUri(raw)) return null
        val path = raw.substringAfter("://").substringAfter('/', "").substringBefore('?')
        val parts = path.split('/')
        if (parts.size < 2) return null
        val chatId = parts[0].toLongOrNull() ?: return null
        val messageId = parts[1].toLongOrNull() ?: return null
        if (messageId <= 0L) return null
        return chatId to messageId
    }
}

/**
 * Extracts normalized title, year, season/episode, resolution, codec/HDR tags, and language labels
 * from messy Telegram channel filenames and captions, plus weighted fuzzy matching for auto-sources.
 */
object TelegramFilenameParser {
    private val VIDEO_EXTS = setOf("mkv", "mp4", "m4v", "mov", "webm", "avi", "ts", "m2ts", "flv", "wmv")
    private val VIDEO_EXT_REGEX = Regex("\\.(mkv|mp4|m4v|mov|webm|avi|ts|m2ts|flv|wmv)$", RegexOption.IGNORE_CASE)

    private val EPISODE_PATTERNS = listOf(
        Pattern.compile("(?i)(?:^|[\\s._\\-\\[\\(])S(\\d{1,2})[\\s._\\-]*E(\\d{1,3})(?:[\\s._\\-\\]\\)]|$)"),
        Pattern.compile("(?i)(?:^|[\\s._\\-\\[\\(])(\\d{1,2})x(\\d{1,3})(?:[\\s._\\-\\]\\)]|$)"),
        Pattern.compile("(?i)\\bSeason[\\s._\\-]*(\\d{1,2})[\\s._\\-]*(?:Episode|Ep)[\\s._\\-]*(\\d{1,3})\\b"),
        Pattern.compile("(?i)\\bS(\\d{1,2})[\\s._\\-]*Ep[\\s._\\-]*(\\d{1,3})\\b")
    )

    private val YEAR_PATTERN = Pattern.compile("(?:^|[\\s._\\-\\[\\(])(19\\d{2}|20\\d{2})(?:[\\s._\\-\\]\\)]|$)")

    private val QUALITY_PATTERNS = listOf(
        "4K" to Regex("\\b(2160p|4k|uhd)\\b", RegexOption.IGNORE_CASE),
        "1080p" to Regex("\\b(1080p|fhd|fullhd)\\b", RegexOption.IGNORE_CASE),
        "720p" to Regex("\\b(720p|hd)\\b", RegexOption.IGNORE_CASE),
        "480p" to Regex("\\b(480p|sd)\\b", RegexOption.IGNORE_CASE)
    )

    private val TAG_PATTERNS = listOf(
        "DV" to Regex("\\b(dolby[\\s._-]?vision|dovi|dv)\\b", RegexOption.IGNORE_CASE),
        "HDR10+" to Regex("\\bhdr10\\+|hdr10plus\\b", RegexOption.IGNORE_CASE),
        "HDR" to Regex("\\bhdr\\b", RegexOption.IGNORE_CASE),
        "Atmos" to Regex("\\batmos\\b", RegexOption.IGNORE_CASE),
        "TrueHD" to Regex("\\btruehd\\b", RegexOption.IGNORE_CASE),
        "DTS" to Regex("\\bdts(?:[\\s._-]?hd)?\\b", RegexOption.IGNORE_CASE),
        "EAC3" to Regex("\\b(e-?ac-?3|ddp|dd\\+)\\b", RegexOption.IGNORE_CASE),
        "AC3" to Regex("\\b(ac-?3|dd5\\.1)\\b", RegexOption.IGNORE_CASE),
        "HEVC" to Regex("\\b(hevc|h\\.?265|x265)\\b", RegexOption.IGNORE_CASE),
        "AV1" to Regex("\\bav1\\b", RegexOption.IGNORE_CASE),
        "x264" to Regex("\\b(h\\.?264|x264|avc)\\b", RegexOption.IGNORE_CASE),
        "10bit" to Regex("\\b10[\\s._-]?bit\\b", RegexOption.IGNORE_CASE),
        "Remux" to Regex("\\bremux\\b", RegexOption.IGNORE_CASE),
        "BluRay" to Regex("\\b(blu[\\s._-]?ray|bdrip|brrip)\\b", RegexOption.IGNORE_CASE),
        "WEB-DL" to Regex("\\b(web[\\s._-]?dl|webrip)\\b", RegexOption.IGNORE_CASE)
    )

    private val LANGUAGE_PATTERNS = listOf(
        "Dual Audio" to Regex("\\bdual[\\s._-]?audio\\b", RegexOption.IGNORE_CASE),
        "Multi" to Regex("\\bmulti[\\s._-]?(audio|sub)?\\b", RegexOption.IGNORE_CASE),
        "English" to Regex("\\b(english|eng)\\b", RegexOption.IGNORE_CASE),
        "Hindi" to Regex("\\b(hindi|hin)\\b", RegexOption.IGNORE_CASE),
        "Bengali" to Regex("\\b(bengali|bangla|ben)\\b", RegexOption.IGNORE_CASE),
        "Tamil" to Regex("\\b(tamil|tam)\\b", RegexOption.IGNORE_CASE),
        "Telugu" to Regex("\\b(telugu|tel)\\b", RegexOption.IGNORE_CASE),
        "Japanese" to Regex("\\b(japanese|jpn|jap)\\b", RegexOption.IGNORE_CASE),
        "Korean" to Regex("\\b(korean|kor)\\b", RegexOption.IGNORE_CASE),
        "Spanish" to Regex("\\b(spanish|esp|latino)\\b", RegexOption.IGNORE_CASE),
        "French" to Regex("\\b(french|fre|fra)\\b", RegexOption.IGNORE_CASE),
        "German" to Regex("\\b(german|ger|deu)\\b", RegexOption.IGNORE_CASE),
        "Arabic" to Regex("\\b(arabic|ara)\\b", RegexOption.IGNORE_CASE)
    )

    private val CUT_NOISE_REGEX = Regex(
        "(?i)\\b(2160p|4k|uhd|1080p|720p|480p|360p|fhd|hdrip|web[\\s._-]?dl|webrip|blu[\\s._-]?ray|bdrip|brrip|remux|hevc|h\\.?265|x265|h\\.?264|x264|av1|10bit|hdr10\\+|hdr10|hdr|dovi|dolby|atmos|truehd|dts|eac3|ac3|ddp\\d?\\.?\\d?|aac\\d?\\.?\\d?|esub|msub|subbed|dubbed|dual[\\s._-]?audio|multi|repack|proper|extended|unrated|imax|amzn|nf|dsnp|atvp|hmax)\\b.*"
    )

    fun isSupportedVideoDocument(fileName: String?, mimeType: String?): Boolean {
        val mime = mimeType?.lowercase(Locale.US).orEmpty()
        if (mime.startsWith("video/")) return true
        val ext = fileName?.substringAfterLast('.', "")?.lowercase(Locale.US).orEmpty()
        return ext in VIDEO_EXTS
    }

    fun parse(fileName: String, caption: String, videoHeight: Int = 0): ParsedTelegramMeta {
        val primary = fileName.trim().ifBlank { caption.lineSequence().firstOrNull().orEmpty().trim() }
        val combined = "$fileName $caption".trim()

        var season = 0
        var episode = 0
        var episodeStart = -1
        for (pat in EPISODE_PATTERNS) {
            val m = pat.matcher(primary)
            if (m.find()) {
                season = m.group(1)?.toIntOrNull() ?: 0
                episode = m.group(2)?.toIntOrNull() ?: 0
                episodeStart = m.start()
                break
            }
        }
        if (season == 0 && caption.isNotBlank()) {
            for (pat in EPISODE_PATTERNS) {
                val m = pat.matcher(caption)
                if (m.find()) {
                    season = m.group(1)?.toIntOrNull() ?: 0
                    episode = m.group(2)?.toIntOrNull() ?: 0
                    break
                }
            }
        }

        var year = 0
        var yearStart = -1
        val ym = YEAR_PATTERN.matcher(primary)
        if (ym.find()) {
            year = ym.group(1)?.toIntOrNull() ?: 0
            yearStart = ym.start()
        } else if (caption.isNotBlank()) {
            val ymc = YEAR_PATTERN.matcher(caption)
            if (ymc.find()) {
                year = ymc.group(1)?.toIntOrNull() ?: 0
            }
        }

        var quality = QUALITY_PATTERNS.firstOrNull { (_, rx) -> rx.containsMatchIn(combined) }?.first.orEmpty()
        if (quality.isEmpty() && videoHeight > 0) {
            quality = when {
                videoHeight >= 1800 -> "4K"
                videoHeight >= 900 -> "1080p"
                videoHeight >= 600 -> "720p"
                else -> "480p"
            }
        }

        val tags = TAG_PATTERNS.filter { (_, rx) -> rx.containsMatchIn(combined) }
            .map { it.first }
            .take(5)
            .joinToString(" · ")

        val languages = LANGUAGE_PATTERNS.filter { (_, rx) -> rx.containsMatchIn(combined) }
            .map { it.first }
            .take(4)
            .joinToString(", ")

        var cleaned = primary.replace(VIDEO_EXT_REGEX, "")
        // Drop leading @channel / [channel] watermarks
        cleaned = cleaned.replace(Regex("^(@[A-Za-z0-9_]+[\\s._\\-:]+|\\[[^\\]]{1,28}\\][\\s._\\-]*)+"), "")
        val cutAt = listOf(episodeStart, yearStart).filter { it > 1 }.minOrNull()
        if (cutAt != null && cutAt < cleaned.length) {
            cleaned = cleaned.substring(0, cutAt)
        }
        cleaned = cleaned.replace(CUT_NOISE_REGEX, "")
            .replace(Regex("[._]+"), " ")
            .replace(Regex("[\\[\\]\\(\\)]"), " ")
            .replace(Regex("\\s{2,}"), " ")
            .trim(' ', '-', '_', '.', '|', ':')

        return ParsedTelegramMeta(
            cleanTitle = cleaned.ifBlank { primary.replace(VIDEO_EXT_REGEX, "").trim() },
            year = year,
            season = season,
            episode = episode,
            quality = quality,
            tags = tags,
            languages = languages
        )
    }

    fun normalizeForMatch(text: String?): String {
        if (text.isNullOrBlank()) return ""
        return text.lowercase(Locale.US)
            .replace(Regex("[^a-z0-9\\s]"), " ")
            .replace(Regex("\\b(the|a|an|and|of)\\b"), " ")
            .replace(Regex("\\s+"), " ")
            .trim()
    }

    /**
     * Scores how well an indexed Telegram file matches a target movie/series request.
     * Returns 0 if not a confident match.
     */
    fun scoreMatch(
        item: TelegramMediaItem,
        targetTitle: String,
        targetYear: Int,
        isSeries: Boolean,
        targetSeason: Int,
        targetEpisode: Int,
        customQuery: String = ""
    ): Int {
        if (isSeries) {
            if (targetSeason > 0 && targetEpisode > 0) {
                if (item.season != targetSeason || item.episode != targetEpisode) return 0
            }
        } else if (item.season > 0 && item.episode > 0) {
            // Avoid matching TV episodes to movie requests
            return 0
        }

        val queryText = customQuery.ifBlank { targetTitle }
        val normTarget = normalizeForMatch(queryText)
        if (normTarget.isEmpty()) return 0

        val normCandidate = normalizeForMatch(item.cleanTitle)
        val normFile = normalizeForMatch(item.fileName)
        val targetTokens = normTarget.split(' ').filter { it.length >= 2 }
        if (targetTokens.isEmpty()) return 0

        val titleTokens = normCandidate.split(' ').filter { it.length >= 2 }.toSet()
        val fileTokens = normFile.split(' ').filter { it.length >= 2 }.toSet()

        val exactTitleMatch = normCandidate == normTarget
        val exactStarts = normCandidate.startsWith(normTarget) || normFile.startsWith(normTarget)

        val matchedInTitle = targetTokens.count { it in titleTokens }
        val matchedInFile = targetTokens.count { it in fileTokens }
        val bestOverlap = maxOf(matchedInTitle, matchedInFile)
        val coverage = bestOverlap.toFloat() / targetTokens.size.toFloat()

        if (!exactTitleMatch && !exactStarts && coverage < 0.75f) return 0

        var score = when {
            exactTitleMatch -> 100
            exactStarts -> 85
            else -> (coverage * 70f).toInt()
        }

        if (!isSeries && targetYear > 0 && item.year > 0) {
            val diff = kotlin.math.abs(item.year - targetYear)
            when {
                diff == 0 -> score += 25
                diff == 1 -> score += 5
                else -> return 0 // Conflicting release year for a movie
            }
        } else if (isSeries && targetSeason > 0 && targetEpisode > 0) {
            score += 30
        }

        // Light quality bonus for ordering
        score += when (item.quality) {
            "4K" -> 12
            "1080p" -> 9
            "720p" -> 6
            else -> 2
        }
        return score
    }
}
