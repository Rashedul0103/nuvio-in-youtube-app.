package app.tubestream.extension.account

import android.app.Activity
import android.content.Context
import android.content.Intent
import android.util.Log
import androidx.credentials.CredentialManager
import androidx.credentials.GetCredentialRequest
import androidx.credentials.exceptions.GetCredentialException
import app.tubestream.nuvio.BuildConfig
import com.google.android.gms.auth.api.identity.AuthorizationRequest
import com.google.android.gms.auth.api.identity.Identity
import com.google.android.gms.common.api.Scope
import com.google.android.gms.tasks.Tasks
import com.google.android.libraries.identity.googleid.GetGoogleIdOption
import com.google.android.libraries.identity.googleid.GoogleIdTokenCredential
import kotlinx.coroutines.CoroutineScope
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import okhttp3.MediaType.Companion.toMediaType
import okhttp3.OkHttpClient
import okhttp3.Request
import okhttp3.RequestBody.Companion.toRequestBody
import org.json.JSONObject
import java.io.ByteArrayOutputStream
import java.net.URLEncoder
import java.nio.charset.StandardCharsets
import java.time.Instant
import java.util.concurrent.TimeUnit

/**
 * Hidden Google Drive appDataFolder client using Play Services AuthorizationClient
 * with least-privilege scope (drive.appdata) and Drive REST API v3 over OkHttp.
 *
 * No general Drive files are ever accessed.
 */
object GoogleDriveBackupClient {
    private const val TAG = "TubeStreamDrive"
    const val DRIVE_APPDATA_SCOPE = "https://www.googleapis.com/auth/drive.appdata"
    private const val BACKUP_FILE_NAME = "tubestream-backup.json"
    private const val DRIVE_FILES_URL = "https://www.googleapis.com/drive/v3/files"
    private const val DRIVE_UPLOAD_URL = "https://www.googleapis.com/upload/drive/v3/files"

    private val http = OkHttpClient.Builder()
        .connectTimeout(15, TimeUnit.SECONDS)
        .readTimeout(30, TimeUnit.SECONDS)
        .writeTimeout(30, TimeUnit.SECONDS)
        .build()

    data class OpResult(
        val ok: Boolean,
        val message: String,
        val fileId: String = "",
        val rawJson: String = "",
        val modifiedTimeMs: Long = 0L,
        val sizeBytes: Long = 0L,
        val missingExtensions: List<JSONObject> = emptyList()
    )

    data class RemoteFileInfo(
        val fileId: String,
        val modifiedTimeMs: Long,
        val sizeBytes: Long
    )

    interface AuthCallback {
        fun onAuthorized(accessToken: String)
        fun onResolutionLaunched()
        fun onError(message: String)
    }

    /**
     * Initiates Google Drive appDataFolder authorization.
     * Because StremioActivity extends android.app.Activity, consent resolution uses
     * startIntentSenderForResult with [requestCode] and completes in handleAuthActivityResult.
     */
    @JvmStatic
    fun requestDriveAuthorization(activity: Activity, requestCode: Int, callback: AuthCallback) {
        val req = AuthorizationRequest.builder()
            .setRequestedScopes(listOf(Scope(DRIVE_APPDATA_SCOPE)))
            .build()

        Identity.getAuthorizationClient(activity)
            .authorize(req)
            .addOnSuccessListener { result ->
                if (result.hasResolution()) {
                    val pi = result.pendingIntent
                    if (pi == null) {
                        callback.onError("Google Drive permission screen could not be opened.")
                        return@addOnSuccessListener
                    }
                    try {
                        activity.startIntentSenderForResult(pi.intentSender, requestCode, null, 0, 0, 0)
                        callback.onResolutionLaunched()
                    } catch (t: Throwable) {
                        callback.onError("Could not start Google consent flow: ${t.message ?: "error"}")
                    }
                } else {
                    val token = result.accessToken
                    if (!token.isNullOrBlank()) {
                        callback.onAuthorized(token)
                    } else {
                        callback.onError("Google did not return an access token. Verify the app OAuth SHA-1 setup.")
                    }
                }
            }
            .addOnFailureListener { e ->
                Log.w(TAG, "Drive authorization failed", e)
                callback.onError(friendlyAuthError(e))
            }
    }

    @JvmStatic
    fun extractAccessTokenFromIntent(activity: Activity, data: Intent?): String? {
        if (data == null) return null
        return runCatching {
            val res = Identity.getAuthorizationClient(activity).getAuthorizationResultFromIntent(data)
            res.accessToken?.takeIf { it.isNotBlank() }
        }.onFailure {
            Log.w(TAG, "Could not read Drive auth result", it)
        }.getOrNull()
    }

    /**
     * Optional Credential Manager helper to populate Google email/name when GOOGLE_WEB_CLIENT_ID
     * is configured via Gradle BuildConfig. Never blocks Drive backup if not configured.
     */
    @JvmStatic
    fun tryFetchProfileWithCredentialManager(activity: Activity, onDone: (email: String, name: String) -> Unit) {
        val webClientId = BuildConfig.GOOGLE_WEB_CLIENT_ID.trim()
        if (webClientId.isEmpty()) {
            onDone("", "")
            return
        }
        CoroutineScope(Dispatchers.Main).launch {
            runCatching {
                val cm = CredentialManager.create(activity)
                val opt = GetGoogleIdOption.Builder()
                    .setFilterByAuthorizedAccounts(false)
                    .setServerClientId(webClientId)
                    .setAutoSelectEnabled(false)
                    .build()
                val req = GetCredentialRequest.Builder().addCredentialOption(opt).build()
                val response = cm.getCredential(activity, req)
                val cred = GoogleIdTokenCredential.createFrom(response.credential.data)
                onDone(cred.id, cred.displayName.orEmpty())
            }.onFailure { e ->
                if (e !is GetCredentialException) Log.d(TAG, "Profile hint skipped", e)
                onDone("", "")
            }
        }
    }

    /** Silently fetches an already-granted access token on a background thread. */
    private fun silentAccessToken(context: Context): String? {
        return runCatching {
            val req = AuthorizationRequest.builder()
                .setRequestedScopes(listOf(Scope(DRIVE_APPDATA_SCOPE)))
                .build()
            val result = Tasks.await(
                Identity.getAuthorizationClient(context.applicationContext).authorize(req),
                12,
                TimeUnit.SECONDS
            )
            if (result.hasResolution()) null else result.accessToken?.takeIf { it.isNotBlank() }
        }.getOrNull()
    }

    @JvmStatic
    fun fetchAccountEmailBestEffort(accessToken: String): Pair<String, String> {
        return runCatching {
            val cleanReq = Request.Builder()
                .url("https://www.googleapis.com/drive/v3/about?fields=user(displayName,emailAddress)")
                .header("Authorization", "Bearer $accessToken")
                .build()
            http.newCall(cleanReq).execute().use { res ->
                if (!res.isSuccessful) return "" to ""
                val json = JSONObject(res.body?.string().orEmpty())
                val user = json.optJSONObject("user") ?: return "" to ""
                user.optString("emailAddress", "") to user.optString("displayName", "")
            }
        }.getOrDefault("" to "")
    }

    @JvmStatic
    fun inspectRemoteBackup(context: Context, explicitToken: String? = null): OpResult {
        val token = explicitToken?.takeIf { it.isNotBlank() } ?: silentAccessToken(context)
            ?: return OpResult(false, "Sign in again to access Google Drive backup.")
        val info = findBackupFile(token) ?: return OpResult(true, "No Drive backup found yet.", fileId = "")
        val content = downloadBackup(token, info.fileId)
            ?: return OpResult(false, "Found Drive backup, but failed to download it.", fileId = info.fileId)
        return OpResult(
            ok = true,
            message = "Backup found.",
            fileId = info.fileId,
            rawJson = content,
            modifiedTimeMs = info.modifiedTimeMs,
            sizeBytes = info.sizeBytes
        )
    }

    @JvmStatic
    fun performBackupNow(context: Context, explicitToken: String? = null): OpResult {
        val ctx = context.applicationContext
        val token = explicitToken?.takeIf { it.isNotBlank() } ?: silentAccessToken(ctx)
            ?: run {
                val msg = "Google Drive permission expired. Tap Sign in again."
                SecureTokenStore.setDriveLastError(ctx, msg)
                return OpResult(false, msg)
            }

        val json = BackupManager.exportFullSnapshot(ctx)
        if (json.length > BackupManager.MAX_BACKUP_BYTES) {
            val msg = "Backup is too large to upload."
            SecureTokenStore.setDriveLastError(ctx, msg)
            return OpResult(false, msg)
        }

        val existingId = SecureTokenStore.getDriveFileId(ctx).ifBlank { findBackupFile(token)?.fileId.orEmpty() }
        val uploadedId = if (existingId.isNotBlank()) {
            updateBackupFile(token, existingId, json) ?: createBackupFile(token, json)
        } else {
            createBackupFile(token, json)
        }

        if (uploadedId.isNullOrBlank()) {
            val msg = "Upload to Google Drive failed. Check your connection and try again."
            SecureTokenStore.setDriveLastError(ctx, msg)
            return OpResult(false, msg)
        }

        val now = System.currentTimeMillis()
        SecureTokenStore.setDriveBackupMeta(ctx, uploadedId, now, BackupManager.deviceLabel())
        return OpResult(true, "Backed up to Google Drive.", fileId = uploadedId, modifiedTimeMs = now, sizeBytes = json.toByteArray(StandardCharsets.UTF_8).size.toLong())
    }

    @JvmStatic
    fun performRestoreNow(
        context: Context,
        mode: BackupManager.RestoreMode,
        explicitToken: String? = null,
        prefetchedJson: String? = null,
        prefetchedFileId: String? = null
    ): OpResult {
        val ctx = context.applicationContext
        val fileId: String
        val rawJson: String

        if (!prefetchedJson.isNullOrBlank()) {
            fileId = prefetchedFileId.orEmpty()
            rawJson = prefetchedJson
        } else {
            val inspected = inspectRemoteBackup(ctx, explicitToken)
            if (!inspected.ok) {
                SecureTokenStore.setDriveLastError(ctx, inspected.message)
                return inspected
            }
            if (inspected.fileId.isBlank() || inspected.rawJson.isBlank()) {
                return OpResult(false, "No backup found in your Google Drive app folder.")
            }
            fileId = inspected.fileId
            rawJson = inspected.rawJson
        }

        val outcome = BackupManager.applySnapshot(ctx, rawJson, mode)
        if (!outcome.ok) {
            SecureTokenStore.setDriveLastError(ctx, outcome.message)
            return OpResult(false, outcome.message)
        }

        val summary = BackupManager.parseSummary(rawJson)
        if (fileId.isNotBlank()) {
            SecureTokenStore.setDriveBackupMeta(
                ctx,
                fileId,
                summary?.exportedAtMs?.takeIf { it > 0L } ?: System.currentTimeMillis(),
                summary?.deviceLabel.orEmpty()
            )
        }
        return OpResult(
            ok = true,
            message = outcome.message,
            fileId = fileId,
            missingExtensions = outcome.missingExtensions
        )
    }

    @JvmStatic
    fun signOut(context: Context) {
        SecureTokenStore.clearGoogleAccount(context.applicationContext)
    }

    private fun findBackupFile(token: String): RemoteFileInfo? {
        return runCatching {
            val q = URLEncoder.encode("name = '$BACKUP_FILE_NAME' and trashed = false", "UTF-8")
            val url = "$DRIVE_FILES_URL?spaces=appDataFolder&q=$q&fields=files(id,name,modifiedTime,size)&pageSize=5"
            val req = Request.Builder()
                .url(url)
                .header("Authorization", "Bearer $token")
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    Log.w(TAG, "Drive list failed: HTTP ${res.code}")
                    return null
                }
                val body = JSONObject(res.body?.string().orEmpty())
                val files = body.optJSONArray("files") ?: return null
                if (files.length() == 0) return null
                val first = files.optJSONObject(0) ?: return null
                val id = first.optString("id", "")
                if (id.isBlank()) return null
                val modMs = runCatching { Instant.parse(first.optString("modifiedTime")).toEpochMilli() }.getOrDefault(0L)
                val size = first.optString("size", "0").toLongOrNull() ?: 0L
                RemoteFileInfo(id, modMs, size)
            }
        }.onFailure { Log.w(TAG, "Drive find failed", it) }.getOrNull()
    }

    private fun downloadBackup(token: String, fileId: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url("$DRIVE_FILES_URL/$fileId?alt=media")
                .header("Authorization", "Bearer $token")
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) return null
                val body = res.body ?: return null
                if (body.contentLength() > BackupManager.MAX_BACKUP_BYTES) return null
                body.byteStream().use { input ->
                    val out = ByteArrayOutputStream()
                    val buf = ByteArray(8192)
                    var total = 0
                    while (true) {
                        val n = input.read(buf)
                        if (n < 0) break
                        total += n
                        if (total > BackupManager.MAX_BACKUP_BYTES) return null
                        out.write(buf, 0, n)
                    }
                    out.toString(StandardCharsets.UTF_8.name())
                }
            }
        }.onFailure { Log.w(TAG, "Drive download failed", it) }.getOrNull()
    }

    private fun createBackupFile(token: String, json: String): String? {
        return runCatching {
            val boundary = "tubestream_boundary_${System.currentTimeMillis()}"
            val metadata = JSONObject()
                .put("name", BACKUP_FILE_NAME)
                .put("parents", org.json.JSONArray().put("appDataFolder"))
                .put("mimeType", "application/json")
                .toString()

            val payload = buildString {
                append("--").append(boundary).append("\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                append(metadata).append("\r\n")
                append("--").append(boundary).append("\r\n")
                append("Content-Type: application/json; charset=UTF-8\r\n\r\n")
                append(json).append("\r\n")
                append("--").append(boundary).append("--\r\n")
            }

            val req = Request.Builder()
                .url("$DRIVE_UPLOAD_URL?uploadType=multipart&fields=id")
                .header("Authorization", "Bearer $token")
                .post(payload.toRequestBody("multipart/related; boundary=$boundary".toMediaType()))
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    Log.w(TAG, "Drive create failed: HTTP ${res.code}")
                    return null
                }
                JSONObject(res.body?.string().orEmpty()).optString("id", "").ifBlank { null }
            }
        }.onFailure { Log.w(TAG, "Drive create error", it) }.getOrNull()
    }

    private fun updateBackupFile(token: String, fileId: String, json: String): String? {
        return runCatching {
            val req = Request.Builder()
                .url("$DRIVE_UPLOAD_URL/$fileId?uploadType=media&fields=id")
                .header("Authorization", "Bearer $token")
                .patch(json.toRequestBody("application/json; charset=UTF-8".toMediaType()))
                .build()
            http.newCall(req).execute().use { res ->
                if (!res.isSuccessful) {
                    Log.w(TAG, "Drive update failed: HTTP ${res.code}")
                    return null
                }
                JSONObject(res.body?.string().orEmpty()).optString("id", fileId).ifBlank { fileId }
            }
        }.onFailure { Log.w(TAG, "Drive update error", it) }.getOrNull()
    }

    private fun friendlyAuthError(e: Exception): String {
        val msg = e.message.orEmpty()
        return when {
            msg.contains("10:") || msg.contains("DEVELOPER_ERROR", true) ->
                "Google OAuth is not configured for this build's package name and SHA-1 fingerprint yet."
            msg.contains("12501") || msg.contains("cancel", true) ->
                "Sign-in cancelled."
            else -> "Google sign-in failed: ${msg.ifBlank { "please try again" }.take(140)}"
        }
    }
}
