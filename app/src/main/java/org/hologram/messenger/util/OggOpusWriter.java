package org.hologram.messenger.util;

import java.io.BufferedOutputStream;
import java.io.Closeable;
import java.io.File;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.OutputStream;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;
import java.util.Random;

/** Streams 20 ms Opus frames into Ogg pages; the whole recording never enters memory. */
final class OggOpusWriter implements Closeable {
    private static final Charset ASCII = Charset.forName("US-ASCII");
    private static final int[] CRC_TABLE = new int[256];
    static {
        for (int i = 0; i < CRC_TABLE.length; i++) {
            int value = i << 24;
            for (int j = 0; j < 8; j++) value = (value << 1) ^ (value < 0 ? 0x04c11db7 : 0);
            CRC_TABLE[i] = value;
        }
    }

    private final OutputStream output;
    private final int serial = new Random().nextInt();
    private final byte[] lacing = new byte[150];
    private final byte[] body = new byte[20 * 1275];
    private int sequence;
    private int segments;
    private int bytes;
    private int packets;
    private long granule;

    OggOpusWriter(File path, int skip) throws IOException {
        output = new BufferedOutputStream(new FileOutputStream(path));
        try {
            ByteBuffer head = ByteBuffer.allocate(19).order(ByteOrder.LITTLE_ENDIAN);
            head.put("OpusHead".getBytes(ASCII)).put((byte) 1).put((byte) 1).putShort((short) skip)
                    .putInt(16000).putShort((short) 0).put((byte) 0);
            add(head.array(), head.capacity());
            page(2, 0);
            byte[] vendor = "HoloGram".getBytes(ASCII);
            ByteBuffer tags = ByteBuffer.allocate(16 + vendor.length).order(ByteOrder.LITTLE_ENDIAN);
            tags.put("OpusTags".getBytes(ASCII)).putInt(vendor.length).put(vendor).putInt(0);
            add(tags.array(), tags.capacity());
            page(0, 0);
        } catch (IOException e) {
            output.close();
            throw e;
        }
    }

    void packet(byte[] data, int length) throws IOException {
        if (length <= 0 || length > 1275) throw new IOException("Invalid Opus packet");
        if (packets == 20) page(0, granule);
        add(data, length);
        granule += 960L; // Ogg Opus uses the 48 kHz clock even when capture is 16 kHz.
    }

    void finish(long lastSample) throws IOException { page(4, lastSample); }

    private void add(byte[] data, int length) {
        int remaining = length;
        while (remaining >= 255) {
            lacing[segments++] = (byte) 255;
            remaining -= 255;
        }
        lacing[segments++] = (byte) remaining;
        System.arraycopy(data, 0, body, bytes, length);
        bytes += length;
        packets++;
    }

    private void page(int flags, long sample) throws IOException {
        ByteBuffer header = ByteBuffer.allocate(27 + segments).order(ByteOrder.LITTLE_ENDIAN);
        header.put("OggS".getBytes(ASCII)).put((byte) 0).put((byte) flags).putLong(sample)
                .putInt(serial).putInt(sequence++).putInt(0).put((byte) segments).put(lacing, 0, segments);
        int crc = 0;
        for (byte b : header.array()) crc = (crc << 8) ^ CRC_TABLE[((crc >>> 24) ^ b) & 255];
        for (int i = 0; i < bytes; i++) crc = (crc << 8) ^ CRC_TABLE[((crc >>> 24) ^ body[i]) & 255];
        header.putInt(22, crc);
        output.write(header.array());
        output.write(body, 0, bytes);
        segments = packets = bytes = 0;
    }

    @Override public void close() throws IOException { output.close(); }
}
