package org.hologram.messenger.util;

import android.content.Context;
import android.content.res.Configuration;
import android.os.Build;

import java.util.Locale;

/** Lightweight app locale manager used by the Language settings screen. */
public final class LocaleManager {
    public static final String[] CODES = {
            "", "en", "ru", "uk", "de", "es", "fr", "it", "pt", "pl", "tr", "ar", "fa", "hi", "zh", "ja", "ko"
    };
    public static final String[] NAMES = {
            "System default", "English", "Русский", "Українська", "Deutsch", "Español", "Français",
            "Italiano", "Português", "Polski", "Türkçe", "العربية", "فارسی", "हिन्दी", "中文", "日本語", "한국어"
    };

    private LocaleManager() {}

    public static Locale currentLocale(Context context) {
        String code = SettingsStore.languageCode(context);
        if (code == null || code.isEmpty()) return Locale.getDefault();
        return new Locale(code);
    }

    public static Context wrap(Context base) {
        try {
            String code = SettingsStore.languageCode(base);
            if (code == null || code.isEmpty()) return base;
            Locale locale = new Locale(code);
            Locale.setDefault(locale);
            Configuration config = new Configuration(base.getResources().getConfiguration());
            config.locale = locale;
            if (Build.VERSION.SDK_INT >= 17) {
                return base.createConfigurationContext(config);
            }
            base.getResources().updateConfiguration(config, base.getResources().getDisplayMetrics());
            return base;
        } catch (RuntimeException e) {
            return base;
        }
    }

    public static String displayName(Context context) {
        String code = SettingsStore.languageCode(context);
        for (int i = 0; i < CODES.length; i++) if (CODES[i].equals(code)) return NAMES[i];
        return "System default";
    }
}
