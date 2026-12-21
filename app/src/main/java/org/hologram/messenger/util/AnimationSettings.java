package org.hologram.messenger.util;

import android.content.Context;
import android.content.SharedPreferences;

public final class AnimationSettings {
    private static final String PREFS = "media_appearance";
    private static volatile boolean stickers = true;
    private static volatile boolean emoji = true;

    private AnimationSettings() {}
    public static void load(Context context) {
        SharedPreferences prefs = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        stickers = prefs.getBoolean("stickers", true);
        emoji = prefs.getBoolean("emoji", true);
    }

    public static boolean enabled(boolean customEmoji) { return customEmoji ? emoji : stickers; }

    public static void set(Context context, boolean customEmoji, boolean enabled) {
        if (customEmoji) emoji = enabled;
        else stickers = enabled;
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putBoolean(customEmoji ? "emoji" : "stickers", enabled).apply();
    }
}
