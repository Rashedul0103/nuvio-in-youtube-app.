@file:Suppress("unused")

package com.lagradost.cloudstream3.utils

import android.content.Context
import android.content.SharedPreferences
import androidx.core.content.edit
import androidx.preference.PreferenceManager
import com.fasterxml.jackson.databind.DeserializationFeature
import com.fasterxml.jackson.databind.json.JsonMapper
import com.fasterxml.jackson.module.kotlin.kotlinModule
import com.lagradost.cloudstream3.CloudStreamApp
import kotlin.reflect.KClass
import kotlin.reflect.KProperty

const val PREFERENCES_NAME = "rebuild_preference"

/** Implements the preference delegate used by CloudStream settings definitions. */
class PreferenceDelegate<T : Any>(
    val key: String,
    val default: T
) {
    private val klass: KClass<out T> = default::class
    private var cache: T? = null

    operator fun getValue(self: Any?, property: KProperty<*>): T =
        cache ?: CloudStreamApp.getKeyClass(key, klass.java)?.also { cache = it } ?: default

    operator fun setValue(self: Any?, property: KProperty<*>, value: T?) {
        cache = value
        if (value == null) CloudStreamApp.removeKey(key)
        else CloudStreamApp.setKeyClass(key, value)
    }
}

/** Batches preference writes as CloudStream extensions expect. */
data class Editor(val editor: SharedPreferences.Editor) {
    fun <T> setKeyRaw(path: String, value: T) {
        when (value) {
            is Boolean -> editor.putBoolean(path, value)
            is Int -> editor.putInt(path, value)
            is String -> editor.putString(path, value)
            is Float -> editor.putFloat(path, value)
            is Long -> editor.putLong(path, value)
            is Set<*> -> if (value.all { it is String }) {
                @Suppress("UNCHECKED_CAST")
                editor.putStringSet(path, value as Set<String>)
            } else {
                editor.putString(path, DataStore.mapper.writeValueAsString(value))
            }
            else -> editor.putString(path, DataStore.mapper.writeValueAsString(value))
        }
    }

    fun apply() {
        editor.apply()
    }
}

object DataStore {
    @JvmField
    val mapper: JsonMapper = JsonMapper.builder()
        .addModule(kotlinModule())
        .configure(DeserializationFeature.FAIL_ON_UNKNOWN_PROPERTIES, false)
        .build()

    private fun preferences(context: Context): SharedPreferences =
        context.getSharedPreferences(PREFERENCES_NAME, Context.MODE_PRIVATE)

    @JvmStatic fun Context.getSharedPrefs(): SharedPreferences = preferences(this)
    @JvmStatic fun Context.getDefaultSharedPrefs(): SharedPreferences =
        PreferenceManager.getDefaultSharedPreferences(this)

    @JvmStatic fun getFolderName(folder: String, path: String): String = "$folder/$path"

    @JvmStatic fun editor(context: Context, isEditingAppSettings: Boolean = false): Editor {
        val prefs = if (isEditingAppSettings) context.getDefaultSharedPrefs() else context.getSharedPrefs()
        return Editor(prefs.edit())
    }

    @JvmStatic fun Context.getKeys(folder: String): List<String> {
        val prefix = folder.trimEnd('/') + "/"
        return getSharedPrefs().all.keys.filter { it.startsWith(prefix) }
    }

    @JvmStatic fun Context.containsKey(path: String): Boolean = getSharedPrefs().contains(path)
    @JvmStatic fun Context.containsKey(folder: String, path: String): Boolean =
        containsKey(getFolderName(folder, path))

    @JvmStatic fun Context.removeKey(path: String) {
        getSharedPrefs().edit { remove(path) }
    }

    @JvmStatic fun Context.removeKey(folder: String, path: String) =
        removeKey(getFolderName(folder, path))

    @JvmStatic fun Context.removeKeys(folder: String): Int {
        val keys = getKeys(folder)
        getSharedPrefs().edit { keys.forEach { remove(it) } }
        return keys.size
    }

    @JvmStatic fun <T> Context.setKey(path: String, value: T) {
        runCatching {
            getSharedPrefs().edit { putString(path, mapper.writeValueAsString(value)) }
        }
    }

    @JvmStatic fun <T> Context.setKey(folder: String, path: String, value: T) =
        setKey(getFolderName(folder, path), value)

    @JvmStatic fun <T> Context.getKey(path: String, valueType: Class<T>): T? {
        val json = getSharedPrefs().getString(path, null) ?: return null
        return runCatching { mapper.readValue(json, valueType) }.getOrNull()
    }

    @JvmStatic inline fun <reified T : Any> Context.getKey(path: String, default: T?): T? {
        val json = getSharedPrefs().getString(path, null) ?: return default
        return runCatching { mapper.readValue(json, T::class.java) }.getOrNull() ?: default
    }

    @JvmStatic inline fun <reified T : Any> Context.getKey(path: String): T? =
        getKey(path, null)

    @JvmStatic inline fun <reified T : Any> Context.getKey(folder: String, path: String): T? =
        getKey(getFolderName(folder, path), null)

    @JvmStatic inline fun <reified T : Any> Context.getKey(folder: String, path: String, default: T?): T? =
        getKey(getFolderName(folder, path), default)

    @JvmStatic inline fun <reified T : Any> String.toKotlinObject(): T =
        mapper.readValue(this, T::class.java)

    @JvmStatic fun <T> String.toKotlinObject(valueType: Class<T>): T =
        mapper.readValue(this, valueType)

    @JvmStatic fun <T> setKey(context: Context?, path: String, value: T) {
        context?.setKey(path, value)
    }

    @JvmStatic fun removeKey(context: Context?, path: String) {
        context?.removeKey(path)
    }

    @JvmStatic fun removeKeys(context: Context?, folder: String): Int =
        context?.removeKeys(folder) ?: 0

    @JvmStatic fun getKeys(context: Context?, folder: String): List<String> =
        context?.getKeys(folder) ?: emptyList()

    @JvmStatic inline fun <reified T : Any> getKey(context: Context?, path: String, default: T?): T? =
        context?.getKey(path, default) ?: default
}
