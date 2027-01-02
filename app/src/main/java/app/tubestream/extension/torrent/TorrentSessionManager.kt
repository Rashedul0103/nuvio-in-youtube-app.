package app.tubestream.extension.torrent

import android.content.Context
import android.net.ConnectivityManager
import android.net.Network
import android.net.NetworkCapabilities
import android.net.NetworkRequest
import android.os.Build
import android.util.Log
import app.tubestream.extension.stremio.LibraryStore
import org.libtorrent4j.AlertListener
import org.libtorrent4j.SessionManager
import org.libtorrent4j.SessionParams
import org.libtorrent4j.SettingsPack
import org.libtorrent4j.TorrentHandle
import org.libtorrent4j.TorrentInfo
import org.libtorrent4j.alerts.Alert
import org.libtorrent4j.alerts.AlertType
import org.libtorrent4j.alerts.FileErrorAlert
import org.libtorrent4j.alerts.MetadataReceivedAlert
import org.libtorrent4j.alerts.PieceFinishedAlert
import org.libtorrent4j.alerts.TorrentErrorAlert
import org.libtorrent4j.swig.settings_pack
import java.io.File
import java.util.Locale
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArrayList
import java.util.concurrent.Executors
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicLong

/**
 * Single shared libtorrent4j session implementing v3 §3–§8:
 * - Lazy initialization guarded by API >= 28 and physical-RAM tier policy.
 * - Non-blocking alert callback forwarding into a single-consumer executor queue.
 * - Pre-prepare discovery controller (`resolving_metadata -> connecting_peers`) running OUTSIDE
 *   ExoPlayer's DataSource.open() with `min(phaseBudget, remainingTotalBudget)`.
 * - Dynamic Wi-Fi / Cellular profile switching via ConnectivityManager.
 * - Single disk layer owned by libtorrent (no Media3 SimpleCache) with post-session cleanup cap.
 * - Pause-on-idle and clean teardown on real player exit (never during PiP/rotation).
 */
class TorrentSessionManager private constructor(private val appContext: Context) {

    interface PieceEventListener {
        fun onPieceFinished(infoHash: String, pieceIndex: Int)
        fun onStorageError(infoHash: String, message: String, isDiskFull: Boolean)
        fun onStateChanged(stats: TorrentStats)
    }

    companion object {
        private const val TAG = "TubeStreamTorrent"
        private const val CACHE_DIR_NAME = "tubestream_torrent_cache"
        private const val POLL_SLICE_MS = 200L

        private val DEFAULT_TRACKERS = listOf(
            "udp://tracker.opentrackr.org:1337/announce",
            "udp://open.stealth.si:80/announce",
            "udp://tracker.torrent.eu.org:451/announce",
            "udp://tracker.dler.org:6969/announce",
            "udp://exodus.desync.com:6969/announce",
            "udp://open.demonii.com:1337/announce",
            "https://tracker.tamersunion.org:443/announce"
        )

        @Volatile
        private var instance: TorrentSessionManager? = null

        @JvmStatic
        fun getInstance(context: Context): TorrentSessionManager {
            return instance ?: synchronized(this) {
                instance ?: TorrentSessionManager(context.applicationContext).also { instance = it }
            }
        }
    }

    val cacheDir: File = File(appContext.filesDir, CACHE_DIR_NAME).apply { mkdirs() }

    private val libraryStore by lazy { LibraryStore.getInstance(appContext) }
    private val sessionLock = Any()
    private val alertExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "torrent-alert-consumer").apply { isDaemon = true }
    }
    private val listeners = CopyOnWriteArrayList<PieceEventListener>()
    private val handlesByHash = ConcurrentHashMap<String, TorrentHandle>()
    private val schedulersByHash = ConcurrentHashMap<String, PieceScheduler>()
    private val metadataWaiters = ConcurrentHashMap<String, Object>()

    @Volatile
    private var session: SessionManager? = null

    @Volatile
    private var activeHash: String = ""

    @Volatile
    private var activeProfile: TorrentProfile? = null

    @Volatile
    private var currentStats: TorrentStats = TorrentStats()

    @Volatile
    private var isMeteredNetwork: Boolean = false

    @Volatile
    private var lastPrepareStartedAtMs: Long = 0L

    @Volatile
    private var remainingTotalBudgetMs: Long = 45_000L

    private val networkRegistered = AtomicBoolean(false)
    private val pausedForIdle = AtomicBoolean(false)
    private val lastErrorBytes = AtomicLong(0L)
    private val statsStartedAtMs = AtomicLong(0L)
    private val firstFrameRecorded = AtomicBoolean(false)

    private val connectivityCallback = object : ConnectivityManager.NetworkCallback() {
        override fun onCapabilitiesChanged(network: Network, caps: NetworkCapabilities) {
            val metered = !caps.hasCapability(NetworkCapabilities.NET_CAPABILITY_NOT_METERED)
            if (metered != isMeteredNetwork) {
                isMeteredNetwork = metered
                applyCurrentNetworkProfile()
            }
        }

        override fun onLost(network: Network) {
            refreshNetworkState()
        }
    }

    fun getSettings(): TorrentSettings = TorrentSettings(
        enabled = libraryStore.getTorrentEnabled(),
        networkMode = libraryStore.getTorrentNetworkMode(),
        postSessionCacheCapMb = libraryStore.getTorrentCacheCapMb(),
        warnOnCellular = libraryStore.getTorrentCellularWarn(),
        keepLastStream = libraryStore.getTorrentKeepLast(),
        consentAccepted = libraryStore.getTorrentConsentAccepted(),
        uploadLimitKbps = libraryStore.getTorrentUploadLimitKbps(),
        readaheadMb = libraryStore.getTorrentReadaheadMb(),
        preloadMb = libraryStore.getTorrentPreloadMb(),
        maxPeers = libraryStore.getTorrentMaxPeers(),
        timeoutSec = libraryStore.getTorrentTimeoutSec(),
        pauseOnIdle = libraryStore.getTorrentPauseOnIdle()
    )

    fun isDeviceMetered(): Boolean {
        refreshNetworkState()
        return isMeteredNetwork
    }

    fun getStats(): TorrentStats = currentStats

    fun getActiveScheduler(infoHash: String): PieceScheduler? =
        schedulersByHash[infoHash.lowercase(Locale.US)]

    fun getActiveFile(infoHash: String): File? {
        val h = infoHash.lowercase(Locale.US)
        val handle = handlesByHash[h] ?: return null
        val scheduler = schedulersByHash[h] ?: return null
        val info = handle.torrentFile() ?: return null
        val relPath = info.files().filePath(scheduler.fileIndex)
        return File(cacheDir, relPath)
    }

    fun getRemainingBudgetMs(): Long {
        val started = lastPrepareStartedAtMs
        if (started <= 0L) return activeProfile?.prebufferTimeoutMs ?: 20_000L
        val elapsed = (System.currentTimeMillis() - started).coerceAtLeast(0L)
        return (remainingTotalBudgetMs - elapsed).coerceAtLeast(0L)
    }

    fun getActiveProfile(): TorrentProfile {
        val existing = activeProfile
        if (existing != null) return existing
        val tier = TorrentDevicePolicy.classifyDevice(appContext)
        return TorrentDevicePolicy.buildProfile(tier, isDeviceMetered(), getSettings()).also {
            activeProfile = it
        }
    }

    fun addListener(listener: PieceEventListener) {
        listeners.addIfAbsent(listener)
    }

    fun removeListener(listener: PieceEventListener) {
        listeners.remove(listener)
    }

    fun getCacheUsageBytes(): Long = directorySize(cacheDir)

    /**
     * Post-session cleanup cap (never runs destructive eviction on the active stream).
     * Returns bytes freed.
     */
    fun trimCacheToCap(excludeInfoHash: String? = null): Long {
        val settings = getSettings()
        val capBytes = settings.postSessionCacheCapMb.coerceAtLeast(512).toLong() * 1024L * 1024L
        val activeFile = excludeInfoHash?.let { getActiveFile(it)?.canonicalPath }
        val files = collectFiles(cacheDir).filter { f ->
            activeFile == null || runCatching { f.canonicalPath != activeFile }.getOrDefault(true)
        }.sortedBy { it.lastModified() }
        var total = getCacheUsageBytes()
        var freed = 0L
        if (total <= capBytes) return 0L
        for (f in files) {
            if (total <= capBytes) break
            val len = f.length()
            if (f.delete()) {
                total -= len
                freed += len
            }
        }
        cleanupEmptyDirs(cacheDir)
        currentStats = currentStats.copy(
            cacheBytes = getCacheUsageBytes(),
            lastTrimFreedBytes = freed
        )
        return freed
    }

    fun clearAllCache(): Long {
        stopAllActive()
        val freed = directorySize(cacheDir)
        deleteChildren(cacheDir)
        currentStats = currentStats.copy(cacheBytes = getCacheUsageBytes(), lastTrimFreedBytes = freed)
        return freed
    }

    /** Ensures the native libtorrent4j session is started with POSIX disk I/O and non-blocking alerts. */
    private fun ensureSessionStarted(profile: TorrentProfile): SessionManager {
        synchronized(sessionLock) {
            registerNetworkMonitor()
            session?.let { if (it.isRunning) return it }

            if (Build.VERSION.SDK_INT < TorrentDevicePolicy.MIN_SUPPORTED_API) {
                throw IllegalStateException(TorrentErrorCode.UNSUPPORTED_API.userMessage)
            }

            // Trim old post-session cache on startup unless Keep Last Stream is still protected.
            if (!getSettings().keepLastStream) {
                trimCacheToCap(excludeInfoHash = null)
            }

            val sp = SettingsPack()
            sp.setBoolean(settings_pack.bool_types.enable_dht.swigValue(), true)
            sp.setBoolean(settings_pack.bool_types.enable_lsd.swigValue(), true)
            sp.setBoolean(settings_pack.bool_types.enable_upnp.swigValue(), true)
            sp.setBoolean(settings_pack.bool_types.enable_natpmp.swigValue(), true)
            sp.setBoolean(settings_pack.bool_types.enable_outgoing_utp.swigValue(), true)
            sp.setBoolean(settings_pack.bool_types.enable_incoming_utp.swigValue(), true)
            sp.setInteger(settings_pack.int_types.connections_limit.swigValue(), profile.burstMaxConnections)
            sp.setInteger(settings_pack.int_types.dht_max_peers.swigValue(), profile.dhtMaxNodes)
            sp.setInteger(settings_pack.int_types.aio_threads.swigValue(), profile.diskIoThreads)
            sp.setInteger(settings_pack.int_types.send_socket_buffer_size.swigValue(), profile.socketBufferBytes)
            sp.setInteger(settings_pack.int_types.recv_socket_buffer_size.swigValue(), profile.socketBufferBytes)
            sp.setInteger(settings_pack.int_types.upload_rate_limit.swigValue(), profile.uploadRateLimitBps)
            sp.setInteger(settings_pack.int_types.alert_queue_size.swigValue(), 1000)

            // Prefer POSIX disk I/O if exposed (verified by Spike S3). Never silently swallow missing API.
            configurePosixDiskIo(sp)

            val mgr = SessionManager(false)
            mgr.addListener(object : AlertListener {
                override fun types(): IntArray = intArrayOf(
                    AlertType.METADATA_RECEIVED.swig(),
                    AlertType.PIECE_FINISHED.swig(),
                    AlertType.FILE_ERROR.swig(),
                    AlertType.TORRENT_ERROR.swig()
                )

                // Alert callback MUST NEVER block: enqueue immediately onto single consumer executor.
                override fun alert(alert: Alert<*>) {
                    alertExecutor.execute { handleAlertOffThread(alert) }
                }
            })

            mgr.start(SessionParams(sp))
            session = mgr
            return mgr
        }
    }

    private fun configurePosixDiskIo(sp: SettingsPack) {
        try {
            // libtorrent 2.x disk_io_read_mode / disk_io_write_mode hints
            sp.setInteger(settings_pack.int_types.disk_io_read_mode.swigValue(), settings_pack.io_buffer_mode_t.disable_os_cache.swigValue())
            sp.setInteger(settings_pack.int_types.disk_io_write_mode.swigValue(), settings_pack.io_buffer_mode_t.disable_os_cache.swigValue())
        } catch (t: Throwable) {
            Log.w(TAG, "Optional disk_io mode tuning unavailable in locked artifact (Spike S3)", t)
        }
    }

    private fun handleAlertOffThread(alert: Alert<*>) {
        when (alert) {
            is MetadataReceivedAlert -> {
                val hash = alert.handle().infoHash().toHex().lowercase(Locale.US)
                metadataWaiters[hash]?.let { lock ->
                    synchronized(lock) { lock.notifyAll() }
                }
            }
            is PieceFinishedAlert -> {
                val hash = alert.handle().infoHash().toHex().lowercase(Locale.US)
                val piece = alert.pieceIndex()
                for (l in listeners) l.onPieceFinished(hash, piece)
            }
            is FileErrorAlert -> {
                val hash = alert.handle().infoHash().toHex().lowercase(Locale.US)
                val err = alert.error()
                val msg = err?.message.orEmpty()
                val isDiskFull = msg.contains("No space", ignoreCase = true) ||
                    msg.contains("ENOSPC", ignoreCase = true) ||
                    err?.value == 28
                if (isDiskFull) {
                    updatePhase(TorrentPhase.ERROR, TorrentErrorCode.DISK_FULL)
                }
                for (l in listeners) l.onStorageError(hash, msg, isDiskFull)
            }
            is TorrentErrorAlert -> {
                val hash = alert.handle().infoHash().toHex().lowercase(Locale.US)
                val err = alert.error()
                val msg = err?.message.orEmpty()
                val isDiskFull = msg.contains("No space", ignoreCase = true) ||
                    msg.contains("ENOSPC", ignoreCase = true) ||
                    err?.value == 28
                for (l in listeners) l.onStorageError(hash, msg, isDiskFull)
            }
        }
    }

    /**
     * Pre-prepare warmup (v3 §6): runs device/storage preflight, metadata resolution, and initial
     * peer connection BEFORE ExoPlayer prepares the DataSource.
     */
    fun prepareStream(
        ref: TorrentStreamRef,
        cancelled: AtomicBoolean
    ): Result<PieceScheduler> {
        val settings = getSettings()
        if (!settings.enabled) {
            return Result.failure(TorrentStreamException(TorrentErrorCode.ENGINE_UNAVAILABLE, "P2P Torrents are disabled in Settings."))
        }
        val tier = TorrentDevicePolicy.classifyDevice(appContext)
        refreshNetworkState()
        val profile = TorrentDevicePolicy.buildProfile(tier, isMeteredNetwork, settings)
        activeProfile = profile
        remainingTotalBudgetMs = profile.totalAutoFallbackMs
        lastPrepareStartedAtMs = System.currentTimeMillis()
        statsStartedAtMs.set(lastPrepareStartedAtMs)
        firstFrameRecorded.set(false)
        updatePhase(TorrentPhase.PREFLIGHT, null)

        val preflight = TorrentDevicePolicy.runPreflight(appContext, cacheDir, settings, ref.expectedSizeBytes)
        if (!preflight.allowed) {
            val code = preflight.errorCode ?: TorrentErrorCode.UNKNOWN
            updatePhase(TorrentPhase.ERROR, code)
            return Result.failure(TorrentStreamException(code, preflight.message))
        }

        val mgr = try {
            ensureSessionStarted(profile)
        } catch (t: Throwable) {
            updatePhase(TorrentPhase.ERROR, TorrentErrorCode.ENGINE_UNAVAILABLE)
            return Result.failure(TorrentStreamException(TorrentErrorCode.ENGINE_UNAVAILABLE, t.message ?: TorrentErrorCode.ENGINE_UNAVAILABLE.userMessage))
        }

        // Release any previous unrelated stream to prevent background data/battery burn.
        if (activeHash.isNotEmpty() && activeHash != ref.infoHash) {
            cancelStream(activeHash)
        }
        activeHash = ref.infoHash
        pausedForIdle.set(false)

        val mergedTrackers = (ref.trackers + DEFAULT_TRACKERS).distinct().take(16)
        val magnet = TorrentStreamRef(
            infoHash = ref.infoHash,
            fileIdx = ref.fileIdx,
            trackers = mergedTrackers,
            expectedSizeBytes = ref.expectedSizeBytes,
            displayName = ref.displayName
        ).toMagnetUri()

        val handle = try {
            handlesByHash[ref.infoHash] ?: run {
                val sha1 = org.libtorrent4j.Sha1Hash.parseHex(ref.infoHash)
                val existing = mgr.find(sha1)
                val h = if (existing != null && existing.isValid) {
                    existing
                } else {
                    mgr.download(magnet, cacheDir, org.libtorrent4j.TorrentFlags.AUTO_MANAGED)
                    // async_add_torrent registers the handle asynchronously on libtorrent's network thread.
                    var added: TorrentHandle? = null
                    val findDeadline = System.currentTimeMillis() + 2_000L
                    while (!cancelled.get() && System.currentTimeMillis() < findDeadline) {
                        val candidate = mgr.find(sha1)
                        if (candidate != null && candidate.isValid) {
                            added = candidate
                            break
                        }
                        try {
                            Thread.sleep(50L)
                        } catch (_: InterruptedException) {
                            break
                        }
                    }
                    added
                }
                if (h != null && h.isValid) {
                    handlesByHash[ref.infoHash] = h
                }
                h
            }
        } catch (t: Throwable) {
            return Result.failure(TorrentStreamException(TorrentErrorCode.UNKNOWN, t.message ?: "Failed to add magnet."))
        }

        if (handle == null || !handle.isValid) {
            return Result.failure(TorrentStreamException(TorrentErrorCode.UNKNOWN, "Torrent handle could not be created."))
        }

        // Phase 1: Metadata resolution bounded by min(phaseBudget, remainingTotalBudget)
        updatePhase(TorrentPhase.RESOLVING_METADATA, null)
        val metaBudget = minOf(profile.metadataTimeoutMs, getRemainingBudgetMs())
        val info = awaitMetadata(ref.infoHash, handle, metaBudget, cancelled)
            ?: return if (cancelled.get()) {
                Result.failure(TorrentStreamException(TorrentErrorCode.CANCELLED))
            } else {
                updatePhase(TorrentPhase.FALLBACK, TorrentErrorCode.METADATA_TIMEOUT)
                Result.failure(TorrentStreamException(TorrentErrorCode.METADATA_TIMEOUT))
            }

        val resolvedIdx = resolveFileIndex(info, ref.fileIdx)
        if (resolvedIdx < 0) {
            updatePhase(TorrentPhase.ERROR, TorrentErrorCode.INVALID_FILE_INDEX)
            return Result.failure(TorrentStreamException(TorrentErrorCode.INVALID_FILE_INDEX))
        }

        val exactSize = info.files().fileSize(resolvedIdx)
        val exactPreflight = TorrentDevicePolicy.runPreflight(appContext, cacheDir, settings, exactSize)
        if (!exactPreflight.allowed) {
            cancelStream(ref.infoHash)
            val code = exactPreflight.errorCode ?: TorrentErrorCode.INSUFFICIENT_STORAGE
            updatePhase(TorrentPhase.ERROR, code)
            return Result.failure(TorrentStreamException(code, exactPreflight.message))
        }

        val scheduler = PieceScheduler(handle, info, resolvedIdx, profile)
        scheduler.initializeForStreaming()
        schedulersByHash[ref.infoHash] = scheduler

        // Phase 2: Peer connection bounded by min(phaseBudget, remainingTotalBudget)
        updatePhase(TorrentPhase.CONNECTING_PEERS, null)
        val peerBudget = minOf(profile.peerTimeoutMs, getRemainingBudgetMs())
        val connected = awaitPeers(handle, peerBudget, cancelled)
        if (cancelled.get()) {
            return Result.failure(TorrentStreamException(TorrentErrorCode.CANCELLED))
        }
        if (!connected && !scheduler.haveByteRange(0L, profile.preloadTargetBytes)) {
            updatePhase(TorrentPhase.FALLBACK, TorrentErrorCode.PEER_TIMEOUT)
            return Result.failure(TorrentStreamException(TorrentErrorCode.PEER_TIMEOUT))
        }

        updatePhase(TorrentPhase.PREBUFFERING, null)
        return Result.success(scheduler)
    }

    private fun awaitMetadata(
        infoHash: String,
        handle: TorrentHandle,
        budgetMs: Long,
        cancelled: AtomicBoolean
    ): TorrentInfo? {
        handle.torrentFile()?.let { return it }
        val waiter = Object()
        metadataWaiters[infoHash] = waiter
        val deadline = System.currentTimeMillis() + budgetMs.coerceAtLeast(1_000L)
        try {
            while (!cancelled.get()) {
                handle.torrentFile()?.let { return it }
                val remaining = deadline - System.currentTimeMillis()
                if (remaining <= 0L) return null
                synchronized(waiter) {
                    try {
                        waiter.wait(minOf(POLL_SLICE_MS, remaining))
                    } catch (_: InterruptedException) {
                        return null
                    }
                }
            }
            return null
        } finally {
            metadataWaiters.remove(infoHash)
        }
    }

    private fun awaitPeers(
        handle: TorrentHandle,
        budgetMs: Long,
        cancelled: AtomicBoolean
    ): Boolean {
        val deadline = System.currentTimeMillis() + budgetMs.coerceAtLeast(1_000L)
        while (!cancelled.get()) {
            val status = handle.status()
            val peers = status.numPeers()
            val seeds = status.numSeeds()
            pushTelemetry(peers, seeds, status.downloadRate().toLong(), status.uploadRate().toLong())
            if (peers > 0 || seeds > 0 || status.isSeeding) return true
            if (System.currentTimeMillis() >= deadline) return false
            try {
                Thread.sleep(POLL_SLICE_MS)
            } catch (_: InterruptedException) {
                return false
            }
        }
        return false
    }

    private fun resolveFileIndex(info: TorrentInfo, requestedIdx: Int): Int {
        val files = info.files()
        val count = files.numFiles()
        if (count <= 0) return -1
        if (requestedIdx >= 0) {
            return if (requestedIdx < count) requestedIdx else -1
        }
        var bestIdx = -1
        var bestSize = -1L
        val videoExts = setOf("mp4", "mkv", "avi", "webm", "mov", "m4v", "ts", "m2ts")
        for (i in 0 until count) {
            val name = files.fileName(i).lowercase(Locale.US)
            val ext = name.substringAfterLast('.', "")
            val size = files.fileSize(i)
            if (ext in videoExts && size > bestSize) {
                bestSize = size
                bestIdx = i
            }
        }
        if (bestIdx >= 0) return bestIdx
        for (i in 0 until count) {
            val size = files.fileSize(i)
            if (size > bestSize) {
                bestSize = size
                bestIdx = i
            }
        }
        return bestIdx
    }

    fun reportPlaybackTick(infoHash: String, forwardBufferMs: Long, durationMs: Long, isPlaying: Boolean) {
        val h = infoHash.lowercase(Locale.US)
        val handle = handlesByHash[h] ?: return
        val scheduler = schedulersByHash[h] ?: return
        if (!handle.isValid) return

        if (durationMs > 0L) scheduler.setDurationMs(durationMs)
        val profile = getActiveProfile()
        if (!scheduler.isInStartupBurst()) {
            applyConnectionLimit(profile.steadyMaxConnections, profile.uploadRateLimitBps)
        }

        // Pause-on-idle: save battery and cellular data when paused past forward buffer fill.
        val pauseOnIdleEnabled = getSettings().pauseOnIdle
        if (!pauseOnIdleEnabled) {
            if (pausedForIdle.getAndSet(false)) {
                handle.resume()
            }
        } else if (!isPlaying && forwardBufferMs >= 20_000L && !pausedForIdle.getAndSet(true)) {
            handle.pause()
        } else if (isPlaying && pausedForIdle.getAndSet(false)) {
            handle.resume()
        }

        val status = handle.status()
        val downBps = status.downloadRate().toLong() * 8L
        val (avgBps, warn) = scheduler.recordRateAndCheckStall(downBps, forwardBufferMs)
        val (reqBps, estimated) = scheduler.requiredBitrateBps()

        if (firstFrameRecorded.compareAndSet(false, true)) {
            val ttff = (System.currentTimeMillis() - statsStartedAtMs.get()).coerceAtLeast(0L)
            currentStats = currentStats.copy(timeToFirstFrameMs = ttff, phase = TorrentPhase.STREAMING)
        }
        currentStats = currentStats.copy(
            phase = if (warn) TorrentPhase.STALLED else TorrentPhase.STREAMING,
            peers = status.numPeers(),
            seeds = status.numSeeds(),
            downloadRateBps = status.downloadRate().toLong(),
            movingAvgRateBps = avgBps / 8L,
            uploadRateBps = status.uploadRate().toLong(),
            requiredBitrateBps = reqBps,
            bitrateEstimated = estimated,
            stallWarning = warn,
            cacheBytes = getCacheUsageBytes()
        )
        for (l in listeners) l.onStateChanged(currentStats)
    }

    fun updatePrebufferPct(pct: Int, infoHash: String) {
        val status = handlesByHash[infoHash.lowercase(Locale.US)]?.status()
        currentStats = currentStats.copy(
            phase = TorrentPhase.PREBUFFERING,
            prebufferPct = pct.coerceIn(0, 100),
            peers = status?.numPeers() ?: currentStats.peers,
            seeds = status?.numSeeds() ?: currentStats.seeds,
            downloadRateBps = status?.downloadRate()?.toLong() ?: currentStats.downloadRateBps
        )
        for (l in listeners) l.onStateChanged(currentStats)
    }

    fun recordSeekLatency(ms: Long) {
        currentStats = currentStats.copy(lastSeekLatencyMs = ms.coerceAtLeast(0L))
    }

    fun recordRebuffer() {
        currentStats = currentStats.copy(rebufferCount = currentStats.rebufferCount + 1)
    }

    fun cancelStream(infoHash: String?) {
        val hash = infoHash?.lowercase(Locale.US).orEmpty()
        if (hash.isEmpty()) {
            stopAllActive()
            return
        }
        schedulersByHash.remove(hash)
        val handle = handlesByHash.remove(hash)
        if (handle != null && handle.isValid) {
            try {
                handle.clearPieceDeadlines()
                handle.pause()
                session?.remove(handle)
            } catch (_: Throwable) {
            }
        }
        if (activeHash == hash) activeHash = ""
        if (!getSettings().keepLastStream) {
            Thread({ trimCacheToCap(excludeInfoHash = null) }, "torrent-trim").apply {
                isDaemon = true
                start()
            }
        }
    }

    fun stopAllActive() {
        val keys = ArrayList(handlesByHash.keys)
        for (k in keys) cancelStream(k)
        activeHash = ""
    }

    private fun updatePhase(phase: TorrentPhase, error: TorrentErrorCode?) {
        currentStats = currentStats.copy(phase = phase, lastError = error)
        for (l in listeners) l.onStateChanged(currentStats)
    }

    private fun pushTelemetry(peers: Int, seeds: Int, downBytesPerSec: Long, upBytesPerSec: Long) {
        currentStats = currentStats.copy(
            peers = peers,
            seeds = seeds,
            downloadRateBps = downBytesPerSec,
            uploadRateBps = upBytesPerSec
        )
        for (l in listeners) l.onStateChanged(currentStats)
    }

    private fun refreshNetworkState() {
        try {
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            isMeteredNetwork = cm.isActiveNetworkMetered
        } catch (_: Throwable) {
        }
    }

    private fun registerNetworkMonitor() {
        if (!networkRegistered.compareAndSet(false, true)) return
        try {
            refreshNetworkState()
            val cm = appContext.getSystemService(Context.CONNECTIVITY_SERVICE) as? ConnectivityManager ?: return
            val req = NetworkRequest.Builder().addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build()
            cm.registerNetworkCallback(req, connectivityCallback)
        } catch (_: Throwable) {
            networkRegistered.set(false)
        }
    }

    private fun applyCurrentNetworkProfile() {
        val tier = TorrentDevicePolicy.classifyDevice(appContext)
        val profile = TorrentDevicePolicy.buildProfile(tier, isMeteredNetwork, getSettings())
        activeProfile = profile
        applyConnectionLimit(profile.steadyMaxConnections, profile.uploadRateLimitBps)
    }

    private fun applyConnectionLimit(maxConns: Int, uploadLimitBps: Int) {
        val mgr = session ?: return
        if (!mgr.isRunning) return
        try {
            val sp = SettingsPack()
            sp.setInteger(settings_pack.int_types.connections_limit.swigValue(), maxConns)
            sp.setInteger(settings_pack.int_types.upload_rate_limit.swigValue(), uploadLimitBps)
            mgr.applySettings(sp)
        } catch (_: Throwable) {
        }
    }

    private fun collectFiles(dir: File): List<File> {
        val out = ArrayList<File>()
        val children = dir.listFiles() ?: return out
        for (c in children) {
            if (c.isDirectory) out.addAll(collectFiles(c)) else out.add(c)
        }
        return out
    }

    private fun directorySize(dir: File): Long = collectFiles(dir).sumOf { it.length() }

    private fun deleteChildren(dir: File) {
        val children = dir.listFiles() ?: return
        for (c in children) {
            if (c.isDirectory) deleteChildren(c)
            c.delete()
        }
    }

    private fun cleanupEmptyDirs(dir: File) {
        val children = dir.listFiles() ?: return
        for (c in children) {
            if (c.isDirectory) {
                cleanupEmptyDirs(c)
                if (c.listFiles().isNullOrEmpty()) c.delete()
            }
        }
    }
}

class TorrentStreamException(
    val code: TorrentErrorCode,
    message: String = code.userMessage
) : java.io.IOException(message)
