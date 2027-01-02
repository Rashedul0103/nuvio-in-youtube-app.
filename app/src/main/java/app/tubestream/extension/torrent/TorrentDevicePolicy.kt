package app.tubestream.extension.torrent

import android.app.ActivityManager
import android.content.Context
import android.os.Build
import android.os.StatFs
import java.io.File

/**
 * Hardware, API-floor, and storage preflight policy implementing v3 §4 & §5.
 *
 * Key design choices:
 * - Gates on Build.VERSION.SDK_INT >= 28 because libtorrent4j 2.1.0-39 targets API 28+.
 * - Uses ActivityManager.isLowRamDevice() + physical totalMem (NOT getMemoryClass() alone,
 *   because TubeStream declares android:largeHeap="true" in AndroidManifest.xml).
 * - Conservative preflight formula defaults to FULL_ALLOCATION (fileSize + 512 MB) until
 *   Spike S1 explicitly confirms TRUE_SPARSE on target Android storage.
 */
object TorrentDevicePolicy {
    const val MIN_SUPPORTED_API = 28
    const val SAFETY_MARGIN_BYTES = 512L * 1024L * 1024L
    const val THREE_GB_MIN_FREE_BYTES = 4L * 1024L * 1024L * 1024L

    private const val GB = 1024L * 1024L * 1024L
    private const val MB = 1024L * 1024L

    /** Updated only after Spike S1 confirms true sparse storage on Android internal storage. */
    @Volatile
    var verifiedStorageMode: TorrentStorageMode = TorrentStorageMode.FULL_ALLOCATION

    fun classifyDevice(context: Context): DeviceTier {
        if (Build.VERSION.SDK_INT < MIN_SUPPORTED_API) {
            return DeviceTier.UNSUPPORTED_API
        }
        val am = context.getSystemService(Context.ACTIVITY_SERVICE) as? ActivityManager
            ?: return DeviceTier.LOW_MEMORY
        if (am.isLowRamDevice) {
            return DeviceTier.DISABLED_LOW_RAM
        }
        val memInfo = ActivityManager.MemoryInfo()
        am.getMemoryInfo(memInfo)
        val totalBytes = memInfo.totalMem
        val javaHeapClassMb = am.memoryClass

        if (totalBytes in 1L until (2560L * MB)) {
            return DeviceTier.DISABLED_LOW_RAM
        }
        if (totalBytes in (2560L * MB) until (3584L * MB) || javaHeapClassMb < 192) {
            return DeviceTier.LOW_MEMORY
        }
        return DeviceTier.STANDARD
    }

    fun getAvailableBytes(dir: File): Long {
        return try {
            if (!dir.exists()) dir.mkdirs()
            val stat = StatFs(dir.absolutePath)
            stat.availableBlocksLong * stat.blockSizeLong
        } catch (_: Throwable) {
            0L
        }
    }

    fun computeRequiredBytes(
        fileSizeBytes: Long,
        configuredCapMb: Int,
        storageMode: TorrentStorageMode = verifiedStorageMode
    ): Long {
        val capBytes = configuredCapMb.coerceAtLeast(512).toLong() * MB
        val safeFileBytes = fileSizeBytes.coerceAtLeast(0L)
        return when (storageMode) {
            TorrentStorageMode.FULL_ALLOCATION ->
                if (safeFileBytes > 0L) safeFileBytes + SAFETY_MARGIN_BYTES else capBytes + SAFETY_MARGIN_BYTES
            TorrentStorageMode.TRUE_SPARSE ->
                if (safeFileBytes > 0L) minOf(safeFileBytes, capBytes) + SAFETY_MARGIN_BYTES else capBytes + SAFETY_MARGIN_BYTES
        }
    }

    fun isThreeGbCapAllowed(cacheDir: File): Boolean =
        verifiedStorageMode == TorrentStorageMode.TRUE_SPARSE &&
            getAvailableBytes(cacheDir) >= THREE_GB_MIN_FREE_BYTES

    fun runPreflight(
        context: Context,
        cacheDir: File,
        settings: TorrentSettings,
        knownFileSizeBytes: Long
    ): TorrentPreflightResult {
        val tier = classifyDevice(context)
        if (tier == DeviceTier.UNSUPPORTED_API) {
            return TorrentPreflightResult(
                allowed = false,
                errorCode = TorrentErrorCode.UNSUPPORTED_API,
                message = TorrentErrorCode.UNSUPPORTED_API.userMessage,
                deviceTier = tier
            )
        }
        if (tier == DeviceTier.DISABLED_LOW_RAM) {
            return TorrentPreflightResult(
                allowed = false,
                errorCode = TorrentErrorCode.LOW_RAM_BLOCKED,
                message = TorrentErrorCode.LOW_RAM_BLOCKED.userMessage,
                deviceTier = tier
            )
        }
        val required = computeRequiredBytes(knownFileSizeBytes, settings.postSessionCacheCapMb)
        val available = getAvailableBytes(cacheDir)
        if (available < required) {
            val reqMb = (required / MB).coerceAtLeast(1L)
            val availMb = (available / MB).coerceAtLeast(0L)
            return TorrentPreflightResult(
                allowed = false,
                errorCode = TorrentErrorCode.INSUFFICIENT_STORAGE,
                message = "Need ${formatMb(reqMb)} free (available: ${formatMb(availMb)}). Free space or use an HTTP/Telegram source.",
                requiredBytes = required,
                availableBytes = available,
                deviceTier = tier
            )
        }
        return TorrentPreflightResult(
            allowed = true,
            requiredBytes = required,
            availableBytes = available,
            deviceTier = tier
        )
    }

    fun buildProfile(
        tier: DeviceTier,
        metered: Boolean,
        settings: TorrentSettings
    ): TorrentProfile {
        val forceSaver = "data_saver".equals(settings.networkMode, ignoreCase = true)
        val useMetered = metered || forceSaver
        val base = if (tier == DeviceTier.LOW_MEMORY) {
            TorrentProfile(
                name = "Low-memory",
                metered = useMetered,
                lowMemory = true,
                burstMaxConnections = 30,
                steadyMaxConnections = 30,
                dhtMaxNodes = 150,
                diskIoThreads = 1,
                socketBufferBytes = 256 * 1024,
                uploadRateLimitBps = 64 * 1024,
                readaheadBytes = 10L * MB,
                preloadTargetBytes = 2L * MB,
                metadataTimeoutMs = 15_000L,
                peerTimeoutMs = if (useMetered) 15_000L else 10_000L,
                prebufferTimeoutMs = if (useMetered) 30_000L else 20_000L,
                totalAutoFallbackMs = if (useMetered) 60_000L else 45_000L,
                exoMaxBufferMs = 30_000,
                minMemoryUsageFlag = true
            )
        } else if (useMetered) {
            TorrentProfile(
                name = if (forceSaver) "Data Saver" else "Cellular",
                metered = true,
                lowMemory = false,
                burstMaxConnections = 50,
                steadyMaxConnections = 30,
                dhtMaxNodes = 300,
                diskIoThreads = 2,
                socketBufferBytes = 512 * 1024,
                uploadRateLimitBps = 96 * 1024,
                readaheadBytes = 12L * MB,
                preloadTargetBytes = 3L * MB,
                metadataTimeoutMs = 15_000L,
                peerTimeoutMs = 15_000L,
                prebufferTimeoutMs = 30_000L,
                totalAutoFallbackMs = 60_000L,
                exoMaxBufferMs = 35_000,
                minMemoryUsageFlag = false
            )
        } else {
            TorrentProfile(
                name = "Wi-Fi",
                metered = false,
                lowMemory = false,
                burstMaxConnections = 100,
                steadyMaxConnections = 70,
                dhtMaxNodes = 500,
                diskIoThreads = 2,
                socketBufferBytes = 1024 * 1024,
                uploadRateLimitBps = 256 * 1024,
                readaheadBytes = 32L * MB,
                preloadTargetBytes = 4L * MB,
                metadataTimeoutMs = 15_000L,
                peerTimeoutMs = 10_000L,
                prebufferTimeoutMs = 20_000L,
                totalAutoFallbackMs = 45_000L,
                exoMaxBufferMs = 45_000,
                minMemoryUsageFlag = false
            )
        }

        // Apply user tuning overrides with safety clamps on LOW_MEMORY devices.
        val isLow = tier == DeviceTier.LOW_MEMORY
        val uploadBps = when {
            settings.uploadLimitKbps < 0 -> base.uploadRateLimitBps
            settings.uploadLimitKbps == 0 -> if (isLow) 128 * 1024 else 0
            else -> (if (isLow) minOf(settings.uploadLimitKbps, 128) else settings.uploadLimitKbps) * 1024
        }
        val readahead = if (settings.readaheadMb > 0) {
            (if (isLow) minOf(settings.readaheadMb, 16) else settings.readaheadMb).toLong() * MB
        } else base.readaheadBytes
        val preload = if (settings.preloadMb > 0) {
            (if (isLow) minOf(settings.preloadMb, 4) else settings.preloadMb).toLong() * MB
        } else base.preloadTargetBytes
        val steadyConns = if (settings.maxPeers > 0) {
            if (isLow) minOf(settings.maxPeers, 45) else settings.maxPeers
        } else base.steadyMaxConnections
        val burstConns = maxOf(steadyConns, if (settings.maxPeers > 0 && !isLow) minOf(settings.maxPeers + 20, 120) else base.burstMaxConnections)
        val totalTimeoutMs = if (settings.timeoutSec > 0) settings.timeoutSec.toLong() * 1000L else base.totalAutoFallbackMs
        val metaMs = if (settings.timeoutSec > 0) (totalTimeoutMs / 3L).coerceAtLeast(8_000L) else base.metadataTimeoutMs
        val peerMs = if (settings.timeoutSec > 0) (totalTimeoutMs / 4L).coerceAtLeast(6_000L) else base.peerTimeoutMs
        val prebufMs = if (settings.timeoutSec > 0) (totalTimeoutMs - metaMs - peerMs).coerceAtLeast(8_000L) else base.prebufferTimeoutMs

        return base.copy(
            uploadRateLimitBps = uploadBps,
            readaheadBytes = readahead,
            preloadTargetBytes = preload,
            steadyMaxConnections = steadyConns,
            burstMaxConnections = burstConns,
            totalAutoFallbackMs = totalTimeoutMs,
            metadataTimeoutMs = metaMs,
            peerTimeoutMs = peerMs,
            prebufferTimeoutMs = prebufMs
        )
    }

    fun formatBytes(bytes: Long): String {
        val b = bytes.coerceAtLeast(0L)
        return when {
            b >= GB -> String.format(java.util.Locale.US, "%.2f GB", b.toDouble() / GB)
            b >= MB -> String.format(java.util.Locale.US, "%.1f MB", b.toDouble() / MB)
            b >= 1024L -> String.format(java.util.Locale.US, "%d KB", b / 1024L)
            else -> "$b B"
        }
    }

    private fun formatMb(mb: Long): String =
        if (mb >= 1024L) String.format(java.util.Locale.US, "%.1f GB", mb / 1024.0) else "$mb MB"
}
