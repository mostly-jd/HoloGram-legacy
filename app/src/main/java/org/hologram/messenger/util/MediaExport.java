package org.hologram.messenger.util;

import android.Manifest;
import android.annotation.TargetApi;
import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentValues;
import android.content.Context;
import android.content.pm.PackageManager;
import android.database.Cursor;
import android.media.MediaScannerConnection;
import android.net.Uri;
import android.os.Build;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.provider.MediaStore;
import android.webkit.MimeTypeMap;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.tdlib.UpdateListener;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.util.HashMap;
import java.util.Locale;
import java.util.Map;
import java.util.WeakHashMap;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/** Downloads and exports the original file. Pending saves outlive the screen that started them. */
public final class MediaExport implements UpdateListener {
    private static final long INACTIVITY_MS = 120000L;
    private static final int STORAGE_REQUEST = 302;
    private static final Map<Activity, MessageItem> STORAGE_PROMPTS = new WeakHashMap<>();
    private static final MediaExport EXPORT = new MediaExport();
    private final Handler main = new Handler(Looper.getMainLooper());
    private final ExecutorService io = Executors.newSingleThreadExecutor();
    private final Map<Integer, Save> pending = new HashMap<>();

    private static final class Save {
        final Context context;
        final String name;
        final String mime;
        final int mediaType;
        final int fileId;
        Runnable timeout;

        Save(Context context, MessageItem message) {
            this.context = context;
            name = message.mediaFileName;
            mime = message.mediaMimeType;
            mediaType = message.mediaType;
            fileId = message.fullMediaFileId;
        }
    }

    private MediaExport() {}

    public static boolean hasOriginal(MessageItem message) {
        return message != null && (message.fullMediaFileId > 0 || message.fullMediaPath != null);
    }

    public static void save(Activity context, MessageItem message) {
        Context app = context.getApplicationContext();
        if (!hasOriginal(message)) {
            toast(app, R.string.media_save_missing);
            return;
        }
        TdLibManager manager = TdLibManager.getInstance();
        if (!message.canSaveMedia || manager.isExportRestricted(message)) {
            toast(app, R.string.media_save_protected);
            return;
        }
        if (Build.VERSION.SDK_INT >= 23 && Build.VERSION.SDK_INT < 29
                && context.checkSelfPermission(Manifest.permission.WRITE_EXTERNAL_STORAGE) != PackageManager.PERMISSION_GRANTED) {
            if (STORAGE_PROMPTS.put(context, message) == null) {
                context.requestPermissions(new String[]{Manifest.permission.WRITE_EXTERNAL_STORAGE}, STORAGE_REQUEST);
            }
            return;
        }
        Save save = new Save(app, message);
        String source = message.fullMediaPath;
        if (message.chatId != 0L && message.id > 0L) {
            String tag = manager.requestMessageProperties(message.chatId, message.id, (request, result) -> {
                if (result == null || !"messageProperties".equals(result.optString("@type"))) {
                    toast(app, R.string.media_save_failed);
                } else if (!TdLibManager.permitsMessageAction(result, "can_be_saved") || manager.isExportRestricted(message)) {
                    toast(app, R.string.media_save_protected);
                } else EXPORT.start(save, source);
            });
            if (tag == null) toast(app, R.string.media_save_failed);
        } else EXPORT.start(save, source);
    }

    public static void onPermissionResult(Activity activity, int request, int[] results) {
        if (request != STORAGE_REQUEST) return;
        MessageItem message = STORAGE_PROMPTS.remove(activity);
        if (message != null && results.length > 0 && results[0] == PackageManager.PERMISSION_GRANTED) save(activity, message);
        else toast(activity, R.string.media_save_failed);
    }

    private void start(Save save, String path) {
        TdLibManager manager = TdLibManager.getInstance();
        if (!readable(path)) path = manager.getCompletedFilePath(save.fileId);
        if (readable(path)) {
            copy(save, path);
            return;
        }
        if (save.fileId <= 0) {
            toast(save.context, R.string.media_save_missing);
            return;
        }
        if (pending.containsKey(save.fileId)) return;
        if (pending.isEmpty()) manager.addListener(this);
        save.timeout = () -> onFileDownloadFailed(save.fileId);
        pending.put(save.fileId, save);
        refreshTimeout(save);
        toast(save.context, R.string.media_save_downloading);
        manager.downloadFile(save.fileId, 32);
    }

    private void refreshTimeout(Save save) {
        main.removeCallbacks(save.timeout);
        main.postDelayed(save.timeout, INACTIVITY_MS);
    }

    private Save finish(int fileId) {
        Save save = pending.remove(fileId);
        if (save != null) main.removeCallbacks(save.timeout);
        if (pending.isEmpty()) TdLibManager.getInstance().removeListener(this);
        return save;
    }

    @Override public void onFileDownloaded(int fileId, String localPath) {
        Save save = finish(fileId);
        if (save == null) return;
        if (readable(localPath)) copy(save, localPath);
        else toast(save.context, R.string.media_save_failed);
    }

    @Override public void onFileDownloadProgress(int fileId, int downloaded, int expected) {
        Save save = pending.get(fileId);
        if (save != null) refreshTimeout(save);
    }

    @Override public void onFileDownloadFailed(int fileId) {
        Save save = finish(fileId);
        if (save != null) toast(save.context, R.string.media_save_failed);
    }

    @Override public void onAuthorizationStateChanged(String state, String hint) {
        if (!"authorizationStateLoggingOut".equals(state) && !"authorizationStateClosed".equals(state)) return;
        for (Save save : pending.values()) main.removeCallbacks(save.timeout);
        pending.clear();
        TdLibManager.getInstance().removeListener(this);
    }

    private void copy(Save save, String path) {
        io.execute(() -> {
            try {
                File source = new File(path);
                String name = exportName(save.name, source.getName(), save.mime, save.mediaType);
                String location;
                if (Build.VERSION.SDK_INT >= 29) location = ScopedDownloads.copy(save, source, name);
                else {
                    File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "HoloGram");
                    location = copyOriginal(source, dir, name).getAbsolutePath();
                    MediaScannerConnection.scanFile(save.context, new String[]{location},
                            save.mime == null || save.mime.isEmpty() ? null : new String[]{save.mime}, null);
                }
                main.post(() -> Toast.makeText(save.context,
                        save.context.getString(R.string.media_saved_path, location), Toast.LENGTH_LONG).show());
            } catch (IOException | RuntimeException e) {
                main.post(() -> toast(save.context, R.string.media_save_failed));
            }
        });
    }

    @TargetApi(29)
    private static final class ScopedDownloads {
        static String copy(Save save, File source, String name) throws IOException {
            if (source.length() == 0) throw new IOException("Empty media file");
            ContentResolver resolver = save.context.getContentResolver();
            ContentValues values = new ContentValues();
            String directory = Environment.DIRECTORY_DOWNLOADS + "/HoloGram/";
            values.put(MediaStore.Downloads.DISPLAY_NAME, name);
            values.put(MediaStore.Downloads.RELATIVE_PATH, directory);
            if (save.mime != null && !save.mime.isEmpty()) values.put(MediaStore.Downloads.MIME_TYPE, save.mime);
            values.put(MediaStore.Downloads.IS_PENDING, 1);
            Uri target = resolver.insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
            if (target == null) throw new IOException("Cannot create Downloads entry");
            boolean written = false;
            try {
                try (OutputStream output = resolver.openOutputStream(target)) {
                    if (output == null) throw new IOException("Cannot open Downloads entry");
                    stream(source, output);
                }
                values.clear();
                values.put(MediaStore.Downloads.IS_PENDING, 0);
                written = resolver.update(target, values, null, null) == 1;
                if (!written) throw new IOException("Cannot publish Downloads entry");
                try (Cursor cursor = resolver.query(target, new String[]{MediaStore.Downloads.DISPLAY_NAME}, null, null, null)) {
                    if (cursor != null && cursor.moveToFirst()) return directory + cursor.getString(0);
                }
                return directory + name;
            } finally {
                if (!written) resolver.delete(target, null, null);
            }
        }
    }

    static File copyOriginal(File source, File directory, String name) throws IOException {
        if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot create Downloads folder");
        int dot = name.lastIndexOf('.');
        String stem = dot > 0 ? name.substring(0, dot) : name;
        String ext = dot > 0 ? name.substring(dot) : "";
        File temporary = File.createTempFile(".hologram-", ".part", directory);
        File target = null;
        boolean complete = false;
        try {
            copyBytes(source, temporary);
            if (temporary.length() == 0L) throw new IOException("Empty media file");
            for (int i = 1; i <= 10000; i++) {
                File candidate = new File(directory, stem + (i == 1 ? "" : " (" + i + ")") + ext);
                if (candidate.createNewFile()) {
                    target = candidate;
                    break;
                }
            }
            if (target == null) throw new IOException("Cannot save media file");
            if (!temporary.renameTo(target)) copyBytes(temporary, target);
            complete = true;
            return target;
        } finally {
            if (!complete && target != null) target.delete();
            temporary.delete();
        }
    }

    private static void copyBytes(File source, File target) throws IOException {
        try (FileOutputStream output = new FileOutputStream(target)) { stream(source, output); }
    }

    private static void stream(File source, OutputStream output) throws IOException {
        try (FileInputStream input = new FileInputStream(source)) {
            byte[] buffer = new byte[32768];
            for (int n; (n = input.read(buffer)) != -1; ) output.write(buffer, 0, n);
        }
    }

    private static String exportName(String suggested, String original, String mime, int type) {
        String name = suggested == null || suggested.trim().isEmpty() ? original : suggested;
        name = name.replaceAll("[\\\\/:*?\"<>|\\p{Cntrl}]", "_").replaceFirst("^[. ]+", "").trim();
        int dot = name.lastIndexOf('.');
        String ext = dot > 0 ? name.substring(dot) : "";
        if (ext.matches("\\.[A-Za-z0-9]{1,10}")) name = name.substring(0, dot);
        else {
            String recognized = mime == null ? null : MimeTypeMap.getSingleton().getExtensionFromMimeType(mime.toLowerCase(Locale.US));
            if (recognized != null) ext = "." + recognized;
            else if (type == MessageItem.MEDIA_PHOTO) ext = ".jpg";
            else if (type == MessageItem.MEDIA_VIDEO || type == MessageItem.MEDIA_VIDEO_NOTE) ext = ".mp4";
            else if (type == MessageItem.MEDIA_VOICE) ext = ".ogg";
            else ext = "";
        }
        if (name.isEmpty()) name = "media";
        if (name.codePointCount(0, name.length()) > 48) name = name.substring(0, name.offsetByCodePoints(0, 48));
        return name + ext;
    }

    private static boolean readable(String path) {
        if (path == null || path.isEmpty()) return false;
        File file = new File(path);
        return file.isFile() && file.canRead() && file.length() > 0;
    }

    private static void toast(Context context, int text) { Toast.makeText(context, text, Toast.LENGTH_SHORT).show(); }
}
