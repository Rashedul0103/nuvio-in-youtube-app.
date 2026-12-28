@file:Suppress("unused")

package com.lagradost.cloudstream3.utils

import com.lagradost.cloudstream3.Score
import com.lagradost.cloudstream3.SearchQuality
import com.lagradost.cloudstream3.SearchResponse
import com.lagradost.cloudstream3.TvType

/** Compatibility data types; TubeStream keeps watch history in its own library store. */
object DataStoreHelper {
    const val TAG = "data_store_helper"
    @JvmField val currentAccount: String = "0"

    data class PosDur(val position: Long, val duration: Long)

    data class ResumeWatchingResult(
        override val name: String,
        override val url: String,
        override val apiName: String,
        override var type: TvType? = null,
        override var posterUrl: String? = null,
        val watchPos: PosDur? = null,
        override var id: Int? = null,
        val parentId: Int? = null,
        val episode: Int? = null,
        val season: Int? = null,
        val isFromDownload: Boolean = false,
        override var quality: SearchQuality? = null,
        override var posterHeaders: Map<String, String>? = null,
        override var score: Score? = null
    ) : SearchResponse

    @JvmStatic fun getAllResumeStateIds(): List<Int> = emptyList()
    @JvmStatic fun getViewPos(id: Int?): PosDur? = null
    @JvmStatic fun setViewPos(id: Int?, position: Long, duration: Long) {}
    @JvmStatic fun removeLastWatched(parentId: Int?) {}
}
