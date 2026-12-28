@file:Suppress("unused")

package com.lagradost.cloudstream3

import android.app.Activity
import android.content.Context
import java.lang.ref.WeakReference
import com.lagradost.api.setContext

/** Minimal host-side compatibility surface required by CloudStream extensions. */
open class AcraApplication {
    companion object {
        @Volatile private var activityRef: WeakReference<Activity>? = null

        @JvmStatic
        var context: Context? = null
            set(value) {
                field = value?.applicationContext ?: value
                CloudStreamApp.context = field
                field?.let { setContext(WeakReference(it)) }
            }

        @JvmStatic
        fun getActivity(): Activity? = activityRef?.get()

        @JvmStatic
        fun setActivity(activity: Activity?) {
            activityRef = activity?.let(::WeakReference)
            if (activity != null) setContext(WeakReference(activity))
            else context?.let { setContext(WeakReference(it)) }
        }

        @JvmStatic fun removeKeys(prefix: String): Int? =
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.removeKeys(prefix) } }

        @JvmStatic fun <T> setKey(path: String, value: T) {
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.setKey(path, value) } }
        }

        @JvmStatic fun <T> setKey(folder: String, path: String, value: T) {
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.setKey(folder, path, value) } }
        }

        @JvmStatic inline fun <reified T : Any> getKey(path: String, default: T? = null): T? =
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.getKey(path, default) } }

        @JvmStatic inline fun <reified T : Any> getKey(folder: String, path: String): T? =
            context?.let { com.lagradost.cloudstream3.utils.DataStore.run { it.getKey<T>(folder, path) } }
    }
}
