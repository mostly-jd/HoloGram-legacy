package org.hologram.messenger.net;

import android.content.Context;
import android.content.SharedPreferences;
import android.net.Uri;
import android.os.Handler;
import android.os.Looper;

import org.hologram.messenger.model.ProxyConfig;
import org.hologram.messenger.tdlib.TdLibManager;
import org.json.JSONArray;
import org.json.JSONException;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Publishes one route at a time. A WARP route is only published after a WireGuard handshake. */
public final class ProxyManager {
    private static final String PREFS = "hologram_proxies";
    private static final String ENABLED = "warp_enabled";
    private static final String PROFILES = "saved_proxies";
    private static final String WARP_PROFILE = "warp_wireguard_profile";
    private static final ProxyManager INSTANCE = new ProxyManager();

    public interface WarpStateCallback { void onWarpStateChanged(boolean active, String statusText); }

    private static final class Route {
        final long revision;
        final ProxyConfig proxy;
        Route(long revision, ProxyConfig proxy) { this.revision = revision; this.proxy = proxy; }
    }

    private final List<ProxyConfig> proxies = new ArrayList<>();
    private final ExecutorService connections = Executors.newSingleThreadExecutor();
    private final Handler main = new Handler(Looper.getMainLooper());
    private SharedPreferences prefs;
    private WarpProfile warpProfile;
    private long generation;
    private volatile Route route = new Route(0L, null);
    private volatile boolean warpStarting;
    private volatile boolean warpEnabled;

    private ProxyManager() {}
    public static ProxyManager getInstance() { return INSTANCE; }

    public void init(Context context) {
        boolean restart;
        synchronized (this) {
            if (prefs != null) return;
            prefs = context.getApplicationContext().getSharedPreferences(PREFS, Context.MODE_PRIVATE);
            loadProxies();
            String stored = prefs.getString(WARP_PROFILE, "");
            if (!stored.isEmpty()) {
                try { warpProfile = WarpProfile.parse(stored); } catch (IllegalArgumentException ignored) {}
            }
            publishLocked(selectedProxy());
            restart = warpProfile != null && prefs.getBoolean(ENABLED, false);
        }
        if (restart) setWarpEnabled(true, null);
    }

    public boolean isWarpEnabled() { return warpEnabled; }
    public boolean isWarpStarting() { return warpStarting; }
    public synchronized boolean hasWarpProfile() { return warpProfile != null; }
    public synchronized List<ProxyConfig> getProxies() { return new ArrayList<>(proxies); }

    public void saveWarpProfile(String text) {
        WarpProfile parsed = WarpProfile.parse(text);
        synchronized (this) {
            warpProfile = parsed;
            if (prefs != null) prefs.edit().putString(WARP_PROFILE, text.trim()).apply();
            cancelWarpLocked();
            publishLocked(selectedProxy());
        }
        reapplyActiveProxyToTdLib();
    }

    public void setWarpEnabled(boolean enabled, WarpStateCallback callback) {
        synchronized (this) {
            if (enabled) {
                if (warpEnabled || warpStarting) {
                    report(callback, warpEnabled, warpEnabled ? "WARP connected" : "Connecting to WARP…");
                    return;
                }
                final WarpProfile profile = warpProfile;
                if (profile == null) {
                    report(callback, false, "Import a Cloudflare WARP WireGuard profile in Proxy Settings first.");
                    return;
                }
                final long attempt = ++generation;
                warpStarting = true;
                connections.execute(() -> startWarp(profile, attempt, callback));
                return;
            }
            cancelWarpLocked();
            publishLocked(selectedProxy());
        }
        reapplyActiveProxyToTdLib();
        report(callback, false, "WARP disconnected");
    }

    private void startWarp(WarpProfile profile, long attempt, WarpStateCallback callback) {
        ProxyConfig tunnel = null;
        try { tunnel = WarpProvisioner.start(profile, () -> obsolete(attempt)); }
        catch (Exception | LinkageError ignored) {}
        boolean current;
        synchronized (this) {
            current = attempt == generation;
            if (current) {
                warpStarting = false;
                warpEnabled = tunnel != null;
                if (prefs != null) prefs.edit().putBoolean(ENABLED, warpEnabled).apply();
                if (tunnel != null) publishLocked(tunnel);
            }
        }
        if (!current) {
            if (tunnel != null) stopNative();
            return;
        }
        if (tunnel != null) reapplyActiveProxyToTdLib();
        report(callback, tunnel != null, tunnel == null
                ? "WARP could not reach its WireGuard peer. Check the profile and UDP access."
                : "WARP handshake verified; connecting Telegram");
    }

    private synchronized boolean obsolete(long attempt) { return attempt != generation; }

    private void cancelWarpLocked() {
        ++generation;
        if (warpStarting || warpEnabled) connections.execute(ProxyManager::stopNative);
        warpStarting = false;
        warpEnabled = false;
        if (prefs != null) prefs.edit().putBoolean(ENABLED, false).apply();
    }

    private static void stopNative() {
        try { WarpProvisioner.stopTunnel(); } catch (LinkageError ignored) {}
    }

    public void addAndEnableProxy(ProxyConfig proxy) {
        if (!proxy.isValid()) return;
        synchronized (this) {
            cancelWarpLocked();
            for (ProxyConfig item : proxies) item.isEnabled = false;
            proxy.isEnabled = true;
            proxies.remove(proxy);
            proxies.add(0, proxy);
            while (proxies.size() > 50) proxies.remove(proxies.size() - 1);
            saveProxies();
            publishLocked(proxy);
        }
        reapplyActiveProxyToTdLib();
    }

    public void enableExistingProxy(ProxyConfig proxy) { addAndEnableProxy(proxy); }

    public void disableAllProxies() {
        synchronized (this) {
            cancelWarpLocked();
            for (ProxyConfig item : proxies) item.isEnabled = false;
            saveProxies();
            publishLocked(null);
        }
        reapplyActiveProxyToTdLib();
    }

    public ProxyConfig parseTelegramProxyLink(String link) {
        if (link == null || link.length() > 2048) return null;
        try {
            Uri uri = Uri.parse(link.trim());
            String action;
            if ("tg".equalsIgnoreCase(uri.getScheme())) action = uri.getHost();
            else if ("https".equalsIgnoreCase(uri.getScheme()) && ("t.me".equalsIgnoreCase(uri.getHost())
                    || "telegram.me".equalsIgnoreCase(uri.getHost()))) {
                String path = uri.getPath();
                action = path != null && path.startsWith("/") ? path.substring(1) : "";
            } else return null;
            if (!"proxy".equals(action) && !"socks".equals(action)) return null;
            ProxyConfig proxy = new ProxyConfig();
            proxy.server = uri.getQueryParameter("server");
            proxy.port = Integer.parseInt(uri.getQueryParameter("port"));
            proxy.type = "proxy".equals(action) ? ProxyConfig.TYPE_MTPROTO : ProxyConfig.TYPE_SOCKS5;
            proxy.secret = uri.getQueryParameter("secret");
            proxy.username = uri.getQueryParameter("user");
            proxy.password = uri.getQueryParameter("pass");
            return proxy.isValid() ? proxy : null;
        } catch (IllegalArgumentException | UnsupportedOperationException e) { return null; }
    }

    public String getActiveProxySummary() {
        if (warpStarting) return "Connecting to WARP…";
        if (warpEnabled) return "WARP (WireGuard)";
        ProxyConfig current = route.proxy;
        return current == null ? "Direct" : current.getDisplayLabel();
    }

    public void reapplyActiveProxyToTdLib() {
        Route current = route;
        TdLibManager.getInstance().configureProxy(current.revision, current.proxy);
    }

    private void publishLocked(ProxyConfig proxy) { route = new Route(route.revision + 1, proxy); }

    private ProxyConfig selectedProxy() {
        for (ProxyConfig proxy : proxies) if (proxy.isEnabled) return proxy;
        return null;
    }

    private void report(WarpStateCallback callback, boolean enabled, String status) {
        if (callback != null) main.post(() -> callback.onWarpStateChanged(enabled, status));
    }

    private void saveProxies() {
        if (prefs == null) return;
        JSONArray entries = new JSONArray();
        try {
            for (ProxyConfig proxy : proxies) entries.put(new JSONObject().put("type", proxy.type)
                    .put("server", proxy.server).put("port", proxy.port).put("secret", proxy.secret)
                    .put("username", proxy.username).put("password", proxy.password).put("enabled", proxy.isEnabled));
            prefs.edit().putString(PROFILES, entries.toString()).apply();
        } catch (JSONException ignored) {}
    }

    private void loadProxies() {
        try {
            JSONArray entries = new JSONArray(prefs.getString(PROFILES, "[]"));
            boolean selected = false;
            for (int i = 0; i < entries.length() && proxies.size() < 50; i++) {
                JSONObject entry = entries.optJSONObject(i);
                if (entry == null) continue;
                ProxyConfig proxy = new ProxyConfig();
                proxy.type = entry.optInt("type", ProxyConfig.TYPE_SOCKS5);
                proxy.server = entry.optString("server", "");
                proxy.port = entry.optInt("port");
                proxy.username = entry.optString("username", "");
                proxy.password = entry.optString("password", "");
                proxy.secret = entry.optString("secret", "");
                if (!proxy.isValid()) continue;
                proxy.isEnabled = !selected && entry.optBoolean("enabled");
                selected |= proxy.isEnabled;
                proxies.add(proxy);
            }
        } catch (JSONException ignored) {}
    }
}
