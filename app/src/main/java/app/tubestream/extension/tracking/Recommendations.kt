package app.tubestream.extension.tracking

import android.content.Context
import app.tubestream.extension.stremio.LibraryStore
import org.json.JSONArray
import org.json.JSONObject

/** One title a tracker links to something the user has seen. */
class Candidate(
    /** IMDb id; may be blank when the service only sent its own id. */
    var imdb: String,
    val serviceId: String,
    val isMovie: Boolean,
    val title: String,
    val year: String,
    val poster: String,
)

/**
 * Suggestions ranked on the device, one set per tracker. Each title the user rated or finished asks
 * the tracker what is related to it, and the user's score decides how much that answer counts.
 */
object Recommendations {
    private const val PREFS = "tubestream_suggestions"
    private const val STALE_MS = 24L * 60 * 60 * 1000
    private const val LIKED_SEEDS = 12
    private const val DISLIKED_SEEDS = 4
    private const val ROW_SIZE = 16

    private val imdbId = Regex("tt\\d+")

    /** How strongly a score pulls related titles up, or pushes them down. */
    private fun weightOf(rating: Int): Double = when (rating) {
        10 -> 8.0
        9 -> 5.5
        8 -> 3.0
        7 -> 1.2
        6 -> 0.3
        5 -> 0.0
        else -> -4.0
    }

    private fun prefs(context: Context) = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE)

    @JvmStatic
    fun isStale(context: Context, id: TrackerId): Boolean =
        System.currentTimeMillis() - prefs(context).getLong("at_" + id.key, 0L) > STALE_MS

    @JvmStatic
    fun hasResult(context: Context, id: TrackerId): Boolean = prefs(context).contains("rows_" + id.key)

    @JvmStatic
    fun clear(context: Context, id: TrackerId) {
        prefs(context).edit().remove("rows_" + id.key).remove("at_" + id.key).apply()
    }

    /** The last built row, as stored. Safe to call on the main thread. */
    @JvmStatic
    fun cached(context: Context, id: TrackerId, movies: Boolean): List<JSONObject> {
        return runCatching {
            val root = JSONObject(prefs(context).getString("rows_" + id.key, "{}") ?: "{}")
            val arr = root.optJSONArray(if (movies) "movies" else "series") ?: JSONArray()
            (0 until arr.length()).mapNotNull { arr.optJSONObject(it) }
        }.getOrDefault(emptyList())
    }

    /** Network work. Returns false, keeping the old rows, when the service could not be asked. */
    @JvmStatic
    fun build(context: Context, id: TrackerId): Boolean {
        val lib = LibraryStore.getInstance(context)
        val ratings = lib.allUserRatings.filter { !it.deleted && it.rating > 0 && imdbId.matches(it.metaId) }
        val finished = lib.finished.filter { imdbId.matches(it.id) }

        // Never suggest what the user already knows about
        val known = HashSet<String>()
        ratings.forEach { known.add(it.metaId) }
        finished.forEach { known.add(it.id) }
        lib.savedItems.forEach { known.add(it.id) }
        lib.continueWatching.forEach { known.add(it.metaId) }

        val root = JSONObject()
        var asked = 0
        var answered = 0
        for (movies in listOf(true, false)) {
            val rated = ratings.filter { (it.type == "movie") == movies }
                .sortedWith(compareByDescending<LibraryStore.RatingItem> { it.rating }.thenByDescending { it.updatedAt })
            val seeds = LinkedHashMap<String, Double>()
            rated.filter { weightOf(it.rating) > 0 }.take(LIKED_SEEDS).forEach { seeds[it.metaId] = weightOf(it.rating) }
            // Finished but unrated titles fill the remaining places with a small say
            val ratedIds = rated.map { it.metaId }.toHashSet()
            finished.filter { (it.type == "movie") == movies && it.id !in ratedIds }
                .take((LIKED_SEEDS - seeds.size).coerceAtLeast(0))
                .forEach { seeds[it.id] = 0.8 }
            rated.filter { weightOf(it.rating) < 0 }.takeLast(DISLIKED_SEEDS)
                .forEach { seeds[it.metaId] = weightOf(it.rating) }

            val scores = HashMap<String, Double>()
            val found = HashMap<String, Candidate>()
            for ((seed, weight) in seeds) {
                asked++
                val related = TrackerSyncManager.relatedTo(id, seed, movies) ?: continue
                answered++
                related.forEachIndexed { rank, c ->
                    if (c.isMovie != movies) return@forEachIndexed
                    val key = c.imdb.ifBlank { "id:" + c.serviceId }
                    if (key in known) return@forEachIndexed
                    // Titles near the top of a related list count more than those at the bottom
                    val closeness = 1.0 - 0.6 * rank / related.size
                    scores[key] = (scores[key] ?: 0.0) + weight * closeness
                    found[key] = c
                }
            }

            val row = JSONArray()
            for (entry in scores.entries.filter { it.value > 0 }.sortedByDescending { it.value }) {
                val c = found[entry.key] ?: continue
                if (c.imdb.isBlank()) c.imdb = TrackerSyncManager.imdbOf(id, c.serviceId, movies)
                if (c.imdb.isBlank() || c.imdb in known) continue
                row.put(JSONObject().apply {
                    put("id", c.imdb)
                    put("type", if (movies) "movie" else "series")
                    put("name", c.title)
                    put("releaseInfo", c.year)
                    put("poster", c.poster.ifBlank { "https://images.metahub.space/poster/medium/${c.imdb}/img" })
                })
                if (row.length() >= ROW_SIZE) break
            }
            root.put(if (movies) "movies" else "series", row)
        }
        if (asked > 0 && answered == 0) return false
        prefs(context).edit()
            .putString("rows_" + id.key, root.toString())
            .putLong("at_" + id.key, System.currentTimeMillis())
            .apply()
        return true
    }
}
