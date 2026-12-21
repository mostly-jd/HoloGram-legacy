package org.hologram.messenger.util;

import android.content.ContentProvider;
import android.content.ContentValues;
import android.database.Cursor;
import android.database.MatrixCursor;
import android.net.Uri;
import android.os.ParcelFileDescriptor;
import android.provider.OpenableColumns;
import android.util.LruCache;

import java.io.File;
import java.io.FileNotFoundException;
import java.util.UUID;

/** Read-only, per-file URI grants for external viewers. */
public final class MediaFileProvider extends ContentProvider {
    private static final String AUTHORITY = "org.hologram.messenger.media";
    private static final LruCache<String, Entry> SHARED = new LruCache<>(32);

    private static final class Entry {
        final File file;
        final String type;
        Entry(File file, String type) { this.file = file; this.type = type; }
    }

    public static Uri share(String path, String mime) {
        String key = UUID.randomUUID().toString();
        SHARED.put(key, new Entry(new File(path), mime));
        return new Uri.Builder().scheme("content").authority(AUTHORITY).appendPath(key).build();
    }

    @Override public boolean onCreate() { return true; }

    private Entry entry(Uri uri) {
        return AUTHORITY.equals(uri.getAuthority()) && uri.getPathSegments().size() == 1 ? SHARED.get(uri.getLastPathSegment()) : null;
    }

    @Override public ParcelFileDescriptor openFile(Uri uri, String mode) throws FileNotFoundException {
        Entry entry = entry(uri);
        if (entry == null || !"r".equals(mode) || !entry.file.isFile()) throw new FileNotFoundException();
        return ParcelFileDescriptor.open(entry.file, ParcelFileDescriptor.MODE_READ_ONLY);
    }

    @Override public Cursor query(Uri uri, String[] columns, String selection, String[] args, String order) {
        Entry entry = entry(uri);
        if (entry == null) return null;
        String[] projection = columns == null ? new String[]{OpenableColumns.DISPLAY_NAME, OpenableColumns.SIZE} : columns;
        MatrixCursor cursor = new MatrixCursor(projection, 1);
        Object[] values = new Object[projection.length];
        for (int i = 0; i < projection.length; i++) {
            if (OpenableColumns.DISPLAY_NAME.equals(projection[i])) values[i] = entry.file.getName();
            else if (OpenableColumns.SIZE.equals(projection[i])) values[i] = entry.file.length();
        }
        cursor.addRow(values);
        return cursor;
    }

    @Override public String getType(Uri uri) { Entry entry = entry(uri); return entry == null ? null : entry.type; }
    @Override public Uri insert(Uri uri, ContentValues values) { throw new UnsupportedOperationException(); }
    @Override public int delete(Uri uri, String selection, String[] args) { throw new UnsupportedOperationException(); }
    @Override public int update(Uri uri, ContentValues values, String selection, String[] args) { throw new UnsupportedOperationException(); }
}
