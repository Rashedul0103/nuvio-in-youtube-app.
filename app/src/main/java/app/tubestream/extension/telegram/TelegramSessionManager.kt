package app.tubestream.extension.telegram

import android.content.ContentValues
import android.content.Context
import android.os.Build
import android.os.Environment
import android.os.Handler
import android.os.Looper
import android.provider.MediaStore
import android.util.Base64
import android.util.Log
import app.tubestream.extension.account.SecureTokenStore
import org.drinkless.tdlib.Client
import org.drinkless.tdlib.TdApi
import java.io.File
import java.io.FileInputStream
import java.io.FileOutputStream
import java.security.SecureRandom
import java.util.Locale
import java.util.concurrent.CompletableFuture
import java.util.concurrent.ConcurrentHashMap
import java.util.concurrent.CopyOnWriteArraySet
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import java.util.concurrent.atomic.AtomicReference
import java.util.regex.Pattern

/**
 * Single mutually exclusive TDLib (MTProto) session manager running 100% inside the Android app.
 *
 * Design guarantees:
 * - Zero hosting / zero external proxy / zero loopback HTTP bridge.
 * - Strictly ONE active TDLib client at a time (either Account Login OR Bot Token mode).
 * - Credentials (`api_id`, `api_hash`, `bot_token`, per-install TDLib DB encryption key) are
 *   stored exclusively via [SecureTokenStore] (Android Keystore AES-256-GCM) and never logged.
 * - In Bot Token mode, Telegram forbids fetching historical channel messages, so indexing relies
 *   solely on live `UpdateNewMessage` events received while connected.
 * - TDLib is the sole disk cache; LRU eviction calls TDLib `DeleteFile` to enforce the cache cap.
 */
class TelegramSessionManager private constructor(private val appContext: Context) {

    companion object {
        private const val TAG = "TubeStreamTG"

        private const val KEY_API_ID = "tg_api_id"
        private const val KEY_API_HASH = "tg_api_hash"
        private const val KEY_BOT_TOKEN = "tg_bot_token"
        private const val KEY_ACTIVE_MODE = "tg_active_mode"
        private const val KEY_DB_KEY_ACCOUNT = "tg_db_key_account"
        private const val KEY_DB_KEY_BOT = "tg_db_key_bot"
        private const val KEY_CACHE_CAP = "tg_cache_cap"

        private val FLOOD_WAIT_PATTERN = Pattern.compile("(?i)(?:FLOOD_WAIT_|retry after\\s+)(\\d+)")

        @Volatile
        private var instance: TelegramSessionManager? = null

        @JvmStatic
        fun getInstance(context: Context): TelegramSessionManager =
            instance ?: synchronized(this) {
                instance ?: TelegramSessionManager(context.applicationContext).also { instance = it }
            }

        /** Restores the previously signed-in mode silently once per process start. */
        @JvmStatic
        fun ensureStartedIfConfigured(context: Context) {
            val mgr = getInstance(context)
            if (!mgr.autoStartAttempted.compareAndSet(false, true)) return
            val savedMode = mgr.getActiveMode()
            if (savedMode == TelegramMode.NONE || !mgr.hasCredentials()) return
            if (savedMode == TelegramMode.BOT) {
                val savedToken = SecureTokenStore.getEncrypted(KEY_BOT_TOKEN, context)
                if (savedToken.isBlank()) return
                mgr.pendingBotToken = savedToken
            }
            mgr.startMode(savedMode)
        }
    }

    fun interface StateListener {
        fun onStateChanged(state: TelegramAuthState)
    }

    fun interface FileUpdateListener {
        fun onFileUpdated(file: TdApi.File)
    }

    private val mainHandler = Handler(Looper.getMainLooper())
    private val ioExecutor = Executors.newCachedThreadPool { r ->
        Thread(r, "tg-io").apply { isDaemon = true }
    }
    private val indexExecutor = Executors.newSingleThreadExecutor { r ->
        Thread(r, "tg-indexer").apply { isDaemon = true }
    }

    private val db = TelegramIndexDb.getInstance(appContext)
    private val stateRef = AtomicReference(TelegramAuthState())
    private val stateListeners = CopyOnWriteArraySet<StateListener>()
    private val fileListeners = CopyOnWriteArraySet<FileUpdateListener>()
    private val latestFiles = ConcurrentHashMap<Int, TdApi.File>()
    private val chatTitles = ConcurrentHashMap<Long, String>()

    @Volatile
    private var client: Client? = null

    @Volatile
    private var activeClientMode: TelegramMode = TelegramMode.NONE

    @Volatile
    private var closeLatch: CompletableFuture<Boolean>? = null

    @Volatile
    private var pendingBotToken: String = ""

    private val indexingInProgress = AtomicBoolean(false)
    private val autoStartAttempted = AtomicBoolean(false)

    init {
        SecureTokenStore.initialize(appContext)
        try {
            // Keep TDLib native logs minimal so private data/tokens never appear in logcat.
            Client.execute(TdApi.SetLogVerbosityLevel(1))
        } catch (_: Throwable) {
            // Native library may fail gracefully on unsupported ABIs (e.g., x86 emulator)
        }
    }

    val state: TelegramAuthState get() = stateRef.get()
    val indexDb: TelegramIndexDb get() = db

    fun getActiveMode(): TelegramMode = TelegramMode.fromId(SecureTokenStore.getString(KEY_ACTIVE_MODE, "none", appContext))

    fun hasCredentials(): Boolean {
        val apiId = getApiId()
        val apiHash = getApiHash()
        return apiId > 0 && apiHash.length >= 16
    }

    fun getApiId(): Int = SecureTokenStore.getEncrypted(KEY_API_ID, appContext).toIntOrNull() ?: 0

    fun getApiHash(): String = SecureTokenStore.getEncrypted(KEY_API_HASH, appContext)

    fun saveCredentials(apiIdRaw: String, apiHashRaw: String): String? {
        val parsedId = apiIdRaw.trim().toIntOrNull()
        val hash = apiHashRaw.trim()
        if (parsedId == null || parsedId <= 0) return "Enter a valid numeric API ID from my.telegram.org."
        if (hash.length < 16) return "Enter a valid API Hash from my.telegram.org."
        SecureTokenStore.putEncrypted(KEY_API_ID, parsedId.toString(), appContext)
        SecureTokenStore.putEncrypted(KEY_API_HASH, hash, appContext)
        if (state.step == TelegramAuthState.Step.NEEDS_CREDENTIALS) {
            updateState(state.copy(step = TelegramAuthState.Step.DISCONNECTED, errorMessage = "", statusMessage = "Credentials saved."))
        }
        return null
    }

    fun clearCredentials() {
        logoutAndWipe(clearApiCredentials = true)
    }

    fun getCacheCap(): TelegramCacheCap =
        TelegramCacheCap.fromId(SecureTokenStore.getString(KEY_CACHE_CAP, TelegramCacheCap.MEDIUM.id, appContext))

    fun setCacheCap(cap: TelegramCacheCap) {
        SecureTokenStore.putString(KEY_CACHE_CAP, cap.id, appContext)
        ioExecutor.execute { enforceCacheCap(excludeChatId = 0L, excludeMessageId = 0L) }
    }

    fun addStateListener(listener: StateListener) {
        stateListeners.add(listener)
        mainHandler.post { listener.onStateChanged(stateRef.get()) }
    }

    fun removeStateListener(listener: StateListener) {
        stateListeners.remove(listener)
    }

    fun addFileUpdateListener(listener: FileUpdateListener) {
        fileListeners.add(listener)
    }

    fun removeFileUpdateListener(listener: FileUpdateListener) {
        fileListeners.remove(listener)
    }

    /** Starts either Account Login or Bot Token mode after cleanly closing any active client. */
    fun startMode(mode: TelegramMode, botToken: String = "") {
        if (mode == TelegramMode.NONE) {
            closeActiveClient()
            SecureTokenStore.putString(KEY_ACTIVE_MODE, TelegramMode.NONE.id, appContext)
            updateState(TelegramAuthState(mode = TelegramMode.NONE, step = TelegramAuthState.Step.DISCONNECTED))
            return
        }
        if (!hasCredentials()) {
            updateState(
                TelegramAuthState(
                    mode = mode,
                    step = TelegramAuthState.Step.NEEDS_CREDENTIALS,
                    errorMessage = "Enter your API ID and API Hash from my.telegram.org first."
                )
            )
            return
        }
        val cleanToken = botToken.trim()
        if (mode == TelegramMode.BOT) {
            if (cleanToken.isNotEmpty()) {
                pendingBotToken = cleanToken
            } else {
                pendingBotToken = SecureTokenStore.getEncrypted(KEY_BOT_TOKEN, appContext)
            }
            if (pendingBotToken.isBlank()) {
                updateState(
                    TelegramAuthState(
                        mode = TelegramMode.BOT,
                        step = TelegramAuthState.Step.WAIT_BOT_TOKEN,
                        statusMessage = "Enter your BotFather token."
                    )
                )
                return
            }
        }

        ioExecutor.execute {
            if (client != null && activeClientMode == mode && state.isReady) {
                return@execute
            }
            // Enforce strict single-client exclusivity
            closeActiveClientBlocking()
            SecureTokenStore.putString(KEY_ACTIVE_MODE, mode.id, appContext)
            activeClientMode = mode
            updateState(
                TelegramAuthState(
                    mode = mode,
                    step = TelegramAuthState.Step.INITIALIZING,
                    statusMessage = "Starting encrypted Telegram session…"
                )
            )
            try {
                client = Client.create(
                    { obj -> handleUpdate(obj) },
                    { err -> Log.w(TAG, "TDLib update error: ${err.javaClass.simpleName}") },
                    { err -> Log.w(TAG, "TDLib error: ${err.javaClass.simpleName}") }
                )
            } catch (t: Throwable) {
                activeClientMode = TelegramMode.NONE
                updateState(
                    TelegramAuthState(
                        mode = mode,
                        step = TelegramAuthState.Step.ERROR,
                        errorMessage = "Telegram native library unavailable on this device (${t.javaClass.simpleName})."
                    )
                )
            }
        }
    }

    fun submitPhoneNumber(phone: String) {
        val clean = phone.trim()
        if (clean.isEmpty()) {
            updateState(state.copy(errorMessage = "Enter your phone number with country code (e.g. +15551234567)."))
            return
        }
        sendAuth(TdApi.SetAuthenticationPhoneNumber(clean, null), "Sending login code…")
    }

    fun submitAuthCode(code: String) {
        val clean = code.trim()
        if (clean.isEmpty()) {
            updateState(state.copy(errorMessage = "Enter the verification code sent to Telegram."))
            return
        }
        sendAuth(TdApi.CheckAuthenticationCode(clean), "Verifying code…")
    }

    fun submitPassword(password: String) {
        if (password.isEmpty()) {
            updateState(state.copy(errorMessage = "Enter your Telegram 2FA cloud password."))
            return
        }
        sendAuth(TdApi.CheckAuthenticationPassword(password), "Checking cloud password…")
    }

    fun submitBotToken(token: String) {
        val clean = token.trim()
        if (clean.isEmpty() || !clean.contains(':')) {
            updateState(state.copy(errorMessage = "Enter a valid BotFather token (123456:ABC…)."))
            return
        }
        pendingBotToken = clean
        if (client == null || activeClientMode != TelegramMode.BOT) {
            startMode(TelegramMode.BOT, clean)
            return
        }
        sendAuth(TdApi.CheckAuthenticationBotToken(clean), "Connecting bot…")
    }

    fun logoutAndWipe(clearApiCredentials: Boolean = false) {
        val modeToWipe = if (activeClientMode != TelegramMode.NONE) activeClientMode else getActiveMode()
        ioExecutor.execute {
            val c = client
            if (c != null) {
                try {
                    val done = CompletableFuture<Boolean>()
                    c.send(TdApi.LogOut()) { done.complete(true) }
                    runCatching { done.get(5, TimeUnit.SECONDS) }
                } catch (_: Throwable) {
                    // Proceed to wipe local state even if offline
                }
            }
            closeActiveClientBlocking()
            if (modeToWipe != TelegramMode.NONE) {
                deleteDirRecursive(modeBaseDir(modeToWipe))
                db.clearMode(modeToWipe.id)
                if (modeToWipe == TelegramMode.BOT) {
                    SecureTokenStore.remove(KEY_BOT_TOKEN, context = appContext)
                }
            } else {
                deleteDirRecursive(modeBaseDir(TelegramMode.ACCOUNT))
                deleteDirRecursive(modeBaseDir(TelegramMode.BOT))
                db.clearMode(TelegramMode.ACCOUNT.id)
                db.clearMode(TelegramMode.BOT.id)
                SecureTokenStore.remove(KEY_BOT_TOKEN, context = appContext)
            }
            latestFiles.clear()
            chatTitles.clear()
            pendingBotToken = ""
            SecureTokenStore.putString(KEY_ACTIVE_MODE, TelegramMode.NONE.id, appContext)
            if (clearApiCredentials) {
                SecureTokenStore.remove(KEY_API_ID, KEY_API_HASH, KEY_DB_KEY_ACCOUNT, KEY_DB_KEY_BOT, context = appContext)
            }
            updateState(TelegramAuthState(mode = TelegramMode.NONE, step = TelegramAuthState.Step.DISCONNECTED, statusMessage = "Signed out and wiped local Telegram session."))
        }
    }

    private fun closeActiveClient() {
        ioExecutor.execute { closeActiveClientBlocking() }
    }

    private fun closeActiveClientBlocking() {
        val existing = client ?: return
        val latch = CompletableFuture<Boolean>()
        closeLatch = latch
        try {
            existing.send(TdApi.Close()) { /* wait for AuthorizationStateClosed */ }
            runCatching { latch.get(4, TimeUnit.SECONDS) }
        } catch (_: Throwable) {
        } finally {
            client = null
            closeLatch = null
            activeClientMode = TelegramMode.NONE
            latestFiles.clear()
        }
    }

    private fun sendAuth(request: TdApi.Function<*>, statusText: String) {
        val c = client ?: return
        if (state.floodWaitRemainingSec > 0) {
            updateState(state.copy(errorMessage = "Please wait ${state.floodWaitRemainingSec}s before trying again."))
            return
        }
        updateState(state.copy(statusMessage = statusText, errorMessage = ""))
        c.send(request) { obj ->
            if (obj is TdApi.Error) {
                handleAuthError(obj)
            }
        }
    }

    private fun handleAuthError(error: TdApi.Error) {
        val msg = error.message.orEmpty()
        val matcher = FLOOD_WAIT_PATTERN.matcher(msg)
        val floodSec = if (matcher.find()) matcher.group(1)?.toLongOrNull() ?: 0L else 0L
        val until = if (floodSec > 0) System.currentTimeMillis() + floodSec * 1000L else 0L
        val readable = when {
            floodSec > 0 -> "Telegram rate limit hit. Wait ${floodSec}s and try again."
            msg.contains("PHONE_CODE_INVALID", ignoreCase = true) -> "Invalid verification code."
            msg.contains("PASSWORD_HASH_INVALID", ignoreCase = true) -> "Incorrect 2FA cloud password."
            msg.contains("ACCESS_TOKEN_INVALID", ignoreCase = true) -> "Invalid BotFather token."
            msg.contains("API_ID_INVALID", ignoreCase = true) -> "Invalid API ID or API Hash."
            else -> msg.ifBlank { "Telegram error (${error.code})." }
        }
        updateState(state.copy(errorMessage = readable, statusMessage = "", floodWaitUntilMs = until))
    }

    private fun handleUpdate(obj: TdApi.Object) {
        when (obj) {
            is TdApi.UpdateAuthorizationState -> handleAuthState(obj.authorizationState)
            is TdApi.UpdateFile -> {
                val f = obj.file
                latestFiles[f.id] = f
                fileListeners.forEach { listener ->
                    try {
                        listener.onFileUpdated(f)
                    } catch (_: Throwable) {}
                }
            }
            is TdApi.UpdateNewMessage -> {
                // Live indexing for BOTH modes. In Bot Mode this is the ONLY way messages are indexed.
                val mode = activeClientMode
                if (mode != TelegramMode.NONE && state.isReady) {
                    val msg = obj.message
                    indexExecutor.execute { indexSingleMessage(msg, mode) }
                }
            }
        }
    }

    private fun handleAuthState(authState: TdApi.AuthorizationState) {
        val mode = activeClientMode
        when (authState) {
            is TdApi.AuthorizationStateWaitTdlibParameters -> {
                val apiId = getApiId()
                val apiHash = getApiHash()
                if (apiId <= 0 || apiHash.length < 16) {
                    updateState(TelegramAuthState(mode = mode, step = TelegramAuthState.Step.NEEDS_CREDENTIALS))
                    return
                }
                val base = modeBaseDir(mode)
                val dbDir = File(base, "db").apply { mkdirs() }
                val filesDir = File(base, "files").apply { mkdirs() }
                val dbKey = getOrCreateDbEncryptionKey(mode)
                val params = TdApi.SetTdlibParameters(
                    false,
                    dbDir.absolutePath,
                    filesDir.absolutePath,
                    dbKey,
                    true,
                    true,
                    true,
                    false,
                    apiId,
                    apiHash,
                    Locale.getDefault().language.ifBlank { "en" },
                    "${Build.MANUFACTURER} ${Build.MODEL}".trim().ifBlank { "Android" },
                    Build.VERSION.RELEASE ?: "Android",
                    "TubeStream"
                )
                client?.send(params) { res ->
                    if (res is TdApi.Error) handleAuthError(res)
                }
            }
            is TdApi.AuthorizationStateWaitPhoneNumber -> {
                if (mode == TelegramMode.BOT) {
                    val token = pendingBotToken.ifBlank { SecureTokenStore.getEncrypted(KEY_BOT_TOKEN, appContext) }
                    if (token.isNotBlank()) {
                        updateState(TelegramAuthState(mode = TelegramMode.BOT, step = TelegramAuthState.Step.WAIT_BOT_TOKEN, statusMessage = "Authorizing bot…"))
                        client?.send(TdApi.CheckAuthenticationBotToken(token)) { res ->
                            if (res is TdApi.Error) {
                                pendingBotToken = ""
                                updateState(
                                    TelegramAuthState(
                                        mode = TelegramMode.BOT,
                                        step = TelegramAuthState.Step.WAIT_BOT_TOKEN,
                                        errorMessage = res.message.ifBlank { "Bot token rejected." }
                                    )
                                )
                            }
                        }
                    } else {
                        updateState(TelegramAuthState(mode = TelegramMode.BOT, step = TelegramAuthState.Step.WAIT_BOT_TOKEN))
                    }
                } else {
                    updateState(TelegramAuthState(mode = TelegramMode.ACCOUNT, step = TelegramAuthState.Step.WAIT_PHONE))
                }
            }
            is TdApi.AuthorizationStateWaitCode -> {
                updateState(TelegramAuthState(mode = mode, step = TelegramAuthState.Step.WAIT_CODE, statusMessage = "Enter the code sent by Telegram."))
            }
            is TdApi.AuthorizationStateWaitPassword -> {
                updateState(
                    TelegramAuthState(
                        mode = mode,
                        step = TelegramAuthState.Step.WAIT_PASSWORD,
                        passwordHint = authState.passwordHint.orEmpty(),
                        statusMessage = "Enter your 2FA cloud password."
                    )
                )
            }
            is TdApi.AuthorizationStateReady -> {
                if (mode == TelegramMode.BOT && pendingBotToken.isNotBlank()) {
                    SecureTokenStore.putEncrypted(KEY_BOT_TOKEN, pendingBotToken, appContext)
                }
                client?.send(TdApi.SetOption("use_storage_optimizer", TdApi.OptionValueBoolean(true))) { }
                client?.send(TdApi.SetOption("online", TdApi.OptionValueBoolean(true))) { }
                fetchCurrentUserProfile(mode)
                syncDialogsAndIndexIfAllowed()
                TelegramAddonBridge.ensureRegisteredInAddonStore(appContext)
            }
            is TdApi.AuthorizationStateClosed -> {
                closeLatch?.complete(true)
            }
        }
    }

    private fun fetchCurrentUserProfile(mode: TelegramMode) {
        client?.send(TdApi.GetMe()) { res ->
            if (res is TdApi.User) {
                val name = listOf(res.firstName, res.lastName).filter { !it.isNullOrBlank() }.joinToString(" ").ifBlank { "Telegram User" }
                val uname = res.usernames?.activeUsernames?.firstOrNull().orEmpty()
                updateState(
                    TelegramAuthState(
                        mode = mode,
                        step = TelegramAuthState.Step.READY,
                        displayName = name,
                        username = uname,
                        statusMessage = if (mode == TelegramMode.BOT) {
                            "Bot ready · listening for new messages only"
                        } else {
                            "Connected directly via MTProto"
                        }
                    )
                )
            } else {
                updateState(TelegramAuthState(mode = mode, step = TelegramAuthState.Step.READY, displayName = if (mode == TelegramMode.BOT) "Telegram Bot" else "Telegram Account"))
            }
        }
    }

    /** Refreshes chat list and indexes media history (Account Mode only). */
    fun syncDialogsAndIndexIfAllowed(onDone: (() -> Unit)? = null) {
        val c = client ?: run { onDone?.invoke(); return }
        val mode = activeClientMode
        if (mode == TelegramMode.NONE || !state.isReady) {
            onDone?.invoke()
            return
        }
        ioExecutor.execute {
            if (mode == TelegramMode.BOT) {
                // Bots cannot fetch historical channel messages retroactively; only live updateNewMessage works.
                onDone?.invoke()
                return@execute
            }
            try {
                // Pull main chat list pages until TDLib reports 404 (all loaded)
                for (i in 0 until 3) {
                    val loaded = sendBlocking(c, TdApi.LoadChats(TdApi.ChatListMain(), 100), 8_000L)
                    if (loaded is TdApi.Error && loaded.code == 404) break
                }
                val chatsRes = sendBlocking(c, TdApi.GetChats(TdApi.ChatListMain(), 120), 10_000L)
                if (chatsRes is TdApi.Chats) {
                    for (chatId in chatsRes.chatIds) {
                        val chatObj = sendBlocking(c, TdApi.GetChat(chatId), 6_000L) as? TdApi.Chat ?: continue
                        registerChatFromTdApi(chatObj, mode)
                    }
                }
                indexEnabledChannelsAccountMode()
            } catch (t: Throwable) {
                Log.w(TAG, "Dialog sync skipped: ${t.javaClass.simpleName}")
            } finally {
                onDone?.invoke()
            }
        }
    }

    private fun registerChatFromTdApi(chat: TdApi.Chat, mode: TelegramMode) {
        val isChannel: Boolean
        val isPrivate: Boolean
        var username = ""
        when (val type = chat.type) {
            is TdApi.ChatTypeSupergroup -> {
                isChannel = type.isChannel
                isPrivate = false
                val sg = client?.let { sendBlocking(it, TdApi.GetSupergroup(type.supergroupId), 4_000L) as? TdApi.Supergroup }
                username = sg?.usernames?.activeUsernames?.firstOrNull().orEmpty()
            }
            is TdApi.ChatTypeBasicGroup -> {
                isChannel = false
                isPrivate = false
            }
            is TdApi.ChatTypePrivate -> {
                isChannel = false
                isPrivate = true
            }
            else -> return
        }
        val title = chat.title?.trim().orEmpty().ifBlank { "Chat ${chat.id}" }
        chatTitles[chat.id] = title
        // Default: enable channels automatically, keep private DMs unchecked until user opts in.
        db.upsertChannel(
            chatId = chat.id,
            title = title,
            username = username,
            isChannel = isChannel,
            isPrivate = isPrivate,
            sourceMode = mode.id,
            defaultEnabled = isChannel
        )
    }

    /** Manually triggers incremental indexing of all enabled channels (Account Mode only). */
    fun indexEnabledChannelsAccountMode(onDone: (() -> Unit)? = null) {
        val c = client ?: run { onDone?.invoke(); return }
        if (activeClientMode != TelegramMode.ACCOUNT || !state.isReady) {
            onDone?.invoke()
            return
        }
        if (!indexingInProgress.compareAndSet(false, true)) {
            onDone?.invoke()
            return
        }
        indexExecutor.execute {
            try {
                val channels = db.getChannels(TelegramMode.ACCOUNT.id)
                    .filter { it.browseEnabled || it.autoMatchEnabled }
                for (ch in channels) {
                    indexChannelHistory(c, ch.chatId, ch.title, TelegramMode.ACCOUNT, maxPages = 4)
                }
            } finally {
                indexingInProgress.set(false)
                onDone?.invoke()
            }
        }
    }

    private fun indexChannelHistory(
        c: Client,
        chatId: Long,
        chatTitle: String,
        mode: TelegramMode,
        maxPages: Int
    ) {
        val filters = listOf(TdApi.SearchMessagesFilterVideo(), TdApi.SearchMessagesFilterDocument())
        var newestSeen = db.getChannel(chatId)?.lastIndexedMessageId ?: 0L
        for (filter in filters) {
            var fromMessageId = 0L
            for (page in 0 until maxPages) {
                val res = sendBlocking(
                    c,
                    TdApi.SearchChatMessages(chatId, null, "", null, fromMessageId, 0, 50, filter),
                    10_000L
                )
                if (res is TdApi.Error) break
                val found = res as? TdApi.FoundChatMessages ?: break
                if (found.messages.isNullOrEmpty()) break
                for (msg in found.messages) {
                    indexSingleMessage(msg, mode, knownChatTitle = chatTitle)
                    if (msg.id > newestSeen) newestSeen = msg.id
                }
                if (found.nextFromMessageId == 0L || found.nextFromMessageId == fromMessageId) break
                fromMessageId = found.nextFromMessageId
            }
        }
        if (newestSeen > 0L) {
            db.updateLastIndexedMessageId(chatId, newestSeen)
        }
    }

    private fun indexSingleMessage(msg: TdApi.Message, mode: TelegramMode, knownChatTitle: String = "") {
        val existingChatTitle = knownChatTitle.ifBlank { chatTitles[msg.chatId].orEmpty() }
        var chatTitle = existingChatTitle
        if (chatTitle.isBlank()) {
            val chatObj = client?.let { sendBlocking(it, TdApi.GetChat(msg.chatId), 4_000L) as? TdApi.Chat }
            if (chatObj != null) {
                registerChatFromTdApi(chatObj, mode)
                chatTitle = chatObj.title.orEmpty()
            }
        }

        val item = extractMediaItem(msg, chatTitle, mode.id) ?: return
        db.upsertMedia(item)
    }

    private fun extractMediaItem(msg: TdApi.Message, chatTitle: String, sourceMode: String): TelegramMediaItem? {
        val videoFile: TdApi.File
        val thumbFileId: Int
        val fileName: String
        val caption: String
        val mimeType: String
        val duration: Int
        val width: Int
        val height: Int
        val supportsStreaming: Boolean

        when (val content = msg.content) {
            is TdApi.MessageVideo -> {
                val v = content.video ?: return null
                videoFile = v.video ?: return null
                thumbFileId = v.thumbnail?.file?.id ?: 0
                fileName = v.fileName.orEmpty()
                caption = content.caption?.text.orEmpty()
                mimeType = v.mimeType.orEmpty().ifBlank { "video/mp4" }
                duration = v.duration
                width = v.width
                height = v.height
                supportsStreaming = v.supportsStreaming
            }
            is TdApi.MessageDocument -> {
                val d = content.document ?: return null
                if (!TelegramFilenameParser.isSupportedVideoDocument(d.fileName, d.mimeType)) return null
                videoFile = d.document ?: return null
                thumbFileId = d.thumbnail?.file?.id ?: 0
                fileName = d.fileName.orEmpty()
                caption = content.caption?.text.orEmpty()
                mimeType = d.mimeType.orEmpty().ifBlank { "video/x-matroska" }
                duration = 0
                width = 0
                height = 0
                supportsStreaming = false
            }
            else -> return null
        }

        val parsed = TelegramFilenameParser.parse(fileName, caption, height)
        val totalSize = if (videoFile.size > 0L) videoFile.size else videoFile.expectedSize
        return TelegramMediaItem(
            chatId = msg.chatId,
            messageId = msg.id,
            uniqueFileId = videoFile.remote?.uniqueId.orEmpty(),
            currentFileId = videoFile.id,
            thumbnailFileId = thumbFileId,
            chatTitle = chatTitle.ifBlank { "Telegram" },
            fileName = fileName,
            caption = caption,
            mimeType = mimeType,
            sizeBytes = totalSize,
            durationSec = duration,
            width = width,
            height = height,
            supportsStreaming = supportsStreaming,
            postedAtSec = msg.date.toLong(),
            cleanTitle = parsed.cleanTitle,
            year = parsed.year,
            season = parsed.season,
            episode = parsed.episode,
            quality = parsed.quality,
            tags = parsed.tags,
            languages = parsed.languages,
            lastAccessedAtMs = 0L,
            isDownloadComplete = videoFile.local?.isDownloadingCompleted == true,
            sourceMode = sourceMode
        )
    }

    // ==================== STREAMING & FILE OPERATIONS ====================

    /**
     * Always resolves a fresh `TdApi.File` from the permanent `(chatId, messageId)` key via
     * `GetMessage`, updating SQLite so expired file references recover transparently.
     */
    fun refreshMessageFile(chatId: Long, messageId: Long, timeoutMs: Long = 10_000L): TdApi.File? {
        val c = client ?: return null
        val res = sendBlocking(c, TdApi.GetMessage(chatId, messageId), timeoutMs)
        val msg = res as? TdApi.Message ?: return null
        val file = when (val content = msg.content) {
            is TdApi.MessageVideo -> content.video?.video
            is TdApi.MessageDocument -> content.document?.document
            else -> null
        } ?: return null
        latestFiles[file.id] = file
        db.updateFileRef(chatId, messageId, file.id, file.remote?.uniqueId)
        return file
    }

    fun getCachedFile(fileId: Int): TdApi.File? = latestFiles[fileId]

    /**
     * Requests TDLib to stream starting at [offset] with high priority.
     * TDLib replaces the active download offset on the same `fileId` automatically.
     */
    fun requestDownloadRange(fileId: Int, offset: Long, priority: Int = 32, onResult: ((TdApi.File?) -> Unit)? = null) {
        val c = client ?: run { onResult?.invoke(null); return }
        c.send(TdApi.DownloadFile(fileId, priority, offset.coerceAtLeast(0L), 0L, false)) { obj ->
            if (obj is TdApi.File) {
                latestFiles[obj.id] = obj
                onResult?.invoke(obj)
            } else {
                onResult?.invoke(null)
            }
        }
    }

    fun cancelDownload(fileId: Int) {
        val c = client ?: return
        if (fileId <= 0) return
        try {
            c.send(TdApi.CancelDownloadFile(fileId, false)) { }
        } catch (_: Throwable) {}
    }

    fun getDownloadedPrefixSize(fileId: Int, offset: Long, timeoutMs: Long = 2_500L): Long {
        val c = client ?: return 0L
        val res = sendBlocking(c, TdApi.GetFileDownloadedPrefixSize(fileId, offset.coerceAtLeast(0L)), timeoutMs)
        return if (res is TdApi.FileDownloadedPrefixSize) res.size else 0L
    }

    fun downloadThumbnail(fileId: Int, onReady: (File) -> Unit) {
        if (fileId <= 0) return
        val cached = latestFiles[fileId]
        val existingPath = cached?.local?.path.orEmpty()
        if (cached?.local?.isDownloadingCompleted == true && existingPath.isNotEmpty()) {
            val f = File(existingPath)
            if (f.exists() && f.length() > 0L) {
                mainHandler.post { onReady(f) }
                return
            }
        }
        val c = client ?: return
        c.send(TdApi.DownloadFile(fileId, 1, 0L, 0L, true)) { res ->
            if (res is TdApi.File) {
                latestFiles[res.id] = res
                val path = res.local?.path.orEmpty()
                if (path.isNotEmpty()) {
                    val f = File(path)
                    if (f.exists() && f.length() > 0L) {
                        mainHandler.post { onReady(f) }
                    }
                }
            }
        }
    }

    /**
     * Direct local-file download/export for Telegram videos (NO loopback HTTP bridge!).
     * Downloads the file via TDLib if needed and copies it into `Downloads/TubeStream`.
     */
    fun exportMediaToDownloads(
        chatId: Long,
        messageId: Long,
        onStatus: (String) -> Unit
    ) {
        ioExecutor.execute {
            val item = db.getMedia(chatId, messageId)
            val file = refreshMessageFile(chatId, messageId)
            if (file == null) {
                mainHandler.post { onStatus("Could not reach Telegram file. Check your connection.") }
                return@execute
            }
            var currentPath = file.local?.path.orEmpty()
            var completed = file.local?.isDownloadingCompleted == true
            if (!completed || currentPath.isEmpty() || !File(currentPath).exists()) {
                mainHandler.post { onStatus("Downloading from Telegram into local cache…") }
                val c = client ?: return@execute
                val dl = sendBlocking(c, TdApi.DownloadFile(file.id, 16, 0L, 0L, true), 10 * 60_000L)
                if (dl is TdApi.File && dl.local?.isDownloadingCompleted == true) {
                    currentPath = dl.local?.path.orEmpty()
                    completed = true
                }
            }
            if (!completed || currentPath.isEmpty()) {
                mainHandler.post { onStatus("Download did not finish yet.") }
                return@execute
            }
            db.markDownloadComplete(chatId, messageId, true)
            val src = File(currentPath)
            val outName = (item?.fileName?.ifBlank { "${item.displayTitle}.mp4" } ?: "telegram_${messageId}.mp4")
                .replace(Regex("[\\\\/:*?\"<>|]"), "_")
            val saved = copyToPublicDownloads(src, outName, item?.mimeType?.ifBlank { "video/mp4" } ?: "video/mp4")
            mainHandler.post {
                onStatus(if (saved) "Saved to Downloads/TubeStream/$outName" else "Export failed.")
            }
        }
    }

    private fun copyToPublicDownloads(source: File, fileName: String, mimeType: String): Boolean {
        return try {
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                val values = ContentValues().apply {
                    put(MediaStore.Downloads.DISPLAY_NAME, fileName)
                    put(MediaStore.Downloads.MIME_TYPE, mimeType)
                    put(MediaStore.Downloads.RELATIVE_PATH, "${Environment.DIRECTORY_DOWNLOADS}/TubeStream")
                }
                val resolver = appContext.contentResolver
                val uri = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values) ?: return false
                resolver.openOutputStream(uri)?.use { out ->
                    FileInputStream(source).use { inp -> inp.copyTo(out) }
                } ?: return false
                true
            } else {
                @Suppress("DEPRECATION")
                val dir = File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "TubeStream").apply { mkdirs() }
                val dest = File(dir, fileName)
                FileInputStream(source).use { inp -> FileOutputStream(dest).use { out -> inp.copyTo(out) } }
                true
            }
        } catch (_: Throwable) {
            false
        }
    }

    // ==================== SINGLE DISK CACHE (TDLIB LRU EVICTION) ====================

    fun getCacheSizeBytes(): Long {
        val accountFiles = File(modeBaseDir(TelegramMode.ACCOUNT), "files")
        val botFiles = File(modeBaseDir(TelegramMode.BOT), "files")
        return dirSizeBytes(accountFiles) + dirSizeBytes(botFiles)
    }

    fun clearAllMediaCache(onDone: (() -> Unit)? = null) {
        ioExecutor.execute {
            val c = client
            if (c != null) {
                val candidates = db.getLruEvictionCandidates(0L, 0L, limit = 500)
                for (item in candidates) {
                    runCatching { c.send(TdApi.DeleteFile(item.currentFileId)) { } }
                }
            }
            deleteDirRecursive(File(modeBaseDir(TelegramMode.ACCOUNT), "files"))
            deleteDirRecursive(File(modeBaseDir(TelegramMode.BOT), "files"))
            mainHandler.post { onDone?.invoke() }
        }
    }

    fun enforceCacheCap(excludeChatId: Long, excludeMessageId: Long) {
        val capBytes = getCacheCap().bytes
        var currentBytes = getCacheSizeBytes()
        if (currentBytes <= capBytes) return
        val c = client ?: return
        val candidates = db.getLruEvictionCandidates(excludeChatId, excludeMessageId, limit = 300)
        for (item in candidates) {
            if (currentBytes <= (capBytes * 0.85).toLong()) break
            val res = sendBlocking(c, TdApi.DeleteFile(item.currentFileId), 3_000L)
            if (res is TdApi.Ok) {
                db.markDownloadComplete(item.chatId, item.messageId, false)
                currentBytes -= item.sizeBytes.coerceAtLeast(0L)
            }
        }
    }

    // ==================== HELPERS ====================

    private fun sendBlocking(c: Client, fn: TdApi.Function<*>, timeoutMs: Long): TdApi.Object? {
        val future = CompletableFuture<TdApi.Object>()
        try {
            c.send(fn) { obj -> future.complete(obj) }
            return future.get(timeoutMs, TimeUnit.MILLISECONDS)
        } catch (_: Throwable) {
            return null
        }
    }

    private fun updateState(next: TelegramAuthState) {
        stateRef.set(next)
        mainHandler.post {
            stateListeners.forEach { l ->
                try {
                    l.onStateChanged(next)
                } catch (_: Throwable) {}
            }
        }
    }

    private fun modeBaseDir(mode: TelegramMode): File =
        File(appContext.filesDir, "telegram/${mode.id}").apply { mkdirs() }

    private fun getOrCreateDbEncryptionKey(mode: TelegramMode): ByteArray {
        val keyName = if (mode == TelegramMode.BOT) KEY_DB_KEY_BOT else KEY_DB_KEY_ACCOUNT
        val existing = SecureTokenStore.getEncrypted(keyName, appContext)
        if (existing.isNotBlank()) {
            val decoded = runCatching { Base64.decode(existing, Base64.NO_WRAP) }.getOrNull()
            if (decoded != null && decoded.size == 32) return decoded
        }
        val bytes = ByteArray(32)
        SecureRandom().nextBytes(bytes)
        SecureTokenStore.putEncrypted(keyName, Base64.encodeToString(bytes, Base64.NO_WRAP), appContext)
        return bytes
    }

    private fun dirSizeBytes(dir: File): Long {
        if (!dir.exists()) return 0L
        var sum = 0L
        dir.walkTopDown().forEach { f -> if (f.isFile) sum += f.length() }
        return sum
    }

    private fun deleteDirRecursive(dir: File) {
        if (!dir.exists()) return
        runCatching { dir.deleteRecursively() }
    }
}
