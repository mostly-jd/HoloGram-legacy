package org.hologram.messenger.ui;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;

import org.hologram.messenger.R;

public final class ThemeManager {

    private static final String PREFS_NAME = "hologram_prefs";
    private static final String KEY_DARK_THEME = "use_holo_dark";
    private static final String KEY_LATE_HOLO = "use_late_holo";
    private static final String KEY_HOLO_GRADIENT = "use_holo_gradient";
    private static final String KEY_BYPASS_PROTECTED = "bypass_protected_content";
    private static boolean useHoloDark = true;
    private static boolean lateHolo = false;
    private static boolean holoGradient = false;
    private static boolean bypassProtected = true;

    private ThemeManager() {}

    public static void init(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        useHoloDark = prefs.getBoolean(KEY_DARK_THEME, true);
        lateHolo = prefs.getBoolean(KEY_LATE_HOLO, false);
        holoGradient = prefs.getBoolean(KEY_HOLO_GRADIENT, false);
        bypassProtected = prefs.getBoolean(KEY_BYPASS_PROTECTED, true);
    }

    public static boolean isHoloDark() {
        return useHoloDark;
    }

    public static void setHoloDark(Context context, boolean dark) {
        useHoloDark = dark;
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_DARK_THEME, dark)
                .apply();
    }

    public static boolean isLateHolo() {
        return lateHolo;
    }

    public static void setLateHolo(Context context, boolean enabled) {
        lateHolo = enabled;
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_LATE_HOLO, enabled)
                .apply();
    }

    public static boolean isHoloGradient() {
        return holoGradient;
    }

    public static void setHoloGradient(Context context, boolean enabled) {
        holoGradient = enabled;
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_HOLO_GRADIENT, enabled)
                .apply();
    }

    public static boolean isBypassProtected() {
        return bypassProtected;
    }

    public static void setBypassProtected(Context context, boolean enabled) {
        bypassProtected = enabled;
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit()
                .putBoolean(KEY_BYPASS_PROTECTED, enabled)
                .apply();
    }

    /** Changes whenever the visual theme changes, so running activities can recreate themselves. */
    public static String themeKey() {
        return (useHoloDark ? "d" : "l") + (lateHolo ? "k" : "h") + (holoGradient ? "g" : "s");
    }

    public static void applyTheme(Activity activity) {
        if (lateHolo) {
            activity.setTheme(useHoloDark ? R.style.Theme_HoloGram_KitKat : R.style.Theme_HoloGram_KitKat_Light);
        } else if (useHoloDark) {
            activity.setTheme(R.style.Theme_HoloGram_Dark);
        } else {
            activity.setTheme(R.style.Theme_HoloGram_Light);
        }
        try {
            if (activity.getWindow() != null) {
                activity.getWindow().setBackgroundDrawable(createWindowBackground(activity));
            }
        } catch (RuntimeException ignored) {}
    }

    public static Drawable createWindowBackground(Context context) {
        if (!holoGradient) return new ColorDrawable(getWindowBackgroundColor(context));
        int[] colors = useHoloDark
                ? new int[]{0xff18252f, 0xff0c1117, 0xff000000}
                : new int[]{0xffffffff, 0xfff1f4f7, 0xffe6ebef};
        return new GradientDrawable(GradientDrawable.Orientation.TOP_BOTTOM, colors);
    }

    /** Background for activity content/list surfaces; transparent while the gradient is behind them. */
    public static int getContentBackgroundColor(Context context) {
        return holoGradient ? Color.TRANSPARENT : getWindowBackgroundColor(context);
    }

    public static int getCacheColorHint(Context context) {
        return holoGradient ? Color.TRANSPARENT : getWindowBackgroundColor(context);
    }

    private static int color(Context context, int id) {
        return context.getResources().getColor(id);
    }

    public static int getWindowBackgroundColor(Context context) {
        if (lateHolo) return color(context, useHoloDark ? R.color.kitkat_dark_bg : R.color.kitkat_light_bg);
        return color(context, useHoloDark ? R.color.amoled_black : R.color.holo_light_bg);
    }

    public static int getSurfaceColor(Context context) {
        if (lateHolo) return color(context, useHoloDark ? R.color.kitkat_surface_dark : R.color.kitkat_surface_light);
        return color(context, useHoloDark ? R.color.amoled_surface : R.color.holo_surface_light);
    }

    public static int getDividerColor(Context context) {
        if (lateHolo) return color(context, useHoloDark ? R.color.kitkat_divider_dark : R.color.kitkat_divider_light);
        return color(context, useHoloDark ? R.color.holo_divider_dark : R.color.holo_divider_light);
    }

    public static int getPrimaryTextColor(Context context) {
        return color(context, useHoloDark ? R.color.text_primary_dark : R.color.text_primary_light);
    }

    public static int getSecondaryTextColor(Context context) {
        return color(context, useHoloDark ? R.color.text_secondary_dark : R.color.text_secondary_light);
    }

    public static int getAccentColor(Context context) {
        if (lateHolo) {
            // Android 4.4 KitKat dark style uses white accents; on light surfaces use a readable dark accent.
            return color(context, useHoloDark ? R.color.kitkat_white : R.color.holo_blue_ink);
        }
        return color(context, useHoloDark ? R.color.holo_blue_light : R.color.holo_blue_ink);
    }

    public static int getSelectionColor(Context context) {
        int accent = getAccentColor(context);
        return (accent & 0x00FFFFFF) | 0x33000000;
    }

    public static int getBubbleIncomingFill(Context context) {
        if (lateHolo) return color(context, useHoloDark ? R.color.kitkat_bubble_in_dark : R.color.kitkat_bubble_in_light);
        return color(context, useHoloDark ? R.color.bubble_in_dark_fill : R.color.bubble_in_light_fill);
    }

    public static int getBubbleIncomingStroke(Context context) {
        if (lateHolo) return color(context, useHoloDark ? R.color.kitkat_bubble_in_stroke_dark : R.color.kitkat_bubble_in_stroke_light);
        return color(context, useHoloDark ? R.color.bubble_in_dark_stroke : R.color.bubble_in_light_stroke);
    }

    public static int getBubbleOutgoingFill(Context context) {
        if (lateHolo) return color(context, useHoloDark ? R.color.kitkat_bubble_out_dark : R.color.kitkat_bubble_out_light);
        return color(context, useHoloDark ? R.color.bubble_out_dark_fill : R.color.bubble_out_light_fill);
    }

    public static int getBubbleOutgoingStroke(Context context) {
        if (lateHolo) return color(context, useHoloDark ? R.color.kitkat_white : R.color.holo_blue_light);
        return color(context, useHoloDark ? R.color.holo_blue_light : R.color.holo_blue_light);
    }

    public static GradientDrawable getBubbleBackground(Context context, boolean outgoing) {
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.RECTANGLE);
        bg.setColor(outgoing ? getBubbleOutgoingFill(context) : getBubbleIncomingFill(context));
        bg.setStroke(Math.max(1, Math.round(context.getResources().getDisplayMetrics().density)),
                outgoing ? getBubbleOutgoingStroke(context) : getBubbleIncomingStroke(context));
        bg.setCornerRadius(Math.round(2 * context.getResources().getDisplayMetrics().density));
        return bg;
    }

    /** KitKat's multi-color accent palette (blue, green, orange, red, purple). */
    public static int[] getKitKatAccents(Context context) {
        return new int[]{
                color(context, R.color.kitkat_blue),
                color(context, R.color.kitkat_green),
                color(context, R.color.kitkat_orange),
                color(context, R.color.kitkat_red),
                color(context, R.color.kitkat_purple)
        };
    }

    public static int getAvatarColor(Context context, long seed) {
        if (lateHolo) {
            int[] accents = getKitKatAccents(context);
            int index = (int) ((seed & 0x7fffffffL) % accents.length);
            return accents[index];
        }
        return color(context, useHoloDark ? R.color.holo_blue_dark : R.color.holo_blue_ink);
    }
}
