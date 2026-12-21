package org.hologram.messenger.util;

import android.content.ContentResolver;
import android.content.Context;
import android.database.Cursor;
import android.net.Uri;
import android.provider.OpenableColumns;
import android.webkit.MimeTypeMap;

import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.InputStream;
import java.util.UUID;

/** Gives TDLib a readable filesystem path even when a picker only grants access to a URI. */
public final class AttachmentFile {
    public final File file;
    private final File stagingDirectory;

    private AttachmentFile(File file, File stagingDirectory) {
        this.file = file;
        this.stagingDirectory = stagingDirectory;
    }

    public static AttachmentFile open(Context context, Uri uri, String fallbackExtension) throws IOException {
        String scheme = uri.getScheme();
        if ("file".equalsIgnoreCase(scheme)) {
            String path = uri.getPath();
            File file = path == null ? null : new File(path);
            if (file != null && file.isFile() && file.canRead() && file.length() > 0) {
                return new AttachmentFile(file.getCanonicalFile(), null);
            }
            throw new IOException("The selected file is empty or unreadable");
        }
        if (!"content".equalsIgnoreCase(scheme)) throw new IOException("Unsupported attachment URI");

        ContentResolver resolver = context.getContentResolver();
        String name = displayName(resolver, uri);
        File outgoing = new File(context.getCacheDir(), "outgoing");
        File staging = new File(outgoing, UUID.randomUUID().toString());
        if (!staging.mkdirs()) throw new IOException("Could not create the attachment cache directory");
        File copy = new File(staging, safeName(resolver, uri, name, fallbackExtension));
        AttachmentFile result = new AttachmentFile(copy, staging);
        boolean complete = false;
        try {
            try (InputStream in = resolver.openInputStream(uri)) {
                if (in == null) throw new IOException("Could not open the selected file");
                try (FileOutputStream out = new FileOutputStream(copy)) {
                    byte[] buffer = new byte[16384];
                    int count;
                    while ((count = in.read(buffer)) != -1) out.write(buffer, 0, count);
                }
            }
            if (copy.length() == 0) throw new IOException("The selected file is empty");
            complete = true;
            return result;
        } finally {
            if (!complete) result.discard();
        }
    }

    /** Removes an unused copy without deleting the original file selected by the user. */
    public void discard() {
        if (stagingDirectory == null) return;
        file.delete();
        stagingDirectory.delete();
    }

    private static String displayName(ContentResolver resolver, Uri uri) {
        try (Cursor cursor = resolver.query(uri, new String[]{OpenableColumns.DISPLAY_NAME}, null, null, null)) {
            if (cursor != null && cursor.moveToFirst()) {
                int column = cursor.getColumnIndex(OpenableColumns.DISPLAY_NAME);
                if (column >= 0) return cursor.getString(column);
            }
        } catch (RuntimeException ignored) {
            // Some providers allow reading the content without supplying metadata.
        }
        return null;
    }

    private static String safeName(ContentResolver resolver, Uri uri, String displayName, String fallbackExtension) {
        String name = displayName == null ? "" : displayName.replaceAll("[\\\\/\\p{Cntrl}]", "_").trim();
        int dot = name.lastIndexOf('.');
        String extension = dot > 0 ? name.substring(dot) : "";
        if (extension.matches("\\.[A-Za-z0-9]{1,10}")) {
            name = name.substring(0, dot);
        } else {
            String mimeExtension = null;
            try {
                String mimeType = resolver.getType(uri);
                if (mimeType != null) mimeExtension = MimeTypeMap.getSingleton().getExtensionFromMimeType(mimeType);
            } catch (RuntimeException ignored) {}
            extension = mimeExtension != null && mimeExtension.matches("[A-Za-z0-9]{1,10}")
                    ? "." + mimeExtension : fallbackExtension;
        }
        if (name.length() == 0 || ".".equals(name) || "..".equals(name)) name = "attachment";
        // Bound the component length even if every code point takes four UTF-8 bytes.
        if (name.codePointCount(0, name.length()) > 56) name = name.substring(0, name.offsetByCodePoints(0, 56));
        return name + extension;
    }
}
