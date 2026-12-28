@file:Suppress("unused")

package com.lagradost.cloudstream3

import android.app.Activity
import android.util.Log
import android.widget.Toast

/** Minimal UI facade for third-party extensions; never owns TubeStream navigation. */
object CommonActivity {
    @JvmField var activity: Activity? = null

    @JvmStatic fun getActivity(): Activity? = activity

    @JvmStatic fun showToast(message: String, duration: Int? = null) {
        val current = activity ?: return
        current.runOnUiThread {
            Toast.makeText(current, message, duration ?: Toast.LENGTH_SHORT).show()
        }
    }

    @JvmStatic fun showToast(activity: Activity?, message: String, duration: Int? = null) {
        val current = activity ?: this.activity ?: return
        current.runOnUiThread {
            Toast.makeText(current, message, duration ?: Toast.LENGTH_SHORT).show()
        }
    }

    @JvmStatic fun log(message: String) = Log.d("CloudStreamExtension", message)
}
