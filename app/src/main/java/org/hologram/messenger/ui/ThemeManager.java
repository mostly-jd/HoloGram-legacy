package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.PorterDuff;
import android.graphics.PorterDuffColorFilter;
import android.graphics.Rect;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.Drawable;
import android.graphics.drawable.GradientDrawable;
import android.view.View;
import android.view.ViewGroup;
import android.widget.CompoundButton;
import android.widget.ProgressBar;
import android.widget.TextView;

import org.hologram.messenger.R;

import java.lang.reflect.Method;
import java.util.WeakHashMap;

public final class ThemeManager {

    private static final String PREFS_NAME = "hologram_prefs";
    private static final String KEY_DARK_THEME = "use_holo_dark";
    private static final String KEY_LATE_HOLO = "use_late_holo";
    private static final String KEY_HOLO_GRADIENT = "use_holo_gradient";
    private static final String KEY_BYPASS_PROTECTED = "bypass_protected_content";
    private static final String KEY_ACCENT_COLOR = "custom_accent_color";
    private static boolean useHoloDark = true;
    private static boolean lateHolo = false;
    private static boolean holoGradient = false;
    private static boolean bypassProtected = true;
    private static int customAccent = 0;

    private ThemeManager() {}

    public static void init(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        useHoloDark = prefs.getBoolean(KEY_DARK_THEME, true);
        lateHolo = prefs.getBoolean(KEY_LATE_HOLO, false);
        holoGradient = prefs.getBoolean(KEY_HOLO_GRADIENT, false);
        bypassProtected = prefs.getBoolean(KEY_BYPASS_PROTECTED, true);
        customAccent = prefs.getInt(KEY_ACCENT_COLOR, 0);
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

    public static boolean hasCustomAccent() {
        return customAccent != 0;
    }

    public static int getCustomAccentColor() {
        return customAccent;
    }

    public static void setAccentColor(Context context, int color) {
        customAccent = color | 0xFF000000;
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().putInt(KEY_ACCENT_COLOR, customAccent).apply();
    }

    public static void resetAccentColor(Context context) {
        customAccent = 0;
        context.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE)
                .edit().remove(KEY_ACCENT_COLOR).apply();
    }

    private static int defaultAccentColor(Context context) {
        if (lateHolo) {
            return color(context, useHoloDark ? R.color.kitkat_white : R.color.holo_blue_ink);
        }
        return color(context, useHoloDark ? R.color.holo_blue_light : R.color.holo_blue_ink);
    }

    /** Changes whenever the visual theme changes, so running activities can recreate themselves. */
    public static String themeKey() {
        return (useHoloDark ? "d" : "l") + (lateHolo ? "k" : "h") + (holoGradient ? "g" : "s")
                + Integer.toHexString(customAccent);
    }

    private static final WeakHashMap<View, Boolean> TINT_HOOKED = new WeakHashMap<>();

    /** Applies the custom accent to all current and future views in this activity (including list rows). */
    public static void applyAccentToViewTree(Activity activity) {
        if (activity == null || customAccent == 0 || activity.getWindow() == null) return;
        try {
            int oldAccent = defaultAccentColor(activity);
            View decor = activity.getWindow().getDecorView();
            if (oldAccent != customAccent) installTint(decor, oldAccent, customAccent);
            ActionBar bar = activity.getActionBar();
            if (bar != null) {
                int line = Math.max(2, Math.round(2 * activity.getResources().getDisplayMetrics().density));
                bar.setBackgroundDrawable(new AccentActionBarDrawable(
                        color(activity, R.color.kitkat_actionbar), customAccent, line));
            }
        } catch (RuntimeException ignored) {}
    }

    private static void installTint(final View view, final int oldAccent, final int newAccent) {
        if (view == null) return;
        tintView(view, oldAccent, newAccent);
        if (view instanceof ViewGroup) {
            final ViewGroup group = (ViewGroup) view;
            if (!TINT_HOOKED.containsKey(group)) {
                TINT_HOOKED.put(group, Boolean.TRUE);
                group.setOnHierarchyChangeListener(new ViewGroup.OnHierarchyChangeListener() {
                    @Override public void onChildViewAdded(View parent, View child) {
                        installTint(child, oldAccent, newAccent);
                    }
                    @Override public void onChildViewRemoved(View parent, View child) {}
                });
            }
            for (int i = 0; i < group.getChildCount(); i++) {
                installTint(group.getChildAt(i), oldAccent, newAccent);
            }
        }
    }

    private static void tintView(View view, int oldAccent, int newAccent) {
        if (view == null) return;
        if (view instanceof TextView) {
            TextView text = (TextView) view;
            if (text.getCurrentTextColor() == oldAccent) text.setTextColor(newAccent);
            if (text.getHintTextColors() != null && text.getHintTextColors().getDefaultColor() == oldAccent) {
                text.setHintTextColor(newAccent);
            }
            if (text.getLinkTextColors() != null && text.getLinkTextColors().getDefaultColor() == oldAccent) {
                text.setLinkTextColor(newAccent);
            }
        }
        if (view instanceof CompoundButton) {
            try {
                Method getter = CompoundButton.class.getMethod("getButtonDrawable");
                Drawable d = (Drawable) getter.invoke(view);
                if (d != null) {
                    Drawable tinted = d.mutate();
                    tinted.setColorFilter(new PorterDuffColorFilter(newAccent, PorterDuff.Mode.SRC_IN));
                    ((CompoundButton) view).setButtonDrawable(tinted);
                }
            } catch (Throwable ignored) {}
        }
        if (view instanceof android.widget.Switch) {
            try {
                android.widget.Switch sw = (android.widget.Switch) view;
                Drawable thumb = sw.getThumbDrawable();
                if (thumb != null) {
                    Drawable t = thumb.mutate();
                    t.setColorFilter(new PorterDuffColorFilter(newAccent, PorterDuff.Mode.SRC_IN));
                    sw.setThumbDrawable(t);
                }
                Drawable track = sw.getTrackDrawable();
                if (track != null) {
                    Drawable t = track.mutate();
                    t.setColorFilter(new PorterDuffColorFilter(newAccent, PorterDuff.Mode.SRC_ATOP));
                    sw.setTrackDrawable(t);
                }
            } catch (Throwable ignored) {}
        }
        if (view instanceof ProgressBar) {
            try {
                ProgressBar pb = (ProgressBar) view;
                Drawable d = pb.getProgressDrawable();
                if (d != null) d.setColorFilter(new PorterDuffColorFilter(newAccent, PorterDuff.Mode.SRC_IN));
            } catch (Throwable ignored) {}
        }
        Drawable background = view.getBackground();
        if (background instanceof ColorDrawable && ((ColorDrawable) background).getColor() == oldAccent) {
            view.setBackgroundColor(newAccent);
        }
    }

    private static final class AccentActionBarDrawable extends Drawable {
        private final int fillColor;
        private final int accentColor;
        private final int lineHeight;
        private final Paint paint = new Paint();

        AccentActionBarDrawable(int fillColor, int accentColor, int lineHeight) {
            this.fillColor = fillColor;
            this.accentColor = accentColor;
            this.lineHeight = lineHeight;
        }

        @Override public void draw(Canvas canvas) {
            Rect b = getBounds();
            paint.setColor(fillColor);
            canvas.drawRect(b, paint);
            paint.setColor(accentColor);
            canvas.drawRect(b.left, b.bottom - lineHeight, b.right, b.bottom, paint);
        }
        @Override public void setAlpha(int alpha) {}
        @Override public void setColorFilter(ColorFilter colorFilter) {}
        @Override public int getOpacity() { return PixelFormat.OPAQUE; }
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
        if (customAccent != 0) return customAccent;
        return defaultAccentColor(context);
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
        if (customAccent != 0) return customAccent;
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
        if (customAccent != 0) return customAccent;
        if (lateHolo) {
            int[] accents = getKitKatAccents(context);
            int index = (int) ((seed & 0x7fffffffL) % accents.length);
            return accents[index];
        }
        return color(context, useHoloDark ? R.color.holo_blue_dark : R.color.holo_blue_ink);
    }
}
