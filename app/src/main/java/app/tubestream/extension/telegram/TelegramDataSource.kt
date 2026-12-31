package app.tubestream.extension.telegram

import android.content.Context
import android.net.Uri
import androidx.media3.common.C
import androidx.media3.common.util.UnstableApi
import androidx.media3.datasource.DataSource
import androidx.media3.datasource.DataSpec
import androidx.media3.datasource.TransferListener
import org.drinkless.tdlib.TdApi
import java.io.IOException
import java.io.RandomAccessFile
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CountDownLatch
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference

/**
 * Direct Media3 [DataSource] reading `tg://stream/<chatId>/<messageId>` directly from TDLib's
 * local file on disk as bytes arrive over MTProto.
 *
 * Strictly follows:
 * - No loopback HTTP server.
 * - No Media3 `SimpleCache` (TDLib is the sole disk cache).
 * - No synthetic parallel head+tail warm-up: ExoPlayer's own `DataSpec.position` drives TDLib's
 *   single active `DownloadFile(fileId, priority=32, offset, limit=0, synchronous=false)` request.
 * - Permanent `(chatId, messageId)` lookup with transparent `GetMessage` file-reference refresh.
 * - Explicit `CancelDownloadFile(fileId, false)` exposed via [cancelActiveStream] for player exit.
 */
@UnstableApi
class TelegramDataSource(private val appContext: Context) : DataSource {

    companion object {
        private const val POLL_WAIT_MS = 250L
        private const val OPEN_TIMEOUT_MS = 25_000L
        private const val READ_TIMEOUT_MS = 30_000L

        /** Tracks currently active TDLib fileIds keyed by `tg://stream/<chatId>/<messageId>` URI. */
        private val activeFileIdsByUri = ConcurrentHashMap<String, Int>()
        private val activeContextRef = AtomicReference<Context?>(null)

        /**
         * Returns a [DataSource.Factory] that routes `tg://stream/...` URIs to [TelegramDataSource]
         * and delegates all other schemes to [fallbackFactory].
         */
        @JvmStatic
        fun wrapFactory(context: Context, fallbackFactory: DataSource.Factory): DataSource.Factory {
            val appCtx = context.applicationContext
            activeContextRef.set(appCtx)
            return DataSource.Factory {
                val tgSource = TelegramDataSource(appCtx)
                val fallback = fallbackFactory.createDataSource()
                RoutingDataSource(tgSource, fallback)
            }
        }

        /**
         * Explicitly cancels TDLib's active download for [uri] when `YouTubeStyledPlayerActivity`
         * hits `onStop()` or `onDestroy()` so TDLib stops burning data and battery.
         */
        @JvmStatic
        fun cancelActiveStream(uri: String?) {
            val ctx = activeContextRef.get() ?: return
            val mgr = TelegramSessionManager.getInstance(ctx)
            if (uri.isNullOrBlank()) {
                cancelAllStreams()
                return
            }
            val fileId = activeFileIdsByUri.remove(uri)
            if (fileId != null && fileId > 0) {
                mgr.cancelDownload(fileId)
            }
        }

        @JvmStatic
        fun cancelAllStreams() {
            val ctx = activeContextRef.get() ?: return
            val mgr = TelegramSessionManager.getInstance(ctx)
            val entries = ArrayList(activeFileIdsByUri.values)
            activeFileIdsByUri.clear()
            for (fileId in entries) {
                if (fileId > 0) mgr.cancelDownload(fileId)
            }
        }
    }

    private val session = TelegramSessionManager.getInstance(appContext)
    private val listeners = ArrayList<TransferListener>()
    private val closed = AtomicBoolean(false)

    private var dataSpec: DataSpec? = null
    private var currentUri: Uri? = null
    private var currentUriStr: String = ""
    private var chatId: Long = 0L
    private var messageId: Long = 0L
    private var fileId: Int = 0
    private var totalLength: Long = 0L
    private var position: Long = 0L
    private var bytesRemaining: Long = C.LENGTH_UNSET.toLong()
    private var localPath: String = ""
    private var raf: RandomAccessFile? = null

    @Volatile
    private var updateSignal = CountDownLatch(1)

    private val fileListener = TelegramSessionManager.FileUpdateListener { updated ->
        if (updated.id == fileId) {
            val path = updated.local?.path.orEmpty()
            if (path.isNotEmpty()) localPath = path
            if (updated.size > 0L) totalLength = updated.size
            else if (updated.expectedSize > 0L && totalLength <= 0L) totalLength = updated.expectedSize
            updateSignal.countDown()
        }
    }

    override fun addTransferListener(transferListener: TransferListener) {
        listeners.add(transferListener)
    }

    override fun open(dataSpec: DataSpec): Long {
        this.dataSpec = dataSpec
        this.currentUri = dataSpec.uri
        this.currentUriStr = dataSpec.uri.toString()
        this.closed.set(false)
        this.position = dataSpec.position

        val parsed = TelegramUri.parse(currentUriStr)
            ?: throw IOException("Invalid Telegram stream URI.")
        chatId = parsed.first
        messageId = parsed.second

        TelegramSessionManager.ensureStartedIfConfigured(appContext)
        if (!session.state.isReady) {
            throw IOException("Telegram is not connected. Open Settings → Telegram to sign in.")
        }

        // Resolve fresh file handle via permanent (chatId, messageId) key.
        var file = session.refreshMessageFile(chatId, messageId)
            ?: throw IOException("Unable to refresh Telegram file reference.")
        fileId = file.id
        totalLength = if (file.size > 0L) file.size else file.expectedSize
        localPath = file.local?.path.orEmpty()
        activeFileIdsByUri[currentUriStr] = fileId

        session.addFileUpdateListener(fileListener)
        listeners.forEach { it.onTransferInitializing(this, dataSpec, true) }

        // Single active TDLib download request driven naturally by ExoPlayer's DataSpec offset.
        session.requestDownloadRange(fileId, position, priority = 32) { updated ->
            if (updated != null) {
                val p = updated.local?.path.orEmpty()
                if (p.isNotEmpty()) localPath = p
                if (updated.size > 0L) totalLength = updated.size
                updateSignal.countDown()
            }
        }

        val deadline = System.currentTimeMillis() + OPEN_TIMEOUT_MS
        var refreshedOnce = false
        while (!closed.get()) {
            val cached = session.getCachedFile(fileId)
            if (cached != null) {
                file = cached
                val p = cached.local?.path.orEmpty()
                if (p.isNotEmpty()) localPath = p
                if (cached.size > 0L) totalLength = cached.size
            }
            if (localPath.isNotEmpty() && java.io.File(localPath).exists()) {
                break
            }
            if (System.currentTimeMillis() > deadline) {
                if (!refreshedOnce) {
                    refreshedOnce = true
                    val renewed = session.refreshMessageFile(chatId, messageId)
                    if (renewed != null) {
                        fileId = renewed.id
                        localPath = renewed.local?.path.orEmpty()
                        activeFileIdsByUri[currentUriStr] = fileId
                        session.requestDownloadRange(fileId, position, priority = 32)
                        continue
                    }
                }
                closeInternal(cancelDownload = true)
                throw IOException("Timed out waiting for Telegram file stream.")
            }
            awaitSignal(POLL_WAIT_MS)
        }

        if (closed.get()) throw IOException("Telegram stream cancelled.")

        try {
            raf = RandomAccessFile(localPath, "r")
        } catch (t: Throwable) {
            closeInternal(cancelDownload = true)
            throw IOException("Unable to open local TDLib cache file.", t)
        }

        bytesRemaining = when {
            dataSpec.length != C.LENGTH_UNSET.toLong() -> dataSpec.length
            totalLength > 0L -> (totalLength - position).coerceAtLeast(0L)
            else -> C.LENGTH_UNSET.toLong()
        }

        session.indexDb.markAccessed(chatId, messageId)
        listeners.forEach { it.onTransferStart(this, dataSpec, true) }
        return bytesRemaining
    }

    override fun read(buffer: ByteArray, offset: Int, length: Int): Int {
        if (length == 0) return 0
        if (closed.get()) return C.RESULT_END_OF_INPUT
        if (bytesRemaining == 0L) return C.RESULT_END_OF_INPUT

        val toRead = if (bytesRemaining != C.LENGTH_UNSET.toLong()) {
            minOf(length.toLong(), bytesRemaining).toInt()
        } else {
            length
        }

        val deadline = System.currentTimeMillis() + READ_TIMEOUT_MS
        var refreshedOnStall = false

        while (!closed.get()) {
            val available = availableContiguousBytes(position)
            if (available > 0L) {
                val readCount = minOf(toRead.toLong(), available).toInt()
                val fileHandle = raf ?: throw IOException("Telegram file handle closed.")
                synchronized(fileHandle) {
                    fileHandle.seek(position)
                    val n = fileHandle.read(buffer, offset, readCount)
                    if (n <= 0) {
                        if (totalLength > 0L && position >= totalLength) return C.RESULT_END_OF_INPUT
                    } else {
                        position += n
                        if (bytesRemaining != C.LENGTH_UNSET.toLong()) bytesRemaining -= n
                        val spec = dataSpec
                        if (spec != null) {
                            listeners.forEach { it.onBytesTransferred(this, spec, true, n) }
                        }
                        return n
                    }
                }
            }

            if (totalLength > 0L && position >= totalLength) {
                return C.RESULT_END_OF_INPUT
            }

            val elapsedRemaining = deadline - System.currentTimeMillis()
            if (elapsedRemaining <= 0L) {
                if (!refreshedOnStall) {
                    refreshedOnStall = true
                    val renewed = session.refreshMessageFile(chatId, messageId)
                    if (renewed != null) {
                        fileId = renewed.id
                        localPath = renewed.local?.path.orEmpty()
                        activeFileIdsByUri[currentUriStr] = fileId
                        if (localPath.isNotEmpty() && java.io.File(localPath).exists()) {
                            try {
                                raf?.close()
                                raf = RandomAccessFile(localPath, "r")
                            } catch (_: Throwable) {}
                        }
                        session.requestDownloadRange(fileId, position, priority = 32)
                        continue
                    }
                }
                throw IOException("Telegram stream stalled waiting for data.")
            }

            awaitSignal(minOf(POLL_WAIT_MS, elapsedRemaining))
        }
        return C.RESULT_END_OF_INPUT
    }

    private fun availableContiguousBytes(atOffset: Long): Long {
        val cached = session.getCachedFile(fileId)
        if (cached != null) {
            val local = cached.local
            if (local != null) {
                if (local.isDownloadingCompleted) {
                    val fileLen = maxOf(totalLength, java.io.File(localPath).length())
                    return (fileLen - atOffset).coerceAtLeast(0L)
                }
                if (local.downloadOffset <= atOffset && local.downloadedPrefixSize > 0L) {
                    val end = local.downloadOffset + local.downloadedPrefixSize
                    if (end > atOffset) return end - atOffset
                }
            }
        }
        return session.getDownloadedPrefixSize(fileId, atOffset)
    }

    private fun awaitSignal(ms: Long) {
        val latch = CountDownLatch(1)
        updateSignal = latch
        try {
            latch.await(ms.coerceAtLeast(25L), TimeUnit.MILLISECONDS)
        } catch (_: InterruptedException) {
            Thread.currentThread().interrupt()
            closed.set(true)
        }
    }

    override fun getUri(): Uri? = currentUri

    override fun close() {
        closeInternal(cancelDownload = false)
    }

    private fun closeInternal(cancelDownload: Boolean) {
        if (!closed.compareAndSet(false, true)) return
        session.removeFileUpdateListener(fileListener)
        updateSignal.countDown()
        try {
            raf?.close()
        } catch (_: Throwable) {}
        raf = null
        val spec = dataSpec
        dataSpec = null
        if (cancelDownload && fileId > 0) {
            session.cancelDownload(fileId)
            activeFileIdsByUri.remove(currentUriStr)
        }
        if (spec != null) {
            listeners.forEach { it.onTransferEnd(this, spec, true) }
        }
        // Background LRU eviction to honor user's single-cache storage cap (512 MB / 1.5 GB / 3 GB).
        if (chatId != 0L && messageId != 0L) {
            val cId = chatId
            val mId = messageId
            Thread({ session.enforceCacheCap(excludeChatId = cId, excludeMessageId = mId) }, "tg-lru").apply {
                isDaemon = true
                start()
            }
        }
    }

    /** Routes `tg://stream/...` to [TelegramDataSource] and everything else to [httpFallback]. */
    private class RoutingDataSource(
        private val tg: DataSource,
        private val httpFallback: DataSource
    ) : DataSource {
        private var active: DataSource? = null
        private val pendingListeners = ArrayList<TransferListener>()

        override fun addTransferListener(transferListener: TransferListener) {
            pendingListeners.add(transferListener)
            tg.addTransferListener(transferListener)
            httpFallback.addTransferListener(transferListener)
        }

        override fun open(dataSpec: DataSpec): Long {
            val target = if (TelegramUri.isTelegramUri(dataSpec.uri.toString())) tg else httpFallback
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
