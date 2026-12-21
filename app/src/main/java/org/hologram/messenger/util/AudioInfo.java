package org.hologram.messenger.util;

import android.media.MediaMetadataRetriever;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;

/** Reads tags without decoding embedded album art. */
public final class AudioInfo {
    public final String title;
    public final String artist;
    public final int duration;

    private AudioInfo(String title, String artist, int duration) {
        this.title = title;
        this.artist = artist;
        this.duration = duration;
    }

    public static AudioInfo read(File file) {
        MediaMetadataRetriever reader = new MediaMetadataRetriever();
        try (FileInputStream in = new FileInputStream(file)) {
            reader.setDataSource(in.getFD());
            if (!"yes".equals(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_AUDIO))
                    || "yes".equals(reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_HAS_VIDEO))) return null;
            String title = tag(reader, MediaMetadataRetriever.METADATA_KEY_TITLE);
            String artist = tag(reader, MediaMetadataRetriever.METADATA_KEY_ARTIST);
            String millis = reader.extractMetadata(MediaMetadataRetriever.METADATA_KEY_DURATION);
            int duration = 0;
            if (millis != null) {
                try { duration = (int) Math.min(Integer.MAX_VALUE, Math.max(0L, Long.parseLong(millis)) / 1000L); }
                catch (NumberFormatException ignored) {}
            }
            if (title.isEmpty()) {
                String name = file.getName();
                int dot = name.lastIndexOf('.');
                title = dot > 0 ? name.substring(0, dot) : name;
            }
            return new AudioInfo(title, artist, duration);
        } catch (IOException | RuntimeException e) {
            return null;
        } finally {
            reader.release();
        }
    }

    private static String tag(MediaMetadataRetriever reader, int key) {
        String value = reader.extractMetadata(key);
        return value == null ? "" : value.trim();
    }
}
