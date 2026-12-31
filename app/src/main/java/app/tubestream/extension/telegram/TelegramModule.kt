package app.tubestream.extension.telegram

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.text.InputType
import android.text.TextUtils
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.CheckBox
import android.widget.EditText
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.TextView
import android.widget.Toast
import app.tubestream.extension.stremio.StremioClient
import app.tubestream.extension.stremio.YouTubeStyledPlayerActivity
import org.json.JSONObject
import java.io.File
import java.util.Locale

/**
 * Reflection-safe entry point and programmatic Android UI for TubeStream's zero-host, in-app
 * Telegram module (`Settings → Telegram` and dedicated `Telegram` browse/search tab).
 *
 * Strictly delegates playback to `YouTubeStyledPlayerActivity` using `tg://stream/<chatId>/<messageId>`
 * with direct Media3 DataSource streaming (no external player loopback HTTP bridge).
 */
object TelegramModule {

    private var selectedBrowseChatId: Long? = null
    private var lastBrowseQuery: String = ""

    @JvmStatic
    fun isVirtualManifestUrl(url: String?): Boolean = TelegramAddonBridge.isVirtualManifestUrl(url)

    @JvmStatic
    fun buildVirtualManifest(context: Context?): JSONObject = TelegramAddonBridge.buildVirtualManifest(context)

    @JvmStatic
    fun fetchStreamsBatch(
        context: Context?,
        type: String?,
        videoId: String?
    ): StremioClient.Result<StremioClient.StreamBatch> =
        TelegramAddonBridge.fetchStreamsBatch(context, type, videoId)

    @JvmStatic
    fun settingsBadge(context: Context): String {
        val mgr = TelegramSessionManager.getInstance(context)
        val mode = mgr.getActiveMode()
        return when {
            mgr.state.isReady -> "${mode.label} · ${mgr.indexDb.getTotalIndexedCount(mode.id)} videos"
            mode != TelegramMode.NONE -> "${mode.label} · Saved"
            mgr.hasCredentials() -> "Set up"
            else -> "Not configured"
        }
    }

    /** Direct local-file export to `Downloads/TubeStream` (no loopback HTTP bridge). */
    @JvmStatic
    fun downloadStream(context: Context, uri: String) {
        val parsed = TelegramUri.parse(uri)
        if (parsed == null) {
            Toast.makeText(context, "Invalid Telegram stream link.", Toast.LENGTH_SHORT).show()
            return
        }
        TelegramSessionManager.ensureStartedIfConfigured(context)
        TelegramSessionManager.getInstance(context).exportMediaToDownloads(parsed.first, parsed.second) { msg ->
            Toast.makeText(context, msg, Toast.LENGTH_LONG).show()
        }
    }

    // ==================== SETTINGS → TELEGRAM ====================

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
        onRerender: Runnable
    ) {
        val mgr = TelegramSessionManager.getInstance(activity)
        TelegramSessionManager.ensureStartedIfConfigured(activity)
        val state = mgr.state
        val mode = if (state.mode != TelegramMode.NONE) state.mode else mgr.getActiveMode()

        // 1. Header summary card
        val intro = card(activity, surfaceColor, surface2Color)
        intro.addView(label(activity, "Zero-Host Telegram Streaming", 16, true, textPrimary))
        val sub = label(
            activity,
            "Connects directly inside the app over encrypted MTProto — no server, Docker, or proxy needed. Only one mode (Account Login or Bot Token) runs at a time.",
            12,
            false,
            textSecondary
        )
        sub.setPadding(0, dp(activity, 4), 0, 0)
        intro.addView(sub)

        val statusLine = when {
            state.isReady -> "Connected: ${state.displayName.ifBlank { mode.label }}${if (state.username.isNotBlank()) " (@${state.username})" else ""}"
            state.statusMessage.isNotBlank() -> state.statusMessage
            else -> "Disconnected"
        }
        val statusColor = when {
            state.isReady -> Color.parseColor("#22C55E")
            state.errorMessage.isNotBlank() -> Color.parseColor("#EF4444")
            else -> textSecondary
        }
        val statusTv = label(activity, statusLine, 12, true, statusColor)
        statusTv.setPadding(0, dp(activity, 8), 0, 0)
        intro.addView(statusTv)
        if (state.errorMessage.isNotBlank()) {
            val errTv = label(activity, state.errorMessage, 12, false, Color.parseColor("#EF4444"))
            errTv.setPadding(0, dp(activity, 4), 0, 0)
            intro.addView(errTv)
        }
        container.addView(intro, cardMargin(activity))

        // 2. API Credentials card (my.telegram.org)
        val credCard = card(activity, surfaceColor, surface2Color)
        credCard.addView(label(activity, "API Credentials (my.telegram.org)", 14, true, textPrimary))
        val credHint = label(
            activity,
            "Stored encrypted on this device with Android Keystore. Never included in Drive backups or JSON exports.",
            11,
            false,
            textSecondary
        )
        credHint.setPadding(0, dp(activity, 3), 0, dp(activity, 8))
        credCard.addView(credHint)

        val apiIdField = field(
            activity,
            "API ID (numeric)",
            if (mgr.getApiId() > 0) mgr.getApiId().toString() else "",
            InputType.TYPE_CLASS_NUMBER,
            surface2Color,
            textPrimary,
            textSecondary
        )
        credCard.addView(apiIdField, rowMargin(activity))

        val apiHashField = field(
            activity,
            "API Hash",
            mgr.getApiHash(),
            InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
            surface2Color,
            textPrimary,
            textSecondary
        )
        credCard.addView(apiHashField, rowMargin(activity))

        val credBtnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        credBtnRow.addView(
            actionButton(activity, "Save Credentials", accentColor, Color.WHITE) {
                val err = mgr.saveCredentials(apiIdField.text.toString(), apiHashField.text.toString())
                if (err != null) Toast.makeText(activity, err, Toast.LENGTH_LONG).show()
                else Toast.makeText(activity, "API credentials saved securely.", Toast.LENGTH_SHORT).show()
                onRerender.run()
            },
            LinearLayout.LayoutParams(0, dp(activity, 38), 1f).apply { marginEnd = dp(activity, 6) }
        )
        if (mgr.hasCredentials()) {
            credBtnRow.addView(
                actionButton(activity, "Remove", surface2Color, textPrimary) {
                    mgr.clearCredentials()
                    TelegramAddonBridge.removeFromAddonStore(activity)
                    Toast.makeText(activity, "Telegram credentials and session wiped.", Toast.LENGTH_SHORT).show()
                    onRerender.run()
                },
                LinearLayout.LayoutParams(dp(activity, 100), dp(activity, 38))
            )
        }
        credCard.addView(credBtnRow, rowMargin(activity))
        container.addView(credCard, cardMargin(activity))

        // 3. Connection Mode (Mutually Exclusive: Account Login vs Bot Token)
        val authCard = card(activity, surfaceColor, surface2Color)
        authCard.addView(label(activity, "Connection Mode", 14, true, textPrimary))
        val modeRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        val accountSelected = mode == TelegramMode.ACCOUNT
        val botSelected = mode == TelegramMode.BOT
        modeRow.addView(
            actionButton(
                activity,
                "Account Login",
                if (accountSelected) accentColor else surface2Color,
                if (accountSelected) Color.WHITE else textPrimary
            ) {
                mgr.startMode(TelegramMode.ACCOUNT)
                onRerender.run()
            },
            LinearLayout.LayoutParams(0, dp(activity, 38), 1f).apply { marginEnd = dp(activity, 6) }
        )
        modeRow.addView(
            actionButton(
                activity,
                "Bot Token",
                if (botSelected) accentColor else surface2Color,
                if (botSelected) Color.WHITE else textPrimary
            ) {
                mgr.startMode(TelegramMode.BOT)
                onRerender.run()
            },
            LinearLayout.LayoutParams(0, dp(activity, 38), 1f)
        )
        authCard.addView(modeRow, rowMargin(activity))

        // Explicit Bot Mode limitation notice
        if (mode == TelegramMode.BOT || state.step == TelegramAuthState.Step.WAIT_BOT_TOKEN) {
            val botNotice = label(
                activity,
                "Bot Mode limit: Telegram bots cannot fetch historical channel messages retroactively. In Bot Mode, videos are indexed only from live updateNewMessage events received while the app is connected.",
                11,
                false,
                Color.parseColor("#F5C518")
            )
            botNotice.setPadding(0, dp(activity, 6), 0, dp(activity, 4))
            authCard.addView(botNotice)
        }

        // Dynamic auth step inputs
        when (state.step) {
            TelegramAuthState.Step.WAIT_PHONE -> {
                val phoneField = field(
                    activity,
                    "Phone number (+15551234567)",
                    "",
                    InputType.TYPE_CLASS_PHONE,
                    surface2Color,
                    textPrimary,
                    textSecondary
                )
                authCard.addView(phoneField, rowMargin(activity))
                authCard.addView(
                    actionButton(activity, "Send Verification Code", accentColor, Color.WHITE) {
                        mgr.submitPhoneNumber(phoneField.text.toString())
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 38))
                )
            }
            TelegramAuthState.Step.WAIT_CODE -> {
                val codeField = field(
                    activity,
                    "Telegram login code",
                    "",
                    InputType.TYPE_CLASS_NUMBER,
                    surface2Color,
                    textPrimary,
                    textSecondary
                )
                authCard.addView(codeField, rowMargin(activity))
                authCard.addView(
                    actionButton(activity, "Verify Code", accentColor, Color.WHITE) {
                        mgr.submitAuthCode(codeField.text.toString())
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 38))
                )
            }
            TelegramAuthState.Step.WAIT_PASSWORD -> {
                val hint = if (state.passwordHint.isNotBlank()) " (Hint: ${state.passwordHint})" else ""
                val pwdField = field(
                    activity,
                    "2FA cloud password$hint",
                    "",
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    surface2Color,
                    textPrimary,
                    textSecondary
                )
                authCard.addView(pwdField, rowMargin(activity))
                authCard.addView(
                    actionButton(activity, "Unlock Account", accentColor, Color.WHITE) {
                        mgr.submitPassword(pwdField.text.toString())
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 38))
                )
            }
            TelegramAuthState.Step.WAIT_BOT_TOKEN -> {
                val tokField = field(
                    activity,
                    "BotFather Token (123456:ABC...)",
                    "",
                    InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                    surface2Color,
                    textPrimary,
                    textSecondary
                )
                authCard.addView(tokField, rowMargin(activity))
                authCard.addView(
                    actionButton(activity, "Connect Bot via MTProto", accentColor, Color.WHITE) {
                        mgr.submitBotToken(tokField.text.toString())
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 38))
                )
            }
            TelegramAuthState.Step.READY -> {
                val readyRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                if (mode == TelegramMode.ACCOUNT) {
                    readyRow.addView(
                        actionButton(activity, "Sync & Index Now", accentColor, Color.WHITE) {
                            Toast.makeText(activity, "Refreshing channels and video index…", Toast.LENGTH_SHORT).show()
                            mgr.syncDialogsAndIndexIfAllowed {
                                activity.runOnUiThread { onRerender.run() }
                            }
                        },
                        LinearLayout.LayoutParams(0, dp(activity, 38), 1f).apply { marginEnd = dp(activity, 6) }
                    )
                }
                readyRow.addView(
                    actionButton(activity, "Sign Out & Wipe", surface2Color, Color.parseColor("#EF4444")) {
                        mgr.logoutAndWipe(clearApiCredentials = false)
                        TelegramAddonBridge.removeFromAddonStore(activity)
                        onRerender.run()
                    },
                    LinearLayout.LayoutParams(0, dp(activity, 38), 1f)
                )
                authCard.addView(readyRow, rowMargin(activity))
            }
            else -> {
                if (mgr.hasCredentials()) {
                    authCard.addView(
                        actionButton(activity, "Refresh Status", surface2Color, textPrimary) {
                            onRerender.run()
                        },
                        rowMargin(activity)
                    )
                }
            }
        }
        container.addView(authCard, cardMargin(activity))

        // 4. Channel Picker card (Browse + Auto-Match toggles)
        if (mode != TelegramMode.NONE) {
            val chCard = card(activity, surfaceColor, surface2Color)
            val channels = mgr.indexDb.getChannels(mode.id)
            chCard.addView(label(activity, "Channels & Chats (${channels.size})", 14, true, textPrimary))
            if (channels.isEmpty()) {
                val emptyText = if (mode == TelegramMode.BOT) {
                    "No bot chats seen yet. Add your bot to a channel or forward a video to it while the app is open."
                } else {
                    "No channels loaded yet. Tap Sync & Index Now once signed in."
                }
                val emptyTv = label(activity, emptyText, 12, false, textSecondary)
                emptyTv.setPadding(0, dp(activity, 6), 0, 0)
                chCard.addView(emptyTv)
            } else {
                for (ch in channels.take(60)) {
                    val row = LinearLayout(activity).apply {
                        orientation = LinearLayout.VERTICAL
                        setPadding(0, dp(activity, 8), 0, dp(activity, 8))
                    }
                    val title = ch.title + if (ch.username.isNotBlank()) " (@${ch.username})" else ""
                    row.addView(label(activity, title, 13, true, textPrimary))
                    row.addView(label(activity, "${ch.indexedCount} indexed videos", 11, false, textSecondary))

                    val toggles = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
                    val browseCb = CheckBox(activity).apply {
                        text = "Browse tab"
                        textSize = 11f
                        setTextColor(textSecondary)
                        isChecked = ch.browseEnabled
                    }
                    val matchCb = CheckBox(activity).apply {
                        text = "Auto-match Sources"
                        textSize = 11f
                        setTextColor(textSecondary)
                        isChecked = ch.autoMatchEnabled
                    }
                    val listener = {
                        mgr.indexDb.setChannelToggles(ch.chatId, browseCb.isChecked, matchCb.isChecked)
                    }
                    browseCb.setOnCheckedChangeListener { _, _ -> listener() }
                    matchCb.setOnCheckedChangeListener { _, _ -> listener() }
                    toggles.addView(browseCb)
                    toggles.addView(matchCb)
                    row.addView(toggles)
                    chCard.addView(row)
                    chCard.addView(divider(activity, surface2Color))
                }
            }
            container.addView(chCard, cardMargin(activity))
        }

        // 5. Single Disk Cache card (TDLib Only — NO Media3 SimpleCache)
        val cacheCard = card(activity, surfaceColor, surface2Color)
        cacheCard.addView(label(activity, "TDLib Cache Storage Cap", 14, true, textPrimary))
        val usedMb = mgr.getCacheSizeBytes() / (1024L * 1024L)
        val cap = mgr.getCacheCap()
        val cacheInfo = label(
            activity,
            "Single cache on disk (TDLib only, no double-caching). Used: $usedMb MB / ${cap.label}",
            11,
            false,
            textSecondary
        )
        cacheInfo.setPadding(0, dp(activity, 3), 0, dp(activity, 8))
        cacheCard.addView(cacheInfo)

        val capRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
        TelegramCacheCap.values().forEachIndexed { idx, preset ->
            val selected = preset == cap
            val btn = actionButton(
                activity,
                preset.label,
                if (selected) accentColor else surface2Color,
                if (selected) Color.WHITE else textPrimary
            ) {
                mgr.setCacheCap(preset)
                onRerender.run()
            }
            val lp = LinearLayout.LayoutParams(0, dp(activity, 36), 1f)
            if (idx < TelegramCacheCap.values().lastIndex) lp.marginEnd = dp(activity, 6)
            capRow.addView(btn, lp)
        }
        cacheCard.addView(capRow, rowMargin(activity))
        cacheCard.addView(
            actionButton(activity, "Clear Cached Video Files", surface2Color, textPrimary) {
                mgr.clearAllMediaCache {
                    Toast.makeText(activity, "Telegram video cache cleared.", Toast.LENGTH_SHORT).show()
                    onRerender.run()
                }
            },
            LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 38))
        )
        container.addView(cacheCard, cardMargin(activity))

        // Live state update listener while Settings → Telegram is visible
        val previousStep = state.step
        val watcher = object : TelegramSessionManager.StateListener {
            override fun onStateChanged(next: TelegramAuthState) {
                if (activity.isFinishing || activity.isDestroyed || !container.isAttachedToWindow) {
                    mgr.removeStateListener(this)
                    return
                }
                if (next.step != previousStep || next.errorMessage != state.errorMessage) {
                    mgr.removeStateListener(this)
                    onRerender.run()
                }
            }
        }
        mgr.addStateListener(watcher)
    }

    // ==================== DEDICATED TELEGRAM BROWSE TAB ====================

    @JvmStatic
    fun renderBrowseTab(
        activity: Activity,
        container: LinearLayout,
        bgColor: Int,
        surfaceColor: Int,
        surface2Color: Int,
        textPrimary: Int,
        textSecondary: Int,
        accentColor: Int,
        openSettingsCallback: Runnable,
        onRerender: Runnable
    ) {
        val mgr = TelegramSessionManager.getInstance(activity)
        TelegramSessionManager.ensureStartedIfConfigured(activity)
        val mode = mgr.getActiveMode()

        if (mode == TelegramMode.NONE || !mgr.hasCredentials()) {
            val emptyCard = card(activity, surfaceColor, surface2Color)
            emptyCard.addView(label(activity, "Connect Telegram", 16, true, textPrimary))
            val msg = label(
                activity,
                "Sign in with your Telegram account or Bot Token directly inside TubeStream — no external server needed. Browse your indexed channels here and get automatic matching sources inside Details.",
                12,
                false,
                textSecondary
            )
            msg.setPadding(0, dp(activity, 6), 0, dp(activity, 12))
            emptyCard.addView(msg)
            emptyCard.addView(
                actionButton(activity, "Open Telegram Settings", accentColor, Color.WHITE) {
                    openSettingsCallback.run()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 40))
            )
            container.addView(emptyCard, cardMargin(activity))
            return
        }

        // Search row
        val searchRow = LinearLayout(activity).apply {
            orientation = LinearLayout.HORIZONTAL
            gravity = Gravity.CENTER_VERTICAL
        }
        val queryField = field(
            activity,
            "Search Telegram videos…",
            lastBrowseQuery,
            InputType.TYPE_CLASS_TEXT,
            surfaceColor,
            textPrimary,
            textSecondary
        )
        searchRow.addView(queryField, LinearLayout.LayoutParams(0, dp(activity, 42), 1f).apply { marginEnd = dp(activity, 6) })
        searchRow.addView(
            actionButton(activity, "Search", accentColor, Color.WHITE) {
                lastBrowseQuery = queryField.text.toString().trim()
                onRerender.run()
            },
            LinearLayout.LayoutParams(dp(activity, 80), dp(activity, 42))
        )
        container.addView(searchRow, cardMargin(activity))

        // Bot mode live-only banner
        if (mode == TelegramMode.BOT) {
            val banner = card(activity, surfaceColor, surface2Color)
            banner.addView(
                label(
                    activity,
                    "Bot Mode: showing videos received via live updateNewMessage events while connected (historical messages cannot be fetched by bots).",
                    11,
                    false,
                    Color.parseColor("#F5C518")
                )
            )
            container.addView(banner, cardMargin(activity))
        }

        // Channel filter strip
        val channels = mgr.indexDb.getChannels(mode.id).filter { it.browseEnabled }
        if (channels.isNotEmpty()) {
            val scroll = HorizontalScrollView(activity).apply { isHorizontalScrollBarEnabled = false }
            val strip = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val allSelected = selectedBrowseChatId == null
            strip.addView(
                chipButton(activity, "All (${channels.sumOf { it.indexedCount }})", allSelected, surfaceColor, accentColor, textPrimary) {
                    selectedBrowseChatId = null
                    onRerender.run()
                },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 32)).apply { marginEnd = dp(activity, 6) }
            )
            for (ch in channels) {
                val active = selectedBrowseChatId == ch.chatId
                strip.addView(
                    chipButton(activity, "${ch.title} (${ch.indexedCount})", active, surfaceColor, accentColor, textPrimary) {
                        selectedBrowseChatId = ch.chatId
                        onRerender.run()
                    },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 32)).apply { marginEnd = dp(activity, 6) }
                )
            }
            scroll.addView(strip)
            container.addView(scroll, cardMargin(activity))
        }

        val items = mgr.indexDb.browseMedia(mode.id, selectedBrowseChatId, lastBrowseQuery, limit = 120)
        if (items.isEmpty()) {
            val emptyCard = card(activity, surfaceColor, surface2Color)
            emptyCard.addView(label(activity, "No indexed videos yet", 14, true, textPrimary))
            val hint = if (mode == TelegramMode.BOT) {
                "Send or forward a video to your bot channel while the app is open."
            } else {
                "Open Settings → Telegram and tap Sync & Index Now."
            }
            val tv = label(activity, hint, 12, false, textSecondary)
            tv.setPadding(0, dp(activity, 4), 0, dp(activity, 10))
            emptyCard.addView(tv)
            emptyCard.addView(
                actionButton(activity, "Telegram Settings", surface2Color, textPrimary) { openSettingsCallback.run() },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 38))
            )
            container.addView(emptyCard, cardMargin(activity))
            return
        }

        for (item in items) {
            val rowCard = card(activity, surfaceColor, surface2Color).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
            }

            // Lazy thumbnail
            val thumb = ImageView(activity).apply {
                scaleType = ImageView.ScaleType.CENTER_CROP
                setBackgroundColor(surface2Color)
            }
            rowCard.addView(thumb, LinearLayout.LayoutParams(dp(activity, 88), dp(activity, 56)).apply { marginEnd = dp(activity, 10) })
            if (item.thumbnailFileId > 0) {
                val expectedId = item.thumbnailFileId
                thumb.tag = expectedId
                mgr.downloadThumbnail(expectedId) { file: File ->
                    if (thumb.tag == expectedId && file.exists()) {
                        val bmp = runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()
                        if (bmp != null) thumb.setImageBitmap(bmp)
                    }
                }
            }

            val metaCol = LinearLayout(activity).apply { orientation = LinearLayout.VERTICAL }
            val titleTv = label(activity, item.displayTitle, 13, true, textPrimary).apply {
                maxLines = 2
                ellipsize = TextUtils.TruncateAt.END
            }
            metaCol.addView(titleTv)

            val parts = ArrayList<String>()
            if (item.isEpisode) parts.add("S${item.season}E${item.episode}")
            if (item.year > 0) parts.add(item.year.toString())
            if (item.quality.isNotBlank()) parts.add(item.quality)
            if (item.sizeBytes > 0L) parts.add(formatBytes(item.sizeBytes))
            if (item.chatTitle.isNotBlank()) parts.add(item.chatTitle)
            val metaTv = label(activity, parts.joinToString(" · "), 11, false, textSecondary).apply {
                maxLines = 1
                ellipsize = TextUtils.TruncateAt.END
                setPadding(0, dp(activity, 2), 0, 0)
            }
            metaCol.addView(metaTv)
            if (item.tags.isNotBlank()) {
                val tagTv = label(activity, item.tags, 10, false, accentColor).apply {
                    maxLines = 1
                    ellipsize = TextUtils.TruncateAt.END
                }
                metaCol.addView(tagTv)
            }

            rowCard.addView(metaCol, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
            rowCard.setOnClickListener {
                launchTelegramPlayer(activity, item)
            }
            rowCard.setOnLongClickListener {
                Toast.makeText(activity, "Exporting video from Telegram cache…", Toast.LENGTH_SHORT).show()
                mgr.exportMediaToDownloads(item.chatId, item.messageId) { status ->
                    Toast.makeText(activity, status, Toast.LENGTH_LONG).show()
                }
                true
            }
            container.addView(rowCard, cardMargin(activity))
        }
    }

    private fun launchTelegramPlayer(activity: Activity, item: TelegramMediaItem) {
        val intent = Intent(activity, YouTubeStyledPlayerActivity::class.java).apply {
            putExtra("stream_url", item.streamUri)
            putExtra("meta_id", "tg:${item.chatId}:${item.messageId}")
            putExtra("media_type", if (item.isEpisode) "series" else "movie")
            putExtra("video_id", "tg:${item.chatId}:${item.messageId}")
            putExtra("title", item.displayTitle)
            if (item.isEpisode) putExtra("episode_label", "S${item.season}E${item.episode}")
            if (item.year > 0) putExtra("year", item.year.toString())
            putExtra("stream_addon", "Telegram")
            putExtra("stream_quality", item.quality.ifBlank { "Telegram" })
        }
        activity.startActivity(intent)
    }

    // ==================== SMALL UI HELPERS ====================

    private fun card(ctx: Context, bg: Int, stroke: Int): LinearLayout = LinearLayout(ctx).apply {
        orientation = LinearLayout.VERTICAL
        setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
        background = GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dp(ctx, 12).toFloat()
            setStroke(dp(ctx, 1), stroke)
        }
    }

    private fun label(ctx: Context, text: String, sp: Int, bold: Boolean, color: Int): TextView = TextView(ctx).apply {
        this.text = text
        textSize = sp.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun field(
        ctx: Context,
        hint: String,
        value: String,
        inputType: Int,
        bg: Int,
        textColor: Int,
        hintColor: Int
    ): EditText = EditText(ctx).apply {
        this.hint = hint
        setText(value)
        this.inputType = inputType
        setTextColor(textColor)
        setHintTextColor(hintColor)
        textSize = 13f
        isSingleLine = true
        setPadding(dp(ctx, 12), dp(ctx, 8), dp(ctx, 12), dp(ctx, 8))
        background = GradientDrawable().apply {
            setColor(bg)
            cornerRadius = dp(ctx, 8).toFloat()
        }
    }

    private fun actionButton(ctx: Context, title: String, bg: Int, fg: Int, onClick: () -> Unit): Button =
        Button(ctx).apply {
            text = title
            isAllCaps = false
            textSize = 12f
            typeface = Typeface.DEFAULT_BOLD
            setTextColor(fg)
            setPadding(dp(ctx, 10), 0, dp(ctx, 10), 0)
            background = GradientDrawable().apply {
                setColor(bg)
                cornerRadius = dp(ctx, 8).toFloat()
            }
            setOnClickListener { onClick() }
        }

    private fun chipButton(
        ctx: Context,
        title: String,
        active: Boolean,
        bg: Int,
        accent: Int,
        textPrimary: Int,
        onClick: () -> Unit
    ): Button = Button(ctx).apply {
        text = title
        isAllCaps = false
        textSize = 11f
        typeface = if (active) Typeface.DEFAULT_BOLD else Typeface.DEFAULT
        setTextColor(if (active) Color.WHITE else textPrimary)
        setPadding(dp(ctx, 12), 0, dp(ctx, 12), 0)
        background = GradientDrawable().apply {
            setColor(if (active) accent else bg)
            cornerRadius = dp(ctx, 16).toFloat()
        }
        setOnClickListener { onClick() }
    }

    private fun divider(ctx: Context, color: Int): View = View(ctx).apply {
        setBackgroundColor(color)
        layoutParams = LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(ctx, 1))
    }

    private fun cardMargin(ctx: Context): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(ctx, 10)
        }

    private fun rowMargin(ctx: Context): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            topMargin = dp(ctx, 8)
            bottomMargin = dp(ctx, 6)
        }

    private fun formatBytes(bytes: Long): String {
        if (bytes < 1024L * 1024L) return "${bytes / 1024L} KB"
        val mb = bytes / (1024.0 * 1024.0)
        return if (mb >= 1024.0) String.format(Locale.US, "%.2f GB", mb / 1024.0)
        else String.format(Locale.US, "%.0f MB", mb)
    }

    private fun dp(ctx: Context, value: Int): Int =
        (value * ctx.resources.displayMetrics.density + 0.5f).toInt()
}
