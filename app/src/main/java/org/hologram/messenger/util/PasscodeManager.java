package org.hologram.messenger.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.util.Base64;

import java.security.MessageDigest;
import java.security.SecureRandom;

import javax.crypto.SecretKeyFactory;
import javax.crypto.spec.PBEKeySpec;

/** Local app passcode with salted PBKDF2 storage and background auto-lock tracking. */
public final class PasscodeManager {
    private static final String PREFS = "hologram_passcode";
    private static final String KEY_SALT = "salt";
    private static final String KEY_HASH = "hash";
    private static final String KEY_TIMEOUT = "lock_timeout_sec";
    private static final int ITERATIONS = 12000;
    private static volatile boolean unlocked = false;
    private static volatile long backgroundAt = 0L;

    private PasscodeManager() {}

    public static boolean isEnabled(Context context) {
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        return p.contains(KEY_HASH) && p.contains(KEY_SALT);
    }

    public static int lockTimeoutSeconds(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).getInt(KEY_TIMEOUT, 60);
    }

    public static void setLockTimeoutSeconds(Context context, int seconds) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                .putInt(KEY_TIMEOUT, Math.max(0, seconds)).apply();
    }

    public static boolean setPasscode(Context context, String passcode) {
        if (passcode == null || passcode.length() < 4) return false;
        try {
            byte[] salt = new byte[16];
            new SecureRandom().nextBytes(salt);
            byte[] hash = derive(passcode, salt);
            context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit()
                    .putString(KEY_SALT, Base64.encodeToString(salt, Base64.NO_WRAP))
                    .putString(KEY_HASH, Base64.encodeToString(hash, Base64.NO_WRAP))
                    .apply();
            unlocked = true;
            return true;
        } catch (Exception e) {
            return false;
        }
    }

    public static boolean verify(Context context, String passcode) {
        if (!isEnabled(context) || passcode == null) return false;
        SharedPreferences p = context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
        try {
            byte[] salt = Base64.decode(p.getString(KEY_SALT, ""), Base64.NO_WRAP);
            byte[] expected = Base64.decode(p.getString(KEY_HASH, ""), Base64.NO_WRAP);
            byte[] actual = derive(passcode, salt);
            return MessageDigest.isEqual(expected, actual);
        } catch (Exception e) {
            return false;
        }
    }

    public static void clear(Context context) {
        context.getSharedPreferences(PREFS, Context.MODE_PRIVATE).edit().clear().apply();
        unlocked = true;
    }

    public static boolean isUnlocked() { return unlocked; }

    public static void markUnlocked() {
        unlocked = true;
        backgroundAt = 0L;
    }

    public static void onAppBackgrounded() {
        if (backgroundAt == 0L) backgroundAt = System.currentTimeMillis();
    }

    public static void onAppForegrounded(Context context) {
        if (!isEnabled(context)) {
            unlocked = true;
            backgroundAt = 0L;
            return;
        }
        if (unlocked && backgroundAt > 0L) {
            long timeout = lockTimeoutSeconds(context) * 1000L;
            if (System.currentTimeMillis() - backgroundAt >= timeout) unlocked = false;
        }
        backgroundAt = 0L;
    }

    public static void lockNow() {
        unlocked = false;
    }

    private static byte[] derive(String passcode, byte[] salt) throws Exception {
        try {
            PBEKeySpec spec = new PBEKeySpec(passcode.toCharArray(), salt, ITERATIONS, 256);
            return SecretKeyFactory.getInstance("PBKDF2WithHmacSHA1").generateSecret(spec).getEncoded();
        } catch (Exception e) {
            MessageDigest digest = MessageDigest.getInstance("SHA-256");
            digest.update(salt);
            byte[] raw = digest.digest(passcode.getBytes("UTF-8"));
            for (int i = 0; i < 500; i++) {
                digest.reset();
                digest.update(salt);
                raw = digest.digest(raw);
            }
            return raw;
        }
    }
}
