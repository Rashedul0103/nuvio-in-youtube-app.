package app.tubestream.extension.telegram

import android.app.Activity
import android.widget.Switch
import android.widget.ProgressBar
import android.widget.FrameLayout
import android.view.inputmethod.EditorInfo
import android.text.TextWatcher
import android.text.Editable
import android.net.Uri
import android.content.res.ColorStateList
import android.app.AlertDialog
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

    private var settingsWatcher: TelegramSessionManager.StateListener? = null
    private var settingsChannelQuery = ""
    private var editingKeys = false

    private class Palette(
        val surface: Int,
        val surface2: Int,
        val text: Int,
        val muted: Int,
        val accent: Int
    ) {
        val onAccent: Int =
            if (0.299 * Color.red(accent) + 0.587 * Color.green(accent) + 0.114 * Color.blue(accent) > 150) {
                Color.parseColor("#0A0A0C")
            } else Color.WHITE
        val line: Int = Color.argb(28, Color.red(text), Color.green(text), Color.blue(text))
    }

    private val green = Color.parseColor("#22C55E")
    private val red = Color.parseColor("#EF4444")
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
        val p = Palette(surfaceColor, surface2Color, textPrimary, textSecondary, accentColor)
        val mgr = TelegramSessionManager.getInstance(activity)
        TelegramSessionManager.ensureStartedIfConfigured(activity)
        val state = mgr.state
        val mode = if (state.mode != TelegramMode.NONE) state.mode else mgr.getActiveMode()

        addStatusCard(activity, container, p, mgr, state, mode, onRerender)
        addKeysSection(activity, container, p, mgr, onRerender)
        if (mgr.hasCredentials() && !state.isReady) {
            addSignInSection(activity, container, p, mgr, state, mode, onRerender)
        }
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

    private fun addStatusCard(
        activity: Activity,
        container: LinearLayout,
        p: Palette,
        mgr: TelegramSessionManager,
        state: TelegramAuthState,
        mode: TelegramMode,
        onRerender: Runnable
    ) {
        val box = panel(activity, p)
        val top = horizontal(activity)
        val name = if (state.isReady) state.displayName.ifBlank { mode.label } else "Telegram"
        top.addView(avatar(activity, p, name))
        val texts = vertical(activity).apply { setPadding(dp(activity, 12), 0, 0, 0) }
        texts.addView(label(activity, name, 16, true, p.text))
        val status = when {
            state.isReady -> "Connected · ${mode.label}" + if (state.username.isNotBlank()) " · @${state.username}" else ""
            state.statusMessage.isNotBlank() -> state.statusMessage
            else -> "Not connected"
        }
        texts.addView(label(activity, status, 12, false, if (state.isReady) green else p.muted))
        top.addView(texts, weighted())
        box.addView(top)
        if (state.errorMessage.isNotBlank()) {
            box.addView(note(activity, state.errorMessage, red))
        }
        if (state.isReady) {
            val actions = horizontal(activity).apply { setPadding(0, dp(activity, 8), 0, 0) }
            if (mode == TelegramMode.ACCOUNT) {
                actions.addView(chip(activity, p, "Sync now", true) { sync(activity, mgr, onRerender) }, chipLp(activity))
            }
            val other = if (mode == TelegramMode.ACCOUNT) TelegramMode.BOT else TelegramMode.ACCOUNT
            actions.addView(chip(activity, p, "Use ${other.label}", false) {
                confirm(activity, "Switch to ${other.label}?", "You may need to sign in again.", "Switch") {
                    mgr.startMode(other)
                    onRerender.run()
                }
            }, chipLp(activity))
            actions.addView(chip(activity, p, "Sign out", false) {
                confirm(activity, "Sign out of Telegram?", "The session and its video list are removed from this phone.", "Sign out") {
                    mgr.logoutAndWipe(clearApiCredentials = false)
                    TelegramAddonBridge.removeFromAddonStore(activity)
                    onRerender.run()
                }
            }, chipLp(activity))
            box.addView(scrolling(activity, actions))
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
        container.addView(heading(activity, p, "API keys"))
        val box = panel(activity, p)
        if (mgr.hasCredentials() && !editingKeys) {
            val row = horizontal(activity)
            row.addView(label(activity, "Saved on this phone", 14, false, p.text), weighted())
            row.addView(chip(activity, p, "Change", false) {
                editingKeys = true
                onRerender.run()
            }, chipLp(activity))
            row.addView(chip(activity, p, "Remove", false) {
                confirm(activity, "Remove API keys?", "This also signs you out of Telegram.", "Remove") {
                    mgr.clearCredentials()
                    TelegramAddonBridge.removeFromAddonStore(activity)
                    onRerender.run()
                }
            })
            box.addView(row)
        } else {
            box.addView(note(activity, "Create them at my.telegram.org. They are stored encrypted and never backed up.", p.muted))
            val id = field(activity, "API ID", if (mgr.getApiId() > 0) mgr.getApiId().toString() else "",
                InputType.TYPE_CLASS_NUMBER, p.surface2, p.text, p.muted)
            box.addView(id, rowMargin(activity))
            val hash = field(activity, "API hash", mgr.getApiHash(),
                InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD, p.surface2, p.text, p.muted)
            box.addView(hash, rowMargin(activity))
            val actions = horizontal(activity)
            actions.addView(chip(activity, p, "Save", true) {
                val error = mgr.saveCredentials(id.text.toString(), hash.text.toString())
                if (error != null) {
                    Toast.makeText(activity, error, Toast.LENGTH_LONG).show()
                } else {
                    editingKeys = false
                    onRerender.run()
                }
            }, chipLp(activity))
            actions.addView(chip(activity, p, "Get keys", false) {
                runCatching {
                    activity.startActivity(Intent(Intent.ACTION_VIEW, Uri.parse("https://my.telegram.org")))
                }
            }, chipLp(activity))
            if (mgr.hasCredentials()) {
                actions.addView(chip(activity, p, "Cancel", false) {
                    editingKeys = false
                    onRerender.run()
                })
            }
            box.addView(actions)
        }
        container.addView(box, cardMargin(activity))
    }

    private fun addSignInSection(
        activity: Activity,
        container: LinearLayout,
        p: Palette,
        mgr: TelegramSessionManager,
        state: TelegramAuthState,
        mode: TelegramMode,
        onRerender: Runnable
    ) {
        container.addView(heading(activity, p, "Sign in"))
        val box = panel(activity, p)
        val modes = horizontal(activity)
        listOf(TelegramMode.ACCOUNT, TelegramMode.BOT).forEach { option ->
            modes.addView(chip(activity, p, option.label, mode == option) {
                mgr.startMode(option)
                onRerender.run()
            }, LinearLayout.LayoutParams(0, dp(activity, 36), 1f).apply { marginEnd = dp(activity, 8) })
        }
        box.addView(modes)
        box.addView(note(activity, when (mode) {
            TelegramMode.BOT -> "A bot only sees videos that arrive while it is connected, not older ones."
            TelegramMode.ACCOUNT -> "Gives this app your whole account. CloudStream extensions run in the same app, so use a spare account."
            else -> "Choose how to connect."
        }, if (mode == TelegramMode.NONE) p.muted else amber))

        fun step(hint: String, type: Int, action: String, submit: (String) -> Unit) {
            val input = field(activity, hint, "", type, p.surface2, p.text, p.muted)
            box.addView(input, rowMargin(activity))
            box.addView(chip(activity, p, action, true) { submit(input.text.toString()) },
                LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 40)))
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
            TelegramAuthState.Step.INITIALIZING ->
                box.addView(ProgressBar(activity).apply { indeterminateTintList = ColorStateList.valueOf(p.accent) },
                    LinearLayout.LayoutParams(dp(activity, 28), dp(activity, 28)).apply { gravity = Gravity.CENTER_HORIZONTAL })
            else -> Unit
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
        val total = mgr.indexDb.getChannels(mode.id).size
        container.addView(heading(activity, p, "Channels ($total)"))
        if (total == 0) {
            val box = panel(activity, p)
            box.addView(label(activity, if (mode == TelegramMode.BOT) {
                "No chats yet. Add your bot to a channel, or send it a video while the app is open."
            } else {
                "No channels yet. Sign in, then tap Sync now."
            }, 12, false, p.muted))
            container.addView(box, cardMargin(activity))
            return
        }
        val search = field(activity, "Search channels", settingsChannelQuery,
            InputType.TYPE_CLASS_TEXT, p.surface, p.text, p.muted)
        container.addView(search, rowMargin(activity))
        val bulk = horizontal(activity)
        val list = vertical(activity)

        fun matches(): List<TelegramChannel> {
            val query = settingsChannelQuery.trim().lowercase(Locale.US)
            return mgr.indexDb.getChannels(mode.id).filter {
                query.isEmpty() || it.title.lowercase(Locale.US).contains(query)
                    || it.username.lowercase(Locale.US).contains(query)
            }
        }

        fun fill() {
            list.removeAllViews()
            val found = matches()
            found.take(80).forEach { list.addView(channelCard(activity, p, mgr, it), cardMargin(activity)) }
            if (found.isEmpty()) list.addView(note(activity, "No channel matches.", p.muted))
            if (found.size > 80) list.addView(note(activity, "Showing 80 of ${found.size}. Search to find the rest.", p.muted))
        }

        fun setAll(on: Boolean) {
            matches().forEach { mgr.indexDb.setChannelToggles(it.chatId, on, on) }
            fill()
        }
        bulk.addView(chip(activity, p, "Turn all on", false) { setAll(true) }, chipLp(activity))
        bulk.addView(chip(activity, p, "Turn all off", false) { setAll(false) })
        container.addView(bulk, rowMargin(activity))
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
        channel: TelegramChannel
    ): View {
        val box = panel(activity, p)
        val top = horizontal(activity)
        top.addView(avatar(activity, p, channel.title))
        val texts = vertical(activity).apply { setPadding(dp(activity, 12), 0, 0, 0) }
        texts.addView(oneLine(label(activity, channel.title, 14, true, p.text)))
        texts.addView(label(activity, "${channel.indexedCount} videos", 11, false, p.muted))
        top.addView(texts, weighted())
        box.addView(top)
        var browse = channel.browseEnabled
        var match = channel.autoMatchEnabled
        box.addView(switchRow(activity, p, "Show in Telegram tab", browse) {
            browse = it
            mgr.indexDb.setChannelToggles(channel.chatId, browse, match)
        })
        box.addView(switchRow(activity, p, "Use as a video source", match) {
            match = it
            mgr.indexDb.setChannelToggles(channel.chatId, browse, match)
        })
        return box
    }

    private fun addStorageSection(
        activity: Activity,
        container: LinearLayout,
        p: Palette,
        mgr: TelegramSessionManager,
        onRerender: Runnable
    ) {
        container.addView(heading(activity, p, "Storage"))
        val box = panel(activity, p)
        val used = mgr.getCacheSizeBytes()
        val cap = mgr.getCacheCap()
        box.addView(label(activity, "${formatBytes(used).ifBlank { "0 MB" }} used · limit ${cap.label}", 14, false, p.text))
        box.addView(ProgressBar(activity, null, android.R.attr.progressBarStyleHorizontal).apply {
            max = 1000
            progress = (used.toDouble() / cap.bytes * 1000).toInt().coerceIn(0, 1000)
            progressTintList = ColorStateList.valueOf(p.accent)
        }, rowMargin(activity))
        val caps = horizontal(activity)
        TelegramCacheCap.values().forEach { preset ->
            caps.addView(chip(activity, p, preset.label, preset == cap) {
                mgr.setCacheCap(preset)
                onRerender.run()
            }, LinearLayout.LayoutParams(0, dp(activity, 36), 1f).apply { marginEnd = dp(activity, 8) })
        }
        box.addView(caps)
        box.addView(note(activity, "The limit is applied after playback, so one large video can exceed it while playing.", p.muted))
        box.addView(chip(activity, p, "Clear cached videos", false) {
            confirm(activity, "Clear cached videos?", "They will download again when you play them.", "Clear") {
                mgr.clearAllMediaCache { onRerender.run() }
            }
        }, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(activity, 40)))
        container.addView(box, cardMargin(activity))
    }

    private fun sync(activity: Activity, mgr: TelegramSessionManager, onRerender: Runnable) {
        Toast.makeText(activity, "Syncing channels…", Toast.LENGTH_SHORT).show()
        mgr.syncDialogsAndIndexIfAllowed {
            activity.runOnUiThread {
                if (!activity.isFinishing && !activity.isDestroyed) onRerender.run()
            }
        }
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
        val p = Palette(surfaceColor, surface2Color, textPrimary, textSecondary, accentColor)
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

    private fun switchRow(ctx: Context, p: Palette, title: String, checked: Boolean, onChange: (Boolean) -> Unit): View {
        val states = arrayOf(intArrayOf(android.R.attr.state_checked), intArrayOf())
        return Switch(ctx).apply {
            text = title
            textSize = 13f
            setTextColor(p.text)
            isChecked = checked
            thumbTintList = ColorStateList(states, intArrayOf(p.accent, p.muted))
            trackTintList = ColorStateList(states, intArrayOf(p.accent, p.muted))
            setPadding(0, dp(ctx, 10), 0, 0)
            setOnCheckedChangeListener { _, value -> onChange(value) }
        }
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

    private fun confirm(activity: Activity, title: String, message: String, action: String, onYes: () -> Unit) {
        AlertDialog.Builder(activity)
            .setTitle(title)
            .setMessage(message)
            .setPositiveButton(action) { _, _ -> onYes() }
            .setNegativeButton("Cancel", null)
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
