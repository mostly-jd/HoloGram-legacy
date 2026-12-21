package org.hologram.messenger.util;

import java.io.File;
import java.io.IOException;
import java.util.Arrays;

public final class VoiceRecording {
    public static final int MAX_SECONDS = 600;
    private static final int RATE = PcmMicrophone.RATE;
    private volatile boolean stopping;
    private volatile boolean cancelled;

    public void stop(boolean cancel) {
        cancelled |= cancel;
        stopping = true;
    }

    public int record(File destination) throws IOException {
        long encoder = NativeMedia.openVoiceEncoder();
        if (encoder == 0L) throw new IOException("Opus encoder unavailable");
        PcmMicrophone microphone = null;
        try {
            if (stopping) return 0;
            microphone = PcmMicrophone.open();
            short[] pcm = new short[320];
            byte[] packet = new byte[1275];
            int fill = 0;
            int actual = 0;
            int encoded = 0;
            int delay = NativeMedia.voiceLookahead(encoder);
            try (OggOpusWriter writer = new OggOpusWriter(destination, delay * 3)) {
                while (!stopping && actual < MAX_SECONDS * RATE) {
                    int read = microphone.read(pcm, fill, pcm.length - fill);
                    if (read <= 0) throw new IOException("Microphone read failed");
                    fill += read;
                    actual += read;
                    if (fill == pcm.length) {
                        writeFrame(writer, encoder, pcm, packet);
                        encoded += pcm.length;
                        fill = 0;
                    }
                }
                if (cancelled || actual < RATE / 4) return 0;
                Arrays.fill(pcm, fill, pcm.length, (short) 0);
                while (encoded < actual + delay) {
                    writeFrame(writer, encoder, pcm, packet);
                    encoded += pcm.length;
                    Arrays.fill(pcm, (short) 0);
                }
                writer.finish((actual + (long) delay) * 3L);
                return (actual + RATE - 1) / RATE;
            }
        } finally {
            if (microphone != null) microphone.close();
            NativeMedia.closeVoiceEncoder(encoder);
        }
    }

    private static void writeFrame(OggOpusWriter writer, long encoder, short[] pcm, byte[] packet) throws IOException {
        writer.packet(packet, NativeMedia.encodeVoice(encoder, pcm, packet));
    }
}
