@file:Suppress("unused")

package com.lagradost.cloudstream3.plugins

/** Compatibility-only methods referenced by some extensions. TubeStream owns installation. */
object PluginManager {
    @JvmField var currentlyLoading: String? = null

    data class PluginData(
        val name: String = "",
        val url: String = "",
        val internalName: String = "",
        val version: Int = 0
    )

    @JvmStatic fun getPluginsOnline(): Array<PluginData> = emptyArray()
    @JvmStatic fun unloadPlugin(filePath: String) {}
}
