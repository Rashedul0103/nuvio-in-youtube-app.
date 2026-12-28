package app.tubestream.extension.stremio;

import android.util.Base64;

import java.net.URLDecoder;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.text.Normalizer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.HashSet;
import java.util.List;
import java.util.Locale;
import java.util.Set;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Pure-Java CNCVerse-style title normalization, search query builder,
 * match scorer, and synthetic cs: ID encoder/decoder.
 */
public final class CloudstreamTitleMatcher {
    public static final String SYNTHETIC_PREFIX = "cs:";

    private static final Pattern DIACRITICS = Pattern.compile("\\p{InCombiningDiacriticalMarks}+");
    private static final Pattern EDITION_TAGS = Pattern.compile(
        "\\b(extended|unrated|director'?s?\\s*cut|remastered|imax|uhd|4k|hdr|1080p|720p)\\b",
        Pattern.CASE_INSENSITIVE
    );
    private static final Pattern PUNCT = Pattern.compile("[:\\-–—_./\\\\|()\\[\\]{}'\"`!?,;]+");
    private static final Pattern SPACES = Pattern.compile("\\s+");
    private static final Pattern YEAR_PATTERN = Pattern.compile("\\d{4}");

    private CloudstreamTitleMatcher() {}

    public static final class EpisodeParts {
        public final String baseId;
        public final int season;
        public final int episode;
        public final boolean hasEpisode;

        public EpisodeParts(String baseId, int season, int episode, boolean hasEpisode) {
            this.baseId = baseId;
            this.season = season;
            this.episode = episode;
            this.hasEpisode = hasEpisode;
        }
    }

    public static final class SyntheticParts {
        public final String repoId;
        public final String internalName;
        public final String pluginId;
        public final String providerRef;

        public SyntheticParts(String repoId, String internalName, String providerRef) {
            this.repoId = repoId;
            this.internalName = internalName;
            this.pluginId = repoId + ":" + internalName;
            this.providerRef = providerRef;
        }
    }

    public static final class MatchResult {
        public final int score;
        public final String reason;

        public MatchResult(int score, String reason) {
            this.score = score;
            this.reason = reason;
        }
    }

    public static boolean isSyntheticCsId(String id) {
        return id != null && id.startsWith(SYNTHETIC_PREFIX);
    }

    public static String buildSyntheticCsId(String repoId, String internalName, String providerRef) {
        try {
            String safeRepo = URLEncoder.encode(repoId, "UTF-8");
            String safePlugin = URLEncoder.encode(internalName, "UTF-8");
            String encodedRef = Base64.encodeToString(
                providerRef.getBytes(StandardCharsets.UTF_8),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING
            );
            return SYNTHETIC_PREFIX + safeRepo + ":" + safePlugin + ":" + encodedRef;
        } catch (Throwable ignored) {
            return "";
        }
    }

    public static SyntheticParts parseSyntheticCsId(String id) {
        if (!isSyntheticCsId(id)) return null;
        try {
            String rest = id.substring(SYNTHETIC_PREFIX.length());
            int first = rest.indexOf(':');
            if (first <= 0) return null;
            int second = rest.indexOf(':', first + 1);
            if (second <= first + 1 || second >= rest.length() - 1) return null;
            String repoId = URLDecoder.decode(rest.substring(0, first), "UTF-8");
            String internalName = URLDecoder.decode(rest.substring(first + 1, second), "UTF-8");
            byte[] decoded = Base64.decode(
                rest.substring(second + 1),
                Base64.URL_SAFE | Base64.NO_WRAP | Base64.NO_PADDING
            );
            String providerRef = new String(decoded, StandardCharsets.UTF_8);
            if (repoId.isEmpty() || internalName.isEmpty() || providerRef.isEmpty()) return null;
            return new SyntheticParts(repoId, internalName, providerRef);
        } catch (Throwable ignored) {
            return null;
        }
    }

    public static EpisodeParts parseEpisodeVideoId(String videoId) {
        if (videoId == null) return new EpisodeParts("", 0, 0, false);
        String[] parts = videoId.split(":");
        if (parts.length >= 3 && parts[0].startsWith("tt")) {
            try {
                int s = Integer.parseInt(parts[1]);
                int e = Integer.parseInt(parts[2]);
                if (s >= 0 && e >= 0) return new EpisodeParts(parts[0], s, e, true);
            } catch (NumberFormatException ignored) {}
        }
        return new EpisodeParts(videoId, 0, 0, false);
    }

    public static String extractYear(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        Matcher m = YEAR_PATTERN.matcher(raw);
        return m.find() ? m.group() : "";
    }

    public static String normalizeTitle(String raw) {
        if (raw == null || raw.isEmpty()) return "";
        String decomposed = Normalizer.normalize(raw, Normalizer.Form.NFKD);
        String ascii = DIACRITICS.matcher(decomposed).replaceAll("");
        ascii = ascii.replace("&", " and ");
        ascii = EDITION_TAGS.matcher(ascii).replaceAll(" ");
        ascii = PUNCT.matcher(ascii).replaceAll(" ");
        ascii = SPACES.matcher(ascii).replaceAll(" ").trim();
        return ascii.toLowerCase(Locale.US);
    }

    public static List<String> buildSearchQueries(String title, String year, String type, int season, int episode, boolean hasEp) {
        List<String> out = new ArrayList<>();
        String clean = title != null ? title.trim() : "";
        String norm = normalizeTitle(clean);
        addUnique(out, clean);
        if (!norm.equals(clean.toLowerCase(Locale.US))) addUnique(out, norm);
        if (year != null && !year.isEmpty() && !clean.isEmpty()) {
            addUnique(out, clean + " " + year);
        }
        if ("series".equalsIgnoreCase(type) && hasEp && !clean.isEmpty()) {
            addUnique(out, String.format(Locale.US, "%s S%02dE%02d", clean, season, episode));
        }
        return out;
    }

    private static void addUnique(List<String> list, String value) {
        if (value == null) return;
        String trimmed = value.trim();
        if (!trimmed.isEmpty() && !list.contains(trimmed)) list.add(trimmed);
    }

    public static MatchResult scoreMatch(
        String targetTitle, String targetYear, String targetType,
        String candidateTitle, String candidateYear, String candidateType
    ) {
        String normTarget = normalizeTitle(targetTitle);
        String normCand = normalizeTitle(candidateTitle);
        if (normTarget.isEmpty() || normCand.isEmpty()) {
            return new MatchResult(0, "Empty title");
        }

        int score = 0;
        List<String> reasons = new ArrayList<>();

        if (normTarget.equals(normCand)) {
            score += 70;
            reasons.add("Exact title");
        } else {
            double f1 = tokenF1(normTarget, normCand);
            score += (int) Math.round(f1 * 62.0);
            if (normCand.contains(normTarget) || normTarget.contains(normCand)) {
                score = Math.max(score, 52);
                reasons.add("Substring match");
            } else if (f1 >= 0.6) {
                reasons.add("Close title match");
            } else if (f1 > 0.0) {
                reasons.add("Partial title");
            }
        }

        if (targetYear != null && !targetYear.isEmpty() && candidateYear != null && !candidateYear.isEmpty()) {
            try {
                int ty = Integer.parseInt(targetYear);
                int cy = Integer.parseInt(candidateYear);
                if (ty == cy) {
                    score += 20;
                    reasons.add("Exact year");
                } else if (Math.abs(ty - cy) == 1) {
                    score += 10;
                    reasons.add("Year ±1");
                } else {
                    score -= 10;
                    reasons.add("Year mismatch");
                }
            } catch (NumberFormatException ignored) {}
        } else {
            score += 5;
        }

        if (canonicalType(targetType).equals(canonicalType(candidateType))) {
            score += 10;
            reasons.add("Type match");
        } else {
            score -= 8;
        }

        int clamped = Math.max(0, Math.min(100, score));
        String reason = reasons.isEmpty() ? "Text similarity" : join(reasons, " · ");
        return new MatchResult(clamped, reason);
    }

    private static double tokenF1(String a, String b) {
        String[] ta = a.split(" ");
        String[] tb = b.split(" ");
        if (ta.length == 0 || tb.length == 0) return 0.0;
        Set<String> setB = new HashSet<>(Arrays.asList(tb));
        int hits = 0;
        for (String t : ta) {
            if (!t.isEmpty() && setB.contains(t)) hits++;
        }
        if (hits == 0) return 0.0;
        double precision = (double) hits / tb.length;
        double recall = (double) hits / ta.length;
        return (2.0 * precision * recall) / (precision + recall);
    }

    private static String canonicalType(String raw) {
        if (raw == null) return "";
        String low = raw.toLowerCase(Locale.US);
        if (low.contains("series") || low.contains("tvseries") || low.contains("anime") || low.contains("show")) {
            return "series";
        }
        if (low.contains("movie") || low.contains("film") || low.contains("doc")) {
            return "movie";
        }
        if (low.contains("live") || low.contains("iptv") || "tv".equals(low)) {
            return "live";
        }
        return low;
    }

    private static String join(List<String> parts, String sep) {
        StringBuilder sb = new StringBuilder();
        for (int i = 0; i < parts.size(); i++) {
            if (i > 0) sb.append(sep);
            sb.append(parts.get(i));
        }
        return sb.toString();
    }
}
