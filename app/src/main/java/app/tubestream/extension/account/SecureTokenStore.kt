package app.tubestream.extension.account

import android.content.Context
import android.content.SharedPreferences
import android.security.keystore.KeyGenParameterSpec
import android.security.keystore.KeyProperties
import android.util.Base64
import java.nio.charset.StandardCharsets
import java.security.KeyStore
import javax.crypto.Cipher
import javax.crypto.KeyGenerator
import javax.crypto.SecretKey
import javax.crypto.spec.GCMParameterSpec

/**
 * Hardware-backed Android Keystore AES-256-GCM store for Google Drive account metadata,
 * Trakt/SIMKL OAuth access & refresh tokens, custom developer client IDs, and offline queue state.
 *
 * Values stored here are strictly device-local and are never written into Drive backups,
 * local JSON exports, or logs.
 */
object SecureTokenStore {
    private const val PREF_NAME = "tubestream_secure_accounts_v1"
    private const val KEYSTORE_ALIAS = "tubestream_accounts_master_key"

    private const val KEY_GOOGLE_CONNECTED = "google_connected"
    private const val KEY_GOOGLE_EMAIL = "google_email"
    private const val KEY_GOOGLE_NAME = "google_name"
    private const val KEY_DRIVE_FILE_ID = "drive_file_id"
    private const val KEY_DRIVE_LAST_BACKUP = "drive_last_backup_ms"
    private const val KEY_DRIVE_LAST_DEVICE = "drive_last_device"
    private const val KEY_DRIVE_AUTO_BACKUP = "drive_auto_backup"
    private const val KEY_DRIVE_LAST_ERROR = "drive_last_error"

    @Volatile
    private var prefs: SharedPreferences? = null

    @JvmStatic
    fun initialize(context: Context) {
        if (prefs == null) {
            synchronized(this) {
                if (prefs == null) {
                    prefs = context.applicationContext.getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE)
                }
            }
        }
    }

    private fun sp(context: Context? = null): SharedPreferences {
        if (prefs == null && context != null) initialize(context)
        return checkNotNull(prefs) { "SecureTokenStore.initialize(context) was not called." }
    }

    // ---- Generic encrypted string helpers ----

    fun getEncrypted(key: String, context: Context? = null): String {
        val raw = sp(context).getString(key, null) ?: return ""
        if (raw.isEmpty()) return ""
        return runCatching { decrypt(raw) }.getOrDefault("")
    }

    fun putEncrypted(key: String, value: String, context: Context? = null) {
        val editor = sp(context).edit()
        if (value.isEmpty()) {
            editor.remove(key)
        } else {
            runCatching { encrypt(value) }.onSuccess { editor.putString(key, it) }
        }
        editor.apply()
    }

    fun getString(key: String, default: String = "", context: Context? = null): String =
        sp(context).getString(key, default) ?: default

    fun putString(key: String, value: String, context: Context? = null) {
        sp(context).edit().putString(key, value).apply()
    }

    fun getLong(key: String, default: Long = 0L, context: Context? = null): Long =
        sp(context).getLong(key, default)

    fun putLong(key: String, value: Long, context: Context? = null) {
        sp(context).edit().putLong(key, value).apply()
    }

    fun getBoolean(key: String, default: Boolean = false, context: Context? = null): Boolean =
        sp(context).getBoolean(key, default)

    fun putBoolean(key: String, value: Boolean, context: Context? = null) {
        sp(context).edit().putBoolean(key, value).apply()
    }

    fun remove(vararg keys: String, context: Context? = null) {
        val editor = sp(context).edit()
        keys.forEach { editor.remove(it) }
        editor.apply()
    }

    // ---- Google Drive account metadata ----

    @JvmStatic
    fun isGoogleConnected(context: Context? = null): Boolean =
        getBoolean(KEY_GOOGLE_CONNECTED, false, context)

    @JvmStatic
    fun setGoogleAccount(context: Context, email: String, displayName: String) {
        putBoolean(KEY_GOOGLE_CONNECTED, true, context)
        if (email.isNotBlank()) putEncrypted(KEY_GOOGLE_EMAIL, email.trim(), context)
        if (displayName.isNotBlank()) putEncrypted(KEY_GOOGLE_NAME, displayName.trim(), context)
        putString(KEY_DRIVE_LAST_ERROR, "", context)
    }

    @JvmStatic
    fun getGoogleEmail(context: Context? = null): String = getEncrypted(KEY_GOOGLE_EMAIL, context)

    @JvmStatic
    fun getGoogleDisplayName(context: Context? = null): String = getEncrypted(KEY_GOOGLE_NAME, context)

    @JvmStatic
    fun getDriveFileId(context: Context? = null): String = getString(KEY_DRIVE_FILE_ID, "", context)

    @JvmStatic
    fun setDriveBackupMeta(context: Context, fileId: String, timestampMs: Long, deviceLabel: String) {
        if (fileId.isNotBlank()) putString(KEY_DRIVE_FILE_ID, fileId, context)
        putLong(KEY_DRIVE_LAST_BACKUP, timestampMs, context)
        putString(KEY_DRIVE_LAST_DEVICE, deviceLabel, context)
        putString(KEY_DRIVE_LAST_ERROR, "", context)
    }

    @JvmStatic
    fun getDriveLastBackupMs(context: Context? = null): Long = getLong(KEY_DRIVE_LAST_BACKUP, 0L, context)

    @JvmStatic
    fun getDriveLastDevice(context: Context? = null): String = getString(KEY_DRIVE_LAST_DEVICE, "", context)

    @JvmStatic
    fun isDriveAutoBackupEnabled(context: Context? = null): Boolean =
        getBoolean(KEY_DRIVE_AUTO_BACKUP, true, context)

    @JvmStatic
    fun setDriveAutoBackupEnabled(context: Context, enabled: Boolean) {
        putBoolean(KEY_DRIVE_AUTO_BACKUP, enabled, context)
    }

    @JvmStatic
    fun getDriveLastError(context: Context? = null): String = getString(KEY_DRIVE_LAST_ERROR, "", context)

    @JvmStatic
    fun setDriveLastError(context: Context, message: String) {
        putString(KEY_DRIVE_LAST_ERROR, message.take(240), context)
    }

    @JvmStatic
    fun clearGoogleAccount(context: Context) {
        remove(
            KEY_GOOGLE_CONNECTED,
            KEY_GOOGLE_EMAIL,
            KEY_GOOGLE_NAME,
            KEY_DRIVE_FILE_ID,
            KEY_DRIVE_LAST_BACKUP,
            KEY_DRIVE_LAST_DEVICE,
            KEY_DRIVE_LAST_ERROR,
            context = context
        )
    }

    // ---- Android Keystore AES-256-GCM ----

    private fun getOrCreateKey(): SecretKey {
        val ks = KeyStore.getInstance("AndroidKeyStore").apply { load(null) }
        if (ks.containsAlias(KEYSTORE_ALIAS)) {
            val existing = ks.getKey(KEYSTORE_ALIAS, null)
            if (existing is SecretKey) return existing
        }
        val generator = KeyGenerator.getInstance(KeyProperties.KEY_ALGORITHM_AES, "AndroidKeyStore")
        generator.init(
            KeyGenParameterSpec.Builder(
                KEYSTORE_ALIAS,
                KeyProperties.PURPOSE_ENCRYPT or KeyProperties.PURPOSE_DECRYPT
            )
                .setBlockModes(KeyProperties.BLOCK_MODE_GCM)
                .setEncryptionPaddings(KeyProperties.ENCRYPTION_PADDING_NONE)
                .setKeySize(256)
                .build()
        )
        return generator.generateKey()
    }

    private fun encrypt(plain: String): String {
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.ENCRYPT_MODE, getOrCreateKey())
        val iv = cipher.iv
        val ct = cipher.doFinal(plain.toByteArray(StandardCharsets.UTF_8))
        val combined = ByteArray(iv.size + ct.size)
        System.arraycopy(iv, 0, combined, 0, iv.size)
        System.arraycopy(ct, 0, combined, iv.size, ct.size)
        return Base64.encodeToString(combined, Base64.NO_WRAP)
    }

    private fun decrypt(encoded: String): String {
        val combined = Base64.decode(encoded, Base64.NO_WRAP)
        if (combined.size <= 12) return ""
        val iv = ByteArray(12)
        val ct = ByteArray(combined.size - 12)
        System.arraycopy(combined, 0, iv, 0, 12)
        System.arraycopy(combined, 12, ct, 0, ct.size)
        val cipher = Cipher.getInstance("AES/GCM/NoPadding")
        cipher.init(Cipher.DECRYPT_MODE, getOrCreateKey(), GCMParameterSpec(128, iv))
        return String(cipher.doFinal(ct), StandardCharsets.UTF_8)
    }
}
