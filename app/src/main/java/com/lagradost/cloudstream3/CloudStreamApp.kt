@file:Suppress("unused")

package com.lagradost.cloudstream3

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import java.lang.ref.WeakReference

/** Compatibility facade for extensions referencing CloudStreamApp static helpers. */
open class CloudStreamApp {
    companion object {
        @Volatile private var contextRef: WeakReference<Context>? = null

        @JvmStatic
        var context: Context?
            get() = contextRef?.get()
            set(value) {
                contextRef = value?.let(::WeakReference)
            }

        @JvmStatic
        var cfUserAgent: String =
            "Mozilla/5.0 (Linux; Android 13) AppleWebKit/537.36 Chrome/120.0.0.0 Mobile Safari/537.36"

        @JvmStatic fun <T : Any> getKeyClass(path: String, valueType: Class<T>): T? =
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.getKey(path, valueType) } }

        @JvmStatic fun <T : Any> setKeyClass(path: String, value: T) {
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.setKey(path, value) } }
        }

        @JvmStatic fun removeKey(path: String) {
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.removeKey(path) } }
        }

        @JvmStatic fun removeKeys(folder: String): Int? =
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.removeKeys(folder) } }

        @JvmStatic fun getKeys(folder: String): List<String>? =
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.getKeys(folder) } }

        @JvmStatic fun <T> setKey(path: String, value: T) {
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.setKey(path, value) } }
        }

        @JvmStatic fun <T> setKey(folder: String, path: String, value: T) {
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.setKey(folder, path, value) } }
        }

        @JvmStatic inline fun <reified T : Any> getKey(path: String): T? =
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.getKey<T>(path, null) } }

        @JvmStatic inline fun <reified T : Any> getKey(path: String, default: T?): T? =
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.getKey(path, default) } }

        @JvmStatic inline fun <reified T : Any> getKey(folder: String, path: String): T? =
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.getKey<T>("$folder/$path", null) } }

        @JvmStatic inline fun <reified T : Any> getKey(folder: String, path: String, default: T?): T? =
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.getKey("$folder/$path", default) } }

        @JvmStatic fun removeKey(path: String) =
            com.lagradost.cloudstream3.utils.DataStore.removeKey(context, path)

        @JvmStatic fun removeKey(folder: String, path: String) {
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.removeKey(folder, path) } }
        }

        @JvmStatic fun removeKeys(folder: String): Int =
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.removeKeys(folder) } } ?: 0

        @JvmStatic fun getKeys(folder: String): List<String> =
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.getKeys(folder) } } ?: emptyList()

        @JvmStatic fun openBrowser(url: String, fallbackWebView: Boolean = false) {}

        @JvmStatic fun Context.getActivity(): Activity? {
            var current: Context? = this
            while (current != null) {
                if (current is Activity) return current
                current = (current as? ContextWrapper)?.baseContext
            }
            return null
        }
    }
}
