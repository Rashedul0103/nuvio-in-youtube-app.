package app.tubestream.extension.stremio;

import android.app.Activity;
import android.content.Context;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Build;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.Window;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * Standalone UI adapter replacing the old YouTube-resource bridge.
 *
 * The shared screens and player still call this stable adapter, but it now uses
 * Android's own theme, system bars, ripple resources and text glyph fallbacks.
 * It never looks up or depends on YouTube/Morphe resources or classes.
 */
public final class HostUiBridge {
    public static final String[] ICON_TAB_STREMIO = {"ic_movie"};
    public static final String[] ICON_CAPTION = {"ic_closed_caption"};
    public static final String[] ICON_SETTINGS = {"ic_settings"};
    public static final String[] ICON_BACK = {"ic_arrow_back"};
    public static final String[] ICON_PLAY = {"ic_play"};
    public static final String[] ICON_PAUSE = {"ic_pause"};
    public static final String[] ICON_REPLAY_10 = {"ic_replay_10"};
    public static final String[] ICON_FORWARD_10 = {"ic_forward_10"};
    public static final String[] ICON_NEXT = {"ic_skip_next"};
    public static final String[] ICON_FULLSCREEN_ENTER = {"ic_fullscreen"};
    public static final String[] ICON_FULLSCREEN_EXIT = {"ic_fullscreen_exit"};

    private HostUiBridge() {}

    public static void setActiveSession(String videoId, String streamUrl, Object ignoredHandler) {
        // Kept as a compatibility seam for the reused player code. There is no host player.
    }

    public static void clearActiveSession() {
        // No host session to clear in the standalone app.
    }

    /** Standalone mode draws its own icons; "ic_arrow_back" etc. map to {@link UiIcons}. */
    public static Drawable resolveDrawable(Context context, String[] candidates) {
        if (candidates == null || candidates.length == 0) return null;
        String name;
        switch (candidates[0]) {
            case "ic_arrow_back": name = "back"; break;
            case "ic_closed_caption": name = "captions"; break;
            case "ic_settings": name = "settings"; break;
            case "ic_play": name = "play"; break;
            case "ic_pause": name = "pause"; break;
            case "ic_replay_10": name = "replay10"; break;
            case "ic_forward_10": name = "forward10"; break;
            case "ic_skip_next": name = "skip_next"; break;
            case "ic_fullscreen": name = "fullscreen"; break;
            case "ic_fullscreen_exit": name = "fullscreen_exit"; break;
            default: name = "movie"; break;
        }
        return UiIcons.get(name, Color.WHITE);
    }

    public static int resolveBgColor(Context context, boolean darkMode) {
        return Color.parseColor(darkMode ? "#0F1014" : "#FFFFFF");
    }

    public static int resolveSurfaceColor(Context context, boolean darkMode) {
        return Color.parseColor(darkMode ? "#191B20" : "#F3F4F6");
    }

    public static int resolveDividerColor(Context context, boolean darkMode) {
        return darkMode ? Color.argb(28, 255, 255, 255) : Color.argb(24, 15, 15, 20);
    }

    public static int resolveTextPrimary(Context context, boolean darkMode) {
        return Color.parseColor(darkMode ? "#F4F4F5" : "#151519");
    }

    public static int resolveTextSecondary(Context context, boolean darkMode) {
        return Color.parseColor(darkMode ? "#A1A1AA" : "#60616B");
    }

    public static int resolveAccentRed(Context context) {
        return Color.parseColor("#FF0033");
    }

    public static boolean isColorDark(int color) {
        double luminance = 0.299 * Color.red(color)
            + 0.587 * Color.green(color)
            + 0.114 * Color.blue(color);
        return luminance < 140.0;
    }

    public static int blendTowards(int base, int target, float ratio) {
        float r = Math.max(0f, Math.min(1f, ratio));
        return Color.rgb(
            Math.round(Color.red(base) * (1f - r) + Color.red(target) * r),
            Math.round(Color.green(base) * (1f - r) + Color.green(target) * r),
            Math.round(Color.blue(base) * (1f - r) + Color.blue(target) * r)
        );
    }

    @SuppressWarnings("deprecation")
    public static void syncSystemBars(Activity activity, int backgroundColor, boolean darkMode) {
        if (activity == null) return;
        try {
            Window window = activity.getWindow();
            if (window == null) return;
            if (Build.VERSION.SDK_INT < 35) {
                window.setStatusBarColor(backgroundColor);
                window.setNavigationBarColor(backgroundColor);
            }
            boolean lightBars = !isColorDark(backgroundColor);
            View decor = window.getDecorView();
            if (Build.VERSION.SDK_INT >= 30) {
                android.view.WindowInsetsController controller = window.getInsetsController();
                if (controller != null) {
                    int mask = android.view.WindowInsetsController.APPEARANCE_LIGHT_STATUS_BARS
                        | android.view.WindowInsetsController.APPEARANCE_LIGHT_NAVIGATION_BARS;
                    controller.setSystemBarsAppearance(lightBars ? mask : 0, mask);
                }
            } else if (decor != null) {
                int flags = decor.getSystemUiVisibility();
                if (lightBars) {
                    flags |= View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= 26) flags |= View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                } else {
                    flags &= ~View.SYSTEM_UI_FLAG_LIGHT_STATUS_BAR;
                    if (Build.VERSION.SDK_INT >= 26) flags &= ~View.SYSTEM_UI_FLAG_LIGHT_NAVIGATION_BAR;
                }
                decor.setSystemUiVisibility(flags);
            }
        } catch (Throwable ignored) {}
    }

    public static void applyHostRipple(View view) {
        applyRipple(view, android.R.attr.selectableItemBackgroundBorderless);
    }

    public static void applyBoundedRipple(View view) {
        if (view == null) return;
        view.setClickable(true);
        applyRipple(view, android.R.attr.selectableItemBackground);
    }

    private static void applyRipple(View view, int attribute) {
        if (view == null) return;
        try {
            TypedValue out = new TypedValue();
            if (view.getContext().getTheme().resolveAttribute(attribute, out, true)
                && out.resourceId != 0) {
                view.setBackgroundResource(out.resourceId);
            }
        } catch (Throwable ignored) {}
    }

    public static View createOverlayButton(
        Context context,
        String[] iconCandidates,
        String fallbackLabel,
        String contentDescription,
        boolean activeUnderline,
        int tintColor,
        View.OnClickListener listener
    ) {
        float density = context.getResources().getDisplayMetrics().density;
        int sizePx = Math.round(40 * density);
        LinearLayout wrapper = new LinearLayout(context);
        wrapper.setOrientation(LinearLayout.VERTICAL);
        wrapper.setGravity(Gravity.CENTER);
        wrapper.setContentDescription(contentDescription);
        wrapper.setOnClickListener(listener);
        applyHostRipple(wrapper);

        Drawable icon = resolveDrawable(context, iconCandidates);
        if (icon != null) {
            icon.setColorFilter(tintColor, android.graphics.PorterDuff.Mode.SRC_IN);
            ImageView image = new ImageView(context);
            image.setImageDrawable(icon);
            int pad = Math.round(8 * density);
            image.setPadding(pad, pad, pad, pad);
            wrapper.addView(image, new LinearLayout.LayoutParams(sizePx, sizePx - Math.round(2 * density)));
        } else {
            TextView label = new TextView(context);
            label.setText(fallbackLabel == null ? "" : fallbackLabel);
            label.setTextColor(tintColor);
            label.setTextSize(15f);
            label.setIncludeFontPadding(false);
            label.setGravity(Gravity.CENTER);
            wrapper.addView(label, new LinearLayout.LayoutParams(
                LinearLayout.LayoutParams.WRAP_CONTENT,
                sizePx - Math.round(2 * density)
            ));
        }

        View underline = new View(context);
        underline.setBackgroundColor(activeUnderline ? resolveAccentRed(context) : Color.TRANSPARENT);
        wrapper.addView(underline, new LinearLayout.LayoutParams(
            Math.round(22 * density),
            Math.max(1, Math.round(2.5f * density))
        ));
        return wrapper;
    }
}
