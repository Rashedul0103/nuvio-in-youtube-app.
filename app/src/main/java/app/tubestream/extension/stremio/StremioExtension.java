package app.tubestream.extension.stremio;

import android.content.Context;
import android.content.res.Configuration;

/**
 * Standalone environment helper replacing the Morphe/YouTube integration entry point.
 * The reused screen consults this helper only for automatic light/dark appearance.
 */
public final class StremioExtension {
    private StremioExtension() {}

    public static boolean isDarkMode(Context context) {
        if (context == null) return true;
        try {
            int mode = context.getResources().getConfiguration().uiMode
                & Configuration.UI_MODE_NIGHT_MASK;
            return mode == Configuration.UI_MODE_NIGHT_YES;
        } catch (Throwable ignored) {
            return true;
        }
    }

    /** There is no YouTube host background in a standalone application. */
    public static Integer hostBackgroundColor(Context context) {
        return null;
    }
}
