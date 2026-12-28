package app.tubestream.extension.stremio;

import android.content.Context;
import android.content.SharedPreferences;

import org.json.JSONArray;
import org.json.JSONObject;

import java.nio.charset.StandardCharsets;
import java.security.MessageDigest;
import java.util.ArrayList;
import java.util.List;

/**
 * Private on-device store for Cloudstream repository subscriptions, discovered plugin
 * metadata, per-plugin enable/disable toggles, and explicit third-party code consent.
 */
public final class CloudstreamRepoStore {
    private static final String PREF_NAME = "tubestream_cs_bridge_private";
    private static final String KEY_REPOS = "cs_repos_v1";
    private static final String KEY_CONSENT = "cs_third_party_consent_v1";
    private static volatile CloudstreamRepoStore instance;

    private final SharedPreferences prefs;

    private CloudstreamRepoStore(Context context) {
        this.prefs = context.getApplicationContext()
            .getSharedPreferences(PREF_NAME, Context.MODE_PRIVATE);
    }

    public static CloudstreamRepoStore getInstance(Context context) {
        if (instance == null) {
            synchronized (CloudstreamRepoStore.class) {
                if (instance == null) instance = new CloudstreamRepoStore(context);
            }
        }
        return instance;
    }

    public boolean hasUserConsent() {
        return prefs.getBoolean(KEY_CONSENT, false);
    }

    public void setUserConsent(boolean accepted) {
        prefs.edit().putBoolean(KEY_CONSENT, accepted).apply();
    }

    public synchronized JSONArray loadReposJson() {
        String raw = prefs.getString(KEY_REPOS, "[]");
        try {
            return new JSONArray(raw);
        } catch (Throwable ignored) {
            return new JSONArray();
        }
    }

    public synchronized void saveReposJson(JSONArray repos) {
        prefs.edit().putString(KEY_REPOS, repos != null ? repos.toString() : "[]").apply();
    }

    public synchronized void upsertRepo(JSONObject repoObj) {
        if (repoObj == null) return;
        String id = repoObj.optString("id", "");
        if (id.isEmpty()) return;
        JSONArray existing = loadReposJson();
        JSONArray updated = new JSONArray();
        boolean replaced = false;
        for (int i = 0; i < existing.length(); i++) {
            JSONObject item = existing.optJSONObject(i);
            if (item == null) continue;
            if (id.equals(item.optString("id", ""))) {
                updated.put(repoObj);
                replaced = true;
            } else {
                updated.put(item);
            }
        }
        if (!replaced) updated.put(repoObj);
        saveReposJson(updated);
    }

    public synchronized void removeRepo(String repoId) {
        if (repoId == null || repoId.isEmpty()) return;
        JSONArray existing = loadReposJson();
        JSONArray updated = new JSONArray();
        for (int i = 0; i < existing.length(); i++) {
            JSONObject item = existing.optJSONObject(i);
            if (item != null && !repoId.equals(item.optString("id", ""))) {
                updated.put(item);
            }
        }
        saveReposJson(updated);
    }

    public synchronized void setPluginEnabled(String repoId, String pluginId, boolean enabled) {
        JSONArray existing = loadReposJson();
        for (int i = 0; i < existing.length(); i++) {
            JSONObject repo = existing.optJSONObject(i);
            if (repo == null || !repoId.equals(repo.optString("id", ""))) continue;
            JSONArray plugins = repo.optJSONArray("plugins");
            if (plugins == null) continue;
            for (int j = 0; j < plugins.length(); j++) {
                JSONObject p = plugins.optJSONObject(j);
                if (p != null && pluginId.equals(p.optString("pluginId", ""))) {
                    try {
                        p.put("enabled", enabled);
                    } catch (Throwable ignored) {}
                    break;
                }
            }
            break;
        }
        saveReposJson(existing);
    }

    public synchronized List<JSONObject> getEnabledPlugins() {
        List<JSONObject> list = new ArrayList<>();
        JSONArray repos = loadReposJson();
        for (int i = 0; i < repos.length(); i++) {
            JSONObject repo = repos.optJSONObject(i);
            if (repo == null || !repo.optBoolean("enabled", true)) continue;
            JSONArray plugins = repo.optJSONArray("plugins");
            if (plugins == null) continue;
            for (int j = 0; j < plugins.length(); j++) {
                JSONObject p = plugins.optJSONObject(j);
                if (p != null && p.optBoolean("enabled", false)) {
                    list.add(p);
                }
            }
        }
        return list;
    }

    /** Exportable JSON payload containing repository URLs and enabled plugin IDs (never .cs3 binaries). */
    public synchronized JSONArray exportSummaryJson() {
        JSONArray out = new JSONArray();
        JSONArray repos = loadReposJson();
        for (int i = 0; i < repos.length(); i++) {
            JSONObject repo = repos.optJSONObject(i);
            if (repo == null) continue;
            try {
                JSONObject item = new JSONObject();
                item.put("id", repo.optString("id", ""));
                item.put("repoUrl", repo.optString("repoUrl", ""));
                item.put("name", repo.optString("name", ""));
                item.put("enabled", repo.optBoolean("enabled", true));
                JSONArray enabledIds = new JSONArray();
                JSONArray plugins = repo.optJSONArray("plugins");
                if (plugins != null) {
                    for (int j = 0; j < plugins.length(); j++) {
                        JSONObject p = plugins.optJSONObject(j);
                        if (p != null && p.optBoolean("enabled", false)) {
                            enabledIds.put(p.optString("internalName", ""));
                        }
                    }
                }
                item.put("enabledPlugins", enabledIds);
                out.put(item);
            } catch (Throwable ignored) {}
        }
        return out;
    }

    public static String stableRepoId(String repoUrl) {
        try {
            MessageDigest md = MessageDigest.getInstance("SHA-256");
            byte[] digest = md.digest(repoUrl.getBytes(StandardCharsets.UTF_8));
            StringBuilder sb = new StringBuilder();
            for (int i = 0; i < 6 && i < digest.length; i++) {
                sb.append(String.format("%02x", digest[i]));
            }
            return sb.toString();
        } catch (Throwable ignored) {
            return Integer.toHexString(repoUrl.hashCode());
        }
    }
}
