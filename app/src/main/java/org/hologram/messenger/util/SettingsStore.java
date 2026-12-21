package org.hologram.messenger.util;

import android.content.Context;
import android.content.SharedPreferences;

/** Local (non-theme) client preferences used by the settings screens. */
public final class SettingsStore {
    private static final String PREFS = "hologram_settings";
    private static final String KEY_TEXT_SCALE = "text_scale";
    private static final String KEY_SEND_ON_ENTER = "send_on_enter";
    private static final String KEY_LANGUAGE = "app_language";
    private static final String KEY_PREMIUM_CLIENT_PACK = "premium_client_pack";
    private static final String KEY_SAVE_TO_GALLERY = "save_to_gallery";
    private static volatile float textScale = 1.0f;
    private static volatile boolean sendOnEnter = false;
    private static volatile boolean premiumClientPack = true;
    private static volatile boolean saveToGallery = true;

    private SettingsStore() {}

    public static void load(Context context) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        textScale = clampScale(p.getFloat(KEY_TEXT_SCALE, 1.0f));
        sendOnEnter = p.getBoolean(KEY_SEND_ON_ENTER, false);
        premiumClientPack = p.getBoolean(KEY_PREMIUM_CLIENT_PACK, true);
        saveToGallery = p.getBoolean(KEY_SAVE_TO_GALLERY, true);
    }

    public static float textScale() { return textScale; }

    public static void setTextScale(Context context, float scale) {
        textScale = clampScale(scale);
        prefs(context).edit().putFloat(KEY_TEXT_SCALE, textScale).apply();
    }

    public static boolean sendOnEnter() { return sendOnEnter; }

    public static void setSendOnEnter(Context context, boolean enabled) {
        sendOnEnter = enabled;
        prefs(context).edit().putBoolean(KEY_SEND_ON_ENTER, enabled).apply();
    }

    public static boolean premiumClientPack() { return premiumClientPack; }

    public static void setPremiumClientPack(Context context, boolean enabled) {
        premiumClientPack = enabled;
        prefs(context).edit().putBoolean(KEY_PREMIUM_CLIENT_PACK, enabled).apply();
    }

    public static boolean saveToGallery() { return saveToGallery; }

    public static void setSaveToGallery(Context context, boolean enabled) {
        saveToGallery = enabled;
        prefs(context).edit().putBoolean(KEY_SAVE_TO_GALLERY, enabled).apply();
    }

    public static String languageCode(Context context) {
        return prefs(context).getString(KEY_LANGUAGE, "");
    }

    public static void setLanguageCode(Context context, String code) {
        prefs(context).edit().putString(KEY_LANGUAGE, code == null ? "" : code).apply();
    }

    private static SharedPreferences prefs(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    private static float clampScale(float value) {
        if (value < 0.8f) return 0.8f;
        if (value > 1.5f) return 1.5f;
        return value;
    }
}
