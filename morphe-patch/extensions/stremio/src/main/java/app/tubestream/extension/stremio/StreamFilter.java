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
}
