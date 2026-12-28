@file:Suppress("unused")

package com.lagradost.cloudstream3.utils

import android.content.Context
import androidx.core.content.edit
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.module.kotlin.kotlinModule

const val PREFERENCES_NAME = "tubestream_cloudstream_extension_preferences"

/** SharedPreferences-backed compatibility layer for provider-specific extension settings. */
object DataStore {
    @JvmField
    val mapper: JsonMapper = JsonMapper.builder()
        .addModule(kotlinModule())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .build()

    private fun prefs(context: Context) =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @JvmStatic fun getFolderName(folder: String, path: String): String = "$folder/$path"

    @JvmStatic fun Context.getSharedPrefs() = prefs(this)
    @JvmStatic fun Context.getDefaultSharedPrefs() =
        androidx.preference.PreferenceManager.getDefaultSharedPreferences(this)

    @JvmStatic fun Context.containsKey(path: String): Boolean = prefs(this).contains(path)
    @JvmStatic fun Context.containsKey(folder: String, path: String): Boolean =
        containsKey(getFolderName(folder, path))

    @JvmStatic fun Context.getKeys(folder: String): List<String> {
        val prefix = folder.trimEnd('/') + "/"
        return prefs(this).all.keys.filter { it.startsWith(prefix) }
    }

    @JvmStatic fun Context.removeKey(path: String) { prefs(this).edit { remove(path) } }
    @JvmStatic fun Context.removeKey(folder: String, path: String) = removeKey(getFolderName(folder, path))

    @JvmStatic fun Context.removeKeys(folder: String): Int {
        val keys = getKeys(folder)
        prefs(this).edit { keys.forEach(::remove) }
        return keys.size
    }

    @JvmStatic fun <T> Context.setKey(path: String, value: T) {
        runCatching { prefs(this).edit { putString(path, mapper.writeValueAsString(value)) } }
    }
    @JvmStatic fun <T> Context.setKey(folder: String, path: String, value: T) =
        setKey(getFolderName(folder, path), value)

    @JvmStatic fun <T> setKey(context: Context?, path: String, value: T) {
        context?.let { it.setKey(path, value) }
    }

    @JvmStatic fun removeKey(context: Context?, path: String) {
        context?.let { it.removeKey(path) }
    }

    @JvmStatic fun removeKeys(context: Context?, folder: String): Int =
        context?.removeKeys(folder) ?: 0

    @JvmStatic fun getKeys(context: Context?, folder: String): List<String> =
        context?.getKeys(folder) ?: emptyList()

    @JvmStatic inline fun <reified T : Any> getKey(context: Context?, path: String, default: T?): T? {
        val json = context?.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)
            ?.getString(path, null) ?: return default
        return runCatching { mapper.readValue(json, T::class.java) }.getOrNull() ?: default
    }
}
