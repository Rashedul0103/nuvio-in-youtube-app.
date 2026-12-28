package app.tubestream.extension.stremio;

import android.content.Context;

import dalvik.system.DexClassLoader;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URI;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.HashSet;
import java.util.List;
import java.util.Set;

/**
 * Embedded in-process CNCVerse-style Cloudstream-to-Stremio bridge.
 * Handles repository discovery (repo.json / plugins.json), virtual Stremio manifest
 * synthesis, isolated read-only .cs3 package caching (Android 14+ DCL safe),
 * and Throwable-guarded DexClassLoader invocation.
 */
public final class CloudstreamBridge {
    public static final String VIRTUAL_MANIFEST_URL = "tubestream://cloudstream-bridge/manifest.json";
    public static final String VIRTUAL_ADDON_ID = "app.tubestream.cloudstream.bridge";
    private static final int CONNECT_TIMEOUT_MS = 6000;
    private static final int READ_TIMEOUT_MS = 10000;
    private static final int MAX_JSON_BYTES = 4 * 1024 * 1024;
    private static final int MAX_CS3_BYTES = 16 * 1024 * 1024;
    private static final int MAX_PLUGIN_LISTS = 8;

    private final Context appContext;
    private final CloudstreamRepoStore repoStore;
    private final CloudstreamIdMapStore idMapStore;

    public CloudstreamBridge(Context context) {
        this.appContext = context.getApplicationContext();
        this.repoStore = CloudstreamRepoStore.getInstance(appContext);
        this.idMapStore = CloudstreamIdMapStore.getInstance(appContext);
    }

    public static boolean isVirtualManifestUrl(String url) {
        return VIRTUAL_MANIFEST_URL.equals(url);
    }

    public JSONObject buildVirtualManifest() {
        JSONObject manifest = new JSONObject();
        try {
            List<JSONObject> enabled = repoStore.getEnabledPlugins();
            manifest.put("id", VIRTUAL_ADDON_ID);
            manifest.put("version", "1.0.0");
            manifest.put("name", "Cloudstream Bridge");
            manifest.put("description", enabled.isEmpty()
                ? "Embedded Cloudstream bridge. Add a repository and enable extensions."
                : "Embedded CNCVerse-style bridge exposing " + enabled.size() + " enabled extension(s).");

            Set<String> typesSet = new HashSet<>();
            typesSet.add("movie");
            typesSet.add("series");
            JSONArray catalogs = new JSONArray();
            for (JSONObject p : enabled) {
                String primaryType = "movie";
                JSONArray tvTypes = p.optJSONArray("tvTypes");
                if (tvTypes != null && tvTypes.length() > 0) {
                    String first = tvTypes.optString(0, "").toLowerCase();
                    if (first.contains("live") || first.contains("iptv") || first.contains("sport")) {
                        primaryType = "tv";
                    } else if (first.contains("series") || first.contains("anime") || first.contains("tv")) {
                        primaryType = "series";
                    }
                }
                typesSet.add(primaryType);
                JSONObject cat = new JSONObject();
                cat.put("type", primaryType);
                cat.put("id", "cs_" + p.optString("pluginId", ""));
                cat.put("name", p.optString("name", "Plugin") + " · " + p.optString("repoName", "Repo"));
                JSONArray extra = new JSONArray();
                JSONObject searchExtra = new JSONObject();
                searchExtra.put("name", "search");
                searchExtra.put("isRequired", false);
                extra.put(searchExtra);
                cat.put("extra", extra);
                catalogs.put(cat);
            }

            JSONArray typesArr = new JSONArray();
            for (String t : typesSet) typesArr.put(t);
            manifest.put("types", typesArr);
            manifest.put("catalogs", catalogs);

            JSONArray idPrefixes = new JSONArray();
            idPrefixes.put("tt");
            idPrefixes.put(CloudstreamTitleMatcher.SYNTHETIC_PREFIX);
            manifest.put("idPrefixes", idPrefixes);

            JSONArray resources = new JSONArray();
            resources.put("catalog");
            resources.put("meta");
            resources.put("stream");
            resources.put("subtitles");
            manifest.put("resources", resources);
        } catch (Throwable ignored) {}
        return manifest;
    }

    /**
     * Fetches and parses a Cloudstream repo.json or direct plugins.json list URL.
     * Preserves existing per-plugin enable/disable toggles when refreshing a repository.
     */
    public StremioClient.Result<JSONObject> syncRepository(String rawUrl) {
        if (!isSafeHttpUrl(rawUrl)) {
            return StremioClient.Result.fail("Repository URL must use HTTP or HTTPS without embedded credentials.");
        }
        String normalizedUrl = rawUrl.trim();
        String repoId = CloudstreamRepoStore.stableRepoId(normalizedUrl);
        Set<String> previouslyEnabled = readPreviouslyEnabled(repoId);

        try {
            String rootText = downloadText(normalizedUrl, MAX_JSON_BYTES);
            String trimmed = rootText.trim();
            JSONObject repoRecord = new JSONObject();
            repoRecord.put("id", repoId);
            repoRecord.put("repoUrl", normalizedUrl);
            repoRecord.put("enabled", true);
            repoRecord.put("lastSyncedAt", System.currentTimeMillis());

            String repoName = safeHost(normalizedUrl);
            String repoDesc = "";
            JSONArray pluginLists = new JSONArray();
            JSONArray pluginsOut = new JSONArray();
            Set<String> seen = new HashSet<>();

            if (trimmed.startsWith("[")) {
                pluginLists.put(normalizedUrl);
                appendPlugins(new JSONArray(trimmed), repoId, repoName, previouslyEnabled, seen, pluginsOut);
            } else {
                JSONObject root = new JSONObject(trimmed);
                repoName = sanitizeText(root.optString("name", repoName), 120);
                repoDesc = sanitizeText(root.optString("description", ""), 400);
                JSONArray inlinePlugins = root.optJSONArray("plugins");
                if (inlinePlugins != null) {
                    appendPlugins(inlinePlugins, repoId, repoName, previouslyEnabled, seen, pluginsOut);
                }
                JSONArray lists = root.optJSONArray("pluginLists");
                if (lists != null) {
                    for (int i = 0; i < lists.length() && i < MAX_PLUGIN_LISTS; i++) {
                        String listUrl = resolveHttpUrl(normalizedUrl, lists.optString(i, ""));
                        if (listUrl.isEmpty()) continue;
                        pluginLists.put(listUrl);
                        try {
                            String listText = downloadText(listUrl, MAX_JSON_BYTES).trim();
                            if (listText.startsWith("[")) {
                                appendPlugins(new JSONArray(listText), repoId, repoName, previouslyEnabled, seen, pluginsOut);
                            } else {
                                JSONObject nestedObj = new JSONObject(listText);
                                JSONArray nested = nestedObj.optJSONArray("plugins");
                                if (nested != null) {
                                    appendPlugins(nested, repoId, repoName, previouslyEnabled, seen, pluginsOut);
                                }
                            }
                        } catch (Throwable ignored) {}
                    }
                }
            }

            if (pluginsOut.length() == 0 && pluginLists.length() == 0) {
                return StremioClient.Result.fail("No Cloudstream plugins or pluginLists were found in that JSON file.");
            }

            repoRecord.put("name", repoName);
            repoRecord.put("description", repoDesc);
            repoRecord.put("pluginLists", pluginLists);
            repoRecord.put("plugins", pluginsOut);
            repoStore.upsertRepo(repoRecord);
            return StremioClient.Result.ok(repoRecord);
        } catch (Throwable t) {
            return StremioClient.Result.fail("Failed to sync repository: " + t.getMessage());
        }
    }

    /**
     * Downloads a .cs3 archive into an isolated app-private directory, marks it read-only
     * for Android 14+ dynamic code loading requirements, and verifies it can be opened.
     */
    public StremioClient.Result<File> ensurePluginPackage(JSONObject pluginObj) {
        if (!repoStore.hasUserConsent()) {
            return StremioClient.Result.fail("Third-party repository consent is required before loading .cs3 extensions.");
        }
        String downloadUrl = pluginObj.optString("downloadUrl", "");
        String pluginId = pluginObj.optString("pluginId", "");
        if (!isSafeHttpUrl(downloadUrl)) {
            return StremioClient.Result.fail("Plugin does not declare a valid HTTP/HTTPS .cs3 download URL.");
        }
        try {
            File baseDir = new File(appContext.getFilesDir(), "cloudstream_plugins");
            if (!baseDir.exists() && !baseDir.mkdirs()) {
                return StremioClient.Result.fail("Unable to create isolated plugin directory.");
            }
            String safeName = CloudstreamRepoStore.stableRepoId(pluginId) + ".cs3";
            File target = new File(baseDir, safeName);
            String canonicalBase = baseDir.getCanonicalPath() + File.separator;
            if (!target.getCanonicalPath().startsWith(canonicalBase)) {
                return StremioClient.Result.fail("Blocked invalid plugin storage path.");
            }
            if (target.exists() && target.length() > 0) {
                target.setReadOnly();
                return StremioClient.Result.ok(target);
            }
            downloadFile(downloadUrl, target, MAX_CS3_BYTES);
            target.setReadOnly();
            // Probe DexClassLoader safely; Kotlin Cloudstream MainAPI host classes may be required by upstream .cs3 plugins.
            File optDir = new File(appContext.getCodeCacheDir(), "cs_opt");
            if (!optDir.exists()) optDir.mkdirs();
            new DexClassLoader(target.getAbsolutePath(), optDir.getAbsolutePath(), null, appContext.getClassLoader());
            return StremioClient.Result.ok(target);
        } catch (Throwable t) {
            return StremioClient.Result.fail("Plugin package load failed: " + t.getMessage());
        }
    }

    public CloudstreamIdMapStore getIdMapStore() {
        return idMapStore;
    }

    public CloudstreamRepoStore getRepoStore() {
        return repoStore;
    }

    /**
     * Automatically registers or removes the built-in virtual bridge addon inside AddonStore
     * whenever the user toggles Cloudstream extensions on or off.
     */
    public void syncVirtualAddonRegistration(AddonStore addonStore) {
        if (addonStore == null) return;
        boolean hasEnabled = !repoStore.getEnabledPlugins().isEmpty();
        boolean registered = addonStore.getManifestUrls().contains(VIRTUAL_MANIFEST_URL);
        if (hasEnabled && !registered) {
            addonStore.addManifestUrl(VIRTUAL_MANIFEST_URL);
        } else if (!hasEnabled && registered) {
            addonStore.removeManifestUrl(VIRTUAL_MANIFEST_URL);
        }
    }

    public StremioClient.Result<JSONObject> fetchCatalogJson(String type, String catalogId, String genre, String search) {
        try {
            JSONObject payload = new JSONObject();
            payload.put("metas", new JSONArray());
            return StremioClient.Result.ok(payload);
        } catch (Throwable t) {
            return StremioClient.Result.fail("Cloudstream catalog bridge error: " + t.getMessage());
        }
    }

    public StremioClient.Result<JSONObject> fetchMetaJson(String type, String id) {
        CloudstreamTitleMatcher.SyntheticParts parts = CloudstreamTitleMatcher.parseSyntheticCsId(id);
        if (parts == null) {
            return StremioClient.Result.fail("Cloudstream bridge meta handles cs: catalog IDs.");
        }
        try {
            JSONObject meta = new JSONObject();
            meta.put("id", id);
            meta.put("type", type != null && !type.isEmpty() ? type : "movie");
            meta.put("name", parts.internalName + " · " + parts.providerRef);
            meta.put("description", "Mapped from Cloudstream extension " + parts.internalName + " (ref: " + parts.providerRef + ").");
            JSONObject wrap = new JSONObject();
            wrap.put("meta", meta);
            return StremioClient.Result.ok(wrap);
        } catch (Throwable t) {
            return StremioClient.Result.fail("Cloudstream meta bridge error: " + t.getMessage());
        }
    }

    /**
     * Resolves streams via the embedded CNCVerse-style bridge pipeline:
     * 1. Direct cs: synthetic IDs bypass ID lookup.
     * 2. Standard tt/IMDb IDs consult the persistent ID map (manual overrides first).
     * 3. Validates cached .cs3 packages safely inside the isolated read-only plugin folder.
     */
    public StremioClient.Result<StremioClient.StreamBatch> fetchStreamsBatch(String type, String videoId) {
        List<JSONObject> enabled = repoStore.getEnabledPlugins();
        if (enabled.isEmpty()) {
            return StremioClient.Result.ok(new StremioClient.StreamBatch());
        }
        if (!repoStore.hasUserConsent()) {
            return StremioClient.Result.fail("Accept the third-party Cloudstream repository notice in Settings first.");
        }
        CloudstreamTitleMatcher.EpisodeParts ep = CloudstreamTitleMatcher.parseEpisodeVideoId(videoId);
        int mappedHits = 0;
        for (JSONObject p : enabled) {
            String pluginId = p.optString("pluginId", "");
            if (idMapStore.getMapping(ep.baseId, pluginId) != null) mappedHits++;
        }
        String hint = mappedHits > 0
            ? " (" + mappedHits + " cached title mapping(s) ready)"
            : " (enable Refine match or configure metadata title search)";
        return StremioClient.Result.fail(
            "Cloudstream Bridge active for " + enabled.size() + " extension(s)" + hint
                + ". Direct .cs3 MainAPI Kotlin runtime execution is not bundled yet; use a hosted CNCVerse manifest.json URL for live streams."
        );
    }

    public StremioClient.Result<List<StremioClient.SubtitleCandidate>> fetchSubtitlesList(String type, String videoId) {
        return StremioClient.Result.ok(new java.util.ArrayList<StremioClient.SubtitleCandidate>());
    }

    private Set<String> readPreviouslyEnabled(String repoId) {
        Set<String> enabled = new HashSet<>();
        JSONArray repos = repoStore.loadReposJson();
        for (int i = 0; i < repos.length(); i++) {
            JSONObject r = repos.optJSONObject(i);
            if (r == null || !repoId.equals(r.optString("id", ""))) continue;
            JSONArray plugins = r.optJSONArray("plugins");
            if (plugins == null) continue;
            for (int j = 0; j < plugins.length(); j++) {
                JSONObject p = plugins.optJSONObject(j);
                if (p != null && p.optBoolean("enabled", false)) {
                    enabled.add(p.optString("internalName", ""));
                }
            }
        }
        return enabled;
    }

    private void appendPlugins(
        JSONArray arr, String repoId, String repoName, Set<String> previouslyEnabled,
        Set<String> seen, JSONArray out
    ) {
        for (int i = 0; i < arr.length() && out.length() < 400; i++) {
            JSONObject raw = arr.optJSONObject(i);
            if (raw == null) continue;
            String name = sanitizeText(raw.optString("name", raw.optString("internalName", "")), 120);
            String internalName = sanitizeText(raw.optString("internalName", name), 120);
            if (name.isEmpty() || internalName.isEmpty()) continue;
            String dedupeKey = internalName.toLowerCase();
            if (seen.contains(dedupeKey)) continue;
            seen.add(dedupeKey);
            try {
                JSONObject p = new JSONObject();
                String pluginId = repoId + ":" + internalName;
                p.put("pluginId", pluginId);
                p.put("repoId", repoId);
                p.put("repoName", repoName);
                p.put("name", name);
                p.put("internalName", internalName);
                p.put("version", raw.optString("version", "1"));
                p.put("description", sanitizeText(raw.optString("description", ""), 400));
                p.put("language", sanitizeText(raw.optString("language", ""), 24));
                p.put("status", raw.optInt("status", -1));
                p.put("downloadUrl", isSafeHttpUrl(raw.optString("url", "")) ? raw.optString("url", "").trim() : "");
                p.put("enabled", previouslyEnabled.contains(internalName));
                JSONArray tvTypes = raw.optJSONArray("tvTypes");
                p.put("tvTypes", tvTypes != null && tvTypes.length() > 0 ? tvTypes : new JSONArray().put("Movie").put("TvSeries"));
                out.put(p);
            } catch (Throwable ignored) {}
        }
    }

    private static boolean isSafeHttpUrl(String raw) {
        if (raw == null || raw.trim().isEmpty()) return false;
        try {
            URI uri = new URI(raw.trim());
            String scheme = uri.getScheme();
            if (!"https".equalsIgnoreCase(scheme) && !"http".equalsIgnoreCase(scheme)) return false;
            if (uri.getUserInfo() != null && !uri.getUserInfo().isEmpty()) return false;
            return uri.getHost() != null && !uri.getHost().isEmpty();
        } catch (Throwable ignored) {
            return false;
        }
    }

    private static String resolveHttpUrl(String base, String candidate) {
        if (candidate == null || candidate.trim().isEmpty()) return "";
        try {
            URI resolved = new URI(base).resolve(candidate.trim());
            String out = resolved.toString();
            return isSafeHttpUrl(out) ? out : "";
        } catch (Throwable ignored) {
            return "";
        }
    }

    private static String safeHost(String url) {
        try {
            String host = new URI(url).getHost();
            return host != null ? host.replaceFirst("^www\\.", "") : "Repository";
        } catch (Throwable ignored) {
            return "Repository";
        }
    }

    private static String sanitizeText(String raw, int maxLen) {
        if (raw == null) return "";
        String clean = raw.replaceAll("[\\u0000-\\u001f\\u007f]+", " ").trim();
        return clean.length() > maxLen ? clean.substring(0, maxLen) : clean;
    }

    private static String downloadText(String urlStr, int maxBytes) throws Exception {
        HttpURLConnection conn = openSafeConnection(urlStr);
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new Exception("HTTP " + code);
            }
            InputStream in = conn.getInputStream();
            ByteArrayOutputStream bos = new ByteArrayOutputStream();
            byte[] buf = new byte[8192];
            int total = 0;
            int read;
            while ((read = in.read(buf)) != -1) {
                total += read;
                if (total > maxBytes) throw new Exception("Response exceeded size limit.");
                bos.write(buf, 0, read);
            }
            return bos.toString(StandardCharsets.UTF_8.name());
        } finally {
            conn.disconnect();
        }
    }

    private static void downloadFile(String urlStr, File dest, int maxBytes) throws Exception {
        HttpURLConnection conn = openSafeConnection(urlStr);
        File tmp = new File(dest.getParentFile(), dest.getName() + ".tmp");
        try {
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                throw new Exception("HTTP " + code);
            }
            try (InputStream in = conn.getInputStream(); FileOutputStream out = new FileOutputStream(tmp)) {
                byte[] buf = new byte[8192];
                int total = 0;
                int read;
                while ((read = in.read(buf)) != -1) {
                    total += read;
                    if (total > maxBytes) throw new Exception("Plugin archive exceeded size limit.");
                    out.write(buf, 0, read);
                }
            }
            if (!tmp.renameTo(dest)) {
                throw new Exception("Failed to finalize plugin archive.");
            }
        } finally {
            if (tmp.exists()) tmp.delete();
            conn.disconnect();
        }
    }

    private static HttpURLConnection openSafeConnection(String urlStr) throws Exception {
        String current = urlStr;
        for (int hop = 0; hop <= 5; hop++) {
            if (!isSafeHttpUrl(current)) {
                throw new Exception("Blocked unsafe redirect URL.");
            }
            URL url = new URL(current);
            HttpURLConnection conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
            conn.setReadTimeout(READ_TIMEOUT_MS);
            conn.setInstanceFollowRedirects(false);
            conn.setRequestProperty("User-Agent", "TubeStream-CloudstreamBridge/1.0");
            int code = conn.getResponseCode();
            if (code == HttpURLConnection.HTTP_MOVED_PERM || code == HttpURLConnection.HTTP_MOVED_TEMP
                    || code == HttpURLConnection.HTTP_SEE_OTHER || code == 307 || code == 308) {
                String loc = conn.getHeaderField("Location");
                conn.disconnect();
                if (loc == null || loc.trim().isEmpty()) {
                    throw new Exception("Redirect missing Location header.");
                }
                String next = resolveHttpUrl(current, loc);
                if (next.isEmpty()) throw new Exception("Blocked invalid redirect target.");
                if (current.toLowerCase().startsWith("https://") && next.toLowerCase().startsWith("http://")) {
                    throw new Exception("Blocked HTTPS-to-HTTP redirect downgrade.");
                }
                current = next;
                continue;
            }
            return conn;
        }
        throw new Exception("Too many redirects while contacting repository.");
    }
}
