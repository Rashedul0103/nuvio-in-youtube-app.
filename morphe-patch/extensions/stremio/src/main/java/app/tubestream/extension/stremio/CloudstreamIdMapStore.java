package app.tubestream.extension.stremio;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

/**
 * Persistent bounded lookup map linking (stremioId, pluginId) to provider-internal
 * slugs/URLs following the CNCVerse Bridge ID-mapping architecture.
 */
public final class CloudstreamIdMapStore {
    private static final String PREF_NAME = "tubestream_cs_idmap_private";
    private static final String KEY_ENTRIES = "id_map_v1";
    private static final long TTL_MS = 7L * 24L * 60L * 60L * 1000L;
    private static final int MAX_ENTRIES = 300;
    private static volatile CloudstreamIdMapStore instance;

    private final SharedPreferences prefs;

    private CloudstreamIdMapStore(Context context) {
        this.prefs = context.getApplicationContext()
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static CloudstreamIdMapStore getInstance(Context context) {
        if (instance == null) {
            synchronized (CloudstreamIdMapStore.class) {
                if (instance == null) instance = new CloudstreamIdMapStore(context);
            }
        }
        return instance;
    }

    public static String makeKey(String stremioId, String pluginId) {
        CloudstreamTitleMatcher.EpisodeParts parts = CloudstreamTitleMatcher.parseEpisodeVideoId(stremioId);
        return parts.baseId + "::" + pluginId;
    }

    public synchronized JSONObject getMapping(String stremioId, String pluginId) {
        String key = makeKey(stremioId, pluginId);
        long now = System.currentTimeMillis();
        JSONArray list = loadAll();
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            if (entry == null || !key.equals(entry.optString("key", ""))) continue;
            boolean override = entry.optBoolean("userOverride", false);
            long updatedAt = entry.optLong("updatedAt", 0L);
            if (override || (now - updatedAt) <= TTL_MS) {
                return entry;
            }
        }
        return null;
    }

    public synchronized void saveMapping(
        String stremioId, String pluginId, String pluginName,
        String providerRef, String matchedTitle, String matchedYear,
        String mediaType, int score, boolean userOverride, String queryUsed
    ) {
        try {
            String key = makeKey(stremioId, pluginId);
            JSONArray existing = loadAll();
            JSONArray next = new JSONArray();
            JSONObject entry = new JSONObject();
            entry.put("key", key);
            entry.put("stremioId", CloudstreamTitleMatcher.parseEpisodeVideoId(stremioId).baseId);
            entry.put("pluginId", pluginId);
            entry.put("pluginName", pluginName != null ? pluginName : "");
            entry.put("providerRef", providerRef != null ? providerRef : "");
            entry.put("matchedTitle", matchedTitle != null ? matchedTitle : "");
            entry.put("matchedYear", matchedYear != null ? matchedYear : "");
            entry.put("mediaType", mediaType != null ? mediaType : "movie");
            entry.put("matchScore", score);
            entry.put("userOverride", userOverride);
            entry.put("updatedAt", System.currentTimeMillis());
            entry.put("queryUsed", queryUsed != null ? queryUsed : "");
            next.put(entry);

            long now = System.currentTimeMillis();
            for (int i = 0; i < existing.length() && next.length() < MAX_ENTRIES; i++) {
                JSONObject item = existing.optJSONObject(i);
                if (item == null || key.equals(item.optString("key", ""))) continue;
                boolean itemOverride = item.optBoolean("userOverride", false);
                if (itemOverride || (now - item.optLong("updatedAt", 0L)) <= TTL_MS) {
                    next.put(item);
                }
            }
            prefs.edit().putString(KEY_ENTRIES, next.toString()).apply();
        } catch (Throwable ignored) {}
    }

    public synchronized void removeMapping(String stremioId, String pluginId) {
        if (stremioId == null || pluginId == null) return;
        String key = makeKey(stremioId, pluginId);
        JSONArray existing = loadAll();
        JSONArray next = new JSONArray();
        for (int i = 0; i < existing.length(); i++) {
            JSONObject item = existing.optJSONObject(i);
            if (item != null && !key.equals(item.optString("key", ""))) {
                next.put(item);
            }
        }
        prefs.edit().putString(KEY_ENTRIES, next.toString()).apply();
    }

    public synchronized java.util.List<String> getPinnedQueries(String stremioId) {
        java.util.List<String> out = new java.util.ArrayList<>();
        if (stremioId == null || stremioId.isEmpty()) return out;
        String baseId = CloudstreamTitleMatcher.parseEpisodeVideoId(stremioId).baseId;
        JSONArray list = loadAll();
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            if (entry == null) continue;
            if (!entry.optBoolean("userOverride", false)) continue;
            if (!baseId.equals(entry.optString("stremioId", ""))) continue;
            String q = entry.optString("queryUsed", "").trim();
            if (q.isEmpty()) q = entry.optString("matchedTitle", "").trim();
            if (!q.isEmpty() && !out.contains(q)) out.add(q);
        }
        return out;
    }

    public synchronized void clear() {
        prefs.edit().remove(KEY_ENTRIES).apply();
    }

    public synchronized int count() {
        return loadAll().length();
    }

    /** Export only user-pinned manual match overrides for backup/restore. */
    public synchronized JSONArray exportOverridesJson() {
        JSONArray out = new JSONArray();
        JSONArray list = loadAll();
        for (int i = 0; i < list.length(); i++) {
            JSONObject entry = list.optJSONObject(i);
            if (entry != null && entry.optBoolean("userOverride", false)) {
                out.put(entry);
            }
        }
        return out;
    }

    /** Merge user-pinned manual match overrides using updatedAt last-write-wins. */
    public synchronized void mergeOverridesJson(JSONArray incoming, boolean replaceExisting) {
        if (incoming == null) return;
        JSONArray base = replaceExisting ? new JSONArray() : loadAll();
        java.util.LinkedHashMap<String, JSONObject> map = new java.util.LinkedHashMap<>();
        for (int i = 0; i < base.length(); i++) {
            JSONObject item = base.optJSONObject(i);
            if (item == null) continue;
            String k = item.optString("key", "");
            if (!k.isEmpty()) map.put(k, item);
        }
        for (int i = 0; i < incoming.length(); i++) {
            JSONObject item = incoming.optJSONObject(i);
            if (item == null) continue;
            String k = item.optString("key", "");
            if (k.isEmpty()) continue;
            JSONObject existing = map.get(k);
            if (existing == null || item.optLong("updatedAt", 0L) >= existing.optLong("updatedAt", 0L)) {
                map.put(k, item);
            }
        }
        JSONArray next = new JSONArray();
        for (JSONObject item : map.values()) {
            next.put(item);
            if (next.length() >= MAX_ENTRIES) break;
        }
        prefs.edit().putString(KEY_ENTRIES, next.toString()).apply();
    }

    private JSONArray loadAll() {
        String raw = prefs.getString(KEY_ENTRIES, "[]");
        try {
            return new JSONArray(raw);
        } catch (Throwable ignored) {
            return new JSONArray();
        }
    }
}
