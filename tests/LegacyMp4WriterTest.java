package org.hologram.messenger.util;

import java.io.File;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.Arrays;

public final class LegacyMp4WriterTest {
    public static void main(String[] args) throws Exception {
        File clip = File.createTempFile("test-telescope-", ".mp4");
        byte[] key = new byte[257]; // The AVCC length starts with the same bytes as an Annex B start code.
        Arrays.fill(key, (byte) 0x44);
        key[0] = 0x65;
        byte[] audio = {0x01, 0x40, 0x11};
        try {
            try (LegacyMp4Writer writer = new LegacyMp4Writer(clip, 320)) {
                writer.videoConfig(ByteBuffer.wrap(new byte[]{0, 0, 0, 1, 0x67, 0x42, 0, 0x1e, 0, 0, 1, 0x68, 1}));
                ByteBuffer sample = ByteBuffer.allocate(4 + key.length);
                sample.putInt(key.length).put(key).flip();
                writer.writeVideo(sample, 0L, false); // Detect IDR even if the codec supplies no sync flag.
                writer.writeAudio(ByteBuffer.wrap(audio), 0L);
                if (writer.finish() != 1) throw new AssertionError("Telegram note duration is in whole seconds");
            }
            try (RandomAccessFile mp4 = new RandomAccessFile(clip, "r")) {
                int ftypSize = mp4.readInt();
                if (mp4.readInt() != 0x66747970) throw new AssertionError("Missing MP4 file type");
                mp4.seek(ftypSize);
                int mediaSize = mp4.readInt();
                if (mp4.readInt() != 0x6d646174 || mp4.readInt() != key.length) throw new AssertionError("Unchanged AVCC framing");
                byte[] recorded = new byte[key.length];
                mp4.readFully(recorded);
                if (!Arrays.equals(recorded, key)) throw new AssertionError("H.264 sample was corrupted");
                mp4.seek(ftypSize + mediaSize + 4L);
                if (mp4.readInt() != 0x6d6f6f76) throw new AssertionError("Missing track metadata");
            }
        } finally {
            clip.delete();
        }
    }
}
