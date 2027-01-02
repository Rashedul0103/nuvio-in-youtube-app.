package app.tubestream.extension.torrent

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import kotlin.math.min

/**
 * Direct Media3 [DataSource] reading `torrent://stream/<infoHash>/<fileIdx>` straight from
 * libtorrent4j's single disk layer (no localhost HTTP server, no Media3 SimpleCache).
 *
 * Implements the v3 §6 & §7 contracts:
 * - Pre-prepare discovery (`resolving_metadata -> connecting_peers`) already ran before open();
 *   open() blocks ONLY during `prebuffering` bounded by min(prebufferTimeoutMs, remainingTotalBudget).
 * - Dedicated monitor lock with 200 ms wait slices (never holds session lock while waiting).
 * - `close()` / `cancelActiveStream()` sets AtomicBoolean cancelled, signals the monitor,
 *   and unblocks `read()` within 500 ms (wait-loop contract; kernel disk I/O may briefly delay).
 * - No internal retry loop: emits typed TorrentStreamException so ExoPlayer triggers fallback once.
 */
@UnstableApi
class TorrentDataSource(private val appContext: Context) : DataSource {

    companion object {
        const val WAIT_SLICE_MS = 200L
        const val CANCEL_CONTRACT_MS = 500L

        private val activeSources = ConcurrentHashMap<String, TorrentDataSource>()
        private val activeContextRef = AtomicReference<Context?>(null)

        @JvmStatic
        fun wrapFactory(context: Context, fallbackFactory: DataSource.Factory): DataSource.Factory {
            val appCtx = context.applicationContext
            activeContextRef.set(appCtx)
            return DataSource.Factory {
                val torrentSource = TorrentDataSource(appCtx)
                val fallback = fallbackFactory.createDataSource()
                RoutingDataSource(torrentSource, fallback)
            }
        }

        @JvmStatic
        fun cancelActiveStream(uri: String?) {
            val ctx = activeContextRef.get() ?: return
            val mgr = TorrentSessionManager.getInstance(ctx)
            if (uri.isNullOrBlank()) {
                cancelAllStreams()
                return
            }
            activeSources.remove(uri)?.cancelLoad()
            val ref = TorrentUri.parse(uri)
            if (ref != null) {
                mgr.cancelStream(ref.infoHash)
            }
        }

        @JvmStatic
        fun cancelAllStreams() {
            val ctx = activeContextRef.get() ?: return
            val snapshot = ArrayList(activeSources.values)
            activeSources.clear()
            for (src in snapshot) src.cancelLoad()
            TorrentSessionManager.getInstance(ctx).stopAllActive()
        }
    }

    private val session = TorrentSessionManager.getInstance(appContext)
    private val listeners = ArrayList<TransferListener>()
    private val cancelled = AtomicBoolean(false)
    private val waitLock = Object()

    @Volatile
    private var storageError: TorrentStreamException? = null

    private var dataSpec: DataSpec? = null
    private var currentUri: Uri? = null
    private var currentUriStr: String = ""
    private var infoHash: String = ""
    private var scheduler: PieceScheduler? = null
    private var raf: RandomAccessFile? = null
    private var fileLength: Long = 0L
    private var position: Long = 0L
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()
    private var seekStartedAtMs: Long = 0L

    private val pieceListener = object : TorrentSessionManager.PieceEventListener {
        override fun onPieceFinished(infoHash: String, pieceIndex: Int) {
            if (infoHash == this@TorrentDataSource.infoHash) {
                synchronized(waitLock) { waitLock.notifyAll() }
            }
        }

        override fun onStorageError(infoHash: String, message: String, isDiskFull: Boolean) {
            if (infoHash == this@TorrentDataSource.infoHash) {
                storageError = if (isDiskFull) {
                    TorrentStreamException(TorrentErrorCode.DISK_FULL)
                } else {
                    TorrentStreamException(TorrentErrorCode.UNKNOWN, message.ifBlank { TorrentErrorCode.UNKNOWN.userMessage })
                }
                cancelled.set(true)
                synchronized(waitLock) { waitLock.notifyAll() }
            }
        }

        override fun onStateChanged(stats: TorrentStats) {
            // Forwarded to UI layer directly via TorrentSessionManager.
        }
    }

    override fun addTransferListener(transferListener: TransferListener) {
        listeners.add(transferListener)
    }

    fun cancelLoad() {
        cancelled.set(true)
        synchronized(waitLock) { waitLock.notifyAll() }
    }

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        this.currentUri = dataSpec.uri
        this.currentUriStr = dataSpec.uri.toString()
        this.cancelled.set(false)
        this.storageError = null
        this.position = dataSpec.position
        this.seekStartedAtMs = System.currentTimeMillis()

        val ref = TorrentUri.parse(currentUriStr)
            ?: throw TorrentStreamException(TorrentErrorCode.UNKNOWN, "Invalid torrent stream URI.")
        infoHash = ref.infoHash
        activeSources[currentUriStr] = this
        session.addListener(pieceListener)
        listeners.forEach { it.onTransferInitializing(this, dataSpec, true) }

        // Reuse scheduler from pre-prepare phase; fall back to prepareStream if launched directly.
        val sched = session.getActiveScheduler(infoHash) ?: run {
            val res = session.prepareStream(ref, cancelled)
            res.getOrElse { err ->
                throw (err as? TorrentStreamException
                    ?: TorrentStreamException(TorrentErrorCode.UNKNOWN, err.message ?: TorrentErrorCode.UNKNOWN.userMessage))
            }
        }
        scheduler = sched
        fileLength = sched.fileSize
        bytesRemaining = if (dataSpec.length != C.LENGTH_UNSET.toLong()) {
            dataSpec.length
        } else {
            (fileLength - position).coerceAtLeast(0L)
        }

        val profile = session.getActiveProfile()
        if (position == 0L) {
            // Prebuffer gate bounded by min(prebufferTimeoutMs, remainingTotalBudget)
            val budget = min(profile.prebufferTimeoutMs, session.getRemainingBudgetMs())
            awaitPrebuffer(sched, profile.preloadTargetBytes, budget)
        } else {
            // Seek pivot: immediately clear stale deadlines and re-anchor at requested byte offset.
            sched.pivotToByteOffset(position)
        }

        val file = session.getActiveFile(infoHash)
            ?: throw TorrentStreamException(TorrentErrorCode.UNKNOWN, "Torrent video file handle unavailable.")
        if (!file.exists()) {
            awaitFileCreated(file, min(5_000L, session.getRemainingBudgetMs()))
        }
        raf = RandomAccessFile(file, "r")
        raf?.seek(position)
        listeners.forEach { it.onTransferStart(this, dataSpec, true) }
        return bytesRemaining
    }

    private fun awaitPrebuffer(sched: PieceScheduler, targetBytes: Long, budgetMs: Long) {
        val effectiveTarget = min(sched.fileSize, targetBytes.coerceAtLeast(sched.pieceLength.toLong()))
        val deadline = System.currentTimeMillis() + budgetMs.coerceAtLeast(1_000L)
        while (!cancelled.get()) {
            storageError?.let { throw it }
            val pct = sched.prebufferProgressPct(effectiveTarget)
            session.updatePrebufferPct(pct, infoHash)
            if (sched.haveByteRange(0L, effectiveTarget)) return
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) {
                throw TorrentStreamException(TorrentErrorCode.PREBUFFER_TIMEOUT)
            }
            synchronized(waitLock) {
                if (cancelled.get()) return@synchronized
                try {
                    waitLock.wait(min(WAIT_SLICE_MS, remaining))
                } catch (_: InterruptedException) {
                    throw TorrentStreamException(TorrentErrorCode.CANCELLED)
                }
            }
        }
        if (cancelled.get()) throw TorrentStreamException(TorrentErrorCode.CANCELLED)
    }

    private fun awaitFileCreated(file: File, budgetMs: Long) {
        val deadline = System.currentTimeMillis() + budgetMs.coerceAtLeast(500L)
        while (!cancelled.get() && !file.exists()) {
            val remaining = deadline - System.currentTimeMillis()
            if (remaining <= 0L) break
            synchronized(waitLock) {
                if (cancelled.get()) return
                try {
                    waitLock.wait(min(WAIT_SLICE_MS, remaining))
                } catch (_: InterruptedException) {
                    throw TorrentStreamException(TorrentErrorCode.CANCELLED)
                }
            }
        }
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT
        val sched = scheduler ?: return C.RESULT_END_OF_INPUT
        val reader = raf ?: return C.RESULT_END_OF_INPUT

        val toRead = if (bytesRemaining == C.LENGTH_UNSET.toLong()) {
            length
        } else {
            min(bytesRemaining, length.toLong()).toInt()
        }

        sched.advanceCursor(position)

        // Wait in 200 ms slices checking cancellation under waitLock (never holds session lock).
        val readDeadline = System.currentTimeMillis() + session.getActiveProfile().prebufferTimeoutMs
        while (!sched.haveByteRange(position, min(toRead.toLong(), sched.pieceLength.toLong()))) {
            storageError?.let { throw it }
            if (cancelled.get()) {
                throw TorrentStreamException(TorrentErrorCode.CANCELLED)
            }
            val remaining = readDeadline - System.currentTimeMillis()
            if (remaining <= 0L) {
                throw TorrentStreamException(TorrentErrorCode.PREBUFFER_TIMEOUT)
            }
            synchronized(waitLock) {
                if (cancelled.get() || storageError != null) return@synchronized
                try {
                    waitLock.wait(min(WAIT_SLICE_MS, remaining))
                } catch (_: InterruptedException) {
                    throw TorrentStreamException(TorrentErrorCode.CANCELLED)
                }
            }
        }

        storageError?.let { throw it }
        if (cancelled.get()) throw TorrentStreamException(TorrentErrorCode.CANCELLED)

        val readCount = reader.read(buffer, offset, toRead)
        if (readCount <= 0) return C.RESULT_END_OF_INPUT

        if (seekStartedAtMs > 0L) {
            session.recordSeekLatency(System.currentTimeMillis() - seekStartedAtMs)
            seekStartedAtMs = 0L
        }

        position += readCount
        if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            bytesRemaining -= readCount
        }
        val spec = dataSpec
        if (spec != null) {
            listeners.forEach { it.onBytesTransferred(this, spec, true, readCount) }
        }
        return readCount
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        cancelled.set(true)
        synchronized(waitLock) { waitLock.notifyAll() }
        session.removeListener(pieceListener)
        activeSources.remove(currentUriStr, this)
        try {
            raf?.close()
        } catch (_: IOException) {
        } finally {
            raf = null
        }
        val spec = dataSpec
        dataSpec = null
        if (spec != null) {
            listeners.forEach { it.onTransferEnd(this, spec, true) }
        }
    }

    /** Routes `torrent://stream/...` to [TorrentDataSource] and everything else to [fallback]. */
    private class RoutingDataSource(
        private val torrent: DataSource,
        private val fallback: DataSource
    ) : DataSource {
        private var active: DataSource? = null

        override fun addTransferListener(transferListener: TransferListener) {
            torrent.addTransferListener(transferListener)
            fallback.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val target = if (TorrentUri.isTorrentUri(dataSpec.uri.toString())) torrent else fallback
            active = target
            return target.open(dataSpec)
        }

        override fun read(buffer: ByteArray, offset: Int, length: Int): Int =
            active?.read(buffer, offset, length) ?: C.RESULT_END_OF_INPUT

        override fun getUri(): Uri? = active?.uri

        override fun getResponseHeaders(): Map<String, List<String>> =
            active?.responseHeaders ?: emptyMap()

        override fun close() {
            active?.close()
            active = null
        }
    }
}
