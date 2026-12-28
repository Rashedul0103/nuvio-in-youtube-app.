@file:Suppress("unused")

package com.lagradost.cloudstream3.plugins

import android.content.Context
import android.content.res.Resources
import com.lagradost.cloudstream3.MainAPI

/**
 * CloudStream's app-level plugin contract. The published library contains BasePlugin;
 * this small host implementation supplies the Android app-level load/context hooks.
 */
abstract class Plugin : BasePlugin() {
    open fun load(context: Context) {
        load()
    }

    var resources: Resources? = null
    var openSettings: ((Context) -> Unit)? = null
}
