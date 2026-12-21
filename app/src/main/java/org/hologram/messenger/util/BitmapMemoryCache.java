package org.hologram.messenger.util;

import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.os.Handler;
import android.os.Looper;
import android.widget.ImageView;

import java.io.File;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Memory-safe RGB_565 bitmap cache tuned for Snapdragon S3/S4 Android 4.1-4.4 devices.
 * The default budget is about 1/16th of the heap and can be changed in Settings.
 */
public final class BitmapMemoryCache {

    private static BitmapMemoryCache instance;
    private final ByteLruCache<String, Bitmap> cache = new ByteLruCache<String, Bitmap>(0) {
        @Override protected long sizeOf(String key, Bitmap value) {
            return (long) value.getRowBytes() * value.getHeight() + 128L + key.length() * 2L;
        }
    };

    private BitmapMemoryCache() {}

    public static synchronized BitmapMemoryCache getInstance() {
        if (instance == null) {
            instance = new BitmapMemoryCache();
        }
        return instance;
    }

    public synchronized void applyLimits() {
        cache.setLimit(MemoryBudget.photoCapacity(cache.size()));
    }

    private static String keyOf(String path, int reqWidth, int reqHeight) {
        return path + "_" + reqWidth + "x" + reqHeight;
    }

    /** Returns an already decoded bitmap without touching the disk (safe on the UI thread). */
    public synchronized Bitmap getCached(String path, int reqWidth, int reqHeight) {
        if (path == null || path.length() == 0) return null;
        String key = keyOf(path, reqWidth, reqHeight);
        Bitmap cached = cache.get(key);
        if (cached != null && !cached.isRecycled()) return cached;
        if (cached != null) cache.remove(key);
        return null;
    }

    public synchronized Bitmap getBitmap(String path, int reqWidth, int reqHeight) {
        if (path == null || path.length() == 0) return null;
        String key = keyOf(path, reqWidth, reqHeight);
        Bitmap cached = cache.get(key);
        if (cached != null && !cached.isRecycled()) {
            return cached;
        }
        File file = new File(path);
        if (!file.exists()) return null;

        try {
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inJustDecodeBounds = true;
            BitmapFactory.decodeFile(path, opts);
            if (opts.outWidth <= 0 || opts.outHeight <= 0) return null;

            long decodeBudget = Math.max(96L * 1024L, MemoryBudget.heapLimitBytes() / 8L);
            opts.inSampleSize = calculateInSampleSize(opts, reqWidth, reqHeight, decodeBudget);
            opts.inJustDecodeBounds = false;
            opts.inPreferredConfig = Bitmap.Config.RGB_565;
            opts.inPurgeable = true;
            opts.inInputShareable = true;
            Bitmap bmp = BitmapFactory.decodeFile(path, opts);
            if (bmp != null) {
                applyLimits();
                cache.put(key, bmp);
            }
            return bmp;
        } catch (OutOfMemoryError oom) {
            cache.clear();
            return null;
        }
    }

    public synchronized void clear() {
        cache.clear();
    }

    private static int calculateInSampleSize(BitmapFactory.Options options, int reqWidth, int reqHeight, long limitBytes) {
        long maxWidth = Math.max(1, reqWidth) * 2L;
        long maxHeight = Math.max(1, reqHeight) * 2L;
        for (int sample = 1; ; sample *= 2) {
            long width = (options.outWidth + (long) sample - 1) / sample;
            long height = (options.outHeight + (long) sample - 1) / sample;
            // Some formats require 4 bytes per pixel even when RGB_565 is preferred.
            if (width <= maxWidth && height <= maxHeight && width * height <= limitBytes / 4L) {
                return sample;
            }
        }
    }

    /** Small background decoder shared by list adapters to keep scroll frames free of disk I/O. */
    public static final class AsyncLoader {
        public interface Callback { void onLoaded(Bitmap bitmap); }

        private static final Handler MAIN = new Handler(Looper.getMainLooper());
        private static final ExecutorService IO = Executors.newSingleThreadExecutor(r -> {
            Thread thread = new Thread(r, "AsyncImageLoader");
            thread.setPriority(Thread.NORM_PRIORITY - 1);
            thread.setDaemon(true);
            return thread;
        });

        private AsyncLoader() {}

        public static void load(final ImageView target, final String path,
                                final int reqWidth, final int reqHeight, final Callback callback) {
            if (target == null) return;
            if (path == null || path.isEmpty()) {
                target.setTag(null);
                target.setImageDrawable(null);
                if (callback != null) callback.onLoaded(null);
                return;
            }
            final String key = path + "#" + reqWidth + "x" + reqHeight;
            Bitmap cached = BitmapMemoryCache.getInstance().getCached(path, reqWidth, reqHeight);
            if (cached != null) {
                target.setTag(key);
                target.setImageBitmap(cached);
                if (callback != null) callback.onLoaded(cached);
                return;
            }
            Object current = target.getTag();
            if (key.equals(current)) return;
            target.setTag(key);
            target.setImageDrawable(null);
            IO.execute(() -> {
                final Bitmap bmp = BitmapMemoryCache.getInstance().getBitmap(path, reqWidth, reqHeight);
                MAIN.post(() -> {
                    if (!key.equals(target.getTag())) return;
                    if (bmp != null && !bmp.isRecycled()) target.setImageBitmap(bmp);
                    if (callback != null) callback.onLoaded(bmp);
                });
            });
        }
    }
}
