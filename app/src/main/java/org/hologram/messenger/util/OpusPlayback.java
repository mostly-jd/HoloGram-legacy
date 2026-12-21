package org.hologram.messenger.util;

import java.io.BufferedInputStream;
import java.io.BufferedOutputStream;
import java.io.DataInputStream;
import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import java.nio.charset.Charset;

/** Dalvik-era Android's player cannot decode Telegram Opus. Convert only the selected note. */
public final class OpusPlayback {
    private static final Charset ASCII = Charset.forName("US-ASCII");

    private OpusPlayback() {}

    public static File toWave(File source, File cacheDirectory, InterruptCheck interrupted) throws IOException {
        long decoder = NativeMedia.openVoiceDecoder();
        if (decoder == 0L) throw new IOException("Opus decoder unavailable");
        File out = null;
        boolean complete = false;
        try {
            out = File.createTempFile("voice-play-", ".wav", cacheDirectory);
            int pcmBytes = decode(source, out, decoder, interrupted);
            if (pcmBytes <= 0) throw new IOException("No voice frames");
            try (RandomAccessFile writer = new RandomAccessFile(out, "rw")) {
                writer.seek(4);
                writer.writeInt(Integer.reverseBytes(pcmBytes + 36));
                writer.seek(40);
                writer.writeInt(Integer.reverseBytes(pcmBytes));
            }
            complete = true;
            return out;
        } finally {
            NativeMedia.closeVoiceDecoder(decoder);
            if (!complete && out != null) out.delete();
        }
    }

    public interface InterruptCheck { boolean stopped(); }

    private static int decode(File source, File target, long decoder, InterruptCheck interrupted) throws IOException {
        try (DataInputStream in = new DataInputStream(new BufferedInputStream(new FileInputStream(source)));
             BufferedOutputStream out = new BufferedOutputStream(new FileOutputStream(target))) {
            ByteBuffer wave = ByteBuffer.allocate(44).order(ByteOrder.LITTLE_ENDIAN);
            wave.put("RIFF".getBytes(ASCII)).putInt(0).put("WAVEfmt ".getBytes(ASCII)).putInt(16)
                    .putShort((short) 1).putShort((short) 1).putInt(16000).putInt(32000)
                    .putShort((short) 2).putShort((short) 16).put("data".getBytes(ASCII)).putInt(0);
            out.write(wave.array());
            byte[] header = new byte[27];
            byte[] laces = new byte[255];
            byte[] packet = new byte[65536];
            short[] pcm = new short[1920];
            byte[] samples = new byte[pcm.length * 2];
            int length = 0, packets = 0, skipped = 0, skip = 0, bytes = 0;
            long decoded = 0;
            boolean eos = false;
            while (!eos) {
                if (interrupted.stopped()) throw new IOException("Voice playback cancelled");
                in.readFully(header);
                if (header[0] != 'O' || header[1] != 'g' || header[2] != 'g' || header[3] != 'S' || header[4] != 0) {
                    throw new IOException("Invalid Ogg page");
                }
                ByteBuffer page = ByteBuffer.wrap(header).order(ByteOrder.LITTLE_ENDIAN);
                eos = (header[5] & 4) != 0;
                long end = eos ? Math.max(0L, page.getLong(6)) / 3L : Long.MAX_VALUE;
                int count = header[26] & 255;
                in.readFully(laces, 0, count);
                for (int i = 0; i < count; i++) {
                    int n = laces[i] & 255;
                    if (length + n > packet.length) throw new IOException("Ogg packet too large");
                    in.readFully(packet, length, n);
                    length += n;
                    if (n == 255) continue;
                    if (packets == 0) {
                        if (length < 19 || !"OpusHead".equals(new String(packet, 0, 8, ASCII))) throw new IOException("Not Opus audio");
                        skip = (((packet[11] & 255) << 8) | (packet[10] & 255)) / 3;
                    } else if (packets >= 2) {
                        int got = NativeMedia.decodeVoice(decoder, packet, length, pcm);
                        if (got < 0) throw new IOException("Invalid Opus frame");
                        int usable = (int) Math.max(0L, Math.min(got, end - decoded));
                        int offset = Math.min(usable, skip - skipped);
                        skipped += offset;
                        int written = 0;
                        for (int j = offset; j < usable; j++) {
                            samples[written++] = (byte) pcm[j];
                            samples[written++] = (byte) (pcm[j] >> 8);
                        }
                        if (bytes > 128 * 1024 * 1024 - written) throw new IOException("Voice file is too long for legacy playback");
                        out.write(samples, 0, written);
                        bytes += written;
                        decoded += got;
                    }
                    length = 0;
                    packets++;
                }
            }
            return bytes;
        }
    }
}
