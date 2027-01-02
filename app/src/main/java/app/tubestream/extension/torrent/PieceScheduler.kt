package app.tubestream.extension.torrent

import org.libtorrent4j.Priority
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import java.util.ArrayDeque
import kotlin.math.ceil
import kotlin.math.max
import kotlin.math.min

/**
 * Deadline-driven sliding-window scheduler implementing v3 §6 & §8:
 * - Disables strict sequential mode so fastest peers race critical pieces.
 * - Prefetches Head (~4 MB @ 0 ms) and Tail (~2–4 MB @ 150 ms) immediately after metadata arrives
 *   to satisfy MP4 moov atoms and MKV Cues seek tables.
 * - Isolates non-selected files to Priority.IGNORE (0) on multi-file torrents.
 * - Pivots cleanly on seek via clearPieceDeadlines() + 0 ms target + ascending window.
 * - Tracks 10-second moving download rate and flags low-speed stalls ONLY when forward buffer
 *   is also below 8 s, sustained for 20 s.
 */
class PieceScheduler(
    private val handle: TorrentHandle,
    private val info: TorrentInfo,
    val fileIndex: Int,
    private val profile: TorrentProfile
) {
    companion object {
        const val HEAD_PREFETCH_BYTES = 4L * 1024L * 1024L
        const val TAIL_PREFETCH_BYTES = 3L * 1024L * 1024L
        const val STARTUP_BURST_MS = 8_000L
        const val MOVING_WINDOW_MS = 10_000L
        const val STALL_BUFFER_FLOOR_MS = 8_000L
        const val STALL_SUSTAIN_MS = 20_000L
        const val UNKNOWN_DURATION_MIN_BPS = 2_000_000L
    }

    val fileOffset: Long
    val fileSize: Long
    val pieceLength: Int
    val firstPiece: Int
    val lastPiece: Int

    private val lock = Any()
    private val rateSamples = ArrayDeque<Pair<Long, Long>>() // (timestampMs, downloadRateBps)
    private var lastAnchorPiece: Int = -1
    private var startedAtMs: Long = System.currentTimeMillis()
    private var lowSpeedSinceMs: Long = 0L
    private var durationMs: Long = 0L
    private var headTailScheduled: Boolean = false

    init {
        val files = info.files()
        require(fileIndex in 0 until files.numFiles()) { "Invalid fileIndex=$fileIndex" }
        fileOffset = files.fileOffset(fileIndex)
        fileSize = files.fileSize(fileIndex)
        pieceLength = max(16 * 1024, info.pieceLength())
        firstPiece = (fileOffset / pieceLength).toInt()
        val endByte = (fileOffset + max(0L, fileSize - 1L))
        lastPiece = (endByte / pieceLength).toInt().coerceIn(firstPiece, max(firstPiece, info.numPieces() - 1))
    }

    /** Isolates selected file (all others Priority.IGNORE), disables sequential mode, schedules head+tail. */
    fun initializeForStreaming() {
        synchronized(lock) {
            if (!handle.isValid) return
            val count = info.files().numFiles()
            val priorities = Array(count) { idx ->
                if (idx == fileIndex) Priority.DEFAULT else Priority.IGNORE
            }
            handle.prioritizeFiles(priorities)
            // Clear stop-when-ready and sequential download so deadline scheduling races fastest peers.
            try {
                handle.unsetFlags(org.libtorrent4j.TorrentFlags.STOP_WHEN_READY);
                handle.unsetFlags(org.libtorrent4j.TorrentFlags.SEQUENTIAL_DOWNLOAD);
            } catch (_: Throwable) {
                // Flag method optional across minor SWIG builds
            }
            scheduleHeadAndTailLocked()
            startedAtMs = System.currentTimeMillis()
            lastAnchorPiece = firstPiece
        }
    }

    private fun scheduleHeadAndTailLocked() {
        if (headTailScheduled || !handle.isValid) return
        val headPieces = max(1, ceil(HEAD_PREFETCH_BYTES.toDouble() / pieceLength).toInt())
        val tailPieces = max(1, ceil(TAIL_PREFETCH_BYTES.toDouble() / pieceLength).toInt())
        val headEnd = min(lastPiece, firstPiece + headPieces - 1)
        for (p in firstPiece..headEnd) {
            if (!handle.havePiece(p)) {
                handle.setPiecePriority(p, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(p, 0)
            }
        }
        val tailStart = max(headEnd + 1, lastPiece - tailPieces + 1)
        for (p in tailStart..lastPiece) {
            if (!handle.havePiece(p)) {
                handle.setPiecePriority(p, Priority.TOP_PRIORITY)
                handle.setPieceDeadline(p, 150)
            }
        }
        headTailScheduled = true
    }

    fun pieceForFileByte(fileByteOffset: Long): Int {
        val clamped = fileByteOffset.coerceIn(0L, max(0L, fileSize - 1L))
        return ((fileOffset + clamped) / pieceLength).toInt().coerceIn(firstPiece, lastPiece)
    }

    fun haveByteRange(fileByteOffset: Long, length: Long): Boolean {
        if (!handle.isValid || fileSize <= 0L) return false
        val start = pieceForFileByte(fileByteOffset)
        val endByte = (fileByteOffset + max(1L, length) - 1L).coerceAtMost(fileSize - 1L)
        val end = pieceForFileByte(endByte)
        for (p in start..end) {
            if (!handle.havePiece(p)) return false
        }
        return true
    }

    fun prebufferProgressPct(targetBytes: Long): Int {
        if (!handle.isValid || fileSize <= 0L) return 0
        val effectiveTarget = min(fileSize, max(pieceLength.toLong(), targetBytes))
        val endPiece = pieceForFileByte(effectiveTarget - 1L)
        var total = 0
        var have = 0
        for (p in firstPiece..endPiece) {
            total++
            if (handle.havePiece(p)) have++
        }
        return if (total <= 0) 0 else ((have * 100) / total).coerceIn(0, 100)
    }

    /** Instant seek pivot: clears stale deadlines and re-anchors ascending deadlines at target byte offset. */
    fun pivotToByteOffset(fileByteOffset: Long) {
        synchronized(lock) {
            if (!handle.isValid) return
            val targetPiece = pieceForFileByte(fileByteOffset)
            handle.clearPieceDeadlines()
            lastAnchorPiece = targetPiece
            applyWindowDeadlinesLocked(targetPiece)
        }
    }

    /** Advances sliding deadline window as ExoPlayer reads forward. */
    fun advanceCursor(fileByteOffset: Long) {
        synchronized(lock) {
            if (!handle.isValid) return
            val targetPiece = pieceForFileByte(fileByteOffset)
            if (targetPiece == lastAnchorPiece) return
            lastAnchorPiece = targetPiece
            applyWindowDeadlinesLocked(targetPiece)
        }
    }

    private fun applyWindowDeadlinesLocked(anchorPiece: Int) {
        val windowPieces = max(2, ceil(profile.readaheadBytes.toDouble() / pieceLength).toInt())
        val end = min(lastPiece, anchorPiece + windowPieces - 1)
        var deadlineMs = 0
        for (p in anchorPiece..end) {
            if (!handle.havePiece(p)) {
                val prio = if (deadlineMs <= 150) Priority.TOP_PRIORITY else Priority.SIX
                handle.setPiecePriority(p, prio)
                handle.setPieceDeadline(p, deadlineMs)
                deadlineMs += 50
            }
        }
    }

    fun isInStartupBurst(nowMs: Long = System.currentTimeMillis()): Boolean =
        (nowMs - startedAtMs) < STARTUP_BURST_MS

    fun setDurationMs(ms: Long) {
        synchronized(lock) {
            if (ms > 0L) durationMs = ms
        }
    }

    fun requiredBitrateBps(): Pair<Long, Boolean> {
        synchronized(lock) {
            return if (durationMs > 1_000L && fileSize > 0L) {
                val durationSec = durationMs / 1000.0
                val bps = ((fileSize * 8.0) / durationSec * 1.15).toLong()
                Pair(max(500_000L, bps), false)
            } else {
                Pair(UNKNOWN_DURATION_MIN_BPS, true)
            }
        }
    }

    /** Records a speed sample and returns (movingAvgBps, stallWarningActive). */
    fun recordRateAndCheckStall(
        instantRateBps: Long,
        forwardBufferMs: Long,
        nowMs: Long = System.currentTimeMillis()
    ): Pair<Long, Boolean> {
        synchronized(lock) {
            rateSamples.addLast(nowMs to instantRateBps.coerceAtLeast(0L))
            while (rateSamples.isNotEmpty() && nowMs - rateSamples.first().first > MOVING_WINDOW_MS) {
                rateSamples.removeFirst()
            }
            var sum = 0L
            for (entry in rateSamples) sum += entry.second
            val avgBps = if (rateSamples.isNotEmpty()) sum / rateSamples.size else 0L
            val (reqBps, _) = requiredBitrateBps()
            val belowRate = avgBps < (reqBps * 1.1).toLong()
            val bufferLow = forwardBufferMs < STALL_BUFFER_FLOOR_MS
            val shouldWarn = if (belowRate && bufferLow) {
                if (lowSpeedSinceMs == 0L) lowSpeedSinceMs = nowMs
                (nowMs - lowSpeedSinceMs) >= STALL_SUSTAIN_MS
            } else {
                lowSpeedSinceMs = 0L
                false
            }
            return Pair(avgBps, shouldWarn)
        }
    }
}
