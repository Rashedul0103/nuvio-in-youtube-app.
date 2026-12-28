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
            context?.let { com.lagradost.cloudstream3.utils.DataStore.removeKeys(it, prefix) }

        @JvmStatic fun <T> setKey(path: String, value: T) =
            com.lagradost.cloudstream3.utils.DataStore.setKey(context, path, value)

        @JvmStatic fun <T> setKey(folder: String, path: String, value: T) =
            com.lagradost.cloudstream3.utils.DataStore.setKey(context, "$folder/$path", value)

        @JvmStatic inline fun <reified T : Any> getKey(path: String, default: T? = null): T? =
            com.lagradost.cloudstream3.utils.DataStore.getKey(context, path, default)

        @JvmStatic inline fun <reified T : Any> getKey(folder: String, path: String): T? =
            com.lagradost.cloudstream3.utils.DataStore.getKey(context, "$folder/$path", null)
    }
}
