package app.tubestream.extension.stremio;

import android.content.Context;
import android.content.SharedPreferences;
import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.Comparator;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Iterator;
import java.util.List;
import java.util.Map;
import java.util.Set;

/**
 * Zero-dependency on-device library, addon collections & Continue Watching store using Android built-in org.json.
 */
public final class LibraryStore {
    private static final String PREF_NAME = "tubestream_library_v2";
    private static final String KEY_SAVED = "saved_items_json";
    private static final String KEY_WATCHED = "watched_episodes";
    private static final String KEY_PROGRESS = "continue_watching_json";
    private static final String KEY_IMPORTED_COLLECTIONS = "imported_addon_collections_json";
    private static final String KEY_DOWNLOADS = "downloads_json";
    private static final String KEY_WATCHED_TIMESTAMPS = "watched_timestamps_json";
    private static final String KEY_RATINGS = "user_ratings_json";

    public static final class SavedItem {
        public String id;
        public String type;
        public String name;
        public String poster;
        public String year;
        public String rating;
        public long savedAt;
        /** Tracker list: "watching", "plantowatch", "hold", "completed", or empty. */
        public String list;
    }

    public static final class CatalogSourceRef {
        public String addonId;
        public String addonUrl;
        public String catalogId;
        public String type;
        public String label;
        /** Catalog filter such as a streaming service or genre; empty for none. */
        public String genre;
    }

    public static final class AddonCollectionFolder {
        public String id;
        public String title;
        public boolean hideTitle;
        public String tileShape; // "LANDSCAPE", "POSTER", "SQUARE"
        public String coverImageUrl;
        public String coverEmoji;
        public String focusGifUrl; // Nuvio's animated cover
        public boolean focusGifEnabled = true;
        public String heroBackdropUrl;
        public String addonManifestUrl;
        public String description;
        public List<CatalogSourceRef> sources = new ArrayList<>();
    }

    public static final class AddonCollectionGroup {
        public String id;
        public String title;
        public String source; // "imported" | "addon"
        public String addonManifestUrl;
        public boolean pinToTop;
        public String viewMode; // "TABBED_GRID" | "ROWS" | "FOLLOW_LAYOUT"
        public boolean showAllTab = true;
        public List<AddonCollectionFolder> folders = new ArrayList<>();
    }

    public static final class ProgressItem {
        public String metaId;
        public String videoId;
        public String type;
        public String name;
        public String poster;
        public String episodeLabel;
        public long positionMs;
        public long durationMs;
        public long updatedAt;
    }

    public static final class DownloadRecord {
        public long downloadId;
        public String fileName;
        public String title;
        public String quality;
        public String addonName;
        public String url;
        public boolean usedAppFolder;
        public long startedAtMs;
    }

    public static final class RatingItem {
        public String metaId;
        public String type;
        public String title;
        public String year;
        public int rating; // 1..10, or 0 when deleted tombstone
        public long updatedAt;
        public boolean deleted;
    }

    public static final class WatchedStamp {
        public boolean watched;
        public long updatedAt;
    }

    private final SharedPreferences prefs;
    private Map<String, SavedItem> cachedSaved;
    private Map<String, ProgressItem> cachedProgress;
    private List<AddonCollectionGroup> cachedImportedCollections;
    private Set<String> cachedWatched;
    private Map<String, WatchedStamp> cachedWatchedStamps;
    private Map<String, RatingItem> cachedRatings;
    private List<String> cachedRecentSearches;
    private Set<String> cachedHiddenCatalogs;
    private List<DownloadRecord> cachedDownloads;
    private volatile Runnable dataChangedListener;

    public void setOnDataChangedListener(Runnable listener) {
        this.dataChangedListener = listener;
    }

    private void notifyDataChanged() {
        Runnable l = this.dataChangedListener;
        if (l != null) {
            try { l.run(); } catch (Throwable ignored) {}
        }
    }

    private static LibraryStore instance;

    /** One shared copy, so the player and the main screen never hold different cached data. */
    public static synchronized LibraryStore getInstance(Context context) {
        if (instance == null) instance = new LibraryStore(context.getApplicationContext());
        return instance;
    }

    private LibraryStore(Context context) {
        this.prefs = context.getApplicationContext()
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
        prefs.edit().remove("collections_json").apply(); // dropped "My Collections" feature
    }

    private static String savedKey(String metaId, String type) {
        String safeType = type == null || type.trim().isEmpty() ? "movie" : type.trim();
        return safeType + ":" + (metaId != null ? metaId : "");
    }

    public synchronized boolean isSaved(String metaId, String type) {
        return getSavedMap().containsKey(savedKey(metaId, type));
    }

    public synchronized void toggleSaved(SavedItem item) {
        if (item == null || item.id == null) return;
        Map<String, SavedItem> map = getSavedMap();
        String key = savedKey(item.id, item.type);
        if (map.containsKey(key)) map.remove(key);
        else {
            item.savedAt = System.currentTimeMillis();
            map.put(key, item);
        }
        saveSavedMap(map);
        notifyDataChanged();
    }

    public synchronized void putSavedItemDirectly(SavedItem item) {
        if (item == null || item.id == null || item.id.trim().isEmpty()) return;
        Map<String, SavedItem> map = getSavedMap();
        String key = savedKey(item.id, item.type);
        SavedItem existing = map.get(key);
        if (existing == null || item.savedAt >= existing.savedAt) {
            // A tracker sync knows less than the app does, so it must not blank what is there
            if (existing != null) {
                if (item.poster == null || item.poster.isEmpty()) item.poster = existing.poster;
                if (item.name == null || item.name.isEmpty()) item.name = existing.name;
                if (item.year == null || item.year.isEmpty()) item.year = existing.year;
                if (item.rating == null || item.rating.isEmpty()) item.rating = existing.rating;
                if (item.list == null || item.list.isEmpty()) item.list = existing.list;
            }
            map.put(key, item);
            saveSavedMap(map);
        }
    }

    // ---- Titles each tracker reports as finished ----

    /** Replaces one tracker's finished list with what it reports now. */
    public synchronized void replaceFinished(String source, List<SavedItem> items) {
        try {
            JSONArray out = new JSONArray();
            for (SavedItem s : items) {
                JSONObject o = new JSONObject();
                o.put("id", s.id);
                o.put("type", s.type);
                o.put("name", s.name);
                o.put("poster", s.poster);
                o.put("year", s.year);
                o.put("savedAt", s.savedAt);
                out.put(o);
            }
            prefs.edit().putString("pref_finished_" + source, out.toString()).apply();
        } catch (Throwable ignored) {}
    }

    /** Finished titles from every tracker, latest first, each listed once. */
    public synchronized List<SavedItem> getFinished() {
        Map<String, SavedItem> byKey = new HashMap<>();
        for (String source : new String[]{"trakt", "simkl"}) {
            try {
                JSONArray arr = new JSONArray(prefs.getString("pref_finished_" + source, "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    JSONObject o = arr.optJSONObject(i);
                    if (o == null) continue;
                    SavedItem s = new SavedItem();
                    s.id = o.optString("id", "");
                    s.type = o.optString("type", "movie");
                    s.name = o.optString("name", "");
                    s.poster = o.optString("poster", "");
                    s.year = o.optString("year", "");
                    s.savedAt = o.optLong("savedAt", 0L);
                    SavedItem other = byKey.get(savedKey(s.id, s.type));
                    if (other == null || other.poster.isEmpty()) byKey.put(savedKey(s.id, s.type), s);
                }
            } catch (Throwable ignored) {}
        }
        List<SavedItem> list = new ArrayList<>(byKey.values());
        list.sort((a, b) -> Long.compare(b.savedAt, a.savedAt));
        return list;
    }

    /** Moves a title that is already saved to another tracker list. Does nothing otherwise. */
    public synchronized void setSavedList(String metaId, String type, String list) {
        Map<String, SavedItem> map = getSavedMap();
        SavedItem item = map.get(savedKey(metaId, type));
        if (item == null || (list == null ? "" : list).equals(item.list)) return;
        item.list = list;
        saveSavedMap(map);
    }

    public synchronized void removeSaved(String metaId, String type) {
        if (metaId == null) return;
        Map<String, SavedItem> map = getSavedMap();
        if (map.remove(savedKey(metaId, type)) != null) {
            saveSavedMap(map);
            notifyDataChanged();
        }
    }

    public synchronized boolean hasMeaningfulData() {
        return !getSavedMap().isEmpty()
            || !getWatchedSetInternal().isEmpty()
            || !getProgressMap().isEmpty()
            || getActiveRatingCount() > 0;
    }

    public synchronized List<SavedItem> getSavedItems() {
        List<SavedItem> list = new ArrayList<>(getSavedMap().values());
        list.sort(Comparator.comparingLong((SavedItem s) -> s.savedAt).reversed());
        return list;
    }

    public synchronized int getSavedCount() {
        return getSavedMap().size();
    }

    private Set<String> getWatchedSetInternal() {
        if (cachedWatched == null) {
            cachedWatched = new HashSet<>(prefs.getStringSet(KEY_WATCHED, new HashSet<>()));
        }
        return cachedWatched;
    }

    public synchronized boolean isWatched(String videoId) {
        return videoId != null && getWatchedSetInternal().contains(videoId);
    }

    public synchronized int getWatchedCount() {
        return getWatchedSetInternal().size();
    }

    public synchronized void setWatched(String videoId, boolean watched) {
        if (videoId == null) return;
        Set<String> set = new HashSet<>(getWatchedSetInternal());
        if (watched) set.add(videoId);
        else set.remove(videoId);
        cachedWatched = set;
        long now = System.currentTimeMillis();
        Map<String, WatchedStamp> stamps = getWatchedStampsInternal();
        WatchedStamp ws = new WatchedStamp();
        ws.watched = watched;
        ws.updatedAt = now;
        stamps.put(videoId, ws);
        prefs.edit().putStringSet(KEY_WATCHED, set).apply();
        saveWatchedStamps(stamps);
        notifyDataChanged();
    }

    public synchronized void setManyWatched(List<String> videoIds, boolean watched) {
        if (videoIds == null || videoIds.isEmpty()) return;
        Set<String> set = new HashSet<>(getWatchedSetInternal());
        Map<String, WatchedStamp> stamps = getWatchedStampsInternal();
        long now = System.currentTimeMillis();
        for (String id : videoIds) {
            if (id == null || id.isEmpty()) continue;
            if (watched) set.add(id);
            else set.remove(id);
            WatchedStamp ws = new WatchedStamp();
            ws.watched = watched;
            ws.updatedAt = now;
            stamps.put(id, ws);
        }
        cachedWatched = set;
        prefs.edit().putStringSet(KEY_WATCHED, set).apply();
        saveWatchedStamps(stamps);
        notifyDataChanged();
    }

    public synchronized boolean applyRemoteWatched(String videoId, boolean watched, long updatedAt) {
        if (videoId == null || videoId.isEmpty()) return false;
        Map<String, WatchedStamp> stamps = getWatchedStampsInternal();
        WatchedStamp existing = stamps.get(videoId);
        if (existing != null && existing.updatedAt > updatedAt) return false;
        Set<String> set = new HashSet<>(getWatchedSetInternal());
        if (watched) set.add(videoId);
        else set.remove(videoId);
        cachedWatched = set;
        WatchedStamp ws = new WatchedStamp();
        ws.watched = watched;
        ws.updatedAt = updatedAt > 0L ? updatedAt : System.currentTimeMillis();
        stamps.put(videoId, ws);
        prefs.edit().putStringSet(KEY_WATCHED, set).apply();
        saveWatchedStamps(stamps);
        return true;
    }

    public synchronized long getWatchedTimestamp(String videoId) {
        if (videoId == null) return 0L;
        WatchedStamp ws = getWatchedStampsInternal().get(videoId);
        return ws != null ? ws.updatedAt : 0L;
    }

    public synchronized Set<String> getAllWatchedIdsCopy() {
        return new HashSet<>(getWatchedSetInternal());
    }

    public synchronized Map<String, WatchedStamp> getAllWatchedStampsCopy() {
        return new HashMap<>(getWatchedStampsInternal());
    }

    private Map<String, WatchedStamp> getWatchedStampsInternal() {
        if (cachedWatchedStamps != null) return cachedWatchedStamps;
        Map<String, WatchedStamp> out = new HashMap<>();
        try {
            JSONObject root = new JSONObject(prefs.getString(KEY_WATCHED_TIMESTAMPS, "{}"));
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                JSONObject o = root.optJSONObject(k);
                if (o == null) continue;
                WatchedStamp ws = new WatchedStamp();
                ws.watched = o.optBoolean("w", false);
                ws.updatedAt = o.optLong("t", 0L);
                out.put(k, ws);
            }
        } catch (Throwable ignored) {}
        cachedWatchedStamps = out;
        return out;
    }

    private void saveWatchedStamps(Map<String, WatchedStamp> stamps) {
        cachedWatchedStamps = stamps;
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, WatchedStamp> e : stamps.entrySet()) {
                JSONObject o = new JSONObject();
                o.put("w", e.getValue().watched);
                o.put("t", e.getValue().updatedAt);
                root.put(e.getKey(), o);
            }
            prefs.edit().putString(KEY_WATCHED_TIMESTAMPS, root.toString()).apply();
        } catch (Throwable ignored) {}
    }

    // ---- 1-10 User Ratings with tombstones for two-way sync ----

    public synchronized int getUserRating(String metaId) {
        if (metaId == null || metaId.isEmpty()) return 0;
        RatingItem item = getRatingsMapInternal().get(metaId);
        if (item == null || item.deleted) return 0;
        return item.rating;
    }

    public synchronized RatingItem getUserRatingItem(String metaId) {
        if (metaId == null || metaId.isEmpty()) return null;
        return getRatingsMapInternal().get(metaId);
    }

    public synchronized int getActiveRatingCount() {
        int count = 0;
        for (RatingItem r : getRatingsMapInternal().values()) {
            if (!r.deleted && r.rating >= 1 && r.rating <= 10) count++;
        }
        return count;
    }

    public synchronized List<RatingItem> getAllUserRatings() {
        return new ArrayList<>(getRatingsMapInternal().values());
    }

    public synchronized void setUserRating(String metaId, String type, String title, String year, int rating) {
        if (metaId == null || metaId.trim().isEmpty()) return;
        Map<String, RatingItem> map = getRatingsMapInternal();
        RatingItem item = new RatingItem();
        item.metaId = metaId.trim();
        item.type = (type == null || type.trim().isEmpty()) ? "movie" : type.trim();
        item.title = title != null ? title : "";
        item.year = year != null ? year : "";
        item.updatedAt = System.currentTimeMillis();
        if (rating <= 0) {
            item.rating = 0;
            item.deleted = true;
        } else {
            item.rating = Math.max(1, Math.min(10, rating));
            item.deleted = false;
        }
        map.put(item.metaId, item);
        saveRatingsMap(map);
        notifyDataChanged();
    }

    public synchronized boolean applyRemoteRating(
        String metaId, String type, String title, String year, int rating, long updatedAt, boolean deleted
    ) {
        if (metaId == null || metaId.trim().isEmpty()) return false;
        String key = metaId.trim();
        Map<String, RatingItem> map = getRatingsMapInternal();
        RatingItem existing = map.get(key);
        if (existing != null && existing.updatedAt > updatedAt) return false;
        RatingItem item = new RatingItem();
        item.metaId = key;
        item.type = (type == null || type.trim().isEmpty()) ? (existing != null ? existing.type : "movie") : type.trim();
        item.title = (title != null && !title.isEmpty()) ? title : (existing != null ? existing.title : "");
        item.year = (year != null && !year.isEmpty()) ? year : (existing != null ? existing.year : "");
        item.deleted = deleted || rating <= 0;
        item.rating = item.deleted ? 0 : Math.max(1, Math.min(10, rating));
        item.updatedAt = updatedAt > 0L ? updatedAt : System.currentTimeMillis();
        map.put(key, item);
        saveRatingsMap(map);
        return true;
    }

    private Map<String, RatingItem> getRatingsMapInternal() {
        if (cachedRatings != null) return cachedRatings;
        Map<String, RatingItem> out = new HashMap<>();
        try {
            JSONObject root = new JSONObject(prefs.getString(KEY_RATINGS, "{}"));
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                JSONObject o = root.optJSONObject(k);
                if (o == null) continue;
                RatingItem r = new RatingItem();
                r.metaId = o.optString("metaId", k);
                r.type = o.optString("type", "movie");
                r.title = o.optString("title", "");
                r.year = o.optString("year", "");
                r.rating = o.optInt("rating", 0);
                r.updatedAt = o.optLong("updatedAt", 0L);
                r.deleted = o.optBoolean("deleted", r.rating <= 0);
                out.put(k, r);
            }
        } catch (Throwable ignored) {}
        cachedRatings = out;
        return out;
    }

    private void saveRatingsMap(Map<String, RatingItem> map) {
        cachedRatings = map;
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, RatingItem> e : map.entrySet()) {
                RatingItem r = e.getValue();
                JSONObject o = new JSONObject();
                o.put("metaId", r.metaId);
                o.put("type", r.type != null ? r.type : "movie");
                o.put("title", r.title != null ? r.title : "");
                o.put("year", r.year != null ? r.year : "");
                o.put("rating", r.rating);
                o.put("updatedAt", r.updatedAt);
                o.put("deleted", r.deleted);
                root.put(e.getKey(), o);
            }
            prefs.edit().putString(KEY_RATINGS, root.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public synchronized JSONObject exportRatingsJson() {
        JSONObject root = new JSONObject();
        try {
            for (Map.Entry<String, RatingItem> e : getRatingsMapInternal().entrySet()) {
                RatingItem r = e.getValue();
                JSONObject o = new JSONObject();
                o.put("metaId", r.metaId);
                o.put("type", r.type != null ? r.type : "movie");
                o.put("title", r.title != null ? r.title : "");
                o.put("year", r.year != null ? r.year : "");
                o.put("rating", r.rating);
                o.put("updatedAt", r.updatedAt);
                o.put("deleted", r.deleted);
                root.put(e.getKey(), o);
            }
        } catch (Throwable ignored) {}
        return root;
    }

    public synchronized JSONObject exportWatchedTimestampsJson() {
        JSONObject root = new JSONObject();
        try {
            for (Map.Entry<String, WatchedStamp> e : getWatchedStampsInternal().entrySet()) {
                JSONObject o = new JSONObject();
                o.put("w", e.getValue().watched);
                o.put("t", e.getValue().updatedAt);
                root.put(e.getKey(), o);
            }
        } catch (Throwable ignored) {}
        return root;
    }

    public synchronized boolean applyRemoteProgress(ProgressItem item) {
        if (item == null || item.videoId == null) return false;
        Map<String, ProgressItem> map = getProgressMap();
        ProgressItem existing = map.get(item.videoId);
        if (existing != null && existing.updatedAt > item.updatedAt) return false;
        map.put(item.videoId, item);
        saveProgressMap(map);
        return true;
    }

    public synchronized void removeProgress(String videoId) {
        if (videoId == null) return;
        Map<String, ProgressItem> map = getProgressMap();
        if (map.remove(videoId) != null) saveProgressMap(map);
    }

    public synchronized void saveProgress(ProgressItem item) {
        if (item == null || item.videoId == null) return;
        Map<String, ProgressItem> map = getProgressMap();
        if (item.positionMs <= 3000L) {
            ProgressItem old = map.get(item.videoId);
            // Opening a "Next up" episode briefly must not drop it from Continue Watching
            if (old != null && old.positionMs == 0L) return;
            map.remove(item.videoId);
        } else {
            item.updatedAt = System.currentTimeMillis();
            map.put(item.videoId, item);
        }
        saveProgressMap(map);
    }

    /** Queues the episode after a finished one, at position zero. */
    public synchronized void saveNextUp(ProgressItem item) {
        if (item == null || item.videoId == null) return;
        Map<String, ProgressItem> map = getProgressMap();
        ProgressItem old = map.get(item.videoId);
        if (old != null && old.positionMs > 0L) item = old;
        item.updatedAt = System.currentTimeMillis();
        map.put(item.videoId, item);
        saveProgressMap(map);
    }

    public synchronized long getProgressUpdatedAt(String videoId) {
        ProgressItem item = getProgressMap().get(videoId);
        return item != null ? item.updatedAt : 0L;
    }

    public synchronized void removeProgressOfTitle(String metaId) {
        if (metaId == null) return;
        Map<String, ProgressItem> map = getProgressMap();
        if (map.values().removeIf(p -> metaId.equals(p.metaId))) saveProgressMap(map);
    }

    public synchronized long getPositionMs(String videoId) {
        ProgressItem item = getProgressMap().get(videoId);
        return item != null ? item.positionMs : 0L;
    }

    /** Newest first, one entry per movie or series. */
    public synchronized List<ProgressItem> getContinueWatching() {
        List<ProgressItem> all = new ArrayList<>(getProgressMap().values());
        all.sort(Comparator.comparingLong((ProgressItem p) -> p.updatedAt).reversed());
        List<ProgressItem> out = new ArrayList<>();
        Set<String> titles = new HashSet<>();
        for (ProgressItem p : all) {
            if (p.positionMs == 0L && isWatched(p.videoId)) continue;
            if (titles.add(p.metaId)) out.add(p);
            if (out.size() == 20) break;
        }
        return out;
    }

    private Map<String, SavedItem> getSavedMap() {
        if (cachedSaved != null) return cachedSaved;
        Map<String, SavedItem> out = new HashMap<>();
        try {
            JSONObject root = new JSONObject(prefs.getString(KEY_SAVED, "{}"));
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                JSONObject o = root.optJSONObject(k);
                if (o == null) continue;
                SavedItem s = new SavedItem();
                s.id = o.optString("id", k);
                s.type = o.optString("type", "movie");
                s.name = o.optString("name", "");
                s.poster = o.optString("poster", "");
                s.year = o.optString("year", "");
                s.rating = o.optString("rating", "");
                s.savedAt = o.optLong("savedAt", 0L);
                s.list = o.optString("list", "");
                out.put(savedKey(s.id, s.type), s);
            }
        } catch (Throwable ignored) {}
        cachedSaved = out;
        return out;
    }

    private void saveSavedMap(Map<String, SavedItem> map) {
        cachedSaved = map;
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, SavedItem> e : map.entrySet()) {
                SavedItem s = e.getValue();
                JSONObject o = new JSONObject();
                o.put("id", s.id);
                o.put("type", s.type);
                o.put("name", s.name);
                o.put("poster", s.poster);
                o.put("year", s.year);
                o.put("rating", s.rating);
                o.put("savedAt", s.savedAt);
                o.put("list", s.list);
                root.put(e.getKey(), o);
            }
            prefs.edit().putString(KEY_SAVED, root.toString()).apply();
        } catch (Throwable ignored) {}
    }

    private Map<String, ProgressItem> getProgressMap() {
        if (cachedProgress != null) return cachedProgress;
        Map<String, ProgressItem> out = new HashMap<>();
        try {
            JSONObject root = new JSONObject(prefs.getString(KEY_PROGRESS, "{}"));
            Iterator<String> keys = root.keys();
            while (keys.hasNext()) {
                String k = keys.next();
                JSONObject o = root.optJSONObject(k);
                if (o == null) continue;
                ProgressItem p = new ProgressItem();
                p.metaId = o.optString("metaId", k);
                p.videoId = o.optString("videoId", k);
                p.type = o.optString("type", "movie");
                p.name = o.optString("name", "");
                p.poster = o.optString("poster", "");
                p.episodeLabel = o.optString("episodeLabel", "");
                p.positionMs = o.optLong("positionMs", 0L);
                p.durationMs = o.optLong("durationMs", 0L);
                p.updatedAt = o.optLong("updatedAt", 0L);
                out.put(k, p);
            }
        } catch (Throwable ignored) {}
        cachedProgress = out;
        return out;
    }

    private void saveProgressMap(Map<String, ProgressItem> map) {
        cachedProgress = map;
        try {
            JSONObject root = new JSONObject();
            for (Map.Entry<String, ProgressItem> e : map.entrySet()) {
                ProgressItem p = e.getValue();
                JSONObject o = new JSONObject();
                o.put("metaId", p.metaId);
                o.put("videoId", p.videoId);
                o.put("type", p.type);
                o.put("name", p.name);
                o.put("poster", p.poster);
                o.put("episodeLabel", p.episodeLabel);
                o.put("positionMs", p.positionMs);
                o.put("durationMs", p.durationMs);
                o.put("updatedAt", p.updatedAt);
                root.put(e.getKey(), o);
            }
            prefs.edit().putString(KEY_PROGRESS, root.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public synchronized void clearContinueWatching() {
        cachedProgress = new HashMap<>();
        prefs.edit().remove(KEY_PROGRESS).apply();
    }

    public synchronized void clearWatched() {
        cachedWatched = new HashSet<>();
        cachedWatchedStamps = new HashMap<>();
        prefs.edit().remove(KEY_WATCHED).remove(KEY_WATCHED_TIMESTAMPS).apply();
        notifyDataChanged();
    }

    public synchronized List<String> getRecentSearches() {
        if (cachedRecentSearches != null) return cachedRecentSearches;
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("recent_searches_json", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String q = arr.optString(i, "").trim();
                if (!q.isEmpty()) out.add(q);
            }
        } catch (Throwable ignored) {}
        cachedRecentSearches = out;
        return out;
    }

    public synchronized void addRecentSearch(String query) {
        if (query == null) return;
        String q = query.trim();
        if (q.isEmpty()) return;
        List<String> list = new ArrayList<>(getRecentSearches());
        list.removeIf(item -> item.equalsIgnoreCase(q));
        list.add(0, q);
        if (list.size() > 8) list = new ArrayList<>(list.subList(0, 8));
        cachedRecentSearches = list;
        JSONArray arr = new JSONArray();
        for (String item : list) arr.put(item);
        prefs.edit().putString("recent_searches_json", arr.toString()).apply();
    }

    public synchronized void clearRecentSearches() {
        cachedRecentSearches = new ArrayList<>();
        prefs.edit().remove("recent_searches_json").apply();
    }

    // ---- On-device downloads tracking ----
    public synchronized List<DownloadRecord> getDownloads() {
        if (cachedDownloads != null) return new ArrayList<>(cachedDownloads);
        List<DownloadRecord> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_DOWNLOADS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject o = arr.optJSONObject(i);
                if (o == null) continue;
                long id = o.optLong("downloadId", -1L);
                if (id < 0L) continue;
                DownloadRecord r = new DownloadRecord();
                r.downloadId = id;
                r.fileName = o.optString("fileName", "video.mp4");
                r.title = o.optString("title", r.fileName);
                r.quality = o.optString("quality", "");
                r.addonName = o.optString("addonName", "");
                r.url = o.optString("url", "");
                r.usedAppFolder = o.optBoolean("usedAppFolder", false);
                r.startedAtMs = o.optLong("startedAtMs", 0L);
                out.add(r);
            }
        } catch (Throwable ignored) {}
        out.sort(Comparator.comparingLong((DownloadRecord r) -> r.startedAtMs).reversed());
        cachedDownloads = out;
        return new ArrayList<>(out);
    }

    public synchronized void addDownload(DownloadRecord record) {
        if (record == null || record.downloadId < 0L) return;
        List<DownloadRecord> list = new ArrayList<>(getDownloads());
        list.removeIf(d -> d.downloadId == record.downloadId);
        list.add(0, record);
        if (list.size() > 30) list = new ArrayList<>(list.subList(0, 30));
        saveDownloads(list);
    }

    public synchronized void removeDownload(long downloadId) {
        List<DownloadRecord> list = new ArrayList<>(getDownloads());
        if (list.removeIf(d -> d.downloadId == downloadId)) {
            saveDownloads(list);
        }
    }

    private void saveDownloads(List<DownloadRecord> list) {
        cachedDownloads = list;
        try {
            JSONArray arr = new JSONArray();
            for (DownloadRecord r : list) {
                JSONObject o = new JSONObject();
                o.put("downloadId", r.downloadId);
                o.put("fileName", r.fileName != null ? r.fileName : "video.mp4");
                o.put("title", r.title != null ? r.title : "");
                o.put("quality", r.quality != null ? r.quality : "");
                o.put("addonName", r.addonName != null ? r.addonName : "");
                o.put("url", r.url != null ? r.url : "");
                o.put("usedAppFolder", r.usedAppFolder);
                o.put("startedAtMs", r.startedAtMs);
                arr.put(o);
            }
            prefs.edit().putString(KEY_DOWNLOADS, arr.toString()).apply();
        } catch (Throwable ignored) {}
    }

    // ---- Layout & playback preferences (synced with web preview Settings) ----
    public synchronized int getShelfRows() { return Math.max(1, Math.min(4, prefs.getInt("pref_shelf_rows", 1))); }
    public synchronized void setShelfRows(int n) { prefs.edit().putInt("pref_shelf_rows", Math.max(1, Math.min(4, n))).apply(); }
    public synchronized boolean getAutoRotateHero() { return prefs.getBoolean("pref_hero_rotate", true); }
    public synchronized void setAutoRotateHero(boolean v) { prefs.edit().putBoolean("pref_hero_rotate", v).apply(); }
    public synchronized String getHeroStyle() {
        String s = prefs.getString("pref_hero_style", "centered-peek");
        if ("portrait-fade".equals(s) || "portrait-rounded".equals(s) || "fanned-deck".equals(s) || "centered-peek".equals(s)) {
            return s;
        }
        return "centered-peek";
    }
    public synchronized void setHeroStyle(String style) {
        String safe = ("portrait-fade".equals(style) || "portrait-rounded".equals(style) || "fanned-deck".equals(style))
            ? style : "centered-peek";
        prefs.edit().putString("pref_hero_style", safe).apply();
    }
    public synchronized boolean getHeroShowWatch() { return prefs.getBoolean("pref_hero_show_watch", true); }
    public synchronized void setHeroShowWatch(boolean v) { prefs.edit().putBoolean("pref_hero_show_watch", v).apply(); }
    public synchronized boolean getHeroShowSave() { return prefs.getBoolean("pref_hero_show_save", true); }
    public synchronized void setHeroShowSave(boolean v) { prefs.edit().putBoolean("pref_hero_show_save", v).apply(); }
    public synchronized boolean getHeroShowInfo() { return prefs.getBoolean("pref_hero_show_info", true); }
    public synchronized void setHeroShowInfo(boolean v) { prefs.edit().putBoolean("pref_hero_show_info", v).apply(); }
    public synchronized boolean getHeroShowDescription() { return prefs.getBoolean("pref_hero_show_description", true); }
    public synchronized void setHeroShowDescription(boolean v) { prefs.edit().putBoolean("pref_hero_show_description", v).apply(); }
    public synchronized boolean getHeroShowDots() { return prefs.getBoolean("pref_hero_show_dots", true); }
    public synchronized void setHeroShowDots(boolean v) { prefs.edit().putBoolean("pref_hero_show_dots", v).apply(); }
    public synchronized boolean getHideWatched() { return prefs.getBoolean("pref_hide_watched", false); }
    public synchronized void setHideWatched(boolean v) { prefs.edit().putBoolean("pref_hide_watched", v).apply(); }
    /** How collection folders open: "auto" (follow the collection), "tabs" or "rows". */
    public synchronized String getFolderView() { return prefs.getString("pref_folder_view", "auto"); }
    public synchronized void setFolderView(String v) { prefs.edit().putString("pref_folder_view", v != null ? v : "auto").apply(); }
    public synchronized boolean getCompactPosters() {
        String p = getPosterWidthPreset();
        return "compact".equals(p) || "dense".equals(p);
    }
    public synchronized void setCompactPosters(boolean v) {
        prefs.edit()
            .putBoolean("pref_compact_posters", v)
            .putString("pref_poster_width_preset", v ? "compact" : "standard")
            .apply();
    }

    public static String normalizePosterWidthPreset(String raw) {
        if ("compact".equals(raw) || "dense".equals(raw) || "standard".equals(raw)
            || "balanced".equals(raw) || "comfort".equals(raw) || "large".equals(raw)) {
            return raw;
        }
        return "standard";
    }

    public synchronized String getPosterWidthPreset() {
        if (prefs.contains("pref_poster_width_preset")) {
            return normalizePosterWidthPreset(prefs.getString("pref_poster_width_preset", "standard"));
        }
        return prefs.getBoolean("pref_compact_posters", true) ? "compact" : "standard";
    }

    public synchronized void setPosterWidthPreset(String preset) {
        String clean = normalizePosterWidthPreset(preset);
        boolean compactFlag = "compact".equals(clean) || "dense".equals(clean);
        prefs.edit()
            .putString("pref_poster_width_preset", clean)
            .putBoolean("pref_compact_posters", compactFlag)
            .apply();
    }

    public static String normalizePosterRadiusPreset(String raw) {
        if ("sharp".equals(raw) || "subtle".equals(raw) || "classic".equals(raw)
            || "rounded".equals(raw) || "pill".equals(raw)) {
            return raw;
        }
        return "pill";
    }

    public synchronized String getPosterRadiusPreset() {
        return normalizePosterRadiusPreset(prefs.getString("pref_poster_radius_preset", "pill"));
    }

    public synchronized void setPosterRadiusPreset(String preset) {
        prefs.edit().putString("pref_poster_radius_preset", normalizePosterRadiusPreset(preset)).apply();
    }

    public synchronized boolean getLandscapePosters() {
        return prefs.getBoolean("pref_landscape_posters", false);
    }

    public synchronized void setLandscapePosters(boolean v) {
        prefs.edit().putBoolean("pref_landscape_posters", v).apply();
    }

    public synchronized String getPosterWidthLabel() {
        switch (getPosterWidthPreset()) {
            case "compact": return "Compact";
            case "dense": return "Dense";
            case "balanced": return "Balanced";
            case "comfort": return "Comfort";
            case "large": return "Large";
            default: return "Standard";
        }
    }

    public synchronized String getPosterRadiusLabel() {
        switch (getPosterRadiusPreset()) {
            case "sharp": return "Sharp";
            case "subtle": return "Subtle";
            case "rounded": return "Rounded";
            case "pill": return "Pill";
            default: return "Classic";
        }
    }

    public synchronized int getPosterWidthDp() {
        switch (getPosterWidthPreset()) {
            case "compact": return 104;
            case "dense": return 114;
            case "balanced": return 136;
            case "comfort": return 148;
            case "large": return 162;
            default: return 124;
        }
    }

    public synchronized int getPosterHeightDp() {
        int baseW = getPosterWidthDp();
        if (getLandscapePosters()) {
            return Math.round(baseW * 9f / 16f);
        }
        return Math.round(baseW * 1.5f);
    }

    public synchronized int getPosterRadiusDp() {
        switch (getPosterRadiusPreset()) {
            case "sharp": return 0;
            case "subtle": return 6;
            case "rounded": return 14;
            case "pill": return 16;
            default: return 10;
        }
    }

    public synchronized boolean getShowPosterTitles() { return prefs.getBoolean("pref_show_poster_titles", false); }
    public synchronized void setShowPosterTitles(boolean v) {
        prefs.edit()
            .putBoolean("pref_show_poster_titles", v)
            .putBoolean("pref_hide_poster_labels", !v)
            .apply();
    }
    public synchronized boolean getHidePosterLabels() {
        if (prefs.contains("pref_hide_poster_labels")) {
            return prefs.getBoolean("pref_hide_poster_labels", true);
        }
        return !getShowPosterTitles();
    }
    public synchronized void setHidePosterLabels(boolean v) {
        prefs.edit()
            .putBoolean("pref_hide_poster_labels", v)
            .putBoolean("pref_show_poster_titles", !v)
            .apply();
    }
    public synchronized boolean getAlwaysBackdropLogo() { return prefs.getBoolean("pref_always_backdrop_logo", false); }
    public synchronized void setAlwaysBackdropLogo(boolean v) { prefs.edit().putBoolean("pref_always_backdrop_logo", v).apply(); }
    public synchronized boolean getShowInLibraryBadge() { return prefs.getBoolean("pref_show_in_library_badge", true); }
    public synchronized void setShowInLibraryBadge(boolean v) { prefs.edit().putBoolean("pref_show_in_library_badge", v).apply(); }
    public synchronized String getCustomPosterUrl() { return prefs.getString("pref_custom_poster_url", ""); }
    public synchronized void setCustomPosterUrl(String url) {
        String clean = url != null ? url.trim() : "";
        if (!clean.isEmpty() && !clean.startsWith("http://") && !clean.startsWith("https://")) {
            clean = "";
        }
        prefs.edit().putString("pref_custom_poster_url", clean).apply();
    }
    public synchronized String resolveCustomPosterUrl(String id, String type, String fallbackPoster) {
        String tpl = getCustomPosterUrl();
        if (tpl == null || tpl.isEmpty()) return fallbackPoster;
        if (id == null || id.isEmpty() || type == null || type.isEmpty()) return fallbackPoster;
        String idType = id.startsWith("tt") ? "imdb" : (id.startsWith("tmdb:") || id.matches("\\d+") ? "tmdb" : "");
        String cleanId = id.startsWith("tmdb:") ? id.substring(5) : id;
        if (tpl.contains("{id_type}") && idType.isEmpty()) return fallbackPoster;
        try {
            return tpl
                .replace("{id}", java.net.URLEncoder.encode(cleanId, "UTF-8"))
                .replace("{id_type}", java.net.URLEncoder.encode(idType, "UTF-8"))
                .replace("{type}", java.net.URLEncoder.encode(type, "UTF-8"));
        } catch (Throwable ignored) {
            return fallbackPoster;
        }
    }
    public synchronized boolean getDepthEnabled() { return prefs.getBoolean("pref_depth_enabled", true); }
    public synchronized void setDepthEnabled(boolean v) { prefs.edit().putBoolean("pref_depth_enabled", v).apply(); }
    public synchronized String getDepthEdgeGlow() {
        String val = prefs.getString("pref_depth_edge_glow", "subtle");
        return ("balanced".equals(val) || "bold".equals(val)) ? val : "subtle";
    }
    public synchronized void setDepthEdgeGlow(String v) {
        String clean = ("balanced".equals(v) || "bold".equals(v)) ? v : "subtle";
        prefs.edit().putString("pref_depth_edge_glow", clean).apply();
    }
    public synchronized String getDepthEdgeGlowLabel() {
        String v = getDepthEdgeGlow();
        return "balanced".equals(v) ? "Balanced" : ("bold".equals(v) ? "Bold" : "Subtle");
    }
    public synchronized String getDepthTopSheen() {
        String val = prefs.getString("pref_depth_top_sheen", "soft");
        return ("off".equals(val) || "bright".equals(val)) ? val : "soft";
    }
    public synchronized void setDepthTopSheen(String v) {
        String clean = ("off".equals(v) || "bright".equals(v)) ? v : "soft";
        prefs.edit().putString("pref_depth_top_sheen", clean).apply();
    }
    public synchronized String getDepthTopSheenLabel() {
        String v = getDepthTopSheen();
        return "off".equals(v) ? "Off" : ("bright".equals(v) ? "Bright" : "Soft");
    }
    public synchronized String getDepthEdgeCoverage() {
        String val = prefs.getString("pref_depth_edge_coverage", "half");
        return ("top".equals(val) || "full".equals(val)) ? val : "half";
    }
    public synchronized void setDepthEdgeCoverage(String v) {
        String clean = ("top".equals(v) || "full".equals(v)) ? v : "half";
        prefs.edit().putString("pref_depth_edge_coverage", clean).apply();
    }
    public synchronized String getDepthEdgeCoverageLabel() {
        String v = getDepthEdgeCoverage();
        return "top".equals(v) ? "Top only" : ("full".equals(v) ? "Full outline" : "Half");
    }
    public synchronized boolean getDepthApplyPosters() { return prefs.getBoolean("pref_depth_apply_posters", true); }
    public synchronized void setDepthApplyPosters(boolean v) { prefs.edit().putBoolean("pref_depth_apply_posters", v).apply(); }
    public synchronized boolean getDepthApplyCW() { return prefs.getBoolean("pref_depth_apply_cw", true); }
    public synchronized void setDepthApplyCW(boolean v) { prefs.edit().putBoolean("pref_depth_apply_cw", v).apply(); }
    public synchronized boolean getDepthApplyEpisodes() { return prefs.getBoolean("pref_depth_apply_episodes", true); }
    public synchronized void setDepthApplyEpisodes(boolean v) { prefs.edit().putBoolean("pref_depth_apply_episodes", v).apply(); }
    public synchronized boolean getDepthApplyCast() { return prefs.getBoolean("pref_depth_apply_cast", true); }
    public synchronized void setDepthApplyCast(boolean v) { prefs.edit().putBoolean("pref_depth_apply_cast", v).apply(); }
    public synchronized boolean getDepthApplyTrailers() { return prefs.getBoolean("pref_depth_apply_trailers", true); }
    public synchronized void setDepthApplyTrailers(boolean v) { prefs.edit().putBoolean("pref_depth_apply_trailers", v).apply(); }
    public synchronized boolean getShowPosterYear() { return prefs.getBoolean("pref_show_poster_year", true); }
    public synchronized void setShowPosterYear(boolean v) { prefs.edit().putBoolean("pref_show_poster_year", v).apply(); }
    public synchronized String getStreamSort() { return prefs.getString("pref_stream_sort", "quality"); }
    public synchronized void setStreamSort(String v) { prefs.edit().putString("pref_stream_sort", v != null ? v : "quality").apply(); }
    public synchronized String getLibrarySort() { return prefs.getString("pref_library_sort", "recent"); }
    public synchronized void setLibrarySort(String v) { prefs.edit().putString("pref_library_sort", v != null ? v : "recent").apply(); }
    public synchronized int getDoubleTapSeekSec() {
        int val = prefs.getInt("pref_double_tap_seek", 10);
        return (val == 5 || val == 10 || val == 15 || val == 30) ? val : 10;
    }
    public synchronized void setDoubleTapSeekSec(int sec) {
        int safe = (sec == 5 || sec == 10 || sec == 15 || sec == 30) ? sec : 10;
        prefs.edit().putInt("pref_double_tap_seek", safe).apply();
    }
    public synchronized boolean getAutoplayNext() { return prefs.getBoolean("pref_autoplay_next", true); }
    public synchronized void setAutoplayNext(boolean v) { prefs.edit().putBoolean("pref_autoplay_next", v).apply(); }
    public synchronized boolean getRememberProgress() { return prefs.getBoolean("pref_remember_progress", true); }
    public synchronized void setRememberProgress(boolean v) { prefs.edit().putBoolean("pref_remember_progress", v).apply(); }
    public synchronized boolean getAutoExternalOnError() { return prefs.getBoolean("pref_auto_external_error", false); }
    public synchronized void setAutoExternalOnError(boolean v) { prefs.edit().putBoolean("pref_auto_external_error", v).apply(); }
    public synchronized boolean getWifiOnlyDownloads() { return prefs.getBoolean("pref_wifi_only_downloads", true); }
    public synchronized void setWifiOnlyDownloads(boolean v) { prefs.edit().putBoolean("pref_wifi_only_downloads", v).apply(); }
    /** Which addon Home is limited to, as a hash of its link; empty means all of them. */
    public synchronized String getHomeSource() { return prefs.getString("pref_home_source", ""); }
    public synchronized void setHomeSource(String tag) { prefs.edit().putString("pref_home_source", tag != null ? tag : "").apply(); }

    public synchronized String getThemeMode() {
        String mode = prefs.getString("pref_theme_mode", "dark");
        // "Editorial" was all but identical to Dark and has been removed
        return "editorial".equals(mode) ? "dark" : mode;
    }
    public synchronized void setThemeMode(String v) { prefs.edit().putString("pref_theme_mode", v != null ? v : "auto").apply(); }

    public synchronized boolean getOpeningAnimation() { return prefs.getBoolean("pref_opening_animation", true); }
    public synchronized void setOpeningAnimation(boolean v) { prefs.edit().putBoolean("pref_opening_animation", v).apply(); }

    public synchronized String getCustomAccent() { return prefs.getString("pref_custom_accent", CustomColors.DEFAULT_ACCENT); }
    public synchronized void setCustomAccent(String v) {
        String hex = CustomColors.normalize(v);
        if (hex != null) prefs.edit().putString("pref_custom_accent", hex).apply();
    }
    public synchronized String getCustomBackground() { return prefs.getString("pref_custom_bg", CustomColors.DEFAULT_BACKGROUND); }
    public synchronized void setCustomBackground(String v) {
        String hex = CustomColors.normalize(v);
        if (hex != null) prefs.edit().putString("pref_custom_bg", hex).apply();
    }

    public synchronized String getFontStyle() {
        String v = prefs.getString("pref_font_style", "embedded");
        return ("geometric".equals(v) || "system".equals(v)) ? v : "embedded";
    }
    public synchronized void setFontStyle(String v) {
        String clean = ("geometric".equals(v) || "system".equals(v)) ? v : "embedded";
        prefs.edit().putString("pref_font_style", clean).apply();
    }
    public synchronized String getFontScope() {
        String v = prefs.getString("pref_font_scope", "app");
        return "titles".equals(v) ? "titles" : "app";
    }
    public synchronized void setFontScope(String v) {
        prefs.edit().putString("pref_font_scope", "titles".equals(v) ? "titles" : "app").apply();
    }
    public synchronized String getFontFamily() {
        String v = prefs.getString("pref_font_family", "system");
        return (v == null || v.trim().isEmpty()) ? "system" : v.trim();
    }
    public synchronized void setFontFamily(String v) {
        String clean = (v == null || v.trim().isEmpty()) ? "system" : v.trim();
        prefs.edit().putString("pref_font_family", clean).apply();
    }
    public synchronized String getFontName() {
        String v = prefs.getString("pref_font_name", "");
        return v != null ? v : "";
    }
    public synchronized void setFontName(String v) {
        prefs.edit().putString("pref_font_name", v != null ? v : "").apply();
    }
    public synchronized int getFontScale() {
        return Math.max(75, Math.min(150, prefs.getInt("pref_font_scale", 100)));
    }
    public synchronized void setFontScale(int scale) {
        prefs.edit().putInt("pref_font_scale", Math.max(75, Math.min(150, scale))).apply();
    }
    public synchronized int getFontWeight() {
        return Math.max(300, Math.min(700, prefs.getInt("pref_font_weight", 500)));
    }
    public synchronized void setFontWeight(int weight) {
        prefs.edit().putInt("pref_font_weight", Math.max(300, Math.min(700, weight))).apply();
    }

    // ---- Liquid Glass & Morphe-style Navigation Bar tweaks ----
    public synchronized String getNavPillStyle() {
        String v = prefs.getString("pref_nav_pill_style", "glass");
        return "accent".equals(v) ? "accent" : "glass";
    }
    public synchronized void setNavPillStyle(String v) {
        prefs.edit().putString("pref_nav_pill_style", "accent".equals(v) ? "accent" : "glass").apply();
    }
    public synchronized String getNavTintMode() {
        String v = prefs.getString("pref_nav_tint_mode", "auto");
        return "dark".equals(v) ? "dark" : "auto";
    }
    public synchronized void setNavTintMode(String v) {
        prefs.edit().putString("pref_nav_tint_mode", "dark".equals(v) ? "dark" : "auto").apply();
    }
    public synchronized String getNavOpacity() {
        String v = prefs.getString("pref_nav_opacity", "balanced");
        return ("subtle".equals(v) || "solid".equals(v)) ? v : "balanced";
    }
    public synchronized void setNavOpacity(String v) {
        String clean = ("subtle".equals(v) || "solid".equals(v)) ? v : "balanced";
        prefs.edit().putString("pref_nav_opacity", clean).apply();
    }
    public synchronized boolean getNavTranslucent() { return prefs.getBoolean("pref_nav_translucent", true); }
    public synchronized void setNavTranslucent(boolean v) { prefs.edit().putBoolean("pref_nav_translucent", v).apply(); }
    public synchronized boolean getNavBlur() { return prefs.getBoolean("pref_nav_blur", true); }
    public synchronized void setNavBlur(boolean v) { prefs.edit().putBoolean("pref_nav_blur", v).apply(); }
    public synchronized String getNavLabelMode() {
        String v = prefs.getString("pref_nav_label_mode", "hide");
        return ("show".equals(v) || "active".equals(v) || "hide".equals(v)) ? v : "hide";
    }
    public synchronized void setNavLabelMode(String v) {
        String clean = ("show".equals(v) || "active".equals(v) || "hide".equals(v)) ? v : "hide";
        prefs.edit().putString("pref_nav_label_mode", clean).apply();
    }
    public synchronized boolean getNavNarrow() { return prefs.getBoolean("pref_nav_narrow", false); }
    public synchronized void setNavNarrow(boolean v) { prefs.edit().putBoolean("pref_nav_narrow", v).apply(); }
    public synchronized boolean getNavAutoHideScroll() { return prefs.getBoolean("pref_nav_auto_hide_scroll", true); }
    public synchronized void setNavAutoHideScroll(boolean v) { prefs.edit().putBoolean("pref_nav_auto_hide_scroll", v).apply(); }
    public synchronized boolean getNavHideTelegram() { return prefs.getBoolean("pref_nav_hide_telegram", true); }
    public synchronized void setNavHideTelegram(boolean v) { prefs.edit().putBoolean("pref_nav_hide_telegram", v).apply(); }
    public synchronized boolean getNavHideLibrary() { return prefs.getBoolean("pref_nav_hide_library", false); }
    public synchronized void setNavHideLibrary(boolean v) { prefs.edit().putBoolean("pref_nav_hide_library", v).apply(); }
    public synchronized boolean getNavHideSearch() { return prefs.getBoolean("pref_nav_hide_search", false); }
    public synchronized void setNavHideSearch(boolean v) { prefs.edit().putBoolean("pref_nav_hide_search", v).apply(); }
    public synchronized String getNavBlurStrength() { return prefs.getString("pref_nav_blur_strength", "medium"); }
    public synchronized void setNavBlurStrength(String v) { prefs.edit().putString("pref_nav_blur_strength", v).apply(); }
    public synchronized String getNavGloss() { return prefs.getString("pref_nav_gloss", "strong"); }
    public synchronized void setNavGloss(String v) { prefs.edit().putString("pref_nav_gloss", v).apply(); }
    public synchronized boolean getNavGlow() { return prefs.getBoolean("pref_nav_glow", true); }
    public synchronized void setNavGlow(boolean v) { prefs.edit().putBoolean("pref_nav_glow", v).apply(); }
    public synchronized boolean getNavMotion() { return prefs.getBoolean("pref_nav_motion", true); }
    public synchronized void setNavMotion(boolean v) { prefs.edit().putBoolean("pref_nav_motion", v).apply(); }
    /** Set while the blur is first drawn; still set at the next start means it took the app down. */
    public synchronized boolean getGlassProbe() { return prefs.getBoolean("pref_glass_probe", false); }
    public synchronized void setGlassProbe(boolean v) { prefs.edit().putBoolean("pref_glass_probe", v).commit(); }

    public synchronized void resetNavBarPrefs() {
        prefs.edit()
            .remove("pref_nav_blur_strength")
            .remove("pref_nav_gloss")
            .remove("pref_nav_glow")
            .remove("pref_nav_motion")
            .remove("pref_nav_pill_style")
            .remove("pref_nav_tint_mode")
            .remove("pref_nav_opacity")
            .remove("pref_nav_translucent")
            .remove("pref_nav_blur")
            .remove("pref_nav_label_mode")
            .remove("pref_nav_narrow")
            .remove("pref_nav_auto_hide_scroll")
            .remove("pref_nav_hide_telegram")
            .remove("pref_nav_hide_library")
            .remove("pref_nav_hide_search")
            .apply();
    }

    public synchronized int getSubSizeIdx() { return Math.max(0, Math.min(3, prefs.getInt("pref_sub_size", 1))); }
    public synchronized void setSubSizeIdx(int i) { prefs.edit().putInt("pref_sub_size", i).apply(); }
    public synchronized boolean getSubBackground() { return prefs.getBoolean("pref_sub_bg", true); }
    public synchronized void setSubBackground(boolean v) { prefs.edit().putBoolean("pref_sub_bg", v).apply(); }
    /** "" = stream default, "off" = hidden, otherwise a language code. */
    public synchronized String getSubLang() { return prefs.getString("pref_sub_lang", ""); }
    public synchronized void setSubLang(String v) { prefs.edit().putString("pref_sub_lang", v != null ? v : "").apply(); }
    public synchronized String getAudioLang() { return prefs.getString("pref_audio_lang", ""); }
    public synchronized void setAudioLang(String v) { prefs.edit().putString("pref_audio_lang", v != null ? v : "").apply(); }
    public synchronized int getAspectMode() { return Math.max(0, Math.min(3, prefs.getInt("pref_aspect", 0))); }
    public synchronized void setAspectMode(int m) { prefs.edit().putInt("pref_aspect", Math.max(0, Math.min(3, m))).apply(); }

    public synchronized int getSubColorIdx() { return Math.max(0, Math.min(4, prefs.getInt("pref_sub_color", 0))); }
    public synchronized void setSubColorIdx(int i) { prefs.edit().putInt("pref_sub_color", Math.max(0, Math.min(4, i))).apply(); }
    /** 0 = off, 1 = subtle (35%), 2 = medium (65%), 3 = solid (90%). */
    public synchronized int getSubBgOpacity() {
        int fallback = getSubBackground() ? 2 : 0;
        return Math.max(0, Math.min(3, prefs.getInt("pref_sub_bg_opacity", fallback)));
    }
    public synchronized void setSubBgOpacity(int level) {
        int clamped = Math.max(0, Math.min(3, level));
        prefs.edit().putInt("pref_sub_bg_opacity", clamped).putBoolean("pref_sub_bg", clamped > 0).apply();
    }
    /** 0 = drop shadow, 1 = outline, 2 = clean (none). */
    public synchronized int getSubEdgeStyle() { return Math.max(0, Math.min(2, prefs.getInt("pref_sub_edge", 0))); }
    public synchronized void setSubEdgeStyle(int style) { prefs.edit().putInt("pref_sub_edge", Math.max(0, Math.min(2, style))).apply(); }
    /** Extra bottom lift in dp (0..48). */
    public synchronized int getSubBottomOffsetDp() { return Math.max(0, Math.min(48, prefs.getInt("pref_sub_offset_dp", 0))); }
    public synchronized void setSubBottomOffsetDp(int dp) { prefs.edit().putInt("pref_sub_offset_dp", Math.max(0, Math.min(48, dp))).apply(); }
    public synchronized boolean getSubBold() { return prefs.getBoolean("pref_sub_bold", false); }
    public synchronized void setSubBold(boolean v) { prefs.edit().putBoolean("pref_sub_bold", v).apply(); }
    /** 0 = less data, 1 = balanced, 2 = fewer pauses. */
    public synchronized int getBufferMode() { return Math.max(0, Math.min(2, prefs.getInt("pref_buffer", 1))); }
    public synchronized void setBufferMode(int m) { prefs.edit().putInt("pref_buffer", m).apply(); }

    // ---- Opt-in P2P Torrent Streaming (v3 defaults: off, 512 MB cap, cellular warn on, keep-last off) ----
    public synchronized boolean getTorrentEnabled() { return prefs.getBoolean("pref_torrent_enabled", false); }
    public synchronized void setTorrentEnabled(boolean v) { prefs.edit().putBoolean("pref_torrent_enabled", v).apply(); }
    public synchronized String getTorrentNetworkMode() {
        String s = prefs.getString("pref_torrent_network_mode", "auto");
        return "data_saver".equals(s) ? "data_saver" : "auto";
    }
    public synchronized void setTorrentNetworkMode(String mode) {
        String safe = "data_saver".equals(mode) ? "data_saver" : "auto";
        prefs.edit().putString("pref_torrent_network_mode", safe).apply();
    }
    public synchronized int getTorrentCacheCapMb() {
        int v = prefs.getInt("pref_torrent_cache_mb", 512);
        return (v == 1536 || v == 3072) ? v : 512;
    }
    public synchronized void setTorrentCacheCapMb(int mb) {
        int safe = (mb == 1536 || mb == 3072) ? mb : 512;
        prefs.edit().putInt("pref_torrent_cache_mb", safe).apply();
    }
    public synchronized boolean getTorrentCellularWarn() { return prefs.getBoolean("pref_torrent_cellular_warn", true); }
    public synchronized void setTorrentCellularWarn(boolean v) { prefs.edit().putBoolean("pref_torrent_cellular_warn", v).apply(); }
    public synchronized boolean getTorrentKeepLast() { return prefs.getBoolean("pref_torrent_keep_last", false); }
    public synchronized void setTorrentKeepLast(boolean v) { prefs.edit().putBoolean("pref_torrent_keep_last", v).apply(); }
    public synchronized boolean getTorrentConsentAccepted() { return prefs.getBoolean("pref_torrent_consent_accepted", false); }
    public synchronized void setTorrentConsentAccepted(boolean v) { prefs.edit().putBoolean("pref_torrent_consent_accepted", v).apply(); }
    // Advanced P2P tuning (-1/0 = Auto safe defaults; LOW_MEMORY tier still clamps upper bounds)
    public synchronized int getTorrentUploadLimitKbps() {
        int v = prefs.getInt("pref_torrent_upload_limit_kbps", -1);
        return (v == -1 || v == 0 || v == 64 || v == 128 || v == 256 || v == 512) ? v : -1;
    }
    public synchronized void setTorrentUploadLimitKbps(int kbps) {
        int safe = (kbps == -1 || kbps == 0 || kbps == 64 || kbps == 128 || kbps == 256 || kbps == 512) ? kbps : -1;
        prefs.edit().putInt("pref_torrent_upload_limit_kbps", safe).apply();
    }
    public synchronized int getTorrentReadaheadMb() {
        int v = prefs.getInt("pref_torrent_readahead_mb", 0);
        return (v == 0 || v == 8 || v == 16 || v == 32 || v == 48) ? v : 0;
    }
    public synchronized void setTorrentReadaheadMb(int mb) {
        int safe = (mb == 0 || mb == 8 || mb == 16 || mb == 32 || mb == 48) ? mb : 0;
        prefs.edit().putInt("pref_torrent_readahead_mb", safe).apply();
    }
    public synchronized int getTorrentPreloadMb() {
        int v = prefs.getInt("pref_torrent_preload_mb", 0);
        return (v == 0 || v == 2 || v == 4 || v == 6) ? v : 0;
    }
    public synchronized void setTorrentPreloadMb(int mb) {
        int safe = (mb == 0 || mb == 2 || mb == 4 || mb == 6) ? mb : 0;
        prefs.edit().putInt("pref_torrent_preload_mb", safe).apply();
    }
    public synchronized int getTorrentMaxPeers() {
        int v = prefs.getInt("pref_torrent_max_peers", 0);
        return (v == 0 || v == 30 || v == 60 || v == 100) ? v : 0;
    }
    public synchronized void setTorrentMaxPeers(int peers) {
        int safe = (peers == 0 || peers == 30 || peers == 60 || peers == 100) ? peers : 0;
        prefs.edit().putInt("pref_torrent_max_peers", safe).apply();
    }
    public synchronized int getTorrentTimeoutSec() {
        int v = prefs.getInt("pref_torrent_timeout_sec", 0);
        return (v == 0 || v == 30 || v == 60 || v == 90) ? v : 0;
    }
    public synchronized void setTorrentTimeoutSec(int sec) {
        int safe = (sec == 0 || sec == 30 || sec == 60 || sec == 90) ? sec : 0;
        prefs.edit().putInt("pref_torrent_timeout_sec", safe).apply();
    }
    public synchronized boolean getTorrentPauseOnIdle() { return prefs.getBoolean("pref_torrent_pause_on_idle", true); }
    public synchronized void setTorrentPauseOnIdle(boolean v) { prefs.edit().putBoolean("pref_torrent_pause_on_idle", v).apply(); }

    // ---- Instant Play (skip details page & auto-play first matching stream) ----
    public synchronized boolean getInstantPlayEnabled() { return prefs.getBoolean("pref_instant_play", false); }
    public synchronized void setInstantPlayEnabled(boolean v) { prefs.edit().putBoolean("pref_instant_play", v).apply(); }
    /** "continue" = Continue Watching only, "movies" = Movies + CW, "all" = Everything. */
    public synchronized String getInstantPlayScope() {
        String s = prefs.getString("pref_instant_play_scope", "continue");
        return ("movies".equals(s) || "all".equals(s)) ? s : "continue";
    }
    public synchronized void setInstantPlayScope(String v) {
        String safe = ("movies".equals(v) || "all".equals(v)) ? v : "continue";
        prefs.edit().putString("pref_instant_play_scope", safe).apply();
    }
    /** Canonical quality keys for Applicable qualities multi-select. */
    private static final String[] VALID_QUALITY_KEYS = {"4k", "1080p", "720p", "480p", "auto", "unknown"};

    private static String normalizeQualityKey(String raw) {
        if (raw == null) return "";
        String q = raw.trim().toLowerCase(java.util.Locale.US);
        if ("4k".equals(q) || "2160p".equals(q) || "uhd".equals(q)) return "4k";
        if ("1080p".equals(q) || "fhd".equals(q)) return "1080p";
        if ("720p".equals(q) || "hd".equals(q)) return "720p";
        if ("480p".equals(q) || "sd".equals(q)) return "480p";
        if ("auto".equals(q) || "adaptive".equals(q)) return "auto";
        if ("unknown".equals(q)) return "unknown";
        return "";
    }

    /** "any" | "720p" | "1080p" | "4k" (legacy helper kept for compatibility). */
    public synchronized String getInstantPlayMinQuality() {
        String q = prefs.getString("pref_instant_play_min_quality", "any");
        return ("720p".equals(q) || "1080p".equals(q) || "4k".equals(q)) ? q : "any";
    }
    public synchronized void setInstantPlayMinQuality(String v) {
        String safe = ("720p".equals(v) || "1080p".equals(v) || "4k".equals(v)) ? v : "any";
        prefs.edit().putString("pref_instant_play_min_quality", safe).apply();
    }

    /** Multi-select applicable qualities. Empty list = allow any quality. */
    public synchronized List<String> getInstantPlayQualities() {
        List<String> out = new ArrayList<>();
        if (prefs.contains("pref_instant_play_qualities")) {
            try {
                JSONArray arr = new JSONArray(prefs.getString("pref_instant_play_qualities", "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    String norm = normalizeQualityKey(arr.optString(i, ""));
                    if (!norm.isEmpty() && !out.contains(norm)) out.add(norm);
                }
            } catch (Throwable ignored) {}
            return out;
        }
        // Migrate legacy minimum-quality setting seamlessly
        String legacy = getInstantPlayMinQuality();
        if ("4k".equals(legacy)) {
            out.add("4k");
        } else if ("1080p".equals(legacy)) {
            out.add("4k");
            out.add("1080p");
        } else if ("720p".equals(legacy)) {
            out.add("4k");
            out.add("1080p");
            out.add("720p");
        }
        return out;
    }

    public synchronized void setInstantPlayQualities(List<String> qualities) {
        List<String> cleaned = new ArrayList<>();
        if (qualities != null) {
            for (String raw : qualities) {
                String norm = normalizeQualityKey(raw);
                if (!norm.isEmpty() && !cleaned.contains(norm)) {
                    cleaned.add(norm);
                }
            }
        }
        prefs.edit().putString("pref_instant_play_qualities", new JSONArray(cleaned).toString()).apply();
    }

    private static double sanitizeMaxSizeGb(double gb) {
        if (Double.isNaN(gb) || Double.isInfinite(gb) || gb <= 0.0) return 0.0;
        double clamped = Math.min(200.0, gb);
        return Math.round(clamped * 100.0) / 100.0;
    }

    /** 0 = no limit, otherwise max file size in GB (supports decimals like 1.5 GB). */
    public synchronized double getInstantPlayMaxSizeGbDouble() {
        if (prefs.contains("pref_instant_play_max_size_gb_d")) {
            try {
                return sanitizeMaxSizeGb(Double.parseDouble(prefs.getString("pref_instant_play_max_size_gb_d", "0")));
            } catch (Throwable ignored) {
                return 0.0;
            }
        }
        int legacy = prefs.getInt("pref_instant_play_max_size_gb", 0);
        return legacy > 0 ? sanitizeMaxSizeGb(legacy) : 0.0;
    }

    public synchronized void setInstantPlayMaxSizeGbDouble(double gb) {
        double safe = sanitizeMaxSizeGb(gb);
        prefs.edit()
            .putString("pref_instant_play_max_size_gb_d", String.valueOf(safe))
            .putInt("pref_instant_play_max_size_gb", (int) Math.round(safe))
            .apply();
    }

    /** 0 = no limit, otherwise rounded integer max file size in GB (legacy wrapper). */
    public synchronized int getInstantPlayMaxSizeGb() {
        return (int) Math.round(getInstantPlayMaxSizeGbDouble());
    }
    public synchronized void setInstantPlayMaxSizeGb(int gb) {
        setInstantPlayMaxSizeGbDouble(gb > 0 ? gb : 0.0);
    }

    /** Ordered list of preferred addon names (case-insensitively deduplicated). Empty = any addon. */
    public synchronized List<String> getInstantPlayAddons() {
        List<String> out = new ArrayList<>();
        Set<String> seenLower = new HashSet<>();
        if (prefs.contains("pref_instant_play_addons")) {
            try {
                JSONArray arr = new JSONArray(prefs.getString("pref_instant_play_addons", "[]"));
                for (int i = 0; i < arr.length(); i++) {
                    String name = arr.optString(i, "").trim();
                    String lower = name.toLowerCase(java.util.Locale.US);
                    if (!name.isEmpty() && seenLower.add(lower)) out.add(name);
                }
            } catch (Throwable ignored) {}
            return out;
        }
        String legacy = prefs.getString("pref_instant_play_addon", "").trim();
        if (!legacy.isEmpty()) out.add(legacy);
        return out;
    }

    public synchronized void setInstantPlayAddons(List<String> addonNames) {
        List<String> cleaned = new ArrayList<>();
        Set<String> seenLower = new HashSet<>();
        if (addonNames != null) {
            for (String raw : addonNames) {
                if (raw == null) continue;
                String name = raw.trim();
                String lower = name.toLowerCase(java.util.Locale.US);
                if (!name.isEmpty() && seenLower.add(lower)) cleaned.add(name);
            }
        }
        String first = cleaned.isEmpty() ? "" : cleaned.get(0);
        prefs.edit()
            .putString("pref_instant_play_addons", new JSONArray(cleaned).toString())
            .putString("pref_instant_play_addon", first)
            .apply();
    }

    /** "" = any enabled addon, otherwise first preferred addon name (legacy wrapper). */
    public synchronized String getInstantPlayAddon() {
        List<String> list = getInstantPlayAddons();
        return list.isEmpty() ? "" : list.get(0);
    }
    public synchronized void setInstantPlayAddon(String v) {
        List<String> list = new ArrayList<>();
        if (v != null && !v.trim().isEmpty()) list.add(v.trim());
        setInstantPlayAddons(list);
    }
    public synchronized boolean getInstantPlayWifiOnly() { return prefs.getBoolean("pref_instant_play_wifi_only", false); }
    public synchronized void setInstantPlayWifiOnly(boolean v) { prefs.edit().putBoolean("pref_instant_play_wifi_only", v).apply(); }

    /** Ordered list of preferred stream language codes (e.g. "en", "hi", "bn", "multi"). Empty = any language. */
    public synchronized List<String> getInstantPlayLanguages() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("pref_instant_play_languages", "[]"));
            for (int i = 0; i < arr.length(); i++) {
                String code = arr.optString(i, "").trim().toLowerCase(java.util.Locale.US);
                if (!code.isEmpty() && !out.contains(code)) out.add(code);
            }
        } catch (Throwable ignored) {}
        return out;
    }

    public synchronized void setInstantPlayLanguages(List<String> languages) {
        List<String> cleaned = new ArrayList<>();
        if (languages != null) {
            for (String raw : languages) {
                if (raw == null) continue;
                String code = raw.trim().toLowerCase(java.util.Locale.US);
                if (!code.isEmpty() && !cleaned.contains(code)) cleaned.add(code);
            }
        }
        prefs.edit().putString("pref_instant_play_languages", new JSONArray(cleaned).toString()).apply();
    }

    /** When true and preferred languages are set, skip streams that don't match any preferred language. */
    // Seconds Instant Play searches before giving up, and waits for the preferred addon
    public synchronized int getInstantPlayTimeoutSec() {
        return Math.max(10, Math.min(90, prefs.getInt("pref_instant_play_timeout_s", 50)));
    }
    public synchronized void setInstantPlayTimeoutSec(int seconds) {
        prefs.edit().putInt("pref_instant_play_timeout_s", seconds).apply();
    }
    public synchronized int getInstantPlayPreferredWaitSec() {
        return Math.max(2, Math.min(30, prefs.getInt("pref_instant_play_preferred_wait_s", 12)));
    }
    public synchronized void setInstantPlayPreferredWaitSec(int seconds) {
        prefs.edit().putInt("pref_instant_play_preferred_wait_s", seconds).apply();
    }

    public synchronized boolean getInstantPlayRequireLang() {
        return prefs.getBoolean("pref_instant_play_require_lang", false);
    }
    public synchronized void setInstantPlayRequireLang(boolean v) {
        prefs.edit().putBoolean("pref_instant_play_require_lang", v).apply();
    }
    private Set<String> getHiddenCatalogsInternal() {
        if (cachedHiddenCatalogs == null) {
            cachedHiddenCatalogs = new HashSet<>(prefs.getStringSet("pref_hidden_catalogs", new HashSet<>()));
        }
        return cachedHiddenCatalogs;
    }

    public synchronized boolean isCatalogHidden(String key) {
        return getHiddenCatalogsInternal().contains(key);
    }

    public synchronized void setCatalogHidden(String key, boolean hidden) {
        Set<String> set = new HashSet<>(getHiddenCatalogsInternal());
        if (hidden) set.add(key);
        else set.remove(key);
        cachedHiddenCatalogs = set;
        prefs.edit().putStringSet("pref_hidden_catalogs", set).apply();
    }

    public synchronized void setManyCatalogsHidden(List<String> keys, boolean hidden) {
        if (keys == null || keys.isEmpty()) return;
        Set<String> set = new HashSet<>(getHiddenCatalogsInternal());
        for (String key : keys) {
            if (hidden) set.add(key);
            else set.remove(key);
        }
        cachedHiddenCatalogs = set;
        prefs.edit().putStringSet("pref_hidden_catalogs", set).apply();
    }

    // ---- Second set of switches: whole add-ons, and each add-on's own view ----

    /** Row keys turned off in their add-on's own view. Home uses the hidden catalogs above. */
    static final String ROWS_OFF_SOURCE = "pref_rows_off_source";
    /** Add-on tags turned off as a whole, on Home (All sources) and in their own view. */
    static final String ADDONS_OFF_HOME = "pref_addons_off_home";
    static final String ADDONS_OFF_SOURCE = "pref_addons_off_source";

    public synchronized boolean isSwitchedOff(String list, String key) {
        return prefs.getStringSet(list, new HashSet<>()).contains(key);
    }

    public synchronized void setSwitchedOff(String list, java.util.Collection<String> keys, boolean off) {
        Set<String> set = new HashSet<>(prefs.getStringSet(list, new HashSet<>()));
        if (off) set.addAll(keys);
        else set.removeAll(keys);
        prefs.edit().putStringSet(list, set).apply();
    }

    // ---- Rows on Home: order and deleted rows ----

    public synchronized List<String> getHomeOrder() {
        List<String> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString("pref_home_order", "[]"));
            for (int i = 0; i < arr.length(); i++) out.add(arr.optString(i, ""));
        } catch (Throwable ignored) {}
        return out;
    }

    public synchronized void setHomeOrder(List<String> keys) {
        prefs.edit().putString("pref_home_order", new JSONArray(keys).toString()).apply();
    }

    /** Rows deleted from an addon are tagged with it, so re-adding the addon restores them. */
    public synchronized boolean isRowRemoved(String addonTag, String rowKey) {
        return prefs.getStringSet("pref_removed_rows", new HashSet<>()).contains(addonTag + "|" + rowKey);
    }

    public synchronized void removeRow(String addonTag, String rowKey) {
        Set<String> set = new HashSet<>(prefs.getStringSet("pref_removed_rows", new HashSet<>()));
        set.add(addonTag + "|" + rowKey);
        prefs.edit().putStringSet("pref_removed_rows", set).apply();
    }

    public synchronized void restoreRowsOfAddon(String addonTag) {
        Set<String> set = new HashSet<>(prefs.getStringSet("pref_removed_rows", new HashSet<>()));
        if (set.removeIf(e -> e.startsWith(addonTag + "|"))) {
            prefs.edit().putStringSet("pref_removed_rows", set).apply();
        }
    }

    public synchronized int getRemovedRowsCount() {
        return prefs.getStringSet("pref_removed_rows", new HashSet<>()).size();
    }

    public synchronized void restoreAllRemovedRows() {
        prefs.edit().remove("pref_removed_rows").apply();
    }

    public synchronized boolean getSkipIntro() { return prefs.getBoolean("pref_skip_intro", true); }
    public synchronized void setSkipIntro(boolean v) { prefs.edit().putBoolean("pref_skip_intro", v).apply(); }

    public synchronized boolean getTrackingAutoSync() {
        return prefs.getBoolean("pref_tracking_auto_sync", true);
    }
    public synchronized void setTrackingAutoSync(boolean v) {
        prefs.edit().putBoolean("pref_tracking_auto_sync", v).apply();
    }
    public synchronized String getTrackingAutoSyncFreq() {
        String v = prefs.getString("pref_tracking_auto_sync_freq", "1h");
        return ("15m".equals(v) || "1h".equals(v) || "6h".equals(v) || "daily".equals(v)) ? v : "1h";
    }
    public synchronized void setTrackingAutoSyncFreq(String v) {
        String clean = ("15m".equals(v) || "1h".equals(v) || "6h".equals(v) || "daily".equals(v)) ? v : "1h";
        prefs.edit().putString("pref_tracking_auto_sync_freq", clean).apply();
    }
    public synchronized boolean getTrackingAutoSyncWifiOnly() {
        return prefs.getBoolean("pref_tracking_auto_sync_wifi_only", true);
    }
    public synchronized void setTrackingAutoSyncWifiOnly(boolean v) {
        prefs.edit().putBoolean("pref_tracking_auto_sync_wifi_only", v).apply();
    }
    public synchronized long getTrackingAutoSyncLastRunMs() {
        return prefs.getLong("pref_tracking_auto_sync_last_run_ms", 0L);
    }
    public synchronized void setTrackingAutoSyncLastRunMs(long ms) {
        prefs.edit().putLong("pref_tracking_auto_sync_last_run_ms", Math.max(0L, ms)).apply();
    }

    public synchronized boolean isImportHintOff() { return prefs.getBoolean("pref_import_hint_off", false); }
    public synchronized void turnImportHintOff() { prefs.edit().putBoolean("pref_import_hint_off", true).apply(); }

    public synchronized void resetSettings() {
        cachedHiddenCatalogs = new HashSet<>();
        prefs.edit()
            .remove("pref_theme_mode").remove("pref_folder_view").remove("pref_opening_animation")
            .remove("pref_font_style").remove("pref_font_scope")
            .remove("pref_font_family").remove("pref_font_name")
            .remove("pref_font_scale").remove("pref_font_weight")
            .remove("pref_shelf_rows").remove("pref_auto_rotate_hero").remove("pref_hero_rotate")
            .remove("pref_hero_style").remove("pref_hero_show_watch").remove("pref_hero_show_save")
            .remove("pref_hero_show_info").remove("pref_hero_show_description").remove("pref_hero_show_dots")
            .remove("pref_hide_watched").remove("pref_compact_posters")
            .remove("pref_poster_width_preset").remove("pref_poster_radius_preset").remove("pref_landscape_posters")
            .remove("pref_show_poster_titles").remove("pref_show_poster_year")
            .remove("pref_stream_sort").remove("pref_library_sort")
            .remove("pref_double_tap_seek").remove("pref_autoplay_next")
            .remove("pref_remember_progress").remove("pref_auto_external_error")
            .remove("pref_wifi_only_downloads")
            .remove("pref_tracking_auto_sync").remove("pref_tracking_auto_sync_freq")
            .remove("pref_tracking_auto_sync_wifi_only").remove("pref_tracking_auto_sync_last_run_ms")
            .remove("pref_sub_size").remove("pref_sub_bg").remove("pref_sub_lang")
            .remove("pref_audio_lang").remove("pref_aspect")
            .remove("pref_sub_color").remove("pref_sub_bold").remove("pref_buffer")
            .remove("pref_instant_play").remove("pref_instant_play_scope")
            .remove("pref_instant_play_min_quality").remove("pref_instant_play_qualities")
            .remove("pref_instant_play_max_size_gb").remove("pref_instant_play_max_size_gb_d")
            .remove("pref_instant_play_addon").remove("pref_instant_play_addons")
            .remove("pref_instant_play_wifi_only")
            .remove("pref_instant_play_languages").remove("pref_instant_play_require_lang")
            .remove("pref_hidden_catalogs").remove("pref_home_order")
            .remove("pref_removed_rows").remove("pref_skip_intro")
            .remove("pref_finished_trakt").remove("pref_finished_simkl")
            .remove(ROWS_OFF_SOURCE).remove(ADDONS_OFF_HOME).remove(ADDONS_OFF_SOURCE)
            .apply();
    }

    public synchronized String exportBackupJson(List<String> addonManifestUrls) {
        return exportBackupJson(addonManifestUrls, null);
    }

    public synchronized String exportBackupJson(List<String> addonManifestUrls, Set<String> disabledAddonUrls) {
        try {
            JSONObject root = new JSONObject();
            root.put("version", 4);
            root.put("exportedAt", System.currentTimeMillis());
            JSONArray addonsArr = new JSONArray();
            if (addonManifestUrls != null) {
                for (String u : addonManifestUrls) {
                    if (u != null && (u.startsWith("https://") || u.startsWith("http://"))) addonsArr.put(u);
                }
            }
            root.put("addons", addonsArr);
            JSONArray disabledArr = new JSONArray();
            if (disabledAddonUrls != null) {
                for (String u : disabledAddonUrls) {
                    if (u != null && (u.startsWith("https://") || u.startsWith("http://"))) disabledArr.put(u);
                }
            }
            root.put("disabledAddons", disabledArr);
            root.put("saved", new JSONObject(prefs.getString(KEY_SAVED, "{}")));
            root.put("progress", new JSONObject(prefs.getString(KEY_PROGRESS, "{}")));
            root.put("importedCollections", new JSONArray(prefs.getString(KEY_IMPORTED_COLLECTIONS, "[]")));
            root.put("ratings", exportRatingsJson());
            root.put("watchedTimestamps", exportWatchedTimestampsJson());
            JSONArray watchedArr = new JSONArray();
            for (String w : prefs.getStringSet(KEY_WATCHED, new HashSet<>())) watchedArr.put(w);
            root.put("watched", watchedArr);

            JSONObject settings = new JSONObject();
            settings.put("themeMode", getThemeMode());
            settings.put("customAccent", getCustomAccent());
            settings.put("customBackground", getCustomBackground());
            settings.put("fontStyle", getFontStyle());
            settings.put("fontScope", getFontScope());
            settings.put("fontFamily", getFontFamily());
            settings.put("fontName", getFontName());
            settings.put("fontScale", getFontScale());
            settings.put("fontWeight", getFontWeight());
            settings.put("openingAnimation", getOpeningAnimation());
            settings.put("navPillStyle", getNavPillStyle());
            settings.put("navTintMode", getNavTintMode());
            settings.put("navOpacity", getNavOpacity());
            settings.put("navTranslucent", getNavTranslucent());
            settings.put("navBlur", getNavBlur());
            settings.put("navBlurStrength", getNavBlurStrength());
            settings.put("navGloss", getNavGloss());
            settings.put("navGlow", getNavGlow());
            settings.put("navMotion", getNavMotion());
            settings.put("navLabelMode", getNavLabelMode());
            settings.put("navNarrow", getNavNarrow());
            settings.put("navAutoHideScroll", getNavAutoHideScroll());
            settings.put("navHideTelegram", getNavHideTelegram());
            settings.put("navHideLibrary", getNavHideLibrary());
            settings.put("navHideSearch", getNavHideSearch());
            settings.put("folderView", getFolderView());
            settings.put("shelfRows", getShelfRows());
            settings.put("autoRotateHero", getAutoRotateHero());
            settings.put("heroStyle", getHeroStyle());
            settings.put("heroShowWatch", getHeroShowWatch());
            settings.put("heroShowSave", getHeroShowSave());
            settings.put("heroShowInfo", getHeroShowInfo());
            settings.put("heroShowDescription", getHeroShowDescription());
            settings.put("heroShowDots", getHeroShowDots());
            settings.put("hideWatched", getHideWatched());
            settings.put("compactPosters", getCompactPosters());
            settings.put("posterWidthPreset", getPosterWidthPreset());
            settings.put("posterRadiusPreset", getPosterRadiusPreset());
            settings.put("landscapePosters", getLandscapePosters());
            settings.put("hidePosterLabels", getHidePosterLabels());
            settings.put("alwaysBackdropLogo", getAlwaysBackdropLogo());
            settings.put("showInLibraryBadge", getShowInLibraryBadge());
            settings.put("customPosterUrl", getCustomPosterUrl());
            settings.put("depthEnabled", getDepthEnabled());
            settings.put("depthEdgeGlow", getDepthEdgeGlow());
            settings.put("depthTopSheen", getDepthTopSheen());
            settings.put("depthEdgeCoverage", getDepthEdgeCoverage());
            settings.put("depthApplyPosters", getDepthApplyPosters());
            settings.put("depthApplyCW", getDepthApplyCW());
            settings.put("depthApplyEpisodes", getDepthApplyEpisodes());
            settings.put("depthApplyCast", getDepthApplyCast());
            settings.put("depthApplyTrailers", getDepthApplyTrailers());
            settings.put("showPosterTitles", getShowPosterTitles());
            settings.put("showPosterYear", getShowPosterYear());
            settings.put("streamSort", getStreamSort());
            settings.put("librarySort", getLibrarySort());
            settings.put("doubleTapSeekSec", getDoubleTapSeekSec());
            settings.put("autoplayNext", getAutoplayNext());
            settings.put("rememberProgress", getRememberProgress());
            settings.put("autoExternalOnError", getAutoExternalOnError());
            settings.put("wifiOnlyDownloads", getWifiOnlyDownloads());
            settings.put("subSize", getSubSizeIdx());
            settings.put("subColor", getSubColorIdx());
            settings.put("subBold", getSubBold());
            settings.put("subBackground", getSubBackground());
            settings.put("subBgOpacity", getSubBgOpacity());
            settings.put("subEdgeStyle", getSubEdgeStyle());
            settings.put("subBottomOffsetDp", getSubBottomOffsetDp());
            settings.put("subLang", getSubLang());
            settings.put("audioLang", getAudioLang());
            settings.put("aspect", getAspectMode());
            settings.put("buffer", getBufferMode());
            settings.put("torrentEnabled", getTorrentEnabled());
            settings.put("torrentNetworkMode", getTorrentNetworkMode());
            settings.put("torrentCacheCapMb", getTorrentCacheCapMb());
            settings.put("torrentCellularWarn", getTorrentCellularWarn());
            settings.put("torrentKeepLast", getTorrentKeepLast());
            settings.put("torrentConsentAccepted", getTorrentConsentAccepted());
            settings.put("torrentUploadLimitKbps", getTorrentUploadLimitKbps());
            settings.put("torrentReadaheadMb", getTorrentReadaheadMb());
            settings.put("torrentPreloadMb", getTorrentPreloadMb());
            settings.put("torrentMaxPeers", getTorrentMaxPeers());
            settings.put("torrentTimeoutSec", getTorrentTimeoutSec());
            settings.put("torrentPauseOnIdle", getTorrentPauseOnIdle());
            settings.put("instantPlayEnabled", getInstantPlayEnabled());
            settings.put("instantPlayScope", getInstantPlayScope());
            settings.put("instantPlayMinQuality", getInstantPlayMinQuality());
            settings.put("instantPlayQualities", new JSONArray(getInstantPlayQualities()));
            settings.put("instantPlayMaxSizeGb", getInstantPlayMaxSizeGbDouble());
            settings.put("instantPlayAddon", getInstantPlayAddon());
            settings.put("instantPlayAddons", new JSONArray(getInstantPlayAddons()));
            settings.put("instantPlayWifiOnly", getInstantPlayWifiOnly());
            settings.put("instantPlayLanguages", new JSONArray(getInstantPlayLanguages()));
            settings.put("instantPlayRequireLang", getInstantPlayRequireLang());
            settings.put("instantPlayTimeoutSec", getInstantPlayTimeoutSec());
            settings.put("instantPlayPreferredWaitSec", getInstantPlayPreferredWaitSec());
            settings.put("hiddenCatalogs",
                new JSONArray(getHiddenCatalogsInternal()));
            settings.put("skipIntro", getSkipIntro());
            settings.put("trackingAutoSync", getTrackingAutoSync());
            settings.put("trackingAutoSyncFreq", getTrackingAutoSyncFreq());
            settings.put("trackingAutoSyncWifiOnly", getTrackingAutoSyncWifiOnly());
            settings.put("homeOrder", new JSONArray(getHomeOrder()));
            settings.put("removedRows",
                new JSONArray(prefs.getStringSet("pref_removed_rows", new HashSet<>())));
            for (String list : new String[]{ROWS_OFF_SOURCE, ADDONS_OFF_HOME, ADDONS_OFF_SOURCE}) {
                settings.put(list, new JSONArray(prefs.getStringSet(list, new HashSet<>())));
            }
            root.put("settings", settings);
            return root.toString(2);
        } catch (Throwable t) {
            return "{}";
        }
    }

    public synchronized boolean importBackupJson(String rawJson, AddonStore addonStore) {
        if (rawJson == null || rawJson.length() > 4 * 1024 * 1024) return false;
        try {
            JSONObject root = new JSONObject(rawJson);
            SharedPreferences.Editor ed = prefs.edit();
            if (root.has("saved")) {
                ed.putString(KEY_SAVED, root.getJSONObject("saved").toString());
            } else if (root.has("library")) {
                // Web preview backup format: library is an array of LibraryEntry
                JSONArray libArr = root.getJSONArray("library");
                JSONObject savedObj = new JSONObject();
                for (int i = 0; i < libArr.length(); i++) {
                    JSONObject item = libArr.optJSONObject(i);
                    if (item == null) continue;
                    String id = item.optString("id", "").trim();
                    if (id.isEmpty()) continue;
                    String type = item.optString("type", "movie").trim();
                    if (type.isEmpty()) type = "movie";
                    JSONObject s = new JSONObject();
                    s.put("id", id);
                    s.put("type", type);
                    s.put("name", item.optString("name", ""));
                    s.put("poster", item.optString("poster", ""));
                    s.put("year", item.optString("year", ""));
                    s.put("rating", item.optString("imdbRating", item.optString("rating", "")));
                    s.put("savedAt", item.optLong("savedAt", System.currentTimeMillis()));
                    savedObj.put(savedKey(id, type), s);
                }
                ed.putString(KEY_SAVED, savedObj.toString());
            }
            if (root.has("progress")) {
                ed.putString(KEY_PROGRESS, root.getJSONObject("progress").toString());
            } else if (root.has("progressList")) {
                // Web preview backup format: progressList stores seconds
                JSONArray pArr = root.getJSONArray("progressList");
                JSONObject pObj = new JSONObject();
                for (int i = 0; i < pArr.length(); i++) {
                    JSONObject item = pArr.optJSONObject(i);
                    if (item == null) continue;
                    String vId = item.optString("videoId", item.optString("metaId", "")).trim();
                    if (vId.isEmpty()) continue;
                    JSONObject p = new JSONObject();
                    p.put("metaId", item.optString("metaId", vId));
                    p.put("videoId", vId);
                    p.put("type", item.optString("type", "movie"));
                    p.put("name", item.optString("name", ""));
                    p.put("poster", item.optString("poster", ""));
                    p.put("episodeLabel", item.optString("episodeLabel", ""));
                    p.put("positionMs", Math.round(item.optDouble("positionSec", 0.0) * 1000.0));
                    p.put("durationMs", Math.round(item.optDouble("durationSec", 0.0) * 1000.0));
                    p.put("updatedAt", item.optLong("updatedAt", System.currentTimeMillis()));
                    pObj.put(vId, p);
                }
                ed.putString(KEY_PROGRESS, pObj.toString());
            }
            if (root.has("watched")) {
                JSONArray wArr = root.getJSONArray("watched");
                Set<String> wSet = new HashSet<>();
                for (int i = 0; i < wArr.length(); i++) {
                    String id = wArr.optString(i, "");
                    if (!id.isEmpty()) wSet.add(id);
                }
                ed.putStringSet(KEY_WATCHED, wSet);
            } else if (root.has("watchedIds")) {
                // Web preview backup format: watchedIds is a map of videoId -> boolean
                JSONObject wMap = root.getJSONObject("watchedIds");
                Set<String> wSet = new HashSet<>();
                Iterator<String> keys = wMap.keys();
                while (keys.hasNext()) {
                    String k = keys.next();
                    if (k != null && !k.isEmpty() && wMap.optBoolean(k, false)) wSet.add(k);
                }
                ed.putStringSet(KEY_WATCHED, wSet);
            }
            if (root.has("importedCollections")) {
                JSONArray icArr = root.getJSONArray("importedCollections");
                ed.putString(KEY_IMPORTED_COLLECTIONS, icArr.toString());
                cachedImportedCollections = null;
            }
            if (root.has("ratings")) {
                JSONObject rObj = root.optJSONObject("ratings");
                if (rObj != null) ed.putString(KEY_RATINGS, rObj.toString());
            }
            if (root.has("watchedTimestamps")) {
                JSONObject wtObj = root.optJSONObject("watchedTimestamps");
                if (wtObj != null) ed.putString(KEY_WATCHED_TIMESTAMPS, wtObj.toString());
            }
            ed.apply();
            cachedSaved = null;
            cachedProgress = null;
            cachedWatched = null;
            cachedRatings = null;
            cachedWatchedStamps = null;

            JSONObject settings = root.optJSONObject("settings");
            if (settings == null) settings = root.optJSONObject("layoutPrefs");
            if (settings != null) {
                setThemeMode(settings.optString("themeMode", "auto"));
                setCustomAccent(settings.optString("customAccent", ""));
                setCustomBackground(settings.optString("customBackground", ""));
                if (settings.has("fontStyle")) setFontStyle(settings.optString("fontStyle", "embedded"));
                if (settings.has("openingAnimation")) setOpeningAnimation(settings.optBoolean("openingAnimation", true));
                if (settings.has("fontScope")) setFontScope(settings.optString("fontScope", "app"));
                if (settings.has("fontFamily")) setFontFamily(settings.optString("fontFamily", "system"));
                if (settings.has("fontName")) setFontName(settings.optString("fontName", ""));
                if (settings.has("fontScale")) setFontScale(settings.optInt("fontScale", 100));
                if (settings.has("fontWeight")) setFontWeight(settings.optInt("fontWeight", 500));
                if (settings.has("navPillStyle")) setNavPillStyle(settings.optString("navPillStyle", "glass"));
                if (settings.has("navTintMode")) setNavTintMode(settings.optString("navTintMode", "auto"));
                if (settings.has("navOpacity")) setNavOpacity(settings.optString("navOpacity", "balanced"));
                if (settings.has("navTranslucent")) setNavTranslucent(settings.optBoolean("navTranslucent", true));
                if (settings.has("navBlur")) setNavBlur(settings.optBoolean("navBlur", true));
                if (settings.has("navBlurStrength")) setNavBlurStrength(settings.optString("navBlurStrength", "medium"));
                if (settings.has("navGloss")) setNavGloss(settings.optString("navGloss", "strong"));
                if (settings.has("navGlow")) setNavGlow(settings.optBoolean("navGlow", true));
                if (settings.has("navMotion")) setNavMotion(settings.optBoolean("navMotion", true));
                if (settings.has("navLabelMode")) setNavLabelMode(settings.optString("navLabelMode", "hide"));
                if (settings.has("navNarrow")) setNavNarrow(settings.optBoolean("navNarrow", false));
                if (settings.has("navAutoHideScroll")) setNavAutoHideScroll(settings.optBoolean("navAutoHideScroll", true));
                if (settings.has("navHideTelegram")) setNavHideTelegram(settings.optBoolean("navHideTelegram", true));
                if (settings.has("navHideLibrary")) setNavHideLibrary(settings.optBoolean("navHideLibrary", false));
                if (settings.has("navHideSearch")) setNavHideSearch(settings.optBoolean("navHideSearch", false));
                setFolderView(settings.optString("folderView", "auto"));
                setShelfRows(settings.optInt("shelfRows", 1));
                setAutoRotateHero(settings.optBoolean("autoRotateHero", true));
                setHeroStyle(settings.optString("heroStyle", "centered-peek"));
                setHeroShowWatch(settings.optBoolean("heroShowWatch", true));
                setHeroShowSave(settings.optBoolean("heroShowSave", true));
                setHeroShowInfo(settings.optBoolean("heroShowInfo", true));
                setHeroShowDescription(settings.optBoolean("heroShowDescription", true));
                setHeroShowDots(settings.optBoolean("heroShowDots", true));
                setHideWatched(settings.optBoolean("hideWatched", false));
                if (settings.has("posterWidthPreset")) {
                    setPosterWidthPreset(settings.optString("posterWidthPreset", "standard"));
                } else if (settings.has("compactPosters")) {
                    setCompactPosters(settings.optBoolean("compactPosters", false));
                } else if (settings.has("posterSize")) {
                    setCompactPosters("compact".equalsIgnoreCase(settings.optString("posterSize", "normal")));
                } else {
                    setPosterWidthPreset("standard");
                }
                setPosterRadiusPreset(settings.optString("posterRadiusPreset", "pill"));
                setLandscapePosters(settings.optBoolean("landscapePosters", false));
                if (settings.has("hidePosterLabels")) {
                    setHidePosterLabels(settings.optBoolean("hidePosterLabels", true));
                } else {
                    setShowPosterTitles(settings.optBoolean("showPosterTitles", false));
                }
                setAlwaysBackdropLogo(settings.optBoolean("alwaysBackdropLogo", false));
                setShowInLibraryBadge(settings.optBoolean("showInLibraryBadge", true));
                setCustomPosterUrl(settings.optString("customPosterUrl", ""));
                setDepthEnabled(settings.optBoolean("depthEnabled", true));
                setDepthEdgeGlow(settings.optString("depthEdgeGlow", "subtle"));
                setDepthTopSheen(settings.optString("depthTopSheen", "soft"));
                setDepthEdgeCoverage(settings.optString("depthEdgeCoverage", "half"));
                setDepthApplyPosters(settings.optBoolean("depthApplyPosters", true));
                setDepthApplyCW(settings.optBoolean("depthApplyCW", true));
                setDepthApplyEpisodes(settings.optBoolean("depthApplyEpisodes", true));
                setDepthApplyCast(settings.optBoolean("depthApplyCast", true));
                setDepthApplyTrailers(settings.optBoolean("depthApplyTrailers", true));
                setShowPosterYear(settings.optBoolean("showPosterYear", true));
                setStreamSort(settings.optString("streamSort", "quality"));
                setLibrarySort(settings.optString("librarySort", "recent"));
                setDoubleTapSeekSec(settings.optInt("doubleTapSeekSec", 10));
                setAutoplayNext(settings.optBoolean("autoplayNext", true));
                setRememberProgress(settings.optBoolean("rememberProgress", true));
                setAutoExternalOnError(settings.optBoolean("autoExternalOnError", false));
                setWifiOnlyDownloads(settings.optBoolean("wifiOnlyDownloads", true));
                setSubSizeIdx(settings.has("subSize") ? settings.optInt("subSize", 1) : settings.optInt("subSizeIdx", 1));
                setSubColorIdx(settings.has("subColor") ? settings.optInt("subColor", 0) : settings.optInt("subColorIdx", 0));
                setSubBold(settings.optBoolean("subBold", false));
                setSubBackground(settings.optBoolean("subBackground", true));
                if (settings.has("subBgOpacity")) setSubBgOpacity(settings.optInt("subBgOpacity", 2));
                if (settings.has("subEdgeStyle")) setSubEdgeStyle(settings.optInt("subEdgeStyle", 0));
                if (settings.has("subBottomOffsetDp")) setSubBottomOffsetDp(settings.optInt("subBottomOffsetDp", 0));
                setSubLang(settings.optString("subLang", ""));
                setAudioLang(settings.optString("audioLang", ""));
                setAspectMode(settings.has("aspect") ? settings.optInt("aspect", 0) : settings.optInt("aspectMode", 0));
                setBufferMode(settings.has("buffer") ? settings.optInt("buffer", 1) : settings.optInt("bufferMode", 1));
                if (settings.has("torrentEnabled")) setTorrentEnabled(settings.optBoolean("torrentEnabled", false));
                if (settings.has("torrentNetworkMode")) setTorrentNetworkMode(settings.optString("torrentNetworkMode", "auto"));
                if (settings.has("torrentCacheCapMb")) setTorrentCacheCapMb(settings.optInt("torrentCacheCapMb", 512));
                if (settings.has("torrentCellularWarn")) setTorrentCellularWarn(settings.optBoolean("torrentCellularWarn", true));
                if (settings.has("torrentKeepLast")) setTorrentKeepLast(settings.optBoolean("torrentKeepLast", false));
                if (settings.has("torrentConsentAccepted")) setTorrentConsentAccepted(settings.optBoolean("torrentConsentAccepted", false));
                if (settings.has("torrentUploadLimitKbps")) setTorrentUploadLimitKbps(settings.optInt("torrentUploadLimitKbps", -1));
                if (settings.has("torrentReadaheadMb")) setTorrentReadaheadMb(settings.optInt("torrentReadaheadMb", 0));
                if (settings.has("torrentPreloadMb")) setTorrentPreloadMb(settings.optInt("torrentPreloadMb", 0));
                if (settings.has("torrentMaxPeers")) setTorrentMaxPeers(settings.optInt("torrentMaxPeers", 0));
                if (settings.has("torrentTimeoutSec")) setTorrentTimeoutSec(settings.optInt("torrentTimeoutSec", 0));
                if (settings.has("torrentPauseOnIdle")) setTorrentPauseOnIdle(settings.optBoolean("torrentPauseOnIdle", true));
                setInstantPlayEnabled(settings.optBoolean("instantPlayEnabled", false));
                setInstantPlayScope(settings.optString("instantPlayScope", "continue"));
                setInstantPlayMinQuality(settings.optString("instantPlayMinQuality", "any"));
                JSONArray ipQualities = settings.optJSONArray("instantPlayQualities");
                if (ipQualities != null) {
                    List<String> qList = new ArrayList<>();
                    for (int i = 0; i < ipQualities.length(); i++) {
                        String qItem = ipQualities.optString(i, "");
                        if (!qItem.isEmpty()) qList.add(qItem);
                    }
                    setInstantPlayQualities(qList);
                } else {
                    prefs.edit().remove("pref_instant_play_qualities").apply();
                }
                setInstantPlayMaxSizeGbDouble(settings.optDouble("instantPlayMaxSizeGb", 0.0));
                JSONArray ipAddons = settings.optJSONArray("instantPlayAddons");
                if (ipAddons != null) {
                    List<String> aList = new ArrayList<>();
                    for (int i = 0; i < ipAddons.length(); i++) {
                        String aItem = ipAddons.optString(i, "");
                        if (!aItem.isEmpty()) aList.add(aItem);
                    }
                    setInstantPlayAddons(aList);
                } else {
                    setInstantPlayAddon(settings.optString("instantPlayAddon", ""));
                }
                setInstantPlayWifiOnly(settings.optBoolean("instantPlayWifiOnly", false));
                JSONArray ipLangs = settings.optJSONArray("instantPlayLanguages");
                if (ipLangs != null) {
                    List<String> lList = new ArrayList<>();
                    for (int i = 0; i < ipLangs.length(); i++) {
                        String lItem = ipLangs.optString(i, "");
                        if (!lItem.isEmpty()) lList.add(lItem);
                    }
                    setInstantPlayLanguages(lList);
                } else {
                    prefs.edit().remove("pref_instant_play_languages").apply();
                }
                setInstantPlayRequireLang(settings.optBoolean("instantPlayRequireLang", false));
                setInstantPlayTimeoutSec(settings.optInt("instantPlayTimeoutSec", 50));
                setInstantPlayPreferredWaitSec(settings.optInt("instantPlayPreferredWaitSec", 12));
                setSkipIntro(settings.optBoolean("skipIntro", true));
                if (settings.has("trackingAutoSync")) {
                    setTrackingAutoSync(settings.optBoolean("trackingAutoSync", true));
                }
                if (settings.has("trackingAutoSyncFreq")) {
                    setTrackingAutoSyncFreq(settings.optString("trackingAutoSyncFreq", "1h"));
                }
                if (settings.has("trackingAutoSyncWifiOnly")) {
                    setTrackingAutoSyncWifiOnly(settings.optBoolean("trackingAutoSyncWifiOnly", true));
                }
                JSONArray order = settings.optJSONArray("homeOrder");
                if (order != null) prefs.edit().putString("pref_home_order", order.toString()).apply();
                JSONArray removed = settings.optJSONArray("removedRows");
                if (removed != null) {
                    Set<String> rows = new HashSet<>();
                    for (int i = 0; i < removed.length(); i++) rows.add(removed.optString(i, ""));
                    prefs.edit().putStringSet("pref_removed_rows", rows).apply();
                }
                for (String list : new String[]{ROWS_OFF_SOURCE, ADDONS_OFF_HOME, ADDONS_OFF_SOURCE}) {
                    JSONArray off = settings.optJSONArray(list);
                    if (off == null) continue;
                    Set<String> keys = new HashSet<>();
                    for (int i = 0; i < off.length(); i++) keys.add(off.optString(i, ""));
                    prefs.edit().putStringSet(list, keys).apply();
                }
                JSONArray hidden = settings.optJSONArray("hiddenCatalogs");
                if (hidden != null) {
                    Set<String> keys = new HashSet<>();
                    for (int i = 0; i < hidden.length(); i++) keys.add(hidden.optString(i, ""));
                    cachedHiddenCatalogs = keys;
                    prefs.edit().putStringSet("pref_hidden_catalogs", keys).apply();
                }
            }

            if (addonStore != null && root.has("addons")) {
                JSONArray arr = root.getJSONArray("addons");
                Set<String> webDisabled = new HashSet<>();
                for (int i = 0; i < arr.length(); i++) {
                    Object entry = arr.opt(i);
                    String url = "";
                    boolean enabled = true;
                    if (entry instanceof String) {
                        url = ((String) entry).trim();
                    } else if (entry instanceof JSONObject) {
                        JSONObject ao = (JSONObject) entry;
                        url = ao.optString("manifestUrl", "").trim();
                        enabled = ao.optBoolean("enabled", true);
                    }
                    if (url.startsWith("https://") || url.startsWith("http://") || url.startsWith("stremio://")) {
                        addonStore.addManifestUrl(url);
                        if (!enabled) webDisabled.add(url);
                    }
                }
                JSONArray disabledArr = root.optJSONArray("disabledAddons");
                if (disabledArr != null) {
                    for (int i = 0; i < disabledArr.length(); i++) {
                        String u = disabledArr.optString(i, "").trim();
                        if (!u.isEmpty()) addonStore.setEnabled(u, false);
                    }
                }
                for (String u : webDisabled) {
                    addonStore.setEnabled(u, false);
                }
            }
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    // ==================== TUBESTREAM / ADDON COLLECTIONS ====================
    public synchronized List<AddonCollectionGroup> getImportedCollectionGroups() {
        if (cachedImportedCollections != null) return cachedImportedCollections;
        List<AddonCollectionGroup> out = new ArrayList<>();
        try {
            JSONArray arr = new JSONArray(prefs.getString(KEY_IMPORTED_COLLECTIONS, "[]"));
            for (int i = 0; i < arr.length(); i++) {
                JSONObject go = arr.optJSONObject(i);
                if (go == null) continue;
                AddonCollectionGroup g = new AddonCollectionGroup();
                g.id = go.optString("id", "grp_" + i);
                g.title = go.optString("title", "Collections");
                g.source = go.optString("source", "imported");
                g.addonManifestUrl = go.optString("addonManifestUrl", "");
                g.pinToTop = go.optBoolean("pinToTop", false);
                g.viewMode = go.optString("viewMode", "");
                g.showAllTab = go.optBoolean("showAllTab", true);
                JSONArray fa = go.optJSONArray("folders");
                if (fa != null) {
                    for (int j = 0; j < fa.length(); j++) {
                        AddonCollectionFolder f = parseCollectionFolder(fa.optJSONObject(j), g.addonManifestUrl);
                        if (f != null) g.folders.add(f);
                    }
                }
                if (!g.folders.isEmpty()) out.add(g);
            }
        } catch (Throwable ignored) {}
        cachedImportedCollections = out;
        return out;
    }

    public synchronized void addImportedCollectionGroups(List<AddonCollectionGroup> groups) {
        if (groups == null || groups.isEmpty()) return;
        List<AddonCollectionGroup> existing = new ArrayList<>(getImportedCollectionGroups());
        for (AddonCollectionGroup g : groups) {
            if (g == null || g.folders.isEmpty()) continue;
            existing.removeIf(e -> e.id != null && e.id.equals(g.id));
            existing.add(g);
        }
        saveImportedCollectionGroups(existing);
    }

    public synchronized void removeImportedCollectionGroup(String groupId) {
        if (groupId == null) return;
        List<AddonCollectionGroup> existing = new ArrayList<>(getImportedCollectionGroups());
        existing.removeIf(e -> groupId.equals(e.id));
        saveImportedCollectionGroups(existing);
    }

    private void saveImportedCollectionGroups(List<AddonCollectionGroup> list) {
        cachedImportedCollections = list;
        try {
            JSONArray arr = new JSONArray();
            for (AddonCollectionGroup g : list) {
                JSONObject go = new JSONObject();
                go.put("id", g.id);
                go.put("title", g.title);
                go.put("source", g.source != null ? g.source : "imported");
                go.put("addonManifestUrl", g.addonManifestUrl != null ? g.addonManifestUrl : "");
                go.put("pinToTop", g.pinToTop);
                go.put("viewMode", g.viewMode != null ? g.viewMode : "");
                go.put("showAllTab", g.showAllTab);
                JSONArray fa = new JSONArray();
                for (AddonCollectionFolder f : g.folders) {
                    JSONObject fo = new JSONObject();
                    fo.put("id", f.id);
                    fo.put("title", f.title);
                    fo.put("hideTitle", f.hideTitle);
                    fo.put("tileShape", f.tileShape != null ? f.tileShape : "LANDSCAPE");
                    fo.put("coverImageUrl", f.coverImageUrl != null ? f.coverImageUrl : "");
                    fo.put("coverEmoji", f.coverEmoji != null ? f.coverEmoji : "");
                    fo.put("focusGifUrl", f.focusGifUrl != null ? f.focusGifUrl : "");
                    fo.put("focusGifEnabled", f.focusGifEnabled);
                    fo.put("heroBackdropUrl", f.heroBackdropUrl != null ? f.heroBackdropUrl : "");
                    fo.put("addonManifestUrl", f.addonManifestUrl != null ? f.addonManifestUrl : "");
                    fo.put("description", f.description != null ? f.description : "");
                    JSONArray sa = new JSONArray();
                    for (CatalogSourceRef s : f.sources) {
                        JSONObject so = new JSONObject();
                        so.put("addonId", s.addonId != null ? s.addonId : "");
                        so.put("addonUrl", s.addonUrl != null ? s.addonUrl : "");
                        so.put("catalogId", s.catalogId != null ? s.catalogId : "");
                        so.put("type", s.type != null ? s.type : "movie");
                        so.put("label", s.label != null ? s.label : "");
                        so.put("genre", s.genre != null ? s.genre : "");
                        sa.put(so);
                    }
                    fo.put("catalogSources", sa);
                    fa.put(fo);
                }
                go.put("folders", fa);
                arr.put(go);
            }
            prefs.edit().putString(KEY_IMPORTED_COLLECTIONS, arr.toString()).apply();
        } catch (Throwable ignored) {}
    }

    /**
     * Parses Nuvio / Xperience collection JSON in all common layouts:
     *   1) Top-level array of groups (with "folders") or flat folder objects
     *   2) Object with "collections" / "nuvioCollections" / "homeCollections" / "collectionGroups"
     *   3) Object with "folders"
     *   4) Object with "behaviorHints" / "data" / "payload" / "result" (object OR array) wrappers
     */
    public static List<AddonCollectionGroup> parseNuvioCollectionsJson(
        String rawJson, String fallbackTitle, String fallbackAddonUrl, String sourceTag
    ) {
        List<AddonCollectionGroup> groups = new ArrayList<>();
        if (rawJson == null || rawJson.trim().isEmpty()) return groups;
        String trimmed = rawJson.trim();
        try {
            if (trimmed.startsWith("[")) {
                parseArrayAsGroupsOrFolders(new JSONArray(trimmed), fallbackTitle, fallbackAddonUrl, sourceTag, groups);
                return groups;
            }
            JSONObject obj = new JSONObject(trimmed);
            parseCollectionsFromObject(obj, fallbackTitle, fallbackAddonUrl, sourceTag, groups);
            if (groups.isEmpty()) {
                String[] wrapperKeys = {"behaviorHints", "data", "payload", "result"};
                for (String wk : wrapperKeys) {
                    JSONObject wObj = obj.optJSONObject(wk);
                    if (wObj != null) {
                        parseCollectionsFromObject(wObj, fallbackTitle, fallbackAddonUrl, sourceTag, groups);
                        if (!groups.isEmpty()) break;
                    }
                    JSONArray wArr = obj.optJSONArray(wk);
                    if (wArr != null && wArr.length() > 0) {
                        parseArrayAsGroupsOrFolders(wArr, fallbackTitle, fallbackAddonUrl, sourceTag, groups);
                        if (!groups.isEmpty()) break;
                    }
                }
            }
        } catch (Throwable ignored) {}
        return groups;
    }

    private static void parseArrayAsGroupsOrFolders(
        JSONArray arr, String fallbackTitle, String fallbackAddonUrl, String sourceTag,
        List<AddonCollectionGroup> out
    ) {
        boolean hasNestedFolders = false;
        for (int i = 0; i < arr.length(); i++) {
            JSONObject item = arr.optJSONObject(i);
            if (item != null && item.optJSONArray("folders") != null) {
                hasNestedFolders = true;
                break;
            }
        }
        if (hasNestedFolders) {
            parseCollectionGroupsArray(arr, fallbackTitle, fallbackAddonUrl, sourceTag, out);
        } else {
            AddonCollectionGroup g = parseGroupOrFoldersArray(arr, fallbackTitle, fallbackAddonUrl, sourceTag);
            if (g != null && !g.folders.isEmpty()) out.add(g);
        }
    }

    private static void parseCollectionsFromObject(
        JSONObject obj, String fallbackTitle, String fallbackAddonUrl, String sourceTag,
        List<AddonCollectionGroup> out
    ) {
        if (obj == null) return;
        String[] groupKeys = {
            "collections", "nuvioCollections", "homeCollections", "collectionGroups",
            "categories", "rows", "metas"
        };
        for (String key : groupKeys) {
            JSONArray cols = obj.optJSONArray(key);
            if (cols != null && cols.length() > 0) {
                parseArrayAsGroupsOrFolders(cols, fallbackTitle, fallbackAddonUrl, sourceTag, out);
                if (!out.isEmpty()) return;
            }
            // Handle single wrapped object e.g. { "collections": { "title": "Streaming", "folders": [...] } }
            JSONObject singleCol = obj.optJSONObject(key);
            if (singleCol != null) {
                parseCollectionsFromObject(singleCol, fallbackTitle, fallbackAddonUrl, sourceTag, out);
                if (!out.isEmpty()) return;
            }
        }
        JSONArray folders = obj.optJSONArray("folders");
        if (folders != null && folders.length() > 0) {
            String gTitle = obj.optString("title", obj.optString("name", fallbackTitle));
            AddonCollectionGroup g = parseGroupOrFoldersArray(folders, gTitle, fallbackAddonUrl, sourceTag);
            g.pinToTop = obj.optBoolean("pinToTop", obj.optBoolean("pin_to_top", false));
            g.viewMode = firstNonEmpty(obj, "viewMode", "view_mode");
            g.showAllTab = obj.optBoolean("showAllTab", true);
            String gId = obj.optString("id", "").trim();
            if (!gId.isEmpty()) g.id = gId;
            if (!g.folders.isEmpty()) out.add(g);
        }
    }

    private static void parseCollectionGroupsArray(
        JSONArray cols, String fallbackTitle, String fallbackAddonUrl, String sourceTag,
        List<AddonCollectionGroup> out
    ) {
        for (int i = 0; i < cols.length(); i++) {
            JSONObject go = cols.optJSONObject(i);
            if (go == null) continue;
            JSONArray fa = go.optJSONArray("folders");
            if (fa == null || fa.length() == 0) continue;
            String gTitle = go.optString("title", go.optString("name", fallbackTitle));
            AddonCollectionGroup g = new AddonCollectionGroup();
            String gId = go.optString("id", "").trim();
            String safeAddon = fallbackAddonUrl != null ? fallbackAddonUrl : "";
            g.id = !gId.isEmpty() ? gId : "col_" + safeIdHash(gTitle + "|" + safeAddon + "|" + i);
            g.title = gTitle;
            g.source = sourceTag;
            g.addonManifestUrl = safeAddon;
            g.pinToTop = go.optBoolean("pinToTop", go.optBoolean("pin_to_top", false));
            g.viewMode = firstNonEmpty(go, "viewMode", "view_mode");
            g.showAllTab = go.optBoolean("showAllTab", true);
            for (int j = 0; j < fa.length(); j++) {
                AddonCollectionFolder f = parseCollectionFolder(fa.optJSONObject(j), g.addonManifestUrl);
                if (f != null) g.folders.add(f);
            }
            if (!g.folders.isEmpty()) out.add(g);
        }
    }

    private static int safeIdHash(String value) {
        return (value != null ? value.hashCode() : 0) & 0x7fffffff;
    }

    private static String resolveRelativeUrl(String baseManifestUrl, String rawUrl) {
        if (rawUrl == null || rawUrl.isEmpty() || !rawUrl.startsWith("/") || baseManifestUrl == null || baseManifestUrl.isEmpty()) {
            return rawUrl != null ? rawUrl : "";
        }
        try {
            java.net.URL base = new java.net.URL(baseManifestUrl);
            return new java.net.URL(base, rawUrl).toString();
        } catch (Throwable ignored) {
            return rawUrl;
        }
    }

    private static AddonCollectionGroup parseGroupOrFoldersArray(
        JSONArray arr, String title, String fallbackAddonUrl, String sourceTag
    ) {
        AddonCollectionGroup g = new AddonCollectionGroup();
        String safeTitle = (title != null && !title.trim().isEmpty()) ? title.trim() : "Collections";
        g.title = safeTitle;
        g.id = sourceTag + "_" + safeIdHash(safeTitle + "|" + (fallbackAddonUrl != null ? fallbackAddonUrl : ""));
        g.source = sourceTag;
        g.addonManifestUrl = fallbackAddonUrl != null ? fallbackAddonUrl : "";
        for (int i = 0; i < arr.length(); i++) {
            AddonCollectionFolder f = parseCollectionFolder(arr.optJSONObject(i), g.addonManifestUrl);
            if (f != null) g.folders.add(f);
        }
        return g;
    }

    public static AddonCollectionFolder parseCollectionFolder(JSONObject fo, String fallbackAddonUrl) {
        if (fo == null) return null;
        JSONObject bh = fo.optJSONObject("behaviorHints");
        String title = firstNonEmpty(fo, "title", "name");
        String id = firstNonEmpty(fo, "id");
        if (title.isEmpty() && id.isEmpty()) return null;

        AddonCollectionFolder f = new AddonCollectionFolder();
        f.id = !id.isEmpty() ? id : "fld_" + safeIdHash(title);
        f.title = !title.isEmpty() ? title : id;
        f.hideTitle = fo.optBoolean("hideTitle",
            fo.optBoolean("hide_title", bh != null && bh.optBoolean("hideTitle", false)));
        String shape = firstNonEmpty(fo, "tileShape", "tile_shape", "posterShape", "poster_shape");
        if (shape.isEmpty() && bh != null) {
            shape = firstNonEmpty(bh, "tileShape", "tile_shape", "posterShape", "poster_shape");
        }
        f.tileShape = (shape.isEmpty() ? "LANDSCAPE" : shape).toUpperCase(java.util.Locale.US);
        if ("WIDE".equals(f.tileShape)) f.tileShape = "LANDSCAPE"; // Nuvio's name for it
        f.coverImageUrl = firstNonEmpty(fo,
            "coverImageUrl", "cover_image_url", "coverImage", "cover_image",
            "coverUrl", "cover_url", "cover",
            "poster", "background", "imageUrl", "image_url", "image",
            "thumbnail", "banner", "artworkUrl", "logoUrl", "logo_url", "logo"
        );
        if (f.coverImageUrl.isEmpty() && bh != null) {
            f.coverImageUrl = firstNonEmpty(bh,
                "coverImageUrl", "cover_image_url", "coverImage", "coverUrl", "poster", "image", "logo"
            );
        }
        f.coverEmoji = firstNonEmpty(fo, "coverEmoji", "cover_emoji", "emoji");
        f.focusGifUrl = firstNonEmpty(fo, "focusGifUrl", "focus_gif_url");
        f.focusGifEnabled = fo.optBoolean("focusGifEnabled", true);
        f.heroBackdropUrl = firstNonEmpty(fo, "heroBackdropUrl", "hero_backdrop_url");
        f.description = firstNonEmpty(fo, "description");
        f.addonManifestUrl = firstNonEmpty(fo, "addonManifestUrl", "addon_manifest_url", "manifestUrl", "manifest_url");
        if (f.addonManifestUrl.isEmpty()) {
            f.addonManifestUrl = fallbackAddonUrl != null ? fallbackAddonUrl : "";
        }

        // Resolve relative cover/gif/backdrop URLs against addon origin when possible
        f.coverImageUrl = resolveRelativeUrl(f.addonManifestUrl, f.coverImageUrl);
        f.focusGifUrl = resolveRelativeUrl(f.addonManifestUrl, f.focusGifUrl);
        f.heroBackdropUrl = resolveRelativeUrl(f.addonManifestUrl, f.heroBackdropUrl);

        JSONArray srcArr = firstArray(fo,
            "catalogSources", "catalog_sources", "sources", "catalogs", "lists", "items", "refs"
        );
        if (srcArr == null && bh != null) {
            srcArr = firstArray(bh,
                "catalogSources", "catalog_sources", "sources", "catalogs", "lists", "refs"
            );
        }
        if (srcArr != null) {
            for (int i = 0; i < srcArr.length(); i++) {
                JSONObject itemObj = srcArr.optJSONObject(i);
                CatalogSourceRef ref;
                if (itemObj != null) {
                    ref = parseCatalogSourceRef(itemObj);
                } else {
                    ref = parseCatalogSourceString(srcArr.optString(i, ""));
                }
                if (ref != null) f.sources.add(ref);
            }
        } else {
            JSONObject singleSrc = fo.optJSONObject("catalogSource");
            if (singleSrc == null) singleSrc = fo.optJSONObject("catalog_source");
            if (singleSrc == null && bh != null) singleSrc = bh.optJSONObject("catalogSource");
            if (singleSrc != null) {
                CatalogSourceRef ref = parseCatalogSourceRef(singleSrc);
                if (ref != null) f.sources.add(ref);
            } else if (!firstNonEmpty(fo, "catalogId", "catalog_id").isEmpty()) {
                CatalogSourceRef ref = parseCatalogSourceRef(fo);
                if (ref != null) f.sources.add(ref);
            }
        }
        if (f.sources.isEmpty()) return null;
        return f;
    }

    private static CatalogSourceRef parseCatalogSourceRef(JSONObject so) {
        if (so == null) return null;
        String catId = firstNonEmpty(so, "catalogId", "catalog_id", "catalog", "listId", "id");
        if (catId.isEmpty()) return null;
        CatalogSourceRef ref = new CatalogSourceRef();
        ref.addonId = firstNonEmpty(so, "addonId", "addon_id");
        ref.addonUrl = firstNonEmpty(so, "addonUrl", "addon_url", "manifestUrl", "manifest_url", "url");
        ref.catalogId = catId;
        ref.type = firstNonEmpty(so, "type", "mediaType", "media_type");
        ref.label = firstNonEmpty(so, "label", "name", "title");
        if (ref.type.isEmpty()) ref.type = "all";
        String genre = firstNonEmpty(so, "genre");
        ref.genre = "none".equalsIgnoreCase(genre) ? "" : genre;
        return ref;
    }

    private static CatalogSourceRef parseCatalogSourceString(String raw) {
        if (raw == null) return null;
        String s = raw.trim();
        if (s.isEmpty()) return null;
        CatalogSourceRef ref = new CatalogSourceRef();
        String[] parts = s.split(":");
        if (parts.length >= 3) {
            ref.addonId = parts[0].trim();
            ref.type = parts[1].trim();
            ref.catalogId = parts[2].trim();
        } else if (parts.length == 2) {
            ref.type = parts[0].trim();
            ref.catalogId = parts[1].trim();
        } else {
            ref.type = "all";
            ref.catalogId = s;
        }
        if (ref.catalogId.isEmpty()) return null;
        if (ref.type.isEmpty()) ref.type = "all";
        ref.label = "";
        ref.addonUrl = "";
        if (ref.addonId == null) ref.addonId = "";
        return ref;
    }

    private static JSONArray firstArray(JSONObject obj, String... keys) {
        for (String k : keys) {
            JSONArray a = obj.optJSONArray(k);
            if (a != null && a.length() > 0) return a;
        }
        return null;
    }

    private static String firstNonEmpty(JSONObject obj, String... keys) {
        for (String k : keys) {
            if (!obj.has(k) || obj.isNull(k)) continue;
            String v = obj.optString(k, "").trim();
            if (!v.isEmpty()) return v;
        }
        return "";
    }
}
