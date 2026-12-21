package org.hologram.messenger.util;

import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.ColorFilter;
import android.graphics.Paint;
import android.graphics.PixelFormat;
import android.graphics.Rect;
import android.graphics.RectF;
import android.graphics.drawable.Drawable;
import android.media.MediaMetadataRetriever;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.view.View;

import org.hologram.messenger.model.StickerAsset;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.tdlib.UpdateListener;
import org.json.JSONArray;
import org.json.JSONObject;

import java.io.ByteArrayOutputStream;
import java.io.FileInputStream;
import java.io.IOException;
import java.lang.ref.WeakReference;
import java.nio.charset.Charset;
import java.util.ArrayList;
import java.util.Collections;
import java.util.Set;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.zip.GZIPInputStream;

/** One shared worker for visible sticker and inline-emoji frames. */
public final class StickerArtwork extends Drawable implements View.OnAttachStateChangeListener {
    private static final Handler MAIN = new Handler(Looper.getMainLooper());
    private static final ExecutorService RENDER = Executors.newSingleThreadExecutor();
    private static final Set<StickerArtwork> VISIBLE = Collections.newSetFromMap(new WeakHashMap<StickerArtwork, Boolean>());
    private static final UpdateListener FILES = new UpdateListener() {
        @Override public void onFileDownloaded(int id, String path) {
            for (StickerArtwork art : new ArrayList<>(VISIBLE)) art.fileReady(id, path);
        }
        @Override public void onFileDownloadFailed(int id) {
            for (StickerArtwork art : new ArrayList<>(VISIBLE)) {
                if (art.asset.fileId == id) { art.fileRequested = false; art.animationFailed = true; }
            }
        }
    };
    private static int active;

    private final StickerAsset asset;
    private final boolean emoji;
    private final int size;
    private final WeakReference<View> host;
    private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG | Paint.FILTER_BITMAP_FLAG);
    private final RectF target = new RectF();
    private String path, thumbnailPath, attemptedPreview;
    private boolean fileRequested, thumbRequested, closed, registered, occupied, pending, animationFailed;
    private long nextFrame;
    private Bitmap still, frame, spare;
    private volatile int generation;

    // Only touched on the shared worker.
    private long lottie;
    private int frames;
    private double rate;
    private MediaMetadataRetriever clip;
    private long clipTime;

    public StickerArtwork(View host, StickerAsset asset, int size, boolean emoji) {
        this.asset = asset;
        this.emoji = emoji;
        this.size = Math.max(16, Math.min(192, size));
        this.host = new WeakReference<>(host);
        path = asset.path;
        thumbnailPath = asset.thumbnailPath;
        host.addOnAttachStateChangeListener(this);
    }

    public int fileId() { return asset.fileId; }

    @Override public void draw(Canvas canvas) {
        if (closed) return;
        View view = host.get();
        if (view == null) return;
        if (!registered) {
            if (VISIBLE.isEmpty()) TdLibManager.getInstance().addListener(FILES);
            VISIBLE.add(this);
            registered = true;
        }
        TdLibManager manager = TdLibManager.getInstance();
        if (thumbnailPath == null && asset.thumbnailId > 0) thumbnailPath = manager.getCompletedFilePath(asset.thumbnailId);
        if (path == null) path = manager.getCompletedFilePath(asset.fileId);
        // Older WebP decoders may fail on transparency; prefer a known thumbnail in that case.
        String preview = asset.isAnimated() ? thumbnailPath : (path == null ? thumbnailPath : path);
        if (preview != null && !preview.equals(attemptedPreview)) {
            attemptedPreview = preview;
            still = BitmapMemoryCache.getInstance().getBitmap(preview, size, size);
            if (still == null && thumbnailPath != null && !thumbnailPath.equals(preview)) {
                still = BitmapMemoryCache.getInstance().getBitmap(thumbnailPath, size, size);
            }
        }
        if (still == null && thumbnailPath == null && asset.thumbnailId > 0 && !thumbRequested) {
            thumbRequested = true;
            manager.downloadFile(asset.thumbnailId, 8);
        }

        boolean animate = asset.isAnimated() && AnimationSettings.enabled(emoji) && !animationFailed;
        if (!animate && occupied && frame != null) releaseFrames();
        boolean needFirst = asset.isAnimated() && still == null && (asset.thumbnailId <= 0 || attemptedPreview != null);
        if (!closed && view.isShown() && view.getWindowVisibility() == View.VISIBLE && view.getWindowToken() != null && !animationFailed
                && ((!asset.isAnimated() && path == null) || animate || (needFirst && frame == null))) {
            if (path == null && !fileRequested) {
                fileRequested = true;
                manager.downloadFile(asset.fileId, 8);
            } else if (path != null && asset.isAnimated() && (occupied || active < 3)) {
                if (!occupied) { occupied = true; active++; }
                schedule(path, animate);
            }
        }

        Bitmap image = frame == null ? still : frame;
        Rect bounds = getBounds();
        if (image != null && !image.isRecycled()) {
            float scale = Math.min((float) bounds.width() / image.getWidth(), (float) bounds.height() / image.getHeight());
            float w = image.getWidth() * scale, h = image.getHeight() * scale;
            target.set(bounds.exactCenterX() - w / 2f, bounds.exactCenterY() - h / 2f,
                    bounds.exactCenterX() + w / 2f, bounds.exactCenterY() + h / 2f);
            canvas.drawBitmap(image, null, target, paint);
        } else {
            paint.setColor(0xff888888);
            paint.setTextAlign(Paint.Align.CENTER);
            paint.setTextSize(Math.min(bounds.width(), bounds.height()) * 0.6f);
            canvas.drawText(asset.fallback(), bounds.exactCenterX(), bounds.exactCenterY() - (paint.ascent() + paint.descent()) / 2, paint);
        }
    }

    private void schedule(String source, boolean loop) {
        if (pending || (!loop && frame != null)) return;
        pending = true;
        int token = generation;
        long wait = Math.max(0L, nextFrame - SystemClock.uptimeMillis());
        MAIN.postDelayed(() -> {
            View view = host.get();
            if (token != generation || closed) return;
            if (view == null || view.getWindowToken() == null || !view.isShown() || view.getWindowVisibility() != View.VISIBLE) {
                releaseFrames();
                return;
            }
            Bitmap buffer = spare;
            spare = null;
            RENDER.execute(() -> {
                Bitmap ready = null;
                if (token == generation) {
                    try { ready = render(source, buffer, loop); }
                    catch (IOException | RuntimeException | OutOfMemoryError | LinkageError ignored) {}
                }
                Bitmap result = ready;
                if (result == null || !loop) closeEngine();
                MAIN.post(() -> {
                    if (token != generation || closed) return;
                    pending = false;
                    nextFrame = SystemClock.uptimeMillis() + (StickerAsset.WEBM.equals(asset.format) ? 125L : 75L);
                    if (result == null) animationFailed = true;
                    else { spare = frame; frame = result; }
                    if (result == null || !loop) freeSlot();
                    refresh();
                });
            });
        }, wait);
    }

    private Bitmap render(String source, Bitmap buffer, boolean loop) throws IOException {
        long clock = SystemClock.uptimeMillis();
        if (StickerAsset.TGS.equals(asset.format)) {
            if (lottie == 0L) {
                lottie = NativeMedia.openLottie(readTgs(source));
                frames = NativeMedia.lottieFrames(lottie);
                rate = NativeMedia.lottieRate(lottie);
                if (frames == 0 || !(rate > 0 && rate <= 120)) return null;
            }
            Bitmap bitmap = buffer == null ? Bitmap.createBitmap(size, size, Bitmap.Config.ARGB_8888) : buffer;
            int index = loop ? (int) ((long) (clock * rate / 1000.0) % frames) : 0;
            return NativeMedia.drawLottie(lottie, index, bitmap) ? bitmap : null;
        }
        if (clip == null) {
            clip = new MediaMetadataRetriever();
            try (FileInputStream in = new FileInputStream(source)) { clip.setDataSource(in.getFD()); }
            clipTime = Long.parseLong(clip.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION));
            int w = Integer.parseInt(clip.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_WIDTH));
            int h = Integer.parseInt(clip.extractMetadata(MediaMetadataRetriever.METADATA_KEY_VIDEO_HEIGHT));
            if (clipTime <= 0 || clipTime > 15000 || w <= 0 || h <= 0 || w > 640 || h > 640) return null;
        }
        return clip.getFrameAtTime((loop ? clock % clipTime : 0L) * 1000L, MediaMetadataRetriever.OPTION_CLOSEST);
    }

    private static byte[] readTgs(String path) throws IOException {
        byte[] data;
        try (GZIPInputStream in = new GZIPInputStream(new FileInputStream(path)); ByteArrayOutputStream out = new ByteArrayOutputStream()) {
            byte[] buffer = new byte[4096];
            for (int n; (n = in.read(buffer)) != -1; ) {
                if (out.size() + n > 1024 * 1024) throw new IOException("Sticker is too large");
                out.write(buffer, 0, n);
            }
            data = out.toByteArray();
        }
        int depth = 0;
        boolean quoted = false;
        for (int i = 0; i < data.length; i++) {
            byte c = data[i];
            if (quoted && c == '\\') { i++; continue; }
            if (c == '"') quoted = !quoted;
            if (quoted) continue;
            if (c == '[' || c == '{') {
                if (++depth > 96) throw new IOException("Sticker too deeply nested");
            } else if (c == ']' || c == '}') depth--;
        }
        try {
            JSONObject root = new JSONObject(new String(data, Charset.forName("UTF-8")));
            JSONArray assets = root.optJSONArray("assets");
            if (assets != null) for (int i = 0; i < assets.length(); i++) {
                JSONObject asset = assets.optJSONObject(i);
                if (asset != null && (asset.has("p") || asset.has("u"))) throw new IOException("External sticker resources unsupported");
            }
        } catch (org.json.JSONException e) { throw new IOException("Invalid TGS", e); }
        return data;
    }

    private void fileReady(int id, String local) {
        boolean changed = false;
        if (id == asset.fileId && !local.equals(path)) { path = local; changed = true; }
        if (id == asset.thumbnailId && !local.equals(thumbnailPath)) { thumbnailPath = local; changed = true; }
        if (changed) { attemptedPreview = null; refresh(); }
    }

    private void refresh() {
        invalidateSelf();
        View view = host.get();
        if (view != null) view.invalidate();
    }

    private void closeEngine() {
        if (lottie != 0L) { NativeMedia.closeLottie(lottie); lottie = 0L; }
        if (clip != null) { clip.release(); clip = null; }
    }

    private void freeSlot() { if (occupied) { occupied = false; active--; } }

    private void releaseFrames() {
        if (pending || occupied) {
            generation++;
            pending = false;
            freeSlot();
            RENDER.execute(this::closeEngine);
        }
        if (AnimationSettings.enabled(emoji)) frame = null;
        spare = null;
    }

    private void unregister() {
        if (!registered) return;
        registered = false;
        VISIBLE.remove(this);
        if (VISIBLE.isEmpty()) TdLibManager.getInstance().removeListener(FILES);
    }

    public void close() {
        closed = true;
        View view = host.get();
        if (view != null) view.removeOnAttachStateChangeListener(this);
        unregister();
        releaseFrames();
        still = frame = null;
    }

    @Override public void onViewAttachedToWindow(View v) { refresh(); }
    @Override public void onViewDetachedFromWindow(View v) {
        unregister();
        releaseFrames();
    }
    @Override public void setAlpha(int alpha) { paint.setAlpha(alpha); }
    @Override public void setColorFilter(ColorFilter filter) { paint.setColorFilter(filter); }
    @Override public int getOpacity() { return PixelFormat.TRANSLUCENT; }
}
