package app.tubestream.extension.telegram

import android.app.Activity
import android.app.AlertDialog
import android.app.Dialog
import android.content.Context
import android.content.Intent
import android.content.res.ColorStateList
import android.graphics.BitmapFactory
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.ColorDrawable
import android.graphics.drawable.Drawable
import android.graphics.drawable.GradientDrawable
import android.graphics.drawable.LayerDrawable
import android.graphics.drawable.RippleDrawable
import android.net.Uri
import android.text.Editable
import android.text.InputType
import android.text.TextUtils
import android.text.TextWatcher
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.view.Window
import android.view.inputmethod.EditorInfo
import android.widget.EditText
import android.widget.FrameLayout
import android.widget.HorizontalScrollView
import android.widget.ImageView
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import app.tubestream.extension.stremio.StremioClient
import app.tubestream.extension.stremio.UiIcons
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

    private var settingsWatcher: TelegramSessionManager.StateListener? = null
    private var settingsChannelQuery = ""
    private var editingKeys = false
    private var syncingChannels = false

    private class Palette(
        val bg: Int,
        val surface: Int,
        val surface2: Int,
        val text: Int,
        val muted: Int,
        val accent: Int
    ) {
        val isDark: Boolean =
            (0.299 * Color.red(bg) + 0.587 * Color.green(bg) + 0.114 * Color.blue(bg)) < 140.0
        val onAccent: Int =
            if (0.299 * Color.red(accent) + 0.587 * Color.green(accent) + 0.114 * Color.blue(accent) > 150) {
                Color.parseColor("#0A0A0C")
            } else Color.WHITE
        val line: Int = if (isDark) Color.argb(26, 255, 255, 255) else Color.argb(24, 0, 0, 0)
        val strongLine: Int = if (isDark) Color.argb(46, 255, 255, 255) else Color.argb(36, 0, 0, 0)
        val insetFill: Int = if (isDark) Color.argb(110, 22, 22, 34) else surface2
        val insetLine: Int = if (isDark) Color.argb(18, 255, 255, 255) else Color.argb(20, 0, 0, 0)
        val tgBlue: Int = Color.parseColor("#2AABEE")
        val tgBlueFg: Int = Color.parseColor(if (isDark) "#7DD3FC" else "#0284C7")
        val tgBlueBg: Int = Color.argb(if (isDark) 40 else 28, 42, 171, 238)
        val tgBlueStroke: Int = Color.argb(if (isDark) 82 else 70, 42, 171, 238)
        val accentBadgeBg: Int = withAlpha(accent, if (isDark) 46 else 26)
        val accentBadgeStroke: Int = withAlpha(accent, if (isDark) 88 else 68)
        val accentBadgeFg: Int = if (isDark) blend(accent, Color.WHITE, 0.62f) else accent
        val successFg: Int = Color.parseColor(if (isDark) "#6EE7B7" else "#047857")
        val successDot: Int = Color.parseColor(if (isDark) "#34D399" else "#10B981")
        val successBg: Int = Color.argb(if (isDark) 36 else 26, 52, 211, 153)
        val successStroke: Int = Color.argb(if (isDark) 72 else 60, 52, 211, 153)
        val dangerIcon: Int = Color.parseColor(if (isDark) "#F87171" else "#DC2626")
        val dangerFg: Int = Color.parseColor(if (isDark) "#FCA5A5" else "#B91C1C")
        val dangerBg: Int = Color.argb(if (isDark) 22 else 18, 248, 113, 113)
        val dangerStroke: Int = Color.argb(if (isDark) 72 else 60, 248, 113, 113)
    }

    private val green = Color.parseColor("#34D399")
    private val red = Color.parseColor("#F87171")
    private val amber = Color.parseColor("#F5C518")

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
        val p = Palette(bgColor, surfaceColor, surface2Color, textPrimary, textSecondary, accentColor)
        val mgr = TelegramSessionManager.getInstance(activity)
        TelegramSessionManager.ensureStartedIfConfigured(activity)
        val state = mgr.state
        val mode = if (state.mode != TelegramMode.NONE) state.mode else mgr.getActiveMode()

        addHeroCard(activity, container, p, mgr, state, mode, onRerender)
        addKeysSection(activity, container, p, mgr, onRerender)
        if (mode != TelegramMode.NONE) addChannelsSection(activity, container, p, mgr, mode)
        addStorageSection(activity, container, p, mgr, onRerender)

        // Redraw when sign-in moves on. Only one watcher at a time.
        settingsWatcher?.let { mgr.removeStateListener(it) }
        val watcher = object : TelegramSessionManager.StateListener {
            override fun onStateChanged(state: TelegramAuthState) {
                if (activity.isFinishing || activity.isDestroyed || !container.isAttachedToWindow) {
                    mgr.removeStateListener(this)
                    return
                }
                if (state.step != mgrStep || state.errorMessage != mgrError) {
                    mgr.removeStateListener(this)
                    onRerender.run()
                }
            }

            private val mgrStep = mgr.state.step
            private val mgrError = mgr.state.errorMessage
        }
        settingsWatcher = watcher
        mgr.addStateListener(watcher)
    }

    private fun addHeroCard(
        activity: Activity,
        container: LinearLayout,
        p: Palette,
        mgr: TelegramSessionManager,
        state: TelegramAuthState,
        mode: TelegramMode,
        onRerender: Runnable
    ) {
        val box = heroPanel(activity, p)
        val hasCreds = mgr.hasCredentials()
        val displayName = if (state.isReady) state.displayName.ifBlank { mode.label } else "Telegram"

        val head = horizontal(activity).apply {
            setPadding(0, 0, 0, dp(activity, 13))
        }
        val left = horizontal(activity)
        left.addView(telegramAvatar(activity, p, displayName, state.isReady))

        val texts = vertical(activity).apply { setPadding(dp(activity, 12), 0, dp(activity, 8), 0) }
        texts.addView(oneLine(label(activity, displayName, 16, true, p.text)))
        val modeSubtitle = when {
            state.isReady -> "Connected · ${mode.label}" + if (state.username.isNotBlank()) " · @${state.username}" else ""
            state.statusMessage.isNotBlank() -> state.statusMessage
            hasCreds -> "Ready to connect"
            else -> "Not connected"
        }
        val subtitleColor = if (state.isReady) p.successFg else p.muted
        texts.addView(oneLine(label(activity, modeSubtitle, 12, state.isReady, subtitleColor)).apply {
            setPadding(0, dp(activity, 2), 0, 0)
        })
        left.addView(texts, weighted())
        head.addView(left, weighted())

        if (state.isReady) {
            head.addView(liveStatusPill(activity, p, "Live"))
        } else {
            head.addView(neutralStatusPill(
                activity,
                p,
                if (state.step == TelegramAuthState.Step.INITIALIZING) "Connecting" else "Offline"
            ))
        }
        box.addView(head)

        if (state.errorMessage.isNotBlank()) {
            val errBanner = label(activity, state.errorMessage, 12, false, p.dangerFg).apply {
                background = roundedStroke(activity, p.dangerBg, 12, p.dangerStroke, 1)
                setPadding(dp(activity, 12), dp(activity, 9), dp(activity, 12), dp(activity, 9))
            }
            box.addView(errBanner, rowMargin(activity))
        }

        if (state.isReady) {
            val actionGrid = horizontal(activity)
            val other = if (mode == TelegramMode.ACCOUNT) TelegramMode.BOT else TelegramMode.ACCOUNT
            if (mode == TelegramMode.ACCOUNT) {
                val syncBtn = primaryPillButton(
                    activity,
                    p,
                    if (syncingChannels) "Syncing…" else "Sync now",
                    if (syncingChannels) null else "refresh",
                    syncingChannels
                ) {
                    sync(activity, mgr, onRerender)
                }
                actionGrid.addView(syncBtn, LinearLayout.LayoutParams(0, dp(activity, 42), 1f).apply {
                    marginEnd = dp(activity, 8)
                })
            }

            val switchBtn = secondaryPillButton(activity, p, "Use ${other.label}", null) {
                showConfirmSheet(
                    activity = activity,
                    p = p,
                    iconName = "cloud",
                    danger = false,
                    title = "Switch to ${other.label}?",
                    body = "Only one Telegram connection mode runs at a time. You may need to sign in again.",
                    confirmText = "Switch"
                ) {
                    mgr.startMode(other)
                    onRerender.run()
                }
            }
            actionGrid.addView(
                switchBtn,
                LinearLayout.LayoutParams(
                    0,
                    dp(activity, 42),
                    if (mode == TelegramMode.ACCOUNT) 1.2f else 1f
                )
            )
            box.addView(actionGrid, rowMargin(activity))

            val signOutBtn = dangerPillButton(activity, p, "Sign out", "logout") {
                showConfirmSheet(
                    activity = activity,
                    p = p,
                    iconName = "alert",
                    danger = true,
                    title = "Sign out of Telegram?",
                    body = "Disconnects $displayName from this device. Saved API keys stay on this phone unless you remove them.",
                    confirmText = "Sign out"
                ) {
                    mgr.logoutAndWipe(clearApiCredentials = false)
                    TelegramAddonBridge.removeFromAddonStore(activity)
                    onRerender.run()
                }
            }
            box.addView(signOutBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 40)))
        } else if (!hasCreds) {
            val guidance = label(
                activity,
                "Save your Telegram API ID and API hash below to sign in over encrypted MTProto with no external server.",
                12,
                false,
                p.muted
            )
            guidance.setLineSpacing(0f, 1.25f)
            box.addView(guidance)
        } else {
            // Inline sign-in flow inside the matching elevated hero card
            val modes = horizontal(activity)
            listOf(TelegramMode.ACCOUNT, TelegramMode.BOT).forEachIndexed { idx, option ->
                val active = mode == option
                val modeBtn = pillToggleButton(activity, p, option.label, active) {
                    mgr.startMode(option)
                    onRerender.run()
                }
                modes.addView(modeBtn, LinearLayout.LayoutParams(0, dp(activity, 38), 1f).apply {
                    if (idx == 0) marginEnd = dp(activity, 8)
                })
            }
            box.addView(modes, rowMargin(activity))

            val modeHint = when (mode) {
                TelegramMode.BOT -> "A bot only sees videos that arrive while it is connected, not older ones."
                TelegramMode.ACCOUNT -> "Gives this app your whole account. CloudStream extensions run in the same app, so use a spare account."
                else -> "Choose how to connect directly over encrypted MTProto."
            }
            val hintTv = label(activity, modeHint, 12, false, if (mode == TelegramMode.NONE) p.muted else amber).apply {
                setLineSpacing(0f, 1.2f)
                setPadding(dp(activity, 2), dp(activity, 2), dp(activity, 2), dp(activity, 10))
            }
            box.addView(hintTv)

            fun step(hint: String, type: Int, action: String, submit: (String) -> Unit) {
                val input = styledField(activity, p, hint, "", type, p.insetFill)
                box.addView(input, rowMargin(activity))
                box.addView(
                    primaryPillButton(activity, p, action, null, false) { submit(input.text.toString()) },
                    LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 42))
                )
            }
            val secret = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
            when (state.step) {
                TelegramAuthState.Step.WAIT_PHONE ->
                    step("Phone number with country code", InputType.TYPE_CLASS_PHONE, "Send code") { mgr.submitPhoneNumber(it) }
                TelegramAuthState.Step.WAIT_CODE ->
                    step("Code from Telegram", InputType.TYPE_CLASS_NUMBER, "Verify") { mgr.submitAuthCode(it) }
                TelegramAuthState.Step.WAIT_PASSWORD -> {
                    val hint = if (state.passwordHint.isNotBlank()) " (hint: ${state.passwordHint})" else ""
                    step("Two-step password$hint", secret, "Unlock") { mgr.submitPassword(it) }
                }
                TelegramAuthState.Step.WAIT_BOT_TOKEN ->
                    step("Bot token from @BotFather", secret, "Connect bot") { mgr.submitBotToken(it) }
                TelegramAuthState.Step.INITIALIZING -> {
                    val spinWrap = horizontal(activity).apply {
                        gravity = Gravity.CENTER
                        setPadding(0, dp(activity, 6), 0, dp(activity, 2))
                    }
                    spinWrap.addView(ProgressBar(activity).apply {
                        indeterminateTintList = ColorStateList.valueOf(p.accent)
                    }, LinearLayout.LayoutParams(dp(activity, 28), dp(activity, 28)))
                    box.addView(spinWrap)
                }
                else -> Unit
            }
        }

        container.addView(box, cardMargin(activity))
    }

    private fun addKeysSection(
        activity: Activity,
        container: LinearLayout,
        p: Palette,
        mgr: TelegramSessionManager,
        onRerender: Runnable
    ) {
        container.addView(sectionHeader(activity, p, "API keys"))
        val box = elevatedPanel(activity, p)
        if (mgr.hasCredentials() && !editingKeys) {
            box.setPadding(dp(activity, 13), dp(activity, 12), dp(activity, 13), dp(activity, 12))
            val row = horizontal(activity)
            val left = horizontal(activity)
            left.addView(iconBadge(activity, "key", p.tgBlueFg, p.tgBlueBg, p.tgBlueStroke, 36, 12))
            val texts = vertical(activity).apply { setPadding(dp(activity, 10), 0, dp(activity, 8), 0) }
            texts.addView(oneLine(label(activity, "Saved on this phone", 13, true, p.text)))
            texts.addView(oneLine(label(activity, "Encrypted locally", 11, false, p.muted)).apply {
                setPadding(0, dp(activity, 1), 0, 0)
            })
            left.addView(texts, weighted())
            row.addView(left, weighted())

            val btns = horizontal(activity)
            btns.addView(miniPill(activity, p, "Change", false) {
                editingKeys = true
                onRerender.run()
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 32)).apply {
                marginEnd = dp(activity, 6)
            })
            btns.addView(miniPill(activity, p, "Remove", true) {
                showConfirmSheet(
                    activity = activity,
                    p = p,
                    iconName = "alert",
                    danger = true,
                    title = "Remove saved API keys?",
                    body = "Deletes your local Telegram api_id and api_hash from this phone. You'll need to enter them again to sign back in.",
                    confirmText = "Remove keys"
                ) {
                    editingKeys = false
                    mgr.clearCredentials()
                    TelegramAddonBridge.removeFromAddonStore(activity)
                    onRerender.run()
                }
            }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 32)))
            row.addView(btns)
            box.addView(row)
        } else {
            val head = horizontal(activity).apply { setPadding(0, 0, 0, dp(activity, 8)) }
            head.addView(iconBadge(activity, "key", p.tgBlueFg, p.tgBlueBg, p.tgBlueStroke, 36, 12))
            val headTexts = vertical(activity).apply { setPadding(dp(activity, 10), 0, 0, 0) }
            headTexts.addView(label(activity, "Telegram API credentials", 13, true, p.text))
            headTexts.addView(label(
                activity,
                "Create them at my.telegram.org. Stored encrypted and never backed up.",
                11,
                false,
                p.muted
            ).apply { setPadding(0, dp(activity, 2), 0, 0) })
            head.addView(headTexts, weighted())
            box.addView(head)

            val id = styledField(
                activity,
                p,
                "API ID",
                if (mgr.getApiId() > 0) mgr.getApiId().toString() else "",
                InputType.TYPE_CLASS_NUMBER,
                p.insetFill
            )
            box.addView(id, rowMargin(activity))
            val hash = styledField(
                activity,
                p,
                "API hash",
                mgr.getApiHash(),
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD,
                p.insetFill
            )
            box.addView(hash, rowMargin(activity))

            val actions = horizontal(activity)
            val saveBtn = primaryPillButton(activity, p, "Save", null, false) {
                val error = mgr.saveCredentials(id.text.toString(), hash.text.toString())
                if (error != null) {
                    Toast.makeText(activity, error, Toast.LENGTH_LONG).show()
                } else {
                    editingKeys = false
                    onRerender.run()
                }
            }
            actions.addView(saveBtn, LinearLayout.LayoutParams(0, dp(activity, 40), 1f).apply {
                marginEnd = dp(activity, 8)
            })
            val getKeysBtn = secondaryPillButton(activity, p, "Get keys", null) {
                runCatching {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org")))
                }
            }
            actions.addView(getKeysBtn, LinearLayout.LayoutParams(0, dp(activity, 40), 1f).apply {
                if (mgr.hasCredentials()) marginEnd = dp(activity, 8)
            })
            if (mgr.hasCredentials()) {
                val cancelBtn = secondaryPillButton(activity, p, "Cancel", null) {
                    editingKeys = false
                    onRerender.run()
                }
                actions.addView(cancelBtn, LinearLayout.LayoutParams(0, dp(activity, 40), 0.9f))
            }
            box.addView(actions)
        }
        container.addView(box, cardMargin(activity))
    }

    private fun addChannelsSection(
        activity: Activity,
        container: LinearLayout,
        p: Palette,
        mgr: TelegramSessionManager,
        mode: TelegramMode
    ) {
        val allChannels = mgr.indexDb.getChannels(mode.id)
        val total = allChannels.size
        val enabledBadge = countPill(activity, p, "${allChannels.count { it.browseEnabled || it.autoMatchEnabled }} enabled")
        container.addView(sectionHeader(activity, p, "Channels ($total)", enabledBadge))

        if (total == 0) {
            val box = elevatedPanel(activity, p)
            box.addView(label(activity, if (mode == TelegramMode.BOT) {
                "No chats yet. Add your bot to a channel, or send it a video while the app is open."
            } else {
                "No channels yet. Sign in, then tap Sync now."
            }, 12, false, p.muted).apply { setLineSpacing(0f, 1.25f) })
            container.addView(box, cardMargin(activity))
            return
        }

        // Track current toggle states in memory so bulk updates and live badge count stay immediate
        val browseState = HashMap<Long, Boolean>(total)
        val sourceState = HashMap<Long, Boolean>(total)
        allChannels.forEach {
            browseState[it.chatId] = it.browseEnabled
            sourceState[it.chatId] = it.autoMatchEnabled
        }

        fun refreshEnabledBadge() {
            val enabled = allChannels.count {
                (browseState[it.chatId] == true) || (sourceState[it.chatId] == true)
            }
            enabledBadge.text = "$enabled enabled"
        }

        val searchBox = horizontal(activity).apply {
            background = roundedStroke(activity, p.insetFill, 14, p.line, 1)
            setPadding(dp(activity, 13), 0, dp(activity, 12), 0)
            minimumHeight = dp(activity, 42)
        }
        val searchIcon = ImageView(activity).apply {
            setImageDrawable(UiIcons.get("search", p.muted))
        }
        searchBox.addView(searchIcon, LinearLayout.LayoutParams(dp(activity, 16), dp(activity, 16)).apply {
            marginEnd = dp(activity, 9)
        })
        val search = EditText(activity).apply {
            hint = "Search channels"
            inputType = InputType.TYPE_CLASS_TEXT
            setText(settingsChannelQuery)
            setSingleLine(true)
            textSize = 13f
            setTextColor(p.text)
            setHintTextColor(withAlpha(p.muted, 185))
            background = null
            setPadding(0, dp(activity, 9), 0, dp(activity, 9))
        }
        searchBox.addView(search, LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f))
        container.addView(searchBox, rowMargin(activity))

        val bulk = horizontal(activity)
        val list = vertical(activity)

        fun matches(): List<TelegramChannel> {
            val query = settingsChannelQuery.trim().lowercase(Locale.US)
            return allChannels.filter {
                query.isEmpty() || it.title.lowercase(Locale.US).contains(query)
                    || it.username.lowercase(Locale.US).contains(query)
            }
        }

        fun fill() {
            list.removeAllViews()
            val found = matches()
            found.take(80).forEach { ch ->
                val browse = browseState[ch.chatId] ?: ch.browseEnabled
                val match = sourceState[ch.chatId] ?: ch.autoMatchEnabled
                list.addView(
                    channelCard(activity, p, mgr, ch, browse, match) { newBrowse, newMatch ->
                        browseState[ch.chatId] = newBrowse
                        sourceState[ch.chatId] = newMatch
                        refreshEnabledBadge()
                    },
                    cardMargin(activity)
                )
            }
            if (found.isEmpty()) {
                val emptyBox = elevatedPanel(activity, p)
                emptyBox.addView(label(activity, "No channels match \"$settingsChannelQuery\".", 12, false, p.muted).apply {
                    gravity = Gravity.CENTER
                    setPadding(0, dp(activity, 8), 0, dp(activity, 8))
                })
                list.addView(emptyBox, cardMargin(activity))
            }
            if (found.size > 80) {
                list.addView(note(activity, "Showing 80 of ${found.size}. Search to find the rest.", p.muted))
            }
        }

        fun setAll(on: Boolean) {
            val matched = matches()
            matched.forEach {
                browseState[it.chatId] = on
                sourceState[it.chatId] = on
                mgr.indexDb.setChannelToggles(it.chatId, on, on)
            }
            refreshEnabledBadge()
            fill()
            Toast.makeText(activity, if (on) "All channels turned on" else "All channels turned off", Toast.LENGTH_SHORT).show()
        }

        bulk.addView(bulkPill(activity, p, "Turn all on") { setAll(true) }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 34)
        ).apply { marginEnd = dp(activity, 8) })
        bulk.addView(bulkPill(activity, p, "Turn all off") { setAll(false) }, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(activity, 34)
        ))
        container.addView(bulk, LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ).apply { bottomMargin = dp(activity, 12) })

        search.addTextChangedListener(object : TextWatcher {
            override fun beforeTextChanged(s: CharSequence?, start: Int, count: Int, after: Int) = Unit
            override fun onTextChanged(s: CharSequence?, start: Int, before: Int, count: Int) = Unit
            override fun afterTextChanged(s: Editable?) {
                settingsChannelQuery = s?.toString().orEmpty()
                fill()
            }
        })
        fill()
        container.addView(list)
    }

    private fun channelCard(
        activity: Activity,
        p: Palette,
        mgr: TelegramSessionManager,
        channel: TelegramChannel,
        initialBrowse: Boolean,
        initialMatch: Boolean,
        onStateChange: (Boolean, Boolean) -> Unit
    ): View {
        val box = vertical(activity).apply {
            background = elevatedCardSurface(activity, p, 19)
            setPadding(dp(activity, 13), dp(activity, 13), dp(activity, 13), dp(activity, 13))
        }
        val top = horizontal(activity).apply { setPadding(0, 0, 0, dp(activity, 10)) }
        top.addView(channelAvatar(activity, p, channel.title))
        val texts = vertical(activity).apply { setPadding(dp(activity, 10), 0, 0, 0) }
        texts.addView(oneLine(label(activity, channel.title, 14, true, p.text)))
        texts.addView(oneLine(label(activity, "${channel.indexedCount} videos", 11, false, p.muted)).apply {
            setPadding(0, dp(activity, 1), 0, 0)
        })
        top.addView(texts, weighted())
        box.addView(top)

        val togglesBox = vertical(activity).apply {
            background = roundedStroke(activity, p.insetFill, 14, p.insetLine, 1)
            setPadding(dp(activity, 12), dp(activity, 2), dp(activity, 12), dp(activity, 2))
        }

        var browse = initialBrowse
        var match = initialMatch
        togglesBox.addView(pillSwitchRow(activity, p, "Show in Telegram tab", browse) { next ->
            browse = next
            mgr.indexDb.setChannelToggles(channel.chatId, browse, match)
            onStateChange(browse, match)
            Toast.makeText(activity, "${channel.title} · Telegram tab: ${if (next) "On" else "Off"}", Toast.LENGTH_SHORT).show()
        })

        val hair = View(activity).apply {
            setBackgroundColor(p.insetLine)
        }
        togglesBox.addView(hair, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 1)))

        togglesBox.addView(pillSwitchRow(activity, p, "Use as a video source", match) { next ->
            match = next
            mgr.indexDb.setChannelToggles(channel.chatId, browse, match)
            onStateChange(browse, match)
            Toast.makeText(activity, "${channel.title} · Video source: ${if (next) "On" else "Off"}", Toast.LENGTH_SHORT).show()
        })

        box.addView(togglesBox)
        return box
    }

    private fun addStorageSection(
        activity: Activity,
        container: LinearLayout,
        p: Palette,
        mgr: TelegramSessionManager,
        onRerender: Runnable
    ) {
        container.addView(sectionHeader(activity, p, "Storage"))
        val box = elevatedPanel(activity, p)
        val used = mgr.getCacheSizeBytes()
        val cap = mgr.getCacheCap()
        val usedLabel = if (used == 0L) "0 KB" else formatBytes(used).ifBlank { "0 KB" }

        val top = horizontal(activity).apply {
            gravity = Gravity.CENTER_VERTICAL
            setPadding(0, 0, 0, dp(activity, 10))
        }
        val usedRow = horizontal(activity).apply { gravity = Gravity.BOTTOM }
        usedRow.addView(label(activity, usedLabel, 22, true, p.text))
        usedRow.addView(label(activity, " used", 12, true, p.muted).apply {
            setPadding(dp(activity, 3), 0, 0, dp(activity, 2))
        })
        top.addView(usedRow, weighted())

        val limitPill = label(activity, "limit ${cap.label}", 11, true, p.tgBlueFg).apply {
            background = roundedStroke(activity, p.tgBlueBg, 999, p.tgBlueStroke, 1)
            setPadding(dp(activity, 10), dp(activity, 4), dp(activity, 10), dp(activity, 4))
            maxLines = 1
        }
        top.addView(limitPill)
        box.addView(top)

        val ratio = (used.toDouble() / cap.bytes.coerceAtLeast(1L)).toFloat().coerceIn(0f, 1f)
        val barTrack = FrameLayout(activity).apply {
            background = roundedStroke(activity, p.insetFill, 999, p.insetLine, 1)
            clipToOutline = true
        }
        val barFill = View(activity).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.LEFT_RIGHT,
                intArrayOf(p.accent, p.tgBlue)
            ).apply {
                cornerRadius = dp(activity, 999).toFloat()
            }
        }
        val fillPct = if (used > 0L) ratio.coerceAtLeast(0.03f) else 0f
        barTrack.addView(barFill, FrameLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT))
        barTrack.post {
            val totalW = (barTrack.width - dp(activity, 2)).coerceAtLeast(0)
            val targetW = (totalW * fillPct).toInt()
            barFill.layoutParams = FrameLayout.LayoutParams(targetW, ViewGroup.LayoutParams.MATCH_PARENT)
        }
        box.addView(barTrack, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 8)).apply {
            bottomMargin = dp(activity, 13)
        })

        val caps = horizontal(activity)
        val values = TelegramCacheCap.values()
        values.forEachIndexed { idx, preset ->
            val selected = preset == cap
            caps.addView(
                pillToggleButton(activity, p, preset.label, selected) {
                    mgr.setCacheCap(preset)
                    Toast.makeText(activity, "Video cache limit set to ${preset.label}", Toast.LENGTH_SHORT).show()
                    onRerender.run()
                },
                LinearLayout.LayoutParams(0, dp(activity, 36), 1f).apply {
                    if (idx < values.size - 1) marginEnd = dp(activity, 7)
                }
            )
        }
        box.addView(caps, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(activity, 11)
        })

        val noteTv = label(
            activity,
            "The limit is applied after playback, so one large video can exceed it while playing.",
            11,
            false,
            p.muted
        ).apply {
            setLineSpacing(0f, 1.25f)
            setPadding(0, 0, 0, dp(activity, 13))
        }
        box.addView(noteTv)

        val clearBtn = secondaryPillButton(activity, p, "Clear cached videos", "trash") {
            showConfirmSheet(
                activity = activity,
                p = p,
                iconName = "alert",
                danger = true,
                title = "Clear cached videos?",
                body = "Deletes all cached Telegram video files from this device. Your account, API keys, and channel settings stay intact.",
                confirmText = "Clear videos"
            ) {
                mgr.clearAllMediaCache {
                    activity.runOnUiThread {
                        if (!activity.isFinishing && !activity.isDestroyed) {
                            Toast.makeText(activity, "Cached Telegram videos cleared", Toast.LENGTH_SHORT).show()
                            onRerender.run()
                        }
                    }
                }
            }
        }
        box.addView(clearBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 42)))
        container.addView(box, cardMargin(activity))
    }

    private fun sync(activity: Activity, mgr: TelegramSessionManager, onRerender: Runnable) {
        if (syncingChannels) return
        syncingChannels = true
        onRerender.run()
        Toast.makeText(activity, "Syncing channels…", Toast.LENGTH_SHORT).show()
        mgr.syncDialogsAndIndexIfAllowed {
            activity.runOnUiThread {
                syncingChannels = false
                if (!activity.isFinishing && !activity.isDestroyed) onRerender.run()
            }
        }
    }

    // ==================== REDESIGNED SETTINGS HELPERS ====================

    private fun withAlpha(color: Int, alpha: Int): Int =
        Color.argb(alpha.coerceIn(0, 255), Color.red(color), Color.green(color), Color.blue(color))

    private fun blend(a: Int, b: Int, ratio: Float): Int {
        val r = (Color.red(a) + (Color.red(b) - Color.red(a)) * ratio).toInt().coerceIn(0, 255)
        val g = (Color.green(a) + (Color.green(b) - Color.green(a)) * ratio).toInt().coerceIn(0, 255)
        val bl = (Color.blue(a) + (Color.blue(b) - Color.blue(a)) * ratio).toInt().coerceIn(0, 255)
        return Color.rgb(r, g, bl)
    }

    private fun pressableBg(p: Palette, content: Drawable): Drawable =
        RippleDrawable(ColorStateList.valueOf(if (p.isDark) 0x33FFFFFF else 0x22000000), content, null)

    private fun roundedStroke(ctx: Context, fill: Int, radiusDp: Int, strokeColor: Int, strokeDp: Int) =
        GradientDrawable().apply {
            setColor(fill)
            cornerRadius = dp(ctx, radiusDp).toFloat()
            if (strokeDp > 0) setStroke(dp(ctx, strokeDp), strokeColor)
        }

    private fun elevatedCardSurface(ctx: Context, p: Palette, radiusDp: Int): Drawable {
        val top = if (p.isDark) blend(p.surface, Color.WHITE, 0.08f) else p.surface
        val bottom = if (p.isDark) blend(p.surface, Color.BLACK, 0.08f) else p.surface
        return GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(top, bottom)).apply {
            cornerRadius = dp(ctx, radiusDp).toFloat()
            setStroke(dp(ctx, 1), p.line)
        }
    }

    private fun heroCardSurface(ctx: Context, p: Palette): Drawable {
        val base = elevatedCardSurface(ctx, p, 22)
        val glow = GradientDrawable().apply {
            gradientType = GradientDrawable.RADIAL_GRADIENT
            setGradientCenter(0.88f, 0.06f)
            gradientRadius = dp(ctx, 195).toFloat()
            colors = intArrayOf(Color.argb(if (p.isDark) 48 else 26, 42, 171, 238), Color.TRANSPARENT)
            cornerRadius = dp(ctx, 22).toFloat()
        }
        return LayerDrawable(arrayOf(base, glow))
    }

    private fun heroPanel(ctx: Context, p: Palette): LinearLayout = vertical(ctx).apply {
        background = heroCardSurface(ctx, p)
        setPadding(dp(ctx, 15), dp(ctx, 15), dp(ctx, 15), dp(ctx, 15))
    }

    private fun elevatedPanel(ctx: Context, p: Palette): LinearLayout = vertical(ctx).apply {
        background = elevatedCardSurface(ctx, p, 22)
        setPadding(dp(ctx, 15), dp(ctx, 15), dp(ctx, 15), dp(ctx, 15))
    }

    private fun sectionHeader(ctx: Context, p: Palette, title: String, rightBadge: View? = null): View {
        val row = horizontal(ctx).apply {
            setPadding(dp(ctx, 4), dp(ctx, 10), dp(ctx, 4), dp(ctx, 8))
        }
        val titleTv = label(ctx, title.uppercase(Locale.US), 11, true, p.muted).apply {
            letterSpacing = 0.06f
        }
        row.addView(titleTv, weighted())
        if (rightBadge != null) row.addView(rightBadge)
        return row
    }

    private fun countPill(ctx: Context, p: Palette, text: String): TextView =
        label(ctx, text, 11, true, p.accentBadgeFg).apply {
            background = roundedStroke(ctx, p.accentBadgeBg, 999, p.accentBadgeStroke, 1)
            setPadding(dp(ctx, 9), dp(ctx, 3), dp(ctx, 9), dp(ctx, 3))
            maxLines = 1
        }

    private fun telegramAvatar(ctx: Context, p: Palette, name: String, live: Boolean): View {
        val box = FrameLayout(ctx).apply {
            clipChildren = false
            clipToPadding = false
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 48), dp(ctx, 48))
        }
        val tile = FrameLayout(ctx).apply {
            background = GradientDrawable(
                GradientDrawable.Orientation.TL_BR,
                intArrayOf(Color.parseColor("#2AABEE"), Color.parseColor("#1D7FB8"))
            ).apply {
                cornerRadius = dp(ctx, 15).toFloat()
                setStroke(dp(ctx, 1), Color.argb(72, 255, 255, 255))
            }
        }
        if (live) {
            val letter = name.trim().take(1).uppercase(Locale.US).ifEmpty { "T" }
            tile.addView(label(ctx, letter, 18, true, Color.WHITE).apply {
                gravity = Gravity.CENTER
            }, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        } else {
            val iv = ImageView(ctx).apply {
                setImageDrawable(UiIcons.get("cloud", Color.WHITE))
            }
            tile.addView(iv, FrameLayout.LayoutParams(dp(ctx, 22), dp(ctx, 22), Gravity.CENTER))
        }
        box.addView(tile, FrameLayout.LayoutParams(dp(ctx, 46), dp(ctx, 46), Gravity.TOP or Gravity.START))

        if (live) {
            val dot = View(ctx).apply {
                background = roundedStroke(ctx, p.successDot, 999, p.surface, 2)
            }
            box.addView(dot, FrameLayout.LayoutParams(dp(ctx, 13), dp(ctx, 13), Gravity.BOTTOM or Gravity.END))
        }
        return box
    }

    private fun channelAvatar(ctx: Context, p: Palette, title: String): View {
        val letter = title.trim().take(1).uppercase(Locale.US).ifEmpty { "?" }
        return label(ctx, letter, 15, true, p.text).apply {
            gravity = Gravity.CENTER
            background = roundedStroke(
                ctx,
                if (p.isDark) Color.argb(26, 255, 255, 255) else p.surface2,
                12,
                if (p.isDark) Color.argb(36, 255, 255, 255) else p.line,
                1
            )
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 38), dp(ctx, 38))
        }
    }

    private fun liveStatusPill(ctx: Context, p: Palette, text: String): View {
        val pill = horizontal(ctx).apply {
            background = roundedStroke(ctx, p.successBg, 999, p.successStroke, 1)
            setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 9), dp(ctx, 4))
        }
        val dot = View(ctx).apply { background = rounded(ctx, p.successFg, 999) }
        pill.addView(dot, LinearLayout.LayoutParams(dp(ctx, 6), dp(ctx, 6)).apply { marginEnd = dp(ctx, 5) })
        pill.addView(label(ctx, text, 11, true, p.successFg).apply { maxLines = 1 })
        return pill
    }

    private fun neutralStatusPill(ctx: Context, p: Palette, text: String): View =
        label(ctx, text, 11, true, p.muted).apply {
            background = roundedStroke(ctx, p.insetFill, 999, p.line, 1)
            setPadding(dp(ctx, 9), dp(ctx, 4), dp(ctx, 9), dp(ctx, 4))
            maxLines = 1
        }

    private fun iconBadge(
        ctx: Context,
        iconName: String,
        fg: Int,
        bg: Int,
        stroke: Int,
        sizeDp: Int,
        radiusDp: Int
    ): FrameLayout = FrameLayout(ctx).apply {
        background = roundedStroke(ctx, bg, radiusDp, stroke, 1)
        layoutParams = LinearLayout.LayoutParams(dp(ctx, sizeDp), dp(ctx, sizeDp))
        val iv = ImageView(ctx).apply { setImageDrawable(UiIcons.get(iconName, fg)) }
        addView(iv, FrameLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18), Gravity.CENTER))
    }

    private fun primaryPillButton(
        ctx: Context,
        p: Palette,
        text: String,
        iconName: String?,
        busy: Boolean,
        onClick: () -> Unit
    ): View {
        val btn = horizontal(ctx).apply {
            gravity = Gravity.CENTER
            isClickable = !busy
            isEnabled = !busy
            alpha = if (busy) 0.7f else 1f
            setPadding(dp(ctx, 14), 0, dp(ctx, 14), 0)
            val grad = GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(blend(p.accent, Color.WHITE, 0.14f), p.accent)
            ).apply { cornerRadius = dp(ctx, 999).toFloat() }
            background = pressableBg(p, grad)
            setOnClickListener { if (!busy) onClick() }
        }
        if (busy) {
            btn.addView(ProgressBar(ctx).apply {
                indeterminateTintList = ColorStateList.valueOf(p.onAccent)
            }, LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)).apply { marginEnd = dp(ctx, 6) })
        } else if (iconName != null) {
            btn.addView(ImageView(ctx).apply {
                setImageDrawable(UiIcons.get(iconName, p.onAccent))
            }, LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)).apply { marginEnd = dp(ctx, 6) })
        }
        btn.addView(oneLine(label(ctx, text, 13, true, p.onAccent)))
        return btn
    }

    private fun secondaryPillButton(
        ctx: Context,
        p: Palette,
        text: String,
        iconName: String?,
        onClick: () -> Unit
    ): View {
        val btn = horizontal(ctx).apply {
            gravity = Gravity.CENTER
            isClickable = true
            setPadding(dp(ctx, 14), 0, dp(ctx, 14), 0)
            val bg = roundedStroke(
                ctx,
                if (p.isDark) Color.argb(16, 255, 255, 255) else p.surface2,
                999,
                p.strongLine,
                1
            )
            background = pressableBg(p, bg)
            setOnClickListener { onClick() }
        }
        if (iconName != null) {
            btn.addView(ImageView(ctx).apply {
                setImageDrawable(UiIcons.get(iconName, p.text))
            }, LinearLayout.LayoutParams(dp(ctx, 15), dp(ctx, 15)).apply { marginEnd = dp(ctx, 6) })
        }
        btn.addView(oneLine(label(ctx, text, 13, true, p.text)))
        return btn
    }

    private fun dangerPillButton(
        ctx: Context,
        p: Palette,
        text: String,
        iconName: String?,
        onClick: () -> Unit
    ): View {
        val btn = horizontal(ctx).apply {
            gravity = Gravity.CENTER
            isClickable = true
            setPadding(dp(ctx, 14), 0, dp(ctx, 14), 0)
            background = pressableBg(p, roundedStroke(ctx, p.dangerBg, 999, p.dangerStroke, 1))
            setOnClickListener { onClick() }
        }
        if (iconName != null) {
            btn.addView(ImageView(ctx).apply {
                setImageDrawable(UiIcons.get(iconName, p.dangerFg))
            }, LinearLayout.LayoutParams(dp(ctx, 14), dp(ctx, 14)).apply { marginEnd = dp(ctx, 6) })
        }
        btn.addView(oneLine(label(ctx, text, 13, true, p.dangerFg)))
        return btn
    }

    private fun miniPill(
        ctx: Context,
        p: Palette,
        text: String,
        danger: Boolean,
        onClick: () -> Unit
    ): View = label(ctx, text, 12, true, if (danger) p.dangerFg else p.text).apply {
        gravity = Gravity.CENTER
        maxLines = 1
        setPadding(dp(ctx, 12), 0, dp(ctx, 12), 0)
        background = pressableBg(
            p,
            roundedStroke(
                ctx,
                if (danger) p.dangerBg else if (p.isDark) Color.argb(16, 255, 255, 255) else p.surface2,
                999,
                if (danger) p.dangerStroke else p.strongLine,
                1
            )
        )
        setOnClickListener { onClick() }
    }

    private fun bulkPill(ctx: Context, p: Palette, text: String, onClick: () -> Unit): View =
        label(ctx, text, 12, true, p.text).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            setPadding(dp(ctx, 14), 0, dp(ctx, 14), 0)
            background = pressableBg(
                p,
                roundedStroke(
                    ctx,
                    if (p.isDark) Color.argb(16, 255, 255, 255) else p.surface2,
                    999,
                    p.strongLine,
                    1
                )
            )
            setOnClickListener { onClick() }
        }

    private fun pillToggleButton(
        ctx: Context,
        p: Palette,
        text: String,
        active: Boolean,
        onClick: () -> Unit
    ): View {
        val bg: Drawable = if (active) {
            GradientDrawable(
                GradientDrawable.Orientation.TOP_BOTTOM,
                intArrayOf(blend(p.accent, Color.WHITE, 0.14f), p.accent)
            ).apply {
                cornerRadius = dp(ctx, 999).toFloat()
                setStroke(dp(ctx, 1), Color.argb(56, 255, 255, 255))
            }
        } else {
            roundedStroke(ctx, p.insetFill, 999, p.line, 1)
        }
        return label(ctx, text, 12, true, if (active) p.onAccent else p.muted).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            background = pressableBg(p, bg)
            setOnClickListener { onClick() }
        }
    }

    private fun styledField(
        ctx: Context,
        p: Palette,
        hint: String,
        value: String,
        inputType: Int,
        fill: Int
    ): EditText = EditText(ctx).apply {
        this.hint = hint
        this.inputType = inputType
        setText(value)
        setSingleLine(true)
        textSize = 13.5f
        setTextColor(p.text)
        setHintTextColor(withAlpha(p.muted, 185))
        background = roundedStroke(ctx, fill, 14, p.line, 1)
        setPadding(dp(ctx, 14), dp(ctx, 11), dp(ctx, 14), dp(ctx, 11))
    }

    private fun pillSwitchRow(
        ctx: Context,
        p: Palette,
        title: String,
        checked: Boolean,
        onChange: (Boolean) -> Unit
    ): View {
        val row = horizontal(ctx).apply {
            minimumHeight = dp(ctx, 42)
            setPadding(0, dp(ctx, 8), 0, dp(ctx, 8))
            isClickable = true
        }
        row.addView(label(ctx, title, 12, true, p.text), weighted())

        val track = FrameLayout(ctx).apply {
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 42), dp(ctx, 24))
        }
        val thumb = View(ctx)
        val thumbLp = FrameLayout.LayoutParams(dp(ctx, 18), dp(ctx, 18), Gravity.CENTER_VERTICAL or Gravity.START).apply {
            setMargins(dp(ctx, 2), 0, dp(ctx, 2), 0)
        }
        track.addView(thumb, thumbLp)

        fun applySwitchState(isOn: Boolean) {
            track.tag = isOn
            if (isOn) {
                track.background = GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(blend(p.accent, Color.WHITE, 0.14f), p.accent)
                ).apply {
                    cornerRadius = dp(ctx, 999).toFloat()
                    setStroke(dp(ctx, 1), Color.argb(56, 255, 255, 255))
                }
                thumb.background = rounded(ctx, Color.WHITE, 999)
            } else {
                val offFill = if (p.isDark) Color.argb(42, 255, 255, 255) else Color.argb(26, 0, 0, 0)
                val offStroke = if (p.isDark) Color.argb(42, 255, 255, 255) else Color.argb(36, 0, 0, 0)
                track.background = roundedStroke(ctx, offFill, 999, offStroke, 1)
                val offThumb = if (p.isDark) Color.parseColor("#D4D6E4") else Color.WHITE
                thumb.background = rounded(ctx, offThumb, 999)
            }
            val lp = thumb.layoutParams as FrameLayout.LayoutParams
            lp.gravity = Gravity.CENTER_VERTICAL or if (isOn) Gravity.END else Gravity.START
            thumb.layoutParams = lp
        }

        applySwitchState(checked)
        row.addView(track)
        row.setOnClickListener {
            val next = !java.lang.Boolean.TRUE.equals(track.tag)
            applySwitchState(next)
            onChange(next)
        }
        return row
    }

    private fun showConfirmSheet(
        activity: Activity,
        p: Palette,
        iconName: String,
        danger: Boolean,
        title: String,
        body: String,
        confirmText: String,
        onConfirm: () -> Unit
    ) {
        val dlg = Dialog(activity)
        dlg.requestWindowFeature(Window.FEATURE_NO_TITLE)

        val root = FrameLayout(activity).apply {
            setPadding(dp(activity, 14), 0, dp(activity, 14), dp(activity, 14))
        }
        val sheet = vertical(activity).apply {
            setPadding(dp(activity, 16), dp(activity, 12), dp(activity, 16), dp(activity, 16))
            val topCol = if (p.isDark) blend(p.surface, Color.WHITE, 0.06f) else p.surface
            val botCol = if (p.isDark) blend(p.surface, Color.BLACK, 0.14f) else p.surface
            background = GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, intArrayOf(topCol, botCol)).apply {
                cornerRadius = dp(activity, 26).toFloat()
                setStroke(dp(activity, 1), p.strongLine)
            }
        }

        val handle = View(activity).apply {
            background = rounded(activity, if (p.isDark) Color.argb(56, 255, 255, 255) else p.line, 999)
        }
        sheet.addView(handle, LinearLayout.LayoutParams(dp(activity, 36), dp(activity, 4)).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            bottomMargin = dp(activity, 14)
        })

        val head = horizontal(activity).apply {
            setPadding(0, 0, 0, dp(activity, 10))
        }
        val badge = iconBadge(
            activity,
            iconName,
            if (danger) p.dangerIcon else p.accentBadgeFg,
            if (danger) p.dangerBg else p.accentBadgeBg,
            if (danger) p.dangerStroke else p.accentBadgeStroke,
            38,
            13
        )
        head.addView(badge, LinearLayout.LayoutParams(dp(activity, 38), dp(activity, 38)).apply {
            marginEnd = dp(activity, 11)
        })
        head.addView(label(activity, title, 16, true, p.text), weighted())
        sheet.addView(head)

        val bodyTv = label(activity, body, 13, false, p.muted).apply {
            setLineSpacing(0f, 1.3f)
            setPadding(0, 0, 0, dp(activity, 16))
        }
        sheet.addView(bodyTv)

        val actions = horizontal(activity)
        val cancelBtn = secondaryPillButton(activity, p, "Cancel", null) { dlg.dismiss() }
        actions.addView(cancelBtn, LinearLayout.LayoutParams(0, dp(activity, 44), 1f).apply {
            marginEnd = dp(activity, 9)
        })

        val confirmBtn = horizontal(activity).apply {
            gravity = Gravity.CENTER
            isClickable = true
            setPadding(dp(activity, 14), 0, dp(activity, 14), 0)
            val grad = if (danger) {
                GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(Color.parseColor("#F87171"), Color.parseColor("#EF4444"))
                ).apply { cornerRadius = dp(activity, 999).toFloat() }
            } else {
                GradientDrawable(
                    GradientDrawable.Orientation.TOP_BOTTOM,
                    intArrayOf(blend(p.accent, Color.WHITE, 0.14f), p.accent)
                ).apply { cornerRadius = dp(activity, 999).toFloat() }
            }
            background = pressableBg(p, grad)
            setOnClickListener {
                dlg.dismiss()
                onConfirm()
            }
        }
        confirmBtn.addView(oneLine(label(activity, confirmText, 13, true, if (danger) Color.WHITE else p.onAccent)))
        actions.addView(confirmBtn, LinearLayout.LayoutParams(0, dp(activity, 44), 1f))
        sheet.addView(actions)

        root.addView(sheet, FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT,
            ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM
        ))
        dlg.setContentView(root)
        dlg.window?.let { w ->
            w.setBackgroundDrawable(ColorDrawable(Color.TRANSPARENT))
            w.setLayout(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT)
            w.setGravity(Gravity.BOTTOM)
            w.setDimAmount(0.62f)
        }
        dlg.show()
    }

    // ==================== DEDICATED TELEGRAM BROWSE TAB ====================

    private var typeFilter = "all"
    private var sortBy = "newest"
    private var openSeries: String? = null

    /** Steps out of a series, channel or search. False when the tab is already at its start. */
    @JvmStatic
    fun handleBack(): Boolean {
        when {
            openSeries != null -> openSeries = null
            selectedBrowseChatId != null -> selectedBrowseChatId = null
            lastBrowseQuery.isNotEmpty() -> lastBrowseQuery = ""
            else -> return false
        }
        return true
    }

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
        val p = Palette(bgColor, surfaceColor, surface2Color, textPrimary, textSecondary, accentColor)
        val mgr = TelegramSessionManager.getInstance(activity)
        TelegramSessionManager.ensureStartedIfConfigured(activity)
        val mode = mgr.getActiveMode()

        if (mode == TelegramMode.NONE || !mgr.hasCredentials()) {
            emptyState(activity, container, p, "Connect Telegram",
                "Sign in to watch videos from your channels here.", "Set up Telegram") { openSettingsCallback.run() }
            return
        }

        val series = openSeries
        if (series != null) {
            renderSeries(activity, container, p, mgr, mode, series, onRerender)
            return
        }

        val channels = mgr.indexDb.getChannels(mode.id).filter { it.browseEnabled }
        val chosen = channels.firstOrNull { it.chatId == selectedBrowseChatId }
        if (chosen == null) selectedBrowseChatId = null

        val search = field(activity, "Search Telegram videos", lastBrowseQuery,
            InputType.TYPE_CLASS_TEXT, p.surface, p.text, p.muted)
        search.imeOptions = EditorInfo.IME_ACTION_SEARCH
        search.setOnEditorActionListener { _, _, _ ->
            lastBrowseQuery = search.text.toString().trim()
            onRerender.run()
            true
        }
        container.addView(search, rowMargin(activity))

        val filters = horizontal(activity)
        if (lastBrowseQuery.isNotEmpty()) {
            filters.addView(chip(activity, p, "✕ Clear search", false) {
                lastBrowseQuery = ""
                onRerender.run()
            }, chipLp(activity))
        }
        listOf("all" to "All", "movies" to "Movies", "series" to "Series").forEach { (id, title) ->
            filters.addView(chip(activity, p, title, typeFilter == id) {
                typeFilter = id
                onRerender.run()
            }, chipLp(activity))
        }
        val sorts = listOf("newest" to "Newest", "size" to "Largest", "quality" to "Best quality")
        val sortTitle = sorts.first { it.first == sortBy }.second
        filters.addView(chip(activity, p, "Sort: $sortTitle ▾", sortBy != "newest") {
            choose(activity, "Sort by", sorts.map { it.second }) {
                sortBy = sorts[it].first
                onRerender.run()
            }
        }, chipLp(activity))
        if (channels.size > 1) {
            filters.addView(chip(activity, p, "${chosen?.title ?: "All channels"} ▾", chosen != null) {
                choose(activity, "Channel", listOf("All channels") + channels.map { it.title }) {
                    selectedBrowseChatId = if (it == 0) null else channels[it - 1].chatId
                    onRerender.run()
                }
            }, chipLp(activity))
        }
        container.addView(scrolling(activity, filters), rowMargin(activity))

        var items = mgr.indexDb.browseMedia(mode.id, selectedBrowseChatId, lastBrowseQuery, limit = 500)
        items = when (typeFilter) {
            "movies" -> items.filter { !it.isEpisode }
            "series" -> items.filter { it.isEpisode }
            else -> items
        }
        items = when (sortBy) {
            "size" -> items.sortedByDescending { it.sizeBytes }
            "quality" -> items.sortedByDescending { qualityRank(it.quality) }
            else -> items
        }

        if (items.isEmpty()) {
            val filtered = lastBrowseQuery.isNotEmpty() || typeFilter != "all" || chosen != null
            if (filtered) {
                emptyState(activity, container, p, "Nothing found", "Try another search or filter.", "Show everything") {
                    lastBrowseQuery = ""
                    typeFilter = "all"
                    selectedBrowseChatId = null
                    onRerender.run()
                }
            } else {
                emptyState(activity, container, p, "No videos yet", if (mode == TelegramMode.BOT) {
                    "Send your bot a video while the app is open."
                } else {
                    "Sync your channels in Telegram settings."
                }, "Telegram settings") { openSettingsCallback.run() }
            }
            return
        }

        val overview = lastBrowseQuery.isEmpty() && chosen == null && sortBy == "newest"
        if (overview) {
            addShelf(activity, container, p, mgr, "Recently added", group(items), null, onRerender)
            channels.take(12).forEach { channel ->
                val own = items.filter { it.chatId == channel.chatId }
                if (own.isNotEmpty() && channels.size > 1) {
                    addShelf(activity, container, p, mgr, channel.title, group(own), channel.chatId, onRerender)
                }
            }
        } else {
            addGrid(activity, container, p, mgr, group(items), onRerender)
        }
    }

    private fun qualityRank(quality: String): Int = when (quality) {
        "4K" -> 4
        "1080p" -> 3
        "720p" -> 2
        "480p" -> 1
        else -> 0
    }

    private fun seriesKey(item: TelegramMediaItem) = item.displayTitle.lowercase(Locale.US)

    /** Episodes of one series become a single entry; movies stay on their own. */
    private fun group(items: List<TelegramMediaItem>): List<List<TelegramMediaItem>> {
        val groups = LinkedHashMap<String, MutableList<TelegramMediaItem>>()
        items.forEach {
            val key = if (it.isEpisode) "s:" + seriesKey(it) else "m:${it.chatId}:${it.messageId}"
            groups.getOrPut(key) { ArrayList() }.add(it)
        }
        return groups.values.toList()
    }

    private fun addShelf(
        activity: Activity,
        container: LinearLayout,
        p: Palette,
        mgr: TelegramSessionManager,
        title: String,
        groups: List<List<TelegramMediaItem>>,
        chatId: Long?,
        onRerender: Runnable
    ) {
        val header = horizontal(activity)
        header.addView(oneLine(label(activity, title, 16, true, p.text)), weighted())
        if (chatId != null) {
            header.addView(label(activity, "See all ›", 12, true, p.accent))
            header.setOnClickListener {
                selectedBrowseChatId = chatId
                onRerender.run()
            }
        }
        header.setPadding(0, dp(activity, 6), 0, dp(activity, 8))
        container.addView(header)
        val row = horizontal(activity).apply { gravity = Gravity.TOP }
        val width = dp(activity, 172)
        groups.take(15).forEach {
            row.addView(videoCard(activity, p, mgr, it, width, onRerender),
                LinearLayout.LayoutParams(width, ViewGroup.LayoutParams.WRAP_CONTENT).apply { marginEnd = dp(activity, 10) })
        }
        container.addView(scrolling(activity, row), cardMargin(activity))
    }

    private fun addGrid(
        activity: Activity,
        container: LinearLayout,
        p: Palette,
        mgr: TelegramSessionManager,
        groups: List<List<TelegramMediaItem>>,
        onRerender: Runnable
    ) {
        val width = (activity.resources.displayMetrics.widthPixels - dp(activity, 42)) / 2
        val grid = vertical(activity)
        var shown = 0
        lateinit var more: TextView
        fun showMore() {
            val next = groups.drop(shown).take(30)
            next.chunked(2).forEach { pair ->
                val row = horizontal(activity).apply { gravity = Gravity.TOP }
                pair.forEachIndexed { index, entry ->
                    row.addView(videoCard(activity, p, mgr, entry, width, onRerender),
                        LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)
                            .apply { if (index == 0) marginEnd = dp(activity, 10) })
                }
                if (pair.size == 1) row.addView(View(activity), LinearLayout.LayoutParams(0, 1, 1f))
                grid.addView(row, cardMargin(activity))
            }
            shown += next.size
            more.visibility = if (shown < groups.size) View.VISIBLE else View.GONE
        }
        more = chip(activity, p, "Show more", false) { showMore() }
        container.addView(grid)
        container.addView(more, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 40)))
        showMore()
    }

    private fun videoCard(
        activity: Activity,
        p: Palette,
        mgr: TelegramSessionManager,
        entry: List<TelegramMediaItem>,
        width: Int,
        onRerender: Runnable
    ): View {
        val item = entry.first()
        val isSeries = item.isEpisode
        val card = vertical(activity)
        val badge = if (isSeries) "${entry.size} ep" else item.quality
        card.addView(thumbnail(activity, p, mgr, item, badge), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, width * 9 / 16))
        val under = horizontal(activity).apply { gravity = Gravity.TOP }
        val texts = vertical(activity).apply { setPadding(0, dp(activity, 6), 0, 0) }
        texts.addView(label(activity, item.displayTitle, 13, true, p.text).apply {
            maxLines = 2
            ellipsize = TextUtils.TruncateAt.END
        })
        val meta = if (isSeries) {
            val seasons = entry.map { it.season }.distinct().size
            "Series · $seasons ${if (seasons == 1) "season" else "seasons"}"
        } else {
            listOf(if (item.year > 0) item.year.toString() else "", formatBytes(item.sizeBytes))
                .filter { it.isNotBlank() }.joinToString(" · ")
        }
        texts.addView(oneLine(label(activity, meta, 11, false, p.muted)))
        under.addView(texts, weighted())
        if (!isSeries) under.addView(moreButton(activity, p, mgr, item))
        card.addView(under)
        card.setOnClickListener {
            if (isSeries) {
                openSeries = seriesKey(item)
                onRerender.run()
            } else {
                launchTelegramPlayer(activity, item)
            }
        }
        if (!isSeries) card.setOnLongClickListener {
            showVideoMenu(activity, mgr, item)
            true
        }
        return card
    }

    private fun renderSeries(
        activity: Activity,
        container: LinearLayout,
        p: Palette,
        mgr: TelegramSessionManager,
        mode: TelegramMode,
        key: String,
        onRerender: Runnable
    ) {
        val episodes = mgr.indexDb.browseMedia(mode.id, selectedBrowseChatId, "", limit = 500)
            .filter { it.isEpisode && seriesKey(it) == key }
            .sortedWith(compareBy<TelegramMediaItem>({ it.season }, { it.episode }))
        val header = horizontal(activity)
        header.addView(chip(activity, p, "‹ Back", false) {
            openSeries = null
            onRerender.run()
        }, chipLp(activity))
        header.addView(oneLine(label(activity, episodes.firstOrNull()?.displayTitle ?: "Series", 17, true, p.text)), weighted())
        container.addView(header, cardMargin(activity))
        if (episodes.isEmpty()) {
            container.addView(note(activity, "No episodes left in this series.", p.muted))
            return
        }
        var season = -1
        episodes.forEach { item ->
            if (item.season != season) {
                season = item.season
                container.addView(heading(activity, p, "Season $season"))
            }
            val row = panel(activity, p).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(dp(activity, 8), dp(activity, 8), dp(activity, 4), dp(activity, 8))
            }
            row.addView(thumbnail(activity, p, mgr, item, item.quality),
                LinearLayout.LayoutParams(dp(activity, 112), dp(activity, 63)))
            val texts = vertical(activity).apply { setPadding(dp(activity, 10), 0, 0, 0) }
            texts.addView(label(activity, "Episode ${item.episode}", 14, true, p.text))
            texts.addView(oneLine(label(activity, listOf(formatBytes(item.sizeBytes), item.chatTitle)
                .filter { it.isNotBlank() }.joinToString(" · "), 11, false, p.muted)))
            row.addView(texts, weighted())
            row.addView(moreButton(activity, p, mgr, item))
            row.setOnClickListener { launchTelegramPlayer(activity, item) }
            container.addView(row, cardMargin(activity))
        }
    }

    private fun thumbnail(
        activity: Activity,
        p: Palette,
        mgr: TelegramSessionManager,
        item: TelegramMediaItem,
        badge: String
    ): View {
        val box = FrameLayout(activity).apply {
            background = rounded(activity, p.surface2, 12)
            clipToOutline = true
        }
        box.addView(label(activity, "▶", 20, false, p.muted).apply { gravity = Gravity.CENTER },
            FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        val image = ImageView(activity).apply { scaleType = ImageView.ScaleType.CENTER_CROP }
        box.addView(image, FrameLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT))
        if (item.thumbnailFileId > 0) {
            mgr.downloadThumbnail(item.thumbnailFileId) { file: File ->
                runCatching { BitmapFactory.decodeFile(file.absolutePath) }.getOrNull()?.let(image::setImageBitmap)
            }
        }
        fun corner(value: String, gravity: Int) {
            if (value.isBlank()) return
            val tag = label(activity, value, 10, true, Color.WHITE).apply {
                background = rounded(activity, Color.argb(190, 0, 0, 0), 6)
                setPadding(dp(activity, 6), dp(activity, 2), dp(activity, 6), dp(activity, 2))
            }
            box.addView(tag, FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, gravity
            ).apply { setMargins(dp(activity, 6), dp(activity, 6), dp(activity, 6), dp(activity, 6)) })
        }
        corner(badge, Gravity.TOP or Gravity.START)
        corner(formatDuration(item.durationSec), Gravity.BOTTOM or Gravity.END)
        return box
    }

    private fun moreButton(
        activity: Activity,
        p: Palette,
        mgr: TelegramSessionManager,
        item: TelegramMediaItem
    ): View = label(activity, "⋮", 20, true, p.muted).apply {
        gravity = Gravity.CENTER
        contentDescription = "More actions"
        minWidth = dp(activity, 36)
        minHeight = dp(activity, 40)
        setOnClickListener { showVideoMenu(activity, mgr, item) }
    }

    private fun showVideoMenu(activity: Activity, mgr: TelegramSessionManager, item: TelegramMediaItem) {
        choose(activity, item.displayTitle, listOf("Play", "Download to phone", "Details")) { which ->
            when (which) {
                0 -> launchTelegramPlayer(activity, item)
                1 -> {
                    Toast.makeText(activity, "Downloading to Downloads/TubeStream…", Toast.LENGTH_SHORT).show()
                    mgr.exportMediaToDownloads(item.chatId, item.messageId) { status ->
                        Toast.makeText(activity, status, Toast.LENGTH_LONG).show()
                    }
                }
                else -> {
                    val details = listOf(
                        "File" to item.fileName,
                        "Channel" to item.chatTitle,
                        "Size" to formatBytes(item.sizeBytes),
                        "Length" to formatDuration(item.durationSec),
                        "Resolution" to if (item.width > 0) "${item.width} × ${item.height}" else "",
                        "Tags" to item.tags,
                        "Posted" to if (item.postedAtSec > 0) {
                            java.text.DateFormat.getDateInstance().format(java.util.Date(item.postedAtSec * 1000))
                        } else "",
                        "Caption" to item.caption
                    ).filter { it.second.isNotBlank() }.joinToString("\n\n") { "${it.first}: ${it.second}" }
                    AlertDialog.Builder(activity)
                        .setTitle(item.displayTitle)
                        .setMessage(details)
                        .setPositiveButton("Close", null)
                        .show()
                }
            }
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

    private fun vertical(ctx: Context) = LinearLayout(ctx).apply { orientation = LinearLayout.VERTICAL }

    private fun horizontal(ctx: Context) = LinearLayout(ctx).apply {
        orientation = LinearLayout.HORIZONTAL
        gravity = Gravity.CENTER_VERTICAL
    }

    private fun weighted() = LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f)

    private fun rounded(ctx: Context, color: Int, radius: Int) = GradientDrawable().apply {
        setColor(color)
        cornerRadius = dp(ctx, radius).toFloat()
    }

    private fun panel(ctx: Context, p: Palette): LinearLayout = vertical(ctx).apply {
        background = rounded(ctx, p.surface, 16).apply { setStroke(dp(ctx, 1), p.line) }
        setPadding(dp(ctx, 14), dp(ctx, 12), dp(ctx, 14), dp(ctx, 12))
    }

    private fun label(ctx: Context, text: String, sp: Int, bold: Boolean, color: Int): TextView = TextView(ctx).apply {
        this.text = text
        textSize = sp.toFloat()
        setTextColor(color)
        if (bold) typeface = Typeface.DEFAULT_BOLD
    }

    private fun oneLine(view: TextView) = view.apply {
        maxLines = 1
        ellipsize = TextUtils.TruncateAt.END
    }

    private fun note(ctx: Context, text: String, color: Int) = label(ctx, text, 12, false, color).apply {
        setPadding(0, dp(ctx, 8), 0, dp(ctx, 8))
    }

    private fun heading(ctx: Context, p: Palette, text: String) = label(ctx, text, 14, true, p.text).apply {
        setPadding(dp(ctx, 4), dp(ctx, 6), 0, dp(ctx, 8))
    }

    private fun chip(ctx: Context, p: Palette, title: String, selected: Boolean, onClick: () -> Unit): TextView =
        label(ctx, title, 12, true, if (selected) p.onAccent else p.text).apply {
            gravity = Gravity.CENTER
            maxLines = 1
            ellipsize = TextUtils.TruncateAt.END
            maxWidth = dp(ctx, 220)
            minHeight = dp(ctx, 34)
            background = rounded(ctx, if (selected) p.accent else p.surface2, 18)
            setPadding(dp(ctx, 14), dp(ctx, 6), dp(ctx, 14), dp(ctx, 6))
            setOnClickListener { onClick() }
        }

    private fun chipLp(ctx: Context) = LinearLayout.LayoutParams(
        ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
    ).apply { marginEnd = dp(ctx, 8) }

    private fun scrolling(ctx: Context, row: LinearLayout) = HorizontalScrollView(ctx).apply {
        isHorizontalScrollBarEnabled = false
        addView(row)
    }

    private fun avatar(ctx: Context, p: Palette, name: String): View =
        label(ctx, name.trim().take(1).uppercase(Locale.US).ifEmpty { "?" }, 16, true, p.text).apply {
            gravity = Gravity.CENTER
            background = rounded(ctx, p.surface2, 21)
            layoutParams = LinearLayout.LayoutParams(dp(ctx, 42), dp(ctx, 42))
        }


    private fun emptyState(
        activity: Activity,
        container: LinearLayout,
        p: Palette,
        title: String,
        message: String,
        action: String,
        onClick: () -> Unit
    ) {
        val box = vertical(activity).apply {
            gravity = Gravity.CENTER_HORIZONTAL
            setPadding(dp(activity, 24), dp(activity, 48), dp(activity, 24), dp(activity, 24))
        }
        box.addView(label(activity, title, 18, true, p.text).apply { gravity = Gravity.CENTER })
        box.addView(label(activity, message, 13, false, p.muted).apply {
            gravity = Gravity.CENTER
            setPadding(0, dp(activity, 8), 0, dp(activity, 16))
        })
        box.addView(chip(activity, p, action, true, onClick), LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT))
        container.addView(box)
    }

    private fun choose(activity: Activity, title: String, options: List<String>, onPick: (Int) -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setItems(options.toTypedArray()) { _, which -> onPick(which) }
            .show()
    }


    private fun field(
        ctx: Context,
        hint: String,
        value: String,
        inputType: Int,
        bg: Int,
        fg: Int,
        muted: Int
    ): EditText = EditText(ctx).apply {
        this.hint = hint
        this.inputType = inputType
        setText(value)
        setSingleLine(true)
        textSize = 14f
        setTextColor(fg)
        setHintTextColor(muted)
        background = rounded(ctx, bg, 14)
        setPadding(dp(ctx, 14), dp(ctx, 11), dp(ctx, 14), dp(ctx, 11))
    }

    private fun cardMargin(ctx: Context): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(ctx, 10)
        }

    private fun rowMargin(ctx: Context): LinearLayout.LayoutParams =
        LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
            bottomMargin = dp(ctx, 8)
        }

    private fun formatDuration(seconds: Int): String {
        if (seconds <= 0) return ""
        val h = seconds / 3600
        val m = (seconds % 3600) / 60
        return if (h > 0) "${h}h ${m}m" else "${m}m"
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
