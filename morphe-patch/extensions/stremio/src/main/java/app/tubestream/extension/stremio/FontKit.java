package app.tubestream.extension.stremio;

import android.app.Activity;
import android.content.Context;
import android.content.ContextWrapper;
import android.content.res.Configuration;
import android.graphics.Typeface;
import android.os.Build;
import android.view.View;
import android.view.ViewGroup;
import android.widget.TextView;

import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.OutputStream;
import java.io.RandomAccessFile;
import java.net.HttpURLConnection;
import java.net.URL;
import java.util.concurrent.ConcurrentHashMap;
import java.util.Map;
import java.util.WeakHashMap;

/**
 * The app's own font choice: family, size and thickness. Screens are built in code, so the
 * typeface is put on text views after they are laid out; size goes through the font scale.
 */
final class FontKit {
    static final int DEFAULT_WEIGHT = 400;
    static final String CUSTOM_FILE = "custom.font";
    private static final long MAX_FONT_BYTES = 10L * 1024 * 1024;
    private static final int[] WEIGHTS = {300, 400, 500, 600, 700};
    private static final String[] WEIGHT_NAMES = {"Light", "Regular", "Medium", "SemiBold", "Bold"};

    private static String family = "system";
    private static String systemName = "";
    private static int scale = 100;
    private static int weight = DEFAULT_WEIGHT;
    private static File dir;
    private static final Map<String, Typeface> CACHE = new ConcurrentHashMap<>();
    /** What each view had before, and what was put on it. */
    private static final WeakHashMap<TextView, Typeface[]> STYLED = new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> KEPT = new WeakHashMap<>();
    private static final WeakHashMap<View, Boolean> WATCHED = new WeakHashMap<>();

    private FontKit() {}

    static void load(Context context) {
        LibraryStore store = LibraryStore.getInstance(context);
        family = store.getFontFamily();
        systemName = store.getFontName();
        scale = store.getFontScale();
        weight = store.getFontWeight();
        dir = fontDir(context);
        CACHE.clear();
    }

    /** The base context for an activity, with the chosen text size on top of the phone's own. */
    static Context wrap(Context base) {
        try {
            load(base);
            if (scale == 100) return base;
            Configuration config = new Configuration();
            config.fontScale = base.getResources().getConfiguration().fontScale * scale / 100f;
            return base.createConfigurationContext(config);
        } catch (Throwable t) {
            return base;
        }
    }

    static float sizeFactor() {
        return scale / 100f;
    }

    private static File fontDir(Context context) {
        File out = new File(context.getFilesDir(), "fonts");
        if (!out.exists()) out.mkdirs();
        return out;
    }

    /** Leaves this view's typeface alone, for font samples and subtitles. */
    static void keep(View view) {
        KEPT.put(view, Boolean.TRUE);
    }

    private static boolean isDefault() {
        return "system".equals(family) && weight == DEFAULT_WEIGHT;
    }

    /** Applies the font under this root now and after every later layout. */
    static void watch(View root) {
        if (root == null || isDefault() || WATCHED.containsKey(root)) return;
        WATCHED.put(root, Boolean.TRUE);
        root.getViewTreeObserver().addOnGlobalLayoutListener(() -> apply(root));
        apply(root);
    }

    /** Dialogs and menus have windows of their own; find the ones this activity opened. */
    static void watchDialogs(Activity activity) {
        if (isDefault() || Build.VERSION.SDK_INT < 29) return;
        try {
            for (View root : android.view.inspector.WindowInspector.getGlobalWindowViews()) {
                // A window's root has the window's context; its content has the dialog's
                Context c = root instanceof ViewGroup && ((ViewGroup) root).getChildCount() > 0
                    ? ((ViewGroup) root).getChildAt(0).getContext() : root.getContext();
                while (c instanceof ContextWrapper && !(c instanceof Activity)) {
                    c = ((ContextWrapper) c).getBaseContext();
                }
                if (c == activity) watch(root);
            }
        } catch (Throwable ignored) {}
    }

    private static void apply(View view) {
        if (KEPT.containsKey(view)) return;
        if (view instanceof TextView) {
            style((TextView) view);
        } else if (view instanceof ViewGroup) {
            ViewGroup group = (ViewGroup) view;
            for (int i = 0; i < group.getChildCount(); i++) apply(group.getChildAt(i));
        }
    }

    private static void style(TextView view) {
        Typeface current = view.getTypeface();
        Typeface[] known = STYLED.get(view);
        if (known != null && known[1] == current) return;
        if (current == Typeface.MONOSPACE) return;
        boolean bold = current != null && current.isBold();
        boolean italic = current != null && current.isItalic();
        int wanted = bold ? Math.min(900, weight + 300) : weight;
        Typeface next = typeface(family, wanted, italic, current);
        if (next == null) return;
        STYLED.put(view, new Typeface[]{current, next});
        if (next != current) view.setTypeface(next);
    }

    /** The chosen family at this thickness; original is kept when only the thickness changes. */
    static Typeface typeface(String name, int wanted, boolean italic, Typeface original) {
        String key = name + "|" + wanted + "|" + italic + "|" + ("system".equals(name) ? System.identityHashCode(original) : 0);
        Typeface cached = CACHE.get(key);
        if (cached != null) return cached;
        Typeface base = null;
        File file = null;
        try {
            if ("serif".equals(name)) {
                base = Typeface.SERIF;
            } else if ("geometric".equals(name) || "rounded".equals(name)) {
                File exact = downloadedFile(name, nearestWeight(wanted));
                if (exact.exists()) {
                    Typeface tf = Typeface.createFromFile(exact);
                    if (italic) tf = Typeface.create(tf, Typeface.ITALIC);
                    CACHE.put(key, tf);
                    return tf;
                }
            } else if ("netflix".equals(name)) {
                file = nearestNetflix(wanted);
            } else if ("custom".equals(name)) {
                if (systemName.startsWith("system:")) base = Typeface.create(systemName.substring(7), Typeface.NORMAL);
                else file = new File(dir, CUSTOM_FILE);
            }
            if (file != null && file.exists() && Build.VERSION.SDK_INT >= 26) {
                if (isVariable(file)) {
                    Typeface tf = new Typeface.Builder(file)
                        .setFontVariationSettings("'wght' " + wanted).setWeight(wanted).build();
                    if (tf != null) {
                        CACHE.put(key, tf);
                        return tf;
                    }
                }
                base = new Typeface.Builder(file).build();
            }
        } catch (Throwable ignored) {}
        if (base == null) base = original != null ? original : Typeface.DEFAULT;
        // With a file per thickness the file is the thickness; bold is only imitated when
        // no heavy enough file was picked
        if ("netflix".equals(name) && file != null && file.exists()) {
            int style = (wanted >= 600 && fileWeight(file) < 600 ? Typeface.BOLD : 0)
                | (italic ? Typeface.ITALIC : 0);
            Typeface exact = style == 0 ? base : Typeface.create(base, style);
            CACHE.put(key, exact);
            return exact;
        }
        Typeface result = Build.VERSION.SDK_INT >= 28
            ? Typeface.create(base, wanted, italic)
            : Typeface.create(base, wanted >= 600 ? Typeface.BOLD : Typeface.NORMAL);
        CACHE.put(key, result);
        return result;
    }

    /** Every Netflix Sans file the user has picked, one per thickness. */
    private static File[] netflixFiles(File folder) {
        File[] found = folder.listFiles((unused, n) -> n.startsWith("netflix") && n.endsWith(".font"));
        return found != null ? found : new File[0];
    }

    /** The picked file closest to this thickness; between two equally close, the heavier. */
    private static File nearestNetflix(int wanted) {
        File best = null;
        int bestGap = Integer.MAX_VALUE;
        int bestWeight = 0;
        for (File candidate : netflixFiles(dir)) {
            int w = fileWeight(candidate);
            int gap = Math.abs(w - wanted);
            if (gap < bestGap || (gap == bestGap && w > bestWeight)) {
                best = candidate;
                bestGap = gap;
                bestWeight = w;
            }
        }
        return best;
    }

    /** The thickness a font file declares for itself, in its "OS/2" table. */
    private static int fileWeight(File file) {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            in.seek(4);
            int tables = in.readUnsignedShort();
            for (int i = 0; i < tables && i < 200; i++) {
                in.seek(12 + 16L * i);
                if (in.readInt() == 0x4F532F32) {
                    in.readInt();
                    in.seek(in.readInt() + 4L);
                    return in.readUnsignedShort();
                }
            }
        } catch (Throwable ignored) {}
        return DEFAULT_WEIGHT;
    }

    static boolean hasNetflix(Context context) {
        return netflixFiles(fontDir(context)).length > 0;
    }

    /** "Light, Medium, Bold" for the picked files. */
    static String netflixSummary(Context context) {
        java.util.TreeSet<Integer> found = new java.util.TreeSet<>();
        for (File file : netflixFiles(fontDir(context))) found.add(fileWeight(file));
        StringBuilder out = new StringBuilder();
        for (int w : found) {
            if (out.length() > 0) out.append(", ");
            out.append(w <= 300 ? "Light" : w <= 400 ? "Regular" : w <= 500 ? "Medium"
                : w <= 600 ? "Semibold" : "Bold");
        }
        return out.toString();
    }

    static void removeNetflix(Context context) {
        for (File file : netflixFiles(fontDir(context))) file.delete();
        CACHE.clear();
    }

    /**
     * Replaces the Netflix files with newly imported ones, each stored under its own thickness.
     * The old files stay if none of the new ones was usable.
     */
    static int installNetflix(Context context, int picked) {
        File folder = fontDir(context);
        java.util.List<File> ready = new java.util.ArrayList<>();
        for (int i = 0; i < picked; i++) {
            File file = new File(folder, "picked-" + i);
            if (file.exists()) ready.add(file);
        }
        if (ready.isEmpty()) return 0;
        removeNetflix(context);
        for (File file : ready) {
            File target = new File(folder, "netflix-" + fileWeight(file) + ".font");
            target.delete();
            file.renameTo(target);
        }
        CACHE.clear();
        return netflixFiles(folder).length;
    }

    private static int nearestWeight(int wanted) {
        return Math.max(300, Math.min(700, Math.round(wanted / 100f) * 100));
    }

    /** A variable font carries an "fvar" table, and can be drawn at any thickness. */
    private static boolean isVariable(File file) {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            in.seek(4);
            int tables = in.readUnsignedShort();
            for (int i = 0; i < tables && i < 200; i++) {
                in.seek(12 + 16L * i);
                if (in.readInt() == 0x66766172) return true;
            }
        } catch (Throwable ignored) {}
        return false;
    }

    static boolean hasFile(Context context, String fileName) {
        return new File(fontDir(context), fileName).exists();
    }

    static void removeFile(Context context, String fileName) {
        new File(fontDir(context), fileName).delete();
        CACHE.clear();
    }

    /** Copies a picked .ttf or .otf into the app. False when it is not a usable font. */
    static boolean importFont(Context context, InputStream source, String fileName) {
        File temp = new File(fontDir(context), fileName + ".tmp");
        try {
            if (!copy(source, temp) || !isFont(temp)) return false;
            if (Build.VERSION.SDK_INT >= 26 && new Typeface.Builder(temp).build() == null) return false;
            File target = new File(fontDir(context), fileName);
            target.delete();
            CACHE.clear();
            return temp.renameTo(target);
        } catch (Throwable t) {
            return false;
        } finally {
            temp.delete();
        }
    }

    private static boolean copy(InputStream source, File target) throws java.io.IOException {
        try (OutputStream out = new FileOutputStream(target)) {
            byte[] buffer = new byte[16384];
            long total = 0;
            int read;
            while ((read = source.read(buffer)) > 0) {
                total += read;
                if (total > MAX_FONT_BYTES) return false;
                out.write(buffer, 0, read);
            }
            return total > 0;
        }
    }

    private static boolean isFont(File file) {
        try (RandomAccessFile in = new RandomAccessFile(file, "r")) {
            int magic = in.readInt();
            // TrueType, OpenType, old Apple TrueType and font collections
            return magic == 0x00010000 || magic == 0x4F54544F || magic == 0x74727565 || magic == 0x74746366;
        } catch (Throwable t) {
            return false;
        }
    }

    private static File downloadedFile(String name, int weightValue) {
        return new File(dir, name + "-" + weightValue + ".ttf");
    }

    static boolean isDownloaded(Context context, String name) {
        for (int w : WEIGHTS) {
            if (!new File(fontDir(context), name + "-" + w + ".ttf").exists()) return false;
        }
        return true;
    }

    /** Fetches Outfit (geometric) or Nunito (rounded), both under the Open Font License. */
    static boolean download(Context context, String name) {
        boolean rounded = "rounded".equals(name);
        String font = rounded ? "Nunito" : "Outfit";
        String pkg = "@expo-google-fonts/" + (rounded ? "nunito@0.4.2" : "outfit@0.4.3");
        String[] hosts = {"https://cdn.jsdelivr.net/npm/", "https://unpkg.com/"};
        for (int i = 0; i < WEIGHTS.length; i++) {
            String path = pkg + "/" + WEIGHTS[i] + WEIGHT_NAMES[i] + "/"
                + font + "_" + WEIGHTS[i] + WEIGHT_NAMES[i] + ".ttf";
            String fileName = name + "-" + WEIGHTS[i] + ".ttf";
            boolean got = false;
            for (int h = 0; h < hosts.length && !got; h++) {
                HttpURLConnection connection = null;
                try {
                    connection = (HttpURLConnection) new URL(hosts[h] + path).openConnection();
                    connection.setConnectTimeout(8000);
                    connection.setReadTimeout(15000);
                    if (connection.getResponseCode() != 200) continue;
                    try (InputStream in = connection.getInputStream()) {
                        got = importFont(context, in, fileName);
                    }
                } catch (Throwable ignored) {
                } finally {
                    if (connection != null) connection.disconnect();
                }
            }
            if (!got) return false;
        }
        return true;
    }
}
