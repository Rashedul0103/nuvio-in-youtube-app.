package app.tubestream.extension.stremio;

import android.content.Context;
import android.content.SharedPreferences;

import java.util.HashSet;
import java.util.Locale;
import java.util.Set;

/** The saved filters for the source list on the details page. An empty choice means no limit. */
final class StreamFilter {
    static final String UNKNOWN = "unknown";
    private static final java.util.regex.Pattern CAM = java.util.regex.Pattern.compile(
        "(?i)(?<![a-z])(?:cam|hdcam|camrip|hdts|telesync|predvd)(?![a-z])");

    private final SharedPreferences prefs;
    Set<String> qualities;
    Set<String> languages;
    int maxSizeGb;
    boolean hideCam;
    boolean hideHdr;
    boolean hideHevc;
    boolean hideAv1;

    StreamFilter(Context context) {
        prefs = context.getSharedPreferences("tubestream_stream_filters", Context.MODE_PRIVATE);
        qualities = new HashSet<>(prefs.getStringSet("qualities", new HashSet<>()));
        languages = new HashSet<>(prefs.getStringSet("languages", new HashSet<>()));
        maxSizeGb = prefs.getInt("max_gb", 0);
        hideCam = prefs.getBoolean("hide_cam", false);
        hideHdr = prefs.getBoolean("hide_hdr", false);
        hideHevc = prefs.getBoolean("hide_hevc", false);
        hideAv1 = prefs.getBoolean("hide_av1", false);
    }

    void save() {
        prefs.edit()
            .putStringSet("qualities", new HashSet<>(qualities))
            .putStringSet("languages", new HashSet<>(languages))
            .putInt("max_gb", maxSizeGb)
            .putBoolean("hide_cam", hideCam)
            .putBoolean("hide_hdr", hideHdr)
            .putBoolean("hide_hevc", hideHevc)
            .putBoolean("hide_av1", hideAv1)
            .apply();
    }

    void reset() {
        qualities.clear();
        languages.clear();
        maxSizeGb = 0;
        hideCam = hideHdr = hideHevc = hideAv1 = false;
        save();
    }

    int activeCount() {
        int count = 0;
        if (!qualities.isEmpty()) count++;
        if (!languages.isEmpty()) count++;
        if (maxSizeGb > 0) count++;
        if (hideCam) count++;
        if (hideHdr) count++;
        if (hideHevc) count++;
        if (hideAv1) count++;
        return count;
    }

    static String qualityOf(StremioClient.StreamCandidate sc) {
        String key = InstantPlayRules.qualityKey(sc.quality);
        return "auto".equals(key) ? UNKNOWN : key;
    }

    static Set<String> languagesOf(StremioClient.StreamCandidate sc) {
        Set<String> out = new HashSet<>();
        for (String code : sc.languages.split(",")) {
            if (!code.trim().isEmpty()) out.add(code.trim().toLowerCase(Locale.US));
        }
        if (out.isEmpty()) out.add(UNKNOWN);
        return out;
    }

    boolean accepts(StremioClient.StreamCandidate sc) {
        if (!qualities.isEmpty() && !qualities.contains(qualityOf(sc))) return false;
        if (!languages.isEmpty() && java.util.Collections.disjoint(languages, languagesOf(sc))) return false;
        // A source that states no size is kept: hiding it would drop most extension results
        if (maxSizeGb > 0 && sc.sizeBytes > maxSizeGb * 1024L * 1024L * 1024L) return false;
        if (hideCam && CAM.matcher(sc.title).find()) return false;
        if (hideHdr && (sc.tags.contains("HDR") || sc.tags.contains("DV"))) return false;
        if (hideHevc && sc.tags.contains("HEVC")) return false;
        return !(hideAv1 && sc.tags.contains("AV1"));
    }

    static final class Badge {
        final String label;
        final String tone; // "gold" | "cyan" | "emerald" | "red" | "neutral"
        Badge(String label, String tone) {
            this.label = label;
            this.tone = tone;
        }
    }

    private static final java.util.regex.Pattern CACHED_HINT = java.util.regex.Pattern.compile(
        "(?i)(?:\\[RD\\+\\]|\\[TB\\+\\]|\\[AD\\+\\]|\\[PM\\+\\]|\\[DL\\+\\]|⚡|instant|cached|\\bdirect\\b)");
    private static final java.util.regex.Pattern ATMOS_HINT = java.util.regex.Pattern.compile("(?i)(?:atmos|truehd)");
    private static final java.util.regex.Pattern DD_HINT = java.util.regex.Pattern.compile("(?i)(?:ddp|dd\\+|eac3|dts|5\\.1|7\\.1)");

    static boolean isTorrentStream(StremioClient.StreamCandidate sc) {
        return sc != null && sc.url != null && sc.url.startsWith("torrent://stream/");
    }

    static boolean isCachedOrInstant(StremioClient.StreamCandidate sc) {
        if (sc == null || isTorrentStream(sc)) return false;
        String blob = (sc.title != null ? sc.title : "") + " " + (sc.addonName != null ? sc.addonName : "");
        return CACHED_HINT.matcher(blob).find() || (sc.tags != null && sc.tags.contains("CACHED"));
    }

    static int qualityRank(StremioClient.StreamCandidate sc) {
        String key = qualityOf(sc);
        switch (key) {
            case "4k": return 4;
            case "1080p": return 3;
            case "720p": return 2;
            case "480p": return 1;
            default: return 0;
        }
    }

    static java.util.List<Badge> badgesOf(StremioClient.StreamCandidate sc) {
        java.util.List<Badge> out = new java.util.ArrayList<>();
        if (sc == null) return out;
        String q = InstantPlayRules.qualityKey(sc.quality);
        if ("4k".equals(q)) out.add(new Badge("4K", "gold"));
        else if ("1080p".equals(q)) out.add(new Badge("1080p", "neutral"));
        else if ("720p".equals(q)) out.add(new Badge("720p", "neutral"));
        else if ("480p".equals(q)) out.add(new Badge("480p", "neutral"));

        if (isTorrentStream(sc)) out.add(new Badge("P2P", "cyan"));
        else if (isCachedOrInstant(sc)) out.add(new Badge("INSTANT", "emerald"));

        String tags = sc.tags != null ? sc.tags : "";
        String blob = (sc.title != null ? sc.title : "") + " " + tags;
        if (tags.contains("DV")) out.add(new Badge("DV", "gold"));
        else if (tags.contains("HDR")) out.add(new Badge("HDR", "cyan"));

        if (ATMOS_HINT.matcher(blob).find()) out.add(new Badge("ATMOS", "red"));
        else if (DD_HINT.matcher(blob).find()) out.add(new Badge("5.1", "neutral"));

        if (tags.contains("AV1")) out.add(new Badge("AV1", "cyan"));
        else if (tags.contains("HEVC")) out.add(new Badge("HEVC", "neutral"));

        if (sc.sizeBytes > 0L) {
            double gb = sc.sizeBytes / (1024.0 * 1024.0 * 1024.0);
            String sz = gb >= 1.0
                ? String.format(Locale.US, "%.1f GB", gb)
                : String.format(Locale.US, "%d MB", Math.max(1L, Math.round(sc.sizeBytes / (1024.0 * 1024.0))));
            out.add(new Badge(sz, "neutral"));
        }

        if (sc.languages != null && !sc.languages.trim().isEmpty()) {
            String first = sc.languages.split(",")[0].trim().toUpperCase(Locale.US);
            if (!first.isEmpty() && first.length() <= 4) out.add(new Badge(first, "neutral"));
        }
        return out;
    }

    static java.util.List<StremioClient.StreamCandidate> sort(java.util.List<StremioClient.StreamCandidate> list, String sortMode) {
        java.util.List<StremioClient.StreamCandidate> out = new java.util.ArrayList<>();
        if (list != null) {
            for (StremioClient.StreamCandidate sc : list) {
                if (sc != null) out.add(sc);
            }
        }
        final String mode = sortMode != null ? sortMode.toLowerCase(Locale.US) : "recommended";
        if ("priority".equals(mode)) {
            java.util.Collections.sort(out, (a, b) -> {
                int c = Integer.compare(a.priority, b.priority);
                if (c != 0) return c;
                int q = Integer.compare(qualityRank(b), qualityRank(a));
                return q != 0 ? q : Long.compare(b.sizeBytes, a.sizeBytes);
            });
        } else if ("recommended".equals(mode)) {
            java.util.Collections.sort(out, (a, b) -> {
                int c = Boolean.compare(isCachedOrInstant(b), isCachedOrInstant(a));
                if (c != 0) return c;
                int q = Integer.compare(qualityRank(b), qualityRank(a));
                if (q != 0) return q;
                int hdr = Boolean.compare(
                    (b.tags != null && (b.tags.contains("DV") || b.tags.contains("HDR"))),
                    (a.tags != null && (a.tags.contains("DV") || a.tags.contains("HDR")))
                );
                if (hdr != 0) return hdr;
                return Long.compare(b.sizeBytes, a.sizeBytes);
            });
        } else if ("quality".equals(mode)) {
            java.util.Collections.sort(out, (a, b) -> {
                int q = Integer.compare(qualityRank(b), qualityRank(a));
                if (q != 0) return q;
                int hdr = Boolean.compare(
                    (b.tags != null && (b.tags.contains("DV") || b.tags.contains("HDR"))),
                    (a.tags != null && (a.tags.contains("DV") || a.tags.contains("HDR")))
                );
                if (hdr != 0) return hdr;
                return Long.compare(b.sizeBytes, a.sizeBytes);
            });
        } else if ("smallest".equals(mode) || "size".equals(mode)) {
            java.util.Collections.sort(out, (a, b) -> {
                long as = a.sizeBytes > 0L ? a.sizeBytes : Long.MAX_VALUE;
                long bs = b.sizeBytes > 0L ? b.sizeBytes : Long.MAX_VALUE;
                int c = Long.compare(as, bs);
                return c != 0 ? c : Integer.compare(qualityRank(b), qualityRank(a));
            });
        } else if ("largest".equals(mode)) {
            java.util.Collections.sort(out, (a, b) -> {
                int c = Long.compare(b.sizeBytes, a.sizeBytes);
                return c != 0 ? c : Integer.compare(qualityRank(b), qualityRank(a));
            });
        } else if ("cached".equals(mode)) {
            java.util.Collections.sort(out, (a, b) -> {
                int c = Boolean.compare(isCachedOrInstant(b), isCachedOrInstant(a));
                if (c != 0) return c;
                int q = Integer.compare(qualityRank(b), qualityRank(a));
                return q != 0 ? q : Long.compare(b.sizeBytes, a.sizeBytes);
            });
        }
        // HTTP-first invariant: direct HTTP/Debrid & Telegram links always rank ahead of raw P2P torrents.
        java.util.Collections.sort(out, (a, b) -> Boolean.compare(isTorrentStream(a), isTorrentStream(b)));
        return out;
    }
}
