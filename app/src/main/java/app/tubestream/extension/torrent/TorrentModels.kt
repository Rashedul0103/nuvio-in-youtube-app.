package app.tubestream.extension.torrent

import android.net.Uri
import java.util.Locale

/** Canonical scheme for direct Media3 DataSource torrent playback (no localhost HTTP). */
object TorrentUri {
    const val SCHEME = "torrent"
    const val HOST = "stream"
    const val PREFIX = "torrent://stream/"

    @JvmStatic
    fun isTorrentUri(url: String?): Boolean =
        url != null && url.startsWith(PREFIX, ignoreCase = true)

    @JvmStatic
    fun build(
        infoHash: String,
        fileIdx: Int = -1,
        trackers: List<String> = emptyList(),
        sizeBytes: Long = 0L,
        displayName: String = ""
    ): String {
        val normalized = normalizeHash(infoHash)
        if (normalized.isEmpty()) return ""
        val idxSegment = if (fileIdx >= 0) fileIdx else -1
        val b = Uri.Builder()
            .scheme(SCHEME)
            .authority(HOST)
            .appendPath(normalized)
            .appendPath(idxSegment.toString())
        for (tr in trackers.distinct().take(12)) {
            val clean = tr.trim()
            if (clean.isNotEmpty()) b.appendQueryParameter("tr", clean)
        }
        if (sizeBytes > 0L) b.appendQueryParameter("sz", sizeBytes.toString())
        if (displayName.isNotBlank()) b.appendQueryParameter("dn", displayName.take(160))
        return b.build().toString()
    }

    @JvmStatic
    fun parse(rawUri: String?): TorrentStreamRef? {
        if (rawUri.isNullOrBlank()) return null
        val trimmed = rawUri.trim()
        if (trimmed.startsWith("magnet:", ignoreCase = true)) {
            return parseMagnet(trimmed)
        }
        if (!isTorrentUri(trimmed)) return null
        return try {
            val uri = Uri.parse(trimmed)
            val segments = uri.pathSegments
            if (segments.isEmpty()) return null
            val hash = normalizeHash(segments[0])
            if (hash.isEmpty()) return null
            val idx = segments.getOrNull(1)?.toIntOrNull()?.takeIf { it >= 0 } ?: -1
            val trackers = uri.getQueryParameters("tr").map { it.trim() }.filter { it.isNotEmpty() }
            val size = uri.getQueryParameter("sz")?.toLongOrNull()?.coerceAtLeast(0L) ?: 0L
            val name = uri.getQueryParameter("dn").orEmpty()
            TorrentStreamRef(
                infoHash = hash,
                fileIdx = idx,
                trackers = trackers,
                expectedSizeBytes = size,
                displayName = name
            )
        } catch (_: Throwable) {
            null
        }
    }

    @JvmStatic
    fun parseMagnet(magnetUri: String, fileIdx: Int = -1, expectedSizeBytes: Long = 0L): TorrentStreamRef? {
        return try {
            val uri = Uri.parse(magnetUri)
            val xtList = uri.getQueryParameters("xt")
            var hash = ""
            for (xt in xtList) {
                val lower = xt.lowercase(Locale.US)
                if (lower.startsWith("urn:btih:")) {
                    hash = normalizeHash(xt.substring("urn:btih:".length))
                    if (hash.isNotEmpty()) break
                }
            }
            if (hash.isEmpty()) return null
            val trackers = uri.getQueryParameters("tr").map { it.trim() }.filter { it.isNotEmpty() }
            val name = uri.getQueryParameter("dn").orEmpty()
            val idx = if (fileIdx >= 0) fileIdx else (uri.getQueryParameter("so")?.toIntOrNull()?.takeIf { it >= 0 } ?: -1)
            TorrentStreamRef(
                infoHash = hash,
                fileIdx = idx,
                trackers = trackers,
                expectedSizeBytes = expectedSizeBytes.coerceAtLeast(0L),
                displayName = name
            )
        } catch (_: Throwable) {
            null
        }
    }

    /** Accepts 40-char hex SHA-1 or 32-char base32 BTIH and returns lowercase hex (40 chars) or empty. */
    @JvmStatic
    fun normalizeHash(raw: String?): String {
        if (raw.isNullOrBlank()) return ""
        val clean = raw.trim().lowercase(Locale.US)
        if (clean.length == 40 && clean.all { it in '0'..'9' || it in 'a'..'f' }) {
            return clean
        }
        if (clean.length == 32) {
            val decoded = decodeBase32(clean)
            if (decoded != null && decoded.size == 20) {
                val hex = StringBuilder(40)
                for (b in decoded) hex.append(String.format(Locale.US, "%02x", b.toInt() and 0xff))
                return hex.toString()
            }
        }
        return ""
    }

    private fun decodeBase32(input: String): ByteArray? {
        val alphabet = "abcdefghijklmnopqrstuvwxyz234567"
        var bits = 0
        var bitCount = 0
        val out = ArrayList<Byte>((input.length * 5) / 8)
        for (ch in input) {
            val valIdx = alphabet.indexOf(ch)
            if (valIdx < 0) return null
            bits = (bits shl 5) or valIdx
            bitCount += 5
            if (bitCount >= 8) {
                bitCount -= 8
                out.add(((bits shr bitCount) and 0xff).toByte())
            }
        }
        return out.toByteArray()
    }
}

data class TorrentStreamRef(
    val infoHash: String,
    val fileIdx: Int = -1,
    val trackers: List<String> = emptyList(),
    val expectedSizeBytes: Long = 0L,
    val displayName: String = ""
) {
    fun toUriString(): String =
        TorrentUri.build(infoHash, fileIdx, trackers, expectedSizeBytes, displayName)

    fun toMagnetUri(): String {
        val b = StringBuilder("magnet:?xt=urn:btih:").append(infoHash)
        if (displayName.isNotBlank()) {
            b.append("&dn=").append(Uri.encode(displayName))
        }
        for (tr in trackers.distinct().take(12)) {
            b.append("&tr=").append(Uri.encode(tr))
        }
        return b.toString()
    }
}

enum class TorrentPhase(val label: String) {
    IDLE("Idle"),
    PREFLIGHT("Checking device & storage"),
    RESOLVING_METADATA("Finding torrent metadata"),
    CONNECTING_PEERS("Connecting to peers"),
    PREBUFFERING("Buffering start"),
    STREAMING("Streaming"),
    STALLED("Low speed"),
    FALLBACK("Switching source"),
    ERROR("Unavailable")
}

enum class DeviceTier(val label: String) {
    UNSUPPORTED_API("Android 9+ required"),
    DISABLED_LOW_RAM("Disabled on low-RAM device"),
    LOW_MEMORY("Low-memory profile"),
    STANDARD("Standard profile")
}

/**
 * Storage allocation assumption locked by Spike S1.
 * Conservative default is FULL_ALLOCATION until S1 verifies true sparse behavior on Android.
 */
enum class TorrentStorageMode {
    FULL_ALLOCATION,
    TRUE_SPARSE
}

enum class TorrentErrorCode(val userMessage: String) {
    UNSUPPORTED_API("P2P streaming requires Android 9 (API 28) or newer."),
    LOW_RAM_BLOCKED("P2P streaming is disabled on this device to prevent out-of-memory crashes."),
    INSUFFICIENT_STORAGE("Not enough free storage to start this torrent stream."),
    DISK_FULL("Storage filled up while streaming. Clear cache or switch source."),
    METADATA_TIMEOUT("Could not fetch torrent metadata (dead or slow swarm)."),
    PEER_TIMEOUT("Could not connect to enough peers to start playback."),
    PREBUFFER_TIMEOUT("Timed out while buffering the start of the video."),
    INVALID_FILE_INDEX("The requested video file was not found inside this torrent."),
    CANCELLED("Torrent stream was cancelled."),
    ENGINE_UNAVAILABLE("Native torrent engine is not available in this build."),
    UNKNOWN("Torrent playback failed.")
}

data class TorrentProfile(
    val name: String,
    val metered: Boolean,
    val lowMemory: Boolean,
    val burstMaxConnections: Int,
    val steadyMaxConnections: Int,
    val dhtMaxNodes: Int,
    val diskIoThreads: Int,
    val socketBufferBytes: Int,
    val uploadRateLimitBps: Int,
    val readaheadBytes: Long,
    val preloadTargetBytes: Long,
    val metadataTimeoutMs: Long,
    val peerTimeoutMs: Long,
    val prebufferTimeoutMs: Long,
    val totalAutoFallbackMs: Long,
    val exoMaxBufferMs: Int,
    val minMemoryUsageFlag: Boolean
)

data class TorrentSettings(
    val enabled: Boolean = false,
    val networkMode: String = "auto", // "auto" | "data_saver"
    val postSessionCacheCapMb: Int = 512, // 512 | 1536 | 3072
    val warnOnCellular: Boolean = true,
    val keepLastStream: Boolean = false,
    val consentAccepted: Boolean = false,
    val uploadLimitKbps: Int = -1, // -1 = Auto, 0 = Unlimited, 64 | 128 | 256 | 512
    val readaheadMb: Int = 0, // 0 = Auto, 8 | 16 | 32 | 48
    val preloadMb: Int = 0, // 0 = Auto, 2 | 4 | 6
    val maxPeers: Int = 0, // 0 = Auto, 30 | 60 | 100
    val timeoutSec: Int = 0, // 0 = Auto (45s/60s), 30 | 60 | 90
    val pauseOnIdle: Boolean = true
)

data class TorrentPreflightResult(
    val allowed: Boolean,
    val errorCode: TorrentErrorCode? = null,
    val message: String = "",
    val requiredBytes: Long = 0L,
    val availableBytes: Long = 0L,
    val deviceTier: DeviceTier = DeviceTier.STANDARD
)

data class TorrentStats(
    val phase: TorrentPhase = TorrentPhase.IDLE,
    val peers: Int = 0,
    val seeds: Int = 0,
    val downloadRateBps: Long = 0L,
    val movingAvgRateBps: Long = 0L,
    val uploadRateBps: Long = 0L,
    val prebufferPct: Int = 0,
    val requiredBitrateBps: Long = 0L,
    val bitrateEstimated: Boolean = false,
    val stallWarning: Boolean = false,
    val cacheBytes: Long = 0L,
    val lastTrimFreedBytes: Long = 0L,
    val timeToFirstFrameMs: Long = 0L,
    val rebufferCount: Int = 0,
    val lastSeekLatencyMs: Long = 0L,
    val lastError: TorrentErrorCode? = null
)
