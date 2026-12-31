package app.tubestream.extension.pencari

import android.app.Activity
import android.app.AlertDialog
import android.content.Context
import android.content.SharedPreferences
import android.content.res.ColorStateList
import android.graphics.Color
import android.graphics.Typeface
import android.graphics.drawable.GradientDrawable
import android.os.Handler
import android.os.Looper
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.text.InputType
import android.util.Base64
import android.util.Log
import android.util.TypedValue
import android.view.Gravity
import android.view.View
import android.view.ViewGroup
import android.widget.Button
import android.widget.EditText
import android.widget.LinearLayout
import android.widget.ProgressBar
import android.widget.TextView
import android.widget.Toast
import app.tubestream.extension.stremio.AddonStore
import app.tubestream.extension.stremio.StremioClient
import app.tubestream.nuvio.BuildConfig
import org.json.JSONArray
import org.json.JSONObject
import java.io.BufferedReader
import java.io.File
import java.io.InputStreamReader
import java.net.HttpURLConnection
import java.net.InetAddress
import java.net.ServerSocket
import java.net.URL
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import java.security.SecureRandom
import java.util.ArrayDeque
import java.util.Locale
import java.util.concurrent.Executors
import java.util.concurrent.TimeUnit
import java.util.concurrent.atomic.AtomicBoolean
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Self-contained, easily removable built-in PencariMovie Server module.
 *
 * To exclude PencariMovie completely from TubeStream:
 *   1. Set `ENABLE_PENCARIMOVIE: 'false'` in `.github/workflows/android-build.yml` (or Gradle prop).
 *   2. Optionally delete this single file (`app/src/main/java/app/tubestream/extension/pencari/PencariMovieModule.kt`).
 *      All hooks in `AddonStore`, `StremioClient`, and `StremioActivity` fail closed via reflection.
 *
 * Lifecycle & Security:
 *   - Disabled by default behind an explicit user notice + toggle in Settings.
 *   - Runs the build-time bundled `nativeLibraryDir/libpencarimovie.so` (MIT, aiskendi/pencarimovie-server)
 *     strictly on loopback (`127.0.0.1`) with an ephemeral free port and random per-session token.
 *   - Auto-starts on demand when streams/catalogs/meta are requested and auto-stops after idle timeout.
 *   - Optional user-supplied Telegram BOT_TOKEN is stored encrypted via Android Keystore AES-256-GCM
 *     and never logged or included in backups.
 */
object PencariMovieModule {
    private const val TAG = "PencariMovieModule"
    const val VIRTUAL_MANIFEST_URL = "tubestream://pencarimovie/manifest.json"
    private const val BINARY_NAME = "libpencarimovie.so"
    private const val VIRTUAL_ADDON_ID = "app.tubestream.pencarimovie.embedded"
    private const val VIRTUAL_ADDON_NAME = "PencariMovie (Built-in)"

    private const val PREFS_NAME = "tubestream_pencarimovie_v1"
    private const val KEY_NOTICE_ACCEPTED = "notice_accepted_v1"
    private const val KEY_USER_ENABLED = "user_enabled_v1"
    private const val KEY_IDLE_MINUTES = "idle_minutes_v1"
    private const val KEY_BOT_TOKEN_ENC = "bot_token_enc_v1"
    private const val KEYSTORE_ALIAS = "tubestream_pencari_master_key"

    private const val MAX_JSON_BYTES = 5 * 1024 * 1024
    private const val STARTUP_TIMEOUT_MS = 12_000L
    private const val EXTERNAL_PLAYER_HOLD_MS = 4L * 60L * 60L * 1000L
    private const val HEALTH_POLL_INTERVAL_MS = 250L
    private const val MAX_LOG_LINES = 30
    private const val DEFAULT_IDLE_MINUTES = 3

    private val mainHandler = Handler(Looper.getMainLooper())
    private val worker = Executors.newSingleThreadExecutor()
    private val processLock = Any()
    private val logLock = Any()
    private val logRing = ArrayDeque<String>(MAX_LOG_LINES)
    private val rng = SecureRandom()
    private val uiBusy = AtomicBoolean(false)

    @Volatile
    private var activeProcess: Process? = null

    @Volatile
    private var activePort: Int = 0

    @Volatile
    private var activeToken: String = ""

    @Volatile
    private var activeUsesRootManifest: Boolean = false

    @Volatile
    private var currentState: String = "Stopped"

    @Volatile
    private var lastError: String = ""

    @Volatile
    private var statusMessage: String = ""

    @Volatile
    private var draftBotToken: String = ""

    private val idleShutdownRunnable = Runnable {
        worker.execute {
            if (isRunning()) {
                Log.i(TAG, "Idle timeout reached — stopping embedded PencariMovie server.")
                stopServer()
            }
        }
    }

    // ==================== FEATURE & AVAILABILITY ====================

    @JvmStatic
    fun isFeatureEnabled(): Boolean = runCatching { BuildConfig.ENABLE_PENCARIMOVIE }.getOrDefault(false)

    @JvmStatic
    fun isBinaryBundled(context: Context?): Boolean {
        if (context == null || !isFeatureEnabled()) return false
        val file = binaryFile(context) ?: return false
        return file.isFile && file.canExecute()
    }

    @JvmStatic
    fun isAvailable(context: Context?): Boolean = isFeatureEnabled() && isBinaryBundled(context)

    @JvmStatic
    fun isVirtualManifestUrl(rawUrl: String?): Boolean {
        val clean = rawUrl?.trim()?.lowercase(Locale.US).orEmpty()
        return clean == VIRTUAL_MANIFEST_URL.lowercase(Locale.US) ||
            clean == "tubestream://pencarimovie" ||
            clean == "tubestream://pencarimovie/"
    }

    @JvmStatic
    fun settingsBadge(context: Context?): String {
        if (context == null || !isFeatureEnabled()) return "Excluded"
        if (!isBinaryBundled(context)) return "Not bundled"
        if (!isUserEnabled(context)) return "Off"
        return if (isRunning()) "Running" else "Ready (auto)"
    }

    @JvmStatic
    fun isRunning(): Boolean {
        val proc = activeProcess ?: return false
        return runCatching { proc.isAlive }.getOrDefault(false) && activePort > 0
    }

    // ==================== PREFERENCES & ENCRYPTED TOKEN ====================

    private fun prefs(context: Context): SharedPreferences =
        context.applicationContext.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)

    @JvmStatic
    fun hasAcceptedNotice(context: Context): Boolean =
        prefs(context).getBoolean(KEY_NOTICE_ACCEPTED, false)

    @JvmStatic
    fun setAcceptedNotice(context: Context, accepted: Boolean) {
        prefs(context).edit().putBoolean(KEY_NOTICE_ACCEPTED, accepted).apply()
    }

    @JvmStatic
    fun isUserEnabled(context: Context): Boolean =
        isAvailable(context) && prefs(context).getBoolean(KEY_USER_ENABLED, false)

    @JvmStatic
    fun setUserEnabled(context: Context, enabled: Boolean) {
        prefs(context).edit().putBoolean(KEY_USER_ENABLED, enabled).apply()
        if (enabled && isAvailable(context)) {
            ensureRegisteredInAddonStore(context)
        } else {
            unregisterFromAddonStore(context)
            stopServerAsync()
        }
    }

    @JvmStatic
    fun getIdleTimeoutMinutes(context: Context): Int =
        prefs(context).getInt(KEY_IDLE_MINUTES, DEFAULT_IDLE_MINUTES).coerceIn(1, 15)

    @JvmStatic
    fun setIdleTimeoutMinutes(context: Context, minutes: Int) {
        prefs(context).edit().putInt(KEY_IDLE_MINUTES, minutes.coerceIn(1, 15)).apply()
        if (isRunning()) scheduleIdleShutdown(context)
    }

    @JvmStatic
    fun hasBotToken(context: Context): Boolean =
        !prefs(context).getString(KEY_BOT_TOKEN_ENC, "").isNullOrBlank()

    @JvmStatic
    fun setBotToken(context: Context, rawToken: String) {
        val cleaned = rawToken.trim()
        val edit = prefs(context).edit()
        if (cleaned.isEmpty()) {
            edit.remove(KEY_BOT_TOKEN_ENC).apply()
        } else {
            val encrypted = encryptToken(cleaned)
            if (encrypted != null) {
                edit.putString(KEY_BOT_TOKEN_ENC, encrypted).apply()
            }
        }
    }

    private fun getBotToken(context: Context): String {
        val enc = prefs(context).getString(KEY_BOT_TOKEN_ENC, "").orEmpty()
        if (enc.isEmpty()) return ""
        return decryptToken(enc).orEmpty()
    }

    private fun binaryFile(context: Context): File? {
        val dir = context.applicationContext.applicationInfo.nativeLibraryDir ?: return null
        return File(dir, BINARY_NAME)
    }

    private fun dataDir(context: Context): File {
        val dir = File(context.applicationContext.filesDir, "pencarimovie/data")
        dir.mkdirs()
        return dir
    }

    // ==================== ADDON REGISTRATION ====================

    @JvmStatic
    fun ensureRegisteredInAddonStore(context: Context) {
        val store = AddonStore.getInstance(context.applicationContext)
        if (!store.manifestUrls.contains(VIRTUAL_MANIFEST_URL)) {
            store.addManifestUrl(VIRTUAL_MANIFEST_URL)
        }
    }

    @JvmStatic
    fun unregisterFromAddonStore(context: Context) {
        val store = AddonStore.getInstance(context.applicationContext)
        if (store.manifestUrls.contains(VIRTUAL_MANIFEST_URL)) {
            store.removeManifestUrl(VIRTUAL_MANIFEST_URL)
        }
    }

    // ==================== PROCESS LIFECYCLE ====================

    @JvmStatic
    fun ensureStarted(context: Context): Boolean {
        val ctx = context.applicationContext
        if (!isFeatureEnabled()) {
            lastError = "Built-in PencariMovie is disabled in this build."
            return false
        }
        val bin = binaryFile(ctx)
        if (bin == null || !bin.isFile || !bin.canExecute()) {
            lastError = "libpencarimovie.so is not bundled in this APK."
            currentState = "Not bundled"
            return false
        }
        if (!hasAcceptedNotice(ctx) || !isUserEnabled(ctx)) {
            lastError = "Enable Built-in PencariMovie in Settings first."
            return false
        }

        synchronized(processLock) {
            if (isRunning()) {
                scheduleIdleShutdown(ctx)
                return true
            }
            stopServerLocked()

            val port = findFreeLoopbackPort()
            if (port <= 0) {
                lastError = "Could not allocate a local loopback port."
                currentState = "Error"
                return false
            }
            val token = generateSessionToken()
            val workDir = File(ctx.filesDir, "pencarimovie").apply { mkdirs() }
            val storageDir = dataDir(ctx)
            val botToken = getBotToken(ctx)

            currentState = "Starting…"
            lastError = ""
            appendLog("Starting $BINARY_NAME on 127.0.0.1:$port", token, botToken)

            return try {
                val pb = ProcessBuilder(bin.absolutePath)
                    .directory(workDir)
                    .redirectErrorStream(true)
                val env = pb.environment()
                env["HOST"] = "127.0.0.1"
                env["PM_LISTEN_HOST"] = "127.0.0.1"
                env["PORT"] = port.toString()
                env["PM_LISTEN_PORT"] = port.toString()
                env["SERVER_TOKEN"] = token
                env["PM_APP_ROOT"] = storageDir.absolutePath
                env["DATA_DIR"] = storageDir.absolutePath
                env["RUST_LOG"] = "warn"
                if (botToken.isNotEmpty()) {
                    env["BOT_TOKEN"] = botToken
                }
                val proc = pb.start()
                activeProcess = proc
                activePort = port
                activeToken = token
                activeUsesRootManifest = false

                // Drain stdout/stderr into bounded redacted ring buffer
                Thread({
                    runCatching {
                        BufferedReader(InputStreamReader(proc.inputStream, StandardCharsets.UTF_8)).use { reader ->
                            var line = reader.readLine()
                            while (line != null) {
                                appendLog(line, token, botToken)
                                line = reader.readLine()
                            }
                        }
                    }
                }, "PencariLogDrain").apply {
                    isDaemon = true
                    start()
                }

                // Wait for health check on loopback
                val deadline = System.currentTimeMillis() + STARTUP_TIMEOUT_MS
                while (System.currentTimeMillis() < deadline) {
                    if (!proc.isAlive) {
                        val exitCode = runCatching { proc.exitValue() }.getOrDefault(-1)
                        lastError = "Server exited early (code $exitCode)."
                        currentState = "Error"
                        stopServerLocked()
                        return false
                    }
                    if (probeManifest(port, "/$token/manifest.json")) {
                        activeUsesRootManifest = false
                        currentState = "Running (127.0.0.1:$port)"
                        scheduleIdleShutdown(ctx)
                        return true
                    }
                    if (probeManifest(port, "/manifest.json")) {
                        activeUsesRootManifest = true
                        currentState = "Running (127.0.0.1:$port)"
                        scheduleIdleShutdown(ctx)
                        return true
                    }
                    Thread.sleep(HEALTH_POLL_INTERVAL_MS)
                }

                lastError = "Timed out waiting for PencariMovie server to start."
                currentState = "Error"
                stopServerLocked()
                false
            } catch (t: Throwable) {
                Log.w(TAG, "Failed starting PencariMovie binary", t)
                lastError = "Start failed: ${t.message ?: t.javaClass.simpleName}"
                currentState = "Error"
                stopServerLocked()
                false
            }
        }
    }

    @JvmStatic
    fun stopServer() {
        synchronized(processLock) {
            stopServerLocked()
        }
    }

    @JvmStatic
    fun stopServerAsync() {
        worker.execute { stopServer() }
    }

    private fun stopServerLocked() {
        mainHandler.removeCallbacks(idleShutdownRunnable)
        val proc = activeProcess
        activeProcess = null
        activePort = 0
        activeToken = ""
        activeUsesRootManifest = false
        if (proc != null) {
            runCatching {
                proc.destroy()
                if (!proc.waitFor(1200L, TimeUnit.MILLISECONDS)) {
                    proc.destroyForcibly()
                }
            }
        }
        if (currentState.startsWith("Running") || currentState.startsWith("Starting")) {
            currentState = "Stopped"
        }
    }

    @JvmStatic
    fun touchActivity(context: Context?) {
        if (context == null || !isRunning()) return
        scheduleIdleShutdown(context.applicationContext)
    }

    internal fun currentPort(): Int = if (isRunning()) activePort else 0

    /** Keeps the server up while another app plays one of its links. */
    @JvmStatic
    fun holdForExternalPlayer(context: Context, url: String) {
        if (isOwnUrl(url)) PencariKeepAliveService.start(context, EXTERNAL_PLAYER_HOLD_MS)
    }

    /** Keeps the server up while Android's downloader reads from it. */
    @JvmStatic
    fun holdForDownload(context: Context, url: String) {
        if (isOwnUrl(url)) PencariKeepAliveService.start(context, 0L)
    }

    private fun isOwnUrl(url: String): Boolean =
        currentPort() > 0 && url.startsWith("http://127.0.0.1:${currentPort()}/")

    private fun scheduleIdleShutdown(context: Context) {
        mainHandler.removeCallbacks(idleShutdownRunnable)
        val delayMs = getIdleTimeoutMinutes(context).toLong() * 60L * 1000L
        mainHandler.postDelayed(idleShutdownRunnable, delayMs)
    }

    private fun findFreeLoopbackPort(): Int {
        return runCatching {
            ServerSocket(0, 1, InetAddress.getByName("127.0.0.1")).use { it.localPort }
        }.getOrDefault(-1)
    }

    private fun generateSessionToken(): String {
        val bytes = ByteArray(16)
        rng.nextBytes(bytes)
        val sb = StringBuilder(bytes.size * 2)
        for (b in bytes) sb.append(String.format(Locale.US, "%02x", b))
        return sb.toString()
    }

    private fun basePathPrefix(): String =
        if (activeUsesRootManifest || activeToken.isEmpty()) "" else "/$activeToken"

    private fun probeManifest(port: Int, path: String): Boolean {
        return runCatching {
            val conn = (URL("http://127.0.0.1:$port$path").openConnection() as HttpURLConnection).apply {
                connectTimeout = 600
                readTimeout = 800
                instanceFollowRedirects = false
                requestMethod = "GET"
            }
            try {
                conn.responseCode in 200..299
            } finally {
                conn.disconnect()
            }
        }.getOrDefault(false)
    }

    // ==================== VIRTUAL STREMIO ADDON BRIDGE ====================

    @JvmStatic
    fun buildVirtualManifest(context: Context?): JSONObject {
        val manifest = JSONObject()
        val description = when {
            context == null || !isFeatureEnabled() -> "Built-in PencariMovie is excluded from this build."
            !isBinaryBundled(context) -> "libpencarimovie.so is not bundled in this APK."
            !hasAcceptedNotice(context) -> "Accept notice in Settings → Built-in PencariMovie."
            !isUserEnabled(context) -> "Disabled in Settings → Built-in PencariMovie."
            isRunning() -> "Running locally on loopback (auto-stops when idle)."
            else -> "Starts automatically on demand and closes when idle."
        }
        val types = JSONArray().put("movie").put("series")
        val resources = JSONArray().put("catalog").put("meta").put("stream")
        manifest.put("id", VIRTUAL_ADDON_ID)
        manifest.put("version", "1.0.0")
        manifest.put("name", VIRTUAL_ADDON_NAME)
        manifest.put("description", description)
        manifest.put("types", types)
        manifest.put("resources", resources)
        manifest.put("catalogs", JSONArray())
        return manifest
    }

    @JvmStatic
    fun fetchCatalog(
        context: Context?,
        type: String?,
        catalogId: String?,
        genre: String?,
        search: String?
    ): StremioClient.Result<JSONObject> {
        val ctx = context?.applicationContext
            ?: return StremioClient.Result.fail("PencariMovie not initialized.")
        val extra = StringBuilder()
        if (!genre.isNullOrBlank() && !genre.equals("All", ignoreCase = true)) {
            extra.append("genre=").append(encodeSeg(genre))
        }
        if (!search.isNullOrBlank()) {
            if (extra.isNotEmpty()) extra.append("&")
            extra.append("search=").append(encodeSeg(search))
        }
        val path = if (extra.isNotEmpty()) {
            "/catalog/${encodeSeg(type.orEmpty())}/${encodeSeg(catalogId.orEmpty())}/$extra.json"
        } else {
            "/catalog/${encodeSeg(type.orEmpty())}/${encodeSeg(catalogId.orEmpty())}.json"
        }
        return fetchLoopbackJson(ctx, path, 10_000)
    }

    @JvmStatic
    fun fetchMeta(context: Context?, type: String?, id: String?): StremioClient.Result<JSONObject> {
        val ctx = context?.applicationContext
            ?: return StremioClient.Result.fail("PencariMovie not initialized.")
        val path = "/meta/${encodeSeg(type.orEmpty())}/${encodeSeg(id.orEmpty())}.json"
        return fetchLoopbackJson(ctx, path, 12_000)
    }

    @JvmStatic
    fun fetchStreamsBatch(
        context: Context?,
        type: String?,
        videoId: String?
    ): StremioClient.Result<StremioClient.StreamBatch> {
        val ctx = context?.applicationContext
            ?: return StremioClient.Result.fail("PencariMovie not initialized.")
        val encodedId = encodeSeg(videoId.orEmpty()).replace("%3A", ":")
        val path = "/stream/${encodeSeg(type.orEmpty())}/$encodedId.json"
        val res = fetchLoopbackJson(ctx, path, 15_000)
        if (res.error != null || res.data == null) {
            return StremioClient.Result.fail(res.error ?: "PencariMovie returned no response.")
        }
        val batch = StremioClient.StreamBatch()
        val streams = res.data.optJSONArray("streams") ?: return StremioClient.Result.ok(batch)
        val port = activePort
        for (i in 0 until streams.length()) {
            val obj = streams.optJSONObject(i) ?: continue
            var url = obj.optString("url", "").trim()
            if (url.startsWith("/")) {
                url = "http://127.0.0.1:$port$url"
            }
            if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) {
                continue
            }
            val title = obj.optString("title", obj.optString("description", obj.optString("name", "PencariMovie Stream")))
                .replace("\n", " · ").trim()
            val hints = obj.optJSONObject("behaviorHints")
            val headersJson = hints?.optJSONObject("proxyHeaders")?.optJSONObject("request")?.toString().orEmpty()
            val combined = "$title ${obj.optString("name", "")} ${obj.optString("description", "")}"
            val size = hints?.optLong("videoSize", 0L) ?: 0L
            batch.httpStreams.add(
                StremioClient.StreamCandidate(
                    VIRTUAL_ADDON_NAME,
                    title.ifBlank { "PencariMovie Stream" },
                    url,
                    StremioClient.detectQuality(combined),
                    StremioClient.detectMediaTags(combined),
                    size.coerceAtLeast(0L),
                    headersJson,
                    StremioClient.detectLanguages(combined)
                )
            )
        }
        return StremioClient.Result.ok(batch)
    }

    @JvmStatic
    fun fetchSubtitles(
        context: Context?,
        type: String?,
        videoId: String?
    ): StremioClient.Result<List<StremioClient.SubtitleCandidate>> {
        val ctx = context?.applicationContext ?: return StremioClient.Result.ok(emptyList())
        if (!isRunning()) return StremioClient.Result.ok(emptyList())
        val path = "/subtitles/${encodeSeg(type.orEmpty())}/${encodeSeg(videoId.orEmpty())}.json"
        val res = fetchLoopbackJson(ctx, path, 6_000)
        if (res.error != null || res.data == null) return StremioClient.Result.ok(emptyList())
        val out = ArrayList<StremioClient.SubtitleCandidate>()
        val arr = res.data.optJSONArray("subtitles") ?: return StremioClient.Result.ok(out)
        val port = activePort
        for (i in 0 until arr.length()) {
            val o = arr.optJSONObject(i) ?: continue
            var url = o.optString("url", "").trim()
            if (url.startsWith("/")) url = "http://127.0.0.1:$port$url"
            if (!url.startsWith("http://", ignoreCase = true) && !url.startsWith("https://", ignoreCase = true)) continue
            out.add(StremioClient.SubtitleCandidate(VIRTUAL_ADDON_NAME, o.optString("lang", "UNKNOWN").uppercase(Locale.US), url))
        }
        return StremioClient.Result.ok(out)
    }

    private fun fetchLoopbackJson(context: Context, resourcePath: String, readTimeoutMs: Int): StremioClient.Result<JSONObject> {
        if (!ensureStarted(context)) {
            return StremioClient.Result.fail(lastError.ifBlank { "PencariMovie server is unavailable." })
        }
        val port = activePort
        val fullPath = basePathPrefix() + (if (resourcePath.startsWith("/")) resourcePath else "/$resourcePath")
        val targetUrl = "http://127.0.0.1:$port$fullPath"
        return runCatching {
            val conn = (URL(targetUrl).openConnection() as HttpURLConnection).apply {
                requestMethod = "GET"
                connectTimeout = 4_000
                readTimeout = readTimeoutMs
                instanceFollowRedirects = false
                setRequestProperty("Accept", "application/json")
            }
            try {
                val code = conn.responseCode
                if (code !in 200..299) {
                    return StremioClient.Result.fail("PencariMovie returned HTTP $code")
                }
                val sb = StringBuilder(8192)
                BufferedReader(InputStreamReader(conn.inputStream, StandardCharsets.UTF_8)).use { reader ->
                    val buf = CharArray(4096)
                    var total = 0
                    while (true) {
                        val n = reader.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > MAX_JSON_BYTES) {
                            return StremioClient.Result.fail("PencariMovie response exceeded safe limit.")
                        }
                        sb.append(buf, 0, n)
                    }
                }
                scheduleIdleShutdown(context)
                StremioClient.Result.ok(JSONObject(sb.toString()))
            } finally {
                conn.disconnect()
            }
        }.getOrElse { t ->
            StremioClient.Result.fail("PencariMovie request failed: ${t.message ?: "error"}")
        }
    }

    private fun encodeSeg(value: String): String =
        runCatching { URLEncoder.encode(value, "UTF-8").replace("+", "%20") }.getOrDefault(value)

    // ==================== SELF-CONTAINED SETTINGS UI ====================

    /**
     * Renders the `Settings → Built-in PencariMovie` screen directly into [container]
     * using pure Android views so `StremioActivity.java` needs only minimal delegation hooks.
     */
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
        rerender: Runnable
    ) {
        val ctx = activity.applicationContext
        fun dp(v: Int): Int = TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, v.toFloat(), activity.resources.displayMetrics
        ).toInt()

        fun rounded(color: Int, radiusDp: Int, strokeColor: Int = 0, strokeDp: Int = 0): GradientDrawable =
            GradientDrawable().apply {
                setColor(color)
                cornerRadius = dp(radiusDp).toFloat()
                if (strokeColor != 0 && strokeDp > 0) setStroke(dp(strokeDp), strokeColor)
            }

        fun card(): LinearLayout = LinearLayout(activity).apply {
            orientation = LinearLayout.VERTICAL
            background = rounded(surfaceColor, 16)
            setPadding(dp(16), dp(14), dp(16), dp(14))
            layoutParams = LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ).apply { setMargins(0, 0, 0, dp(10)) }
        }

        fun text(str: String, sizeSp: Float, bold: Boolean, color: Int): TextView = TextView(activity).apply {
            text = str
            textSize = sizeSp
            setTextColor(color)
            if (bold) typeface = Typeface.DEFAULT_BOLD
        }

        fun primaryBtn(label: String): Button = Button(activity).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            setTextColor(Color.WHITE)
            background = rounded(accentColor, 12)
        }

        fun outlineBtn(label: String): Button = Button(activity).apply {
            text = label
            isAllCaps = false
            textSize = 13f
            setTextColor(textPrimary)
            background = rounded(surface2Color, 12, textSecondary, 1)
        }

        if (!isFeatureEnabled() || !isBinaryBundled(ctx)) {
            card().apply {
                addView(text("Not bundled in this build", 15f, true, textPrimary))
                val msg = text(
                    if (!isFeatureEnabled()) {
                        "Built-in PencariMovie was excluded at build time (ENABLE_PENCARIMOVIE=false)."
                    } else {
                        "This APK was built without libpencarimovie.so. Enable ENABLE_PENCARIMOVIE in the GitHub Actions workflow to bundle it."
                    },
                    12.5f, false, textSecondary
                )
                msg.setPadding(0, dp(6), 0, 0)
                addView(msg)
                container.addView(this)
            }
            return
        }

        if (!hasAcceptedNotice(ctx)) {
            card().apply {
                addView(text("Before you enable PencariMovie", 15f, true, textPrimary))
                val warning = text(
                    "PencariMovie (aiskendi/pencarimovie-server) plays videos shared on Telegram, using a server inside this app. " +
                        "Only this phone connects to that server, but the server itself goes online: it contacts pencarimovie.com " +
                        "to register this install and, unless you add your own token, borrows a Telegram bot from there. " +
                        "It shuts down when idle.",
                    12.5f, false, textSecondary
                )
                warning.setPadding(0, dp(6), 0, dp(12))
                addView(warning)
                val accept = primaryBtn("I understand, continue")
                accept.setOnClickListener {
                    setAcceptedNotice(ctx, true)
                    rerender.run()
                }
                addView(accept, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))
                container.addView(this)
            }
            return
        }

        val enabled = isUserEnabled(ctx)
        val running = isRunning()
        val statusText = when {
            uiBusy.get() -> currentState
            running -> "Running locally (127.0.0.1:$activePort)"
            !enabled -> "Disabled"
            lastError.isNotEmpty() -> lastError
            else -> "Stopped (starts automatically when watching)"
        }

        // Status & Enable card
        card().apply {
            addView(text("Built-in PencariMovie Server", 15f, true, textPrimary))
            val statusRow = LinearLayout(activity).apply {
                orientation = LinearLayout.HORIZONTAL
                gravity = Gravity.CENTER_VERTICAL
                setPadding(0, dp(6), 0, dp(12))
            }
            if (uiBusy.get()) {
                val spin = ProgressBar(activity).apply {
                    indeterminateTintList = ColorStateList.valueOf(accentColor)
                }
                statusRow.addView(spin, LinearLayout.LayoutParams(dp(18), dp(18)).apply { rightMargin = dp(8) })
            }
            val color = if (lastError.isNotEmpty() && !running) accentColor else textSecondary
            statusRow.addView(text(statusText, 12.5f, false, color))
            addView(statusRow)

            val toggleBtn = if (enabled) outlineBtn("Disable & stop server") else primaryBtn("Enable on-demand server")
            toggleBtn.isEnabled = !uiBusy.get()
            toggleBtn.setOnClickListener {
                val next = !enabled
                setUserEnabled(ctx, next)
                statusMessage = if (next) "Enabled. Will start automatically when needed." else "Disabled and stopped."
                rerender.run()
            }
            addView(toggleBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(42)))

            if (enabled) {
                val row = LinearLayout(activity).apply {
                    orientation = LinearLayout.HORIZONTAL
                    setPadding(0, dp(8), 0, 0)
                }
                val startBtn = outlineBtn(if (running) "Restart test" else "Start / Test")
                startBtn.isEnabled = !uiBusy.get()
                startBtn.setOnClickListener {
                    uiBusy.set(true)
                    currentState = "Starting…"
                    rerender.run()
                    worker.execute {
                        if (running) stopServer()
                        val ok = ensureStarted(ctx)
                        statusMessage = if (ok) "Server is healthy on 127.0.0.1:$activePort." else lastError
                        uiBusy.set(false)
                        mainHandler.post { if (!activity.isFinishing && !activity.isDestroyed) rerender.run() }
                    }
                }
                row.addView(startBtn, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) })

                val stopBtn = outlineBtn("Stop now")
                stopBtn.isEnabled = !uiBusy.get() && running
                stopBtn.setOnClickListener {
                    uiBusy.set(true)
                    rerender.run()
                    worker.execute {
                        stopServer()
                        statusMessage = "Server stopped."
                        uiBusy.set(false)
                        mainHandler.post { if (!activity.isFinishing && !activity.isDestroyed) rerender.run() }
                    }
                }
                row.addView(stopBtn, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(6) })
                addView(row)
            }

            if (statusMessage.isNotEmpty()) {
                val feedback = text(statusMessage, 11.5f, false, textSecondary)
                feedback.setPadding(0, dp(8), 0, 0)
                addView(feedback)
            }
            container.addView(this)
        }

        // Auto-shutdown idle timer card
        card().apply {
            addView(text("Auto-close after idle", 14f, true, textPrimary))
            val cur = getIdleTimeoutMinutes(ctx)
            val sub = text("Stops the background binary after $cur min without playback or stream requests.", 12f, false, textSecondary)
            sub.setPadding(0, dp(3), 0, dp(10))
            addView(sub)

            val chips = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            for (mins in listOf(1, 3, 5, 10)) {
                val active = cur == mins
                val b = Button(activity).apply {
                    text = "${mins}m"
                    isAllCaps = false
                    textSize = 12f
                    setTextColor(if (active) Color.WHITE else textPrimary)
                    background = rounded(if (active) accentColor else surface2Color, 10)
                    setOnClickListener {
                        setIdleTimeoutMinutes(ctx, mins)
                        rerender.run()
                    }
                }
                chips.addView(b, LinearLayout.LayoutParams(0, dp(36), 1f).apply {
                    setMargins(dp(2), 0, dp(2), 0)
                })
            }
            addView(chips)
            container.addView(this)
        }

        // Optional BOT_TOKEN card
        card().apply {
            addView(text("Telegram BOT_TOKEN (optional)", 14f, true, textPrimary))
            val savedNote = if (hasBotToken(ctx)) "A token is saved encrypted on this device." else "Leave blank to borrow a bot from pencarimovie.com."
            val sub = text(savedNote, 12f, false, textSecondary)
            sub.setPadding(0, dp(3), 0, dp(8))
            addView(sub)

            val input = EditText(activity).apply {
                hint = "123456:ABC-DEF… (optional)"
                setText(draftBotToken)
                setSingleLine(true)
                inputType = InputType.TYPE_CLASS_TEXT or InputType.TYPE_TEXT_VARIATION_PASSWORD
                textSize = 13f
                setTextColor(textPrimary)
                setHintTextColor(textSecondary)
                background = rounded(surface2Color, 12)
                setPadding(dp(12), dp(10), dp(12), dp(10))
            }
            addView(input, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT).apply {
                bottomMargin = dp(8)
            })

            val btnRow = LinearLayout(activity).apply { orientation = LinearLayout.HORIZONTAL }
            val saveBtn = primaryBtn("Save token")
            saveBtn.setOnClickListener {
                val valStr = input.text.toString().trim()
                draftBotToken = ""
                setBotToken(ctx, valStr)
                stopServerAsync()
                statusMessage = if (valStr.isEmpty()) "Cleared token." else "Token saved encrypted (restarts on next use)."
                Toast.makeText(activity, statusMessage, Toast.LENGTH_SHORT).show()
                rerender.run()
            }
            btnRow.addView(saveBtn, LinearLayout.LayoutParams(0, dp(38), 1f).apply { rightMargin = dp(6) })

            val clearBtn = outlineBtn("Clear")
            clearBtn.setOnClickListener {
                draftBotToken = ""
                setBotToken(ctx, "")
                stopServerAsync()
                statusMessage = "Cleared saved token."
                rerender.run()
            }
            btnRow.addView(clearBtn, LinearLayout.LayoutParams(0, dp(38), 1f).apply { leftMargin = dp(6) })
            addView(btnRow)
            container.addView(this)
        }

        // Redacted logs button
        val logsBtn = outlineBtn("View server logs")
        logsBtn.setOnClickListener {
            val content = getRedactedLogs().ifBlank { "No server logs yet." }
            AlertDialog.Builder(activity)
                .setTitle("PencariMovie logs (redacted)")
                .setMessage(content)
                .setPositiveButton("Close", null)
                .show()
        }
        container.addView(logsBtn, LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(40)))
    }

    // ==================== LOGS & KEYSTORE CRYPTO ====================

    private fun appendLog(raw: String, token: String, botToken: String) {
        var safe = raw.take(300)
        if (token.isNotEmpty()) safe = safe.replace(token, "[REDACTED]")
        if (botToken.isNotEmpty()) safe = safe.replace(botToken, "[REDACTED]")
        synchronized(logLock) {
            if (logRing.size >= MAX_LOG_LINES) logRing.removeFirst()
            logRing.addLast(safe)
        }
    }

    private fun getRedactedLogs(): String {
        synchronized(logLock) {
            return logRing.joinToString("\n")
        }
    }

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (ks.containsAlias(KEYSTORE_ALIAS)) {
            return ks.getKey(KEYSTORE_ALIAS, null) as SecretKey
        }
        val gen = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        gen.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return gen.generateKey()
    }

    private fun encryptToken(plain: String): String? = runCatching {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ct, 0, combined, iv.size, ct.size)
        Base64.encodeToString(combined, Base64.NO_WRAP)
    }.getOrNull()

    private fun decryptToken(encoded: String): String? = runCatching {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        if (combined.size <= 12) return null
        val iv = combined.copyOfRange(0, 12)
        val ct = combined.copyOfRange(12, combined.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        String(cipher.doFinal(ct), StandardCharsets.UTF_8)
    }.getOrNull()
}
