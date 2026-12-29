package org.hologram.messenger;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import org.hologram.messenger.net.ProxyManager;
import org.hologram.messenger.service.TelegramBackgroundService;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.ui.LockActivity;
import org.hologram.messenger.ui.ThemeManager;
import org.hologram.messenger.util.AnimationSettings;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.hologram.messenger.util.LocaleManager;
import org.hologram.messenger.util.MemoryBudget;
import org.hologram.messenger.util.PasscodeManager;
import org.hologram.messenger.util.SettingsStore;

public class HoloGramApp extends Application {

    private static HoloGramApp instance;
    private int startedActivities;

    @Override
    protected void attachBaseContext(Context base) {
        super.attachBaseContext(LocaleManager.wrap(base));
    }

    @Override
    public void onCreate() {
        super.onCreate();
        instance = this;
        ThemeManager.init(this);
        SettingsStore.load(this);
        AnimationSettings.load(this);
        MemoryBudget.load(this);
        BitmapMemoryCache.getInstance().applyLimits();
        ProxyManager.getInstance().init(this);
        TdLibManager.getInstance().init(this);
        startService(new Intent(this, TelegramBackgroundService.class));
        registerActivityLifecycleCallbacks(new ActivityLifecycleCallbacks() {
            @Override public void onActivityCreated(Activity activity, Bundle savedInstanceState) {}
            @Override public void onActivityStarted(Activity activity) {
                if (startedActivities == 0) PasscodeManager.onAppForegrounded(HoloGramApp.this);
                startedActivities++;
            }
            @Override public void onActivityResumed(Activity activity) {
                ThemeManager.applyAccentToViewTree(activity);
                if (!(activity instanceof LockActivity) && PasscodeManager.isEnabled(HoloGramApp.this)
                        && !PasscodeManager.isUnlocked()) {
                    Intent lock = new Intent(HoloGramApp.this, LockActivity.class);
                    lock.addFlags(Intent.FLAG_ACTIVITY_SINGLE_TOP);
                    activity.startActivity(lock);
                }
            }
            @Override public void onActivityPaused(Activity activity) {}
            @Override public void onActivityStopped(Activity activity) {
                startedActivities = Math.max(0, startedActivities - 1);
                if (startedActivities == 0) PasscodeManager.onAppBackgrounded();
            }
            @Override public void onActivitySaveInstanceState(Activity activity, Bundle outState) {}
            @Override public void onActivityDestroyed(Activity activity) {}
        });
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
