package org.hologram.messenger;

import android.app.Application;
import android.content.Intent;

import org.hologram.messenger.net.ProxyManager;
import org.hologram.messenger.service.TelegramBackgroundService;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.ui.ThemeManager;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.hologram.messenger.util.AnimationSettings;
import org.hologram.messenger.util.MemoryBudget;

public class HoloGramApp extends Application {

    private static HoloGramApp instance;

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        ThemeManager.init(this);
        AnimationSettings.load(this);
        MemoryBudget.load(this);
        BitmapMemoryCache.getInstance().applyLimits();
        ProxyManager.getInstance().init(this);
        TdLibManager.getInstance().init(this);
        startService(new Intent(this, TelegramBackgroundService.class));
    }

    @Override public void onTrimMemory(int level) {
        super.onTrimMemory(level);
        if (level >= TRIM_MEMORY_RUNNING_LOW && level != TRIM_MEMORY_UI_HIDDEN) trimCaches();
    }

    @Override public void onLowMemory() {
        super.onLowMemory();
        trimCaches();
    }

    private static void trimCaches() {
        BitmapMemoryCache.getInstance().clear();
        TdLibManager.getInstance().trimMemoryCaches();
    }

    public static HoloGramApp getInstance() {
        return instance;
    }
}
