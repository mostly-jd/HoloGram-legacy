package org.hologram.messenger.util;

import android.content.Context;
import android.content.SharedPreferences;
import android.os.Debug;

import java.math.BigDecimal;
import java.util.Map;

/** App-managed memory targets. Android's process and heap limits still apply. */
public final class MemoryBudget {
    public static final long MB = 1024L * 1024L;
    private static final String PREFS = "hologram_memory";
    private static final String PHOTO_KEY = "image_cache_mb";
    private static final String RAM_KEY = "ram_target_mb";
    private static final BigDecimal BYTES_PER_MB = BigDecimal.valueOf(MB);
    private static final BigDecimal MAX_BYTES = BigDecimal.valueOf(Long.MAX_VALUE);
    private static final Runtime RUNTIME = Runtime.getRuntime();
    private static final String DEFAULT_PHOTO = Long.toString(Math.max(2L, RUNTIME.maxMemory() / (16 * MB)));

    private static volatile Limits limits = new Limits(DEFAULT_PHOTO, "0");

    private MemoryBudget() {}

    private static final class Limits {
        final String photo;
        final String ram;
        final long photoBytes;
        final long ramBytes;

        Limits(String photo, String ram) {
            this.photo = photo;
            this.ram = ram;
            photoBytes = toBytes(photo);
            ramBytes = toBytes(ram);
        }
    }

    public static void load(Context context) {
        Map<String, ?> values = preferences(context).getAll();
        // Older builds stored the photo limit as an integer.
        limits = new Limits(readValue(values.get(PHOTO_KEY), DEFAULT_PHOTO), readValue(values.get(RAM_KEY), "0"));
    }

    public static void save(Context context, String photo, String ram) {
        Limits updated = new Limits(normalize(photo), normalize(ram));
        preferences(context).edit().putString(PHOTO_KEY, updated.photo).putString(RAM_KEY, updated.ram).apply();
        limits = updated;
    }

    public static String normalize(String input) {
        String text = input.trim().replace(',', '.');
        if (!text.matches("(?:[0-9]+(?:\\.[0-9]*)?|\\.[0-9]+)")) throw new NumberFormatException("Invalid MB limit");
        BigDecimal value = new BigDecimal(text);
        return value.signum() == 0 ? "0" : value.stripTrailingZeros().toPlainString();
    }

    private static long toBytes(String value) {
        BigDecimal bytes = new BigDecimal(value).multiply(BYTES_PER_MB);
        if (bytes.compareTo(MAX_BYTES) >= 0) return Long.MAX_VALUE;
        return bytes.signum() == 0 ? 0L : Math.max(1L, bytes.longValue());
    }

    private static String readValue(Object value, String fallback) {
        if (!(value instanceof String) && !(value instanceof Number)) return fallback;
        try { return normalize(value.toString()); }
        catch (NumberFormatException e) { return fallback; }
    }

    private static SharedPreferences preferences(Context context) {
        return context.getSharedPreferences(PREFS, Context.MODE_PRIVATE);
    }

    public static String photoMb() { return limits.photo; }
    public static String ramMb() { return limits.ram; }
    public static long usedJavaBytes() { return RUNTIME.totalMemory() - RUNTIME.freeMemory(); }

    public static long heapLimitBytes() {
        long requested = limits.ramBytes;
        return requested == 0 ? RUNTIME.maxMemory() : Math.min(requested, RUNTIME.maxMemory());
    }

    public static long photoCapacity(long alreadyCached) {
        long target = heapLimitBytes();
        long other = Math.max(0L, usedJavaBytes() - alreadyCached);
        long reserve = Math.max(MB / 2, target / 16);
        return Math.min(limits.photoBytes, Math.max(0L, target - other - reserve));
    }

    public static int messageWindowSize() {
        return (int) Math.max(120, Math.min(800, heapLimitBytes() / (80L * 1024L)));
    }

    public static boolean isOverRamTarget() {
        long target = limits.ramBytes;
        return target > 0 && usedJavaBytes() + Debug.getNativeHeapAllocatedSize() > target;
    }
}
