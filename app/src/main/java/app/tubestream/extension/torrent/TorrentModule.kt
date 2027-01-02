package app.tubestream.extension.torrent

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.LinearLayout
import android.widget.Switch
import android.widget.TextView
import android.widget.Toast
import app.tubestream.extension.stremio.LibraryStore
import java.util.concurrent.atomic.AtomicBoolean

/**
 * Reflection-safe entry point and programmatic Settings UI for TubeStream's opt-in P2P torrent
 * streaming engine (v3 §9).
 */
object TorrentModule {

    @JvmStatic
    fun isTorrentUri(url: String?): Boolean = TorrentUri.isTorrentUri(url)

    @JvmStatic
    fun isSupportedOnDevice(context: Context): Boolean {
        val tier = TorrentDevicePolicy.classifyDevice(context)
        return tier == DeviceTier.STANDARD || tier == DeviceTier.LOW_MEMORY
    }

    @JvmStatic
    fun settingsBadge(context: Context): String {
        val store = LibraryStore.getInstance(context)
        val tier = TorrentDevicePolicy.classifyDevice(context)
        if (tier == DeviceTier.UNSUPPORTED_API) return "Android 9+"
        if (tier == DeviceTier.DISABLED_LOW_RAM) return "Low RAM"
        return if (store.getTorrentEnabled()) {
            "On · ${store.getTorrentCacheCapMb()} MB"
        } else {
            "Off"
        }
    }

    @JvmStatic
    fun getStatusSummary(context: Context): String {
        val s = TorrentSessionManager.getInstance(context).getStats()
        val speed = TorrentDevicePolicy.formatBytes(s.downloadRateBps) + "/s"
        return when (s.phase) {
            TorrentPhase.PREBUFFERING -> "${s.phase.label} ${s.prebufferPct}% · ${s.peers} peers · $speed"
            TorrentPhase.STREAMING -> "${s.peers} peers · $speed"
            TorrentPhase.STALLED -> "Slow swarm (${s.peers} peers · $speed)"
            else -> "${s.phase.label}${if (s.peers > 0) " · ${s.peers} peers" else ""}"
        }
    }

    @JvmStatic
    fun shouldWarnCellular(context: Context): Boolean {
        val store = LibraryStore.getInstance(context)
        return store.getTorrentCellularWarn() && TorrentSessionManager.getInstance(context).isDeviceMetered()
    }

    @JvmStatic
    fun showConsentIfNeeded(activity: Activity, onApproved: Runnable) {
        val store = LibraryStore.getInstance(activity)
        if (store.getTorrentConsentAccepted()) {
            proceedWithCellularCheck(activity, onApproved)
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Enable P2P Torrent Streaming?")
            .setMessage(
                "Peer-to-peer streaming shares your IP address with other peers in the swarm and uses " +
                    "upload bandwidth while playing. Direct HTTP/Debrid links are always preferred first.\n\n" +
                    "You can turn P2P off anytime in Settings → P2P Torrents."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("I Understand") { _, _ ->
                store.setTorrentConsentAccepted(true)
                proceedWithCellularCheck(activity, onApproved)
            }
            .show()
    }

    private fun proceedWithCellularCheck(activity: Activity, onApproved: Runnable) {
        if (!shouldWarnCellular(activity)) {
            onApproved.run()
            return
        }
        AlertDialog.Builder(activity)
            .setTitle("Streaming on Mobile Data")
            .setMessage(
                "P2P streaming downloads and uploads data over your cellular connection. " +
                    "Data Saver caps will be applied automatically."
            )
            .setNegativeButton("Cancel", null)
            .setPositiveButton("Play Anyway") { _, _ -> onApproved.run() }
            .show()
    }

    /** Pre-prepare warmup called off the main thread before ExoPlayer loads a torrent:// URI. */
    @JvmStatic
    fun prepareStreamBlocking(context: Context, uri: String, cancelledFlag: AtomicBoolean): String? {
        val ref = TorrentUri.parse(uri) ?: return TorrentErrorCode.UNKNOWN.userMessage
        val result = TorrentSessionManager.getInstance(context).prepareStream(ref, cancelledFlag)
        return result.exceptionOrNull()?.message
    }

    @JvmStatic
    fun reportPlaybackTick(context: Context, uri: String, forwardBufferMs: Long, durationMs: Long, isPlaying: Boolean) {
        val ref = TorrentUri.parse(uri) ?: return
        TorrentSessionManager.getInstance(context).reportPlaybackTick(ref.infoHash, forwardBufferMs, durationMs, isPlaying)
    }

    @JvmStatic
    fun isStallWarningActive(context: Context): Boolean =
        TorrentSessionManager.getInstance(context).getStats().stallWarning

    @JvmStatic
    fun clearCache(context: Context): Long =
        TorrentSessionManager.getInstance(context).clearAllCache()

    @JvmStatic
    fun renderSettingsPage(
        activity: Activity,
        container: LinearLayout,
        bgColor: Int,
        surfaceColor: Int,
        surface2Color: Int,
        textPrimary: Int,
        textSecondary: Int,
        accentColor: Int,
        onChanged: Runnable
    ) {
        container.removeAllViews()
        val store = LibraryStore.getInstance(activity)
        val mgr = TorrentSessionManager.getInstance(activity)
        val tier = TorrentDevicePolicy.classifyDevice(activity)
        val supported = tier == DeviceTier.STANDARD || tier == DeviceTier.LOW_MEMORY
        val cacheUsage = mgr.getCacheUsageBytes()
        val threeGbAllowed = TorrentDevicePolicy.isThreeGbCapAllowed(mgr.cacheDir)

        fun dp(v: Int): Int = (v * activity.resources.displayMetrics.density).toInt()
        fun card(): LinearLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = GradientDrawable().apply {
                setColor(surfaceColor)
                cornerRadius = dp(16).toFloat()
            }
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { bottomMargin = dp(12) }
        }
        fun title(text: String, size: Float = 15f, color: Int = textPrimary, bold: Boolean = true) =
            TextView(activity).apply {
                this.text = text
                textSize = size
                setTextColor(color)
                if (bold) setTypeface(typeface, Typeface.BOLD)
            }
        fun toggleRow(label: String, desc: String, checked: Boolean, enabled: Boolean = true, onToggle: (Boolean) -> Unit): LinearLayout =
            LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(8), 0, dp(8))
                alpha = if (enabled) 1f else 0.45f
                addView(LinearLayout(activity).apply {
                    orientation = LinearLayout.VERTICAL
                    addView(title(label, 14f, textPrimary, true))
                    addView(title(desc, 12f, textSecondary, false).apply { setPadding(0, dp(2), 0, 0) })
                }, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
                val sw = Switch(activity).apply {
                    isChecked = checked
                    isEnabled = enabled
                    setOnCheckedChangeListener { _, isChecked -> onToggle(isChecked) }
                }
                addView(sw)
            }

        // Device compatibility card
        val statusCard = card()
        statusCard.addView(title("Device Tier: ${tier.label}", 14f, textPrimary, true))
        val tierNote = when (tier) {
            DeviceTier.UNSUPPORTED_API -> "Native torrent engine targets Android 9 (API 28) or newer. HTTP and Telegram remain available."
            DeviceTier.DISABLED_LOW_RAM -> "Disabled automatically on low-RAM devices (< 2.5 GB) to prevent out-of-memory crashes."
            DeviceTier.LOW_MEMORY -> "Low-memory limits applied automatically (30 peers, 1 disk thread, 64 KB/s upload cap)."
            DeviceTier.STANDARD -> "Full adaptive Wi-Fi/cellular scheduling enabled. Direct HTTP/Debrid links always rank first."
        }
        statusCard.addView(title(tierNote, 12f, textSecondary, false).apply { setPadding(0, dp(4), 0, 0) })
        container.addView(statusCard)

        // Core toggles card
        val mainCard = card()
        mainCard.addView(toggleRow(
            "Enable P2P Torrents",
            "Opt-in only. Discloses IP address to swarm peers and uses upload bandwidth.",
            store.getTorrentEnabled() && supported,
            supported
        ) { next ->
            if (next && !store.getTorrentConsentAccepted()) {
                AlertDialog.Builder(activity)
                    .setTitle("P2P Privacy & Data Notice")
                    .setMessage("Enabling P2P shares your IP address with torrent peers and uses upload bandwidth. HTTP/Debrid links always rank first.")
                    .setNegativeButton("Cancel") { _, _ -> onChanged.run() }
                    .setPositiveButton("Enable") { _, _ ->
                        store.setTorrentConsentAccepted(true)
                        store.setTorrentEnabled(true)
                        onChanged.run()
                    }
                    .show()
            } else {
                store.setTorrentEnabled(next)
                onChanged.run()
            }
        })
        mainCard.addView(toggleRow(
            "Warn Before Cellular P2P",
            "Ask for confirmation before streaming torrents on metered mobile data.",
            store.getTorrentCellularWarn(),
            supported
        ) { v ->
            store.setTorrentCellularWarn(v)
        })
        mainCard.addView(toggleRow(
            "Keep Last Stream",
            "Defer cleanup until the next torrent session starts.",
            store.getTorrentKeepLast(),
            supported
        ) { v ->
            store.setTorrentKeepLast(v)
        })
        container.addView(mainCard)

        // Network profile selector
        val netCard = card()
        netCard.addView(title("Network Profile", 14f, textPrimary, true))
        val modes = listOf("auto" to "Auto (Wi-Fi / Cellular)", "data_saver" to "Data Saver")
        val row = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            setPadding(0, dp(8), 0, 0)
        }
        for ((key, label) in modes) {
            val active = store.getTorrentNetworkMode() == key
            val pill = TextView(activity).apply {
                text = label
                textSize = 12f
                setTextColor(if (active) Color.WHITE else textPrimary)
                gravity = Gravity.CENTER
                setPadding(dp(12), dp(8), dp(12), dp(8))
                background = GradientDrawable().apply {
                    setColor(if (active) accentColor else surface2Color)
                    cornerRadius = dp(10).toFloat()
                }
                setOnClickListener {
                    store.setTorrentNetworkMode(key)
                    onChanged.run()
                }
            }
            row.addView(pill, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(8)
            })
        }
        netCard.addView(row)
        container.addView(netCard)

        // Post-session cache cleanup cap (honest wording per v3 §5)
        val cacheCard = card()
        cacheCard.addView(title("Post-session Cache Cleanup Cap", 14f, textPrimary, true))
        cacheCard.addView(title(
            "Cleanup target after playback exits (active sessions may grow toward file size). Current usage: ${TorrentDevicePolicy.formatBytes(cacheUsage)}.",
            12f, textSecondary, false
        ).apply { setPadding(0, dp(4), 0, dp(8)) })
        val capRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val caps = listOf(512 to "512 MB", 1536 to "1.5 GB", 3072 to "3 GB")
        for ((mb, label) in caps) {
            val locked = mb == 3072 && !threeGbAllowed
            val active = store.getTorrentCacheCapMb() == mb
            val btn = TextView(activity).apply {
                text = if (locked) "$label (locked)" else label
                textSize = 12f
                alpha = if (locked) 0.45f else 1f
                setTextColor(if (active) Color.WHITE else textPrimary)
                gravity = Gravity.CENTER
                setPadding(dp(10), dp(8), dp(10), dp(8))
                background = GradientDrawable().apply {
                    setColor(if (active) accentColor else surface2Color)
                    cornerRadius = dp(10).toFloat()
                }
                setOnClickListener {
                    if (locked) {
                        Toast.makeText(activity, "3 GB cap requires verified sparse storage and 4 GB+ free space.", Toast.LENGTH_SHORT).show()
                        return@setOnClickListener
                    }
                    store.setTorrentCacheCapMb(mb)
                    onChanged.run()
                }
            }
            capRow.addView(btn, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                marginEnd = dp(6)
            })
        }
        cacheCard.addView(capRow)

        val clearBtn = TextView(activity).apply {
            text = "Clear Torrent Cache (${TorrentDevicePolicy.formatBytes(cacheUsage)})"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textPrimary)
            gravity = Gravity.CENTER
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(surface2Color)
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(10) }
            setOnClickListener {
                val freed = clearCache(activity)
                Toast.makeText(activity, "Freed ${TorrentDevicePolicy.formatBytes(freed)}.", Toast.LENGTH_SHORT).show()
                onChanged.run()
            }
        }
        cacheCard.addView(clearBtn)
        container.addView(cacheCard)

        // Advanced Tuning card (safe Auto defaults, clamped automatically on low-memory devices)
        val advCard = card()
        advCard.addView(title("Advanced Tuning", 14f, textPrimary, true))
        advCard.addView(title(
            "Leave on Auto unless troubleshooting. High values are automatically clamped on low-memory devices to prevent crashes.",
            12f, textSecondary, false
        ).apply { setPadding(0, dp(4), 0, dp(6)) })

        advCard.addView(toggleRow(
            "Pause on Idle",
            "Pause swarm traffic while playback is paused with 20s+ buffered to save battery and data.",
            store.getTorrentPauseOnIdle(),
            supported
        ) { v ->
            store.setTorrentPauseOnIdle(v)
        })

        fun addChipRow(
            label: String,
            desc: String,
            options: List<Pair<Int, String>>,
            currentValue: Int,
            onSelect: (Int) -> Unit
        ) {
            advCard.addView(title(label, 13f, textPrimary, true).apply { setPadding(0, dp(10), 0, 0) })
            advCard.addView(title(desc, 11f, textSecondary, false).apply { setPadding(0, dp(2), 0, dp(6)) })
            var rowLayout = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val perRow = if (options.size > 4) 3 else options.size
            options.forEachIndexed { idx, (value, optLabel) ->
                if (idx > 0 && idx % perRow == 0) {
                    advCard.addView(rowLayout, LinearLayout.LayoutParams(
                        ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                    ).apply { bottomMargin = dp(6) })
                    rowLayout = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                }
                val active = currentValue == value
                val chip = TextView(activity).apply {
                    text = optLabel
                    textSize = 11.5f
                    isEnabled = supported
                    alpha = if (supported) 1f else 0.45f
                    setTextColor(if (active) Color.WHITE else textPrimary)
                    gravity = Gravity.CENTER
                    setPadding(dp(8), dp(8), dp(8), dp(8))
                    background = GradientDrawable().apply {
                        setColor(if (active) accentColor else surface2Color)
                        cornerRadius = dp(10).toFloat()
                    }
                    setOnClickListener {
                        onSelect(value)
                        onChanged.run()
                    }
                }
                rowLayout.addView(chip, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f).apply {
                    if ((idx + 1) % perRow != 0 && idx != options.lastIndex) marginEnd = dp(6)
                })
            }
            advCard.addView(rowLayout, LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ))
        }

        addChipRow(
            "Upload Rate Limit",
            "Limit outgoing P2P bandwidth while streaming.",
            listOf(
                -1 to "Auto",
                64 to "64 KB/s",
                128 to "128 KB/s",
                256 to "256 KB/s",
                512 to "512 KB/s",
                0 to "Unlimited"
            ),
            store.getTorrentUploadLimitKbps()
        ) { v -> store.setTorrentUploadLimitKbps(v) }

        addChipRow(
            "Readahead Window",
            "How far ahead of playback pieces are prioritized.",
            listOf(
                0 to "Auto",
                8 to "8 MB",
                16 to "16 MB",
                32 to "32 MB",
                48 to "48 MB"
            ),
            store.getTorrentReadaheadMb()
        ) { v -> store.setTorrentReadaheadMb(v) }

        addChipRow(
            "Startup Preload Target",
            "Data buffered before first frame starts playing.",
            listOf(
                0 to "Auto",
                2 to "2 MB",
                4 to "4 MB",
                6 to "6 MB"
            ),
            store.getTorrentPreloadMb()
        ) { v -> store.setTorrentPreloadMb(v) }

        addChipRow(
            "Max Peer Connections",
            "More peers can boost speed at higher RAM and battery cost.",
            listOf(
                0 to "Auto",
                30 to "30",
                60 to "60",
                100 to "100"
            ),
            store.getTorrentMaxPeers()
        ) { v -> store.setTorrentMaxPeers(v) }

        addChipRow(
            "Startup Timeout",
            "Max wait before falling back to the next source.",
            listOf(
                0 to "Auto",
                30 to "30s",
                60 to "60s",
                90 to "90s"
            ),
            store.getTorrentTimeoutSec()
        ) { v -> store.setTorrentTimeoutSec(v) }

        val resetBtn = TextView(activity).apply {
            text = "Reset Tuning to Auto"
            textSize = 13f
            setTypeface(typeface, Typeface.BOLD)
            setTextColor(textPrimary)
            gravity = Gravity.CENTER
            isEnabled = supported
            alpha = if (supported) 1f else 0.45f
            setPadding(dp(12), dp(10), dp(12), dp(10))
            background = GradientDrawable().apply {
                setColor(surface2Color)
                cornerRadius = dp(10).toFloat()
            }
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { topMargin = dp(12) }
            setOnClickListener {
                store.setTorrentUploadLimitKbps(-1)
                store.setTorrentReadaheadMb(0)
                store.setTorrentPreloadMb(0)
                store.setTorrentMaxPeers(0)
                store.setTorrentTimeoutSec(0)
                store.setTorrentPauseOnIdle(true)
                Toast.makeText(activity, "Advanced tuning reset to Auto defaults.", Toast.LENGTH_SHORT).show()
                onChanged.run()
            }
        }
        advCard.addView(resetBtn)
        container.addView(advCard)
    }
}
