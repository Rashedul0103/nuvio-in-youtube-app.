package app.tubestream.extension.stremio;

import android.graphics.Color;

import java.util.Locale;

/** The "Custom" theme: two user-typed hex codes, with every other shade worked out from them. */
final class CustomColors {
    static final String MODE = "custom";
    static final String DEFAULT_ACCENT = "#7C4DEE";
    static final String DEFAULT_BACKGROUND = "#39394A";

    private CustomColors() {}

    /** "#RRGGBB" for input such as "7c4dff", "#7C4DFF" or "#abc"; null when it is not a colour. */
    static String normalize(String input) {
        if (input == null) return null;
        String hex = input.trim();
        if (hex.startsWith("#")) hex = hex.substring(1);
        if (hex.matches("[0-9a-fA-F]{3}")) {
            hex = "" + hex.charAt(0) + hex.charAt(0) + hex.charAt(1) + hex.charAt(1)
                + hex.charAt(2) + hex.charAt(2);
        }
        return hex.matches("[0-9a-fA-F]{6}") ? "#" + hex.toUpperCase(Locale.US) : null;
    }

    static int parse(String input, String fallback) {
        String hex = normalize(input);
        return Color.parseColor(hex != null ? hex : fallback);
    }

    static int mix(int from, int to, float amount) {
        return Color.rgb(
            Math.round(Color.red(from) + (Color.red(to) - Color.red(from)) * amount),
            Math.round(Color.green(from) + (Color.green(to) - Color.green(from)) * amount),
            Math.round(Color.blue(from) + (Color.blue(to) - Color.blue(from)) * amount));
    }

    private static double luminance(int color) {
        return 0.2126 * channel(Color.red(color)) + 0.7152 * channel(Color.green(color))
            + 0.0722 * channel(Color.blue(color));
    }

    private static double channel(int value) {
        double v = value / 255.0;
        return v <= 0.04045 ? v / 12.92 : Math.pow((v + 0.055) / 1.055, 2.4);
    }

    /** True when white text reads better than near-black on this colour. */
    static boolean isDark(int color) {
        return luminance(color) < 0.18;
    }

    /** Readable text colour for something filled with this colour. */
    static int textOn(int color) {
        return luminance(color) > 0.3 ? Color.rgb(16, 16, 20) : Color.WHITE;
    }

    /** Player panels always carry white text, so a light background is darkened for them. */
    static int playerPanel(int background) {
        return isDark(background) ? background : mix(background, Color.BLACK, 0.86f);
    }
}
