package org.hologram.messenger.util;

import android.media.AudioFormat;
import android.media.AudioRecord;
import android.media.MediaRecorder;

import java.io.IOException;

/** Keeps both recorders on a mono 16 kHz clock even on older 44.1/48 kHz-only microphones. */
final class PcmMicrophone {
    static final int RATE = 16000;
    private final AudioRecord source;
    private final int sourceRate;
    private final short[] input = new short[512];
    private final short[] forBytes = new short[1024];
    private int current, available, phase, sum, count;

    private PcmMicrophone(AudioRecord source, int sourceRate) {
        this.source = source;
        this.sourceRate = sourceRate;
    }

    static PcmMicrophone open() throws IOException {
        for (int rate : new int[]{RATE, 48000, 44100}) {
            AudioRecord record = null;
            try {
                int min = AudioRecord.getMinBufferSize(rate, AudioFormat.CHANNEL_IN_MONO, AudioFormat.ENCODING_PCM_16BIT);
                if (min <= 0) continue;
                record = new AudioRecord(MediaRecorder.AudioSource.MIC, rate, AudioFormat.CHANNEL_IN_MONO,
                        AudioFormat.ENCODING_PCM_16BIT, Math.max(min * 2, 4096));
                if (record.getState() == AudioRecord.STATE_INITIALIZED) {
                    record.startRecording();
                    if (record.getRecordingState() == AudioRecord.RECORDSTATE_RECORDING) return new PcmMicrophone(record, rate);
                }
            } catch (RuntimeException ignored) {}
            if (record != null) record.release();
        }
        throw new IOException("Microphone unavailable");
    }

    int read(short[] output, int offset, int length) throws IOException {
        if (sourceRate == RATE) return source.read(output, offset, length);
        int produced = 0;
        while (produced < length) {
            if (current == available) {
                available = source.read(input, 0, input.length);
                current = 0;
                if (available <= 0) throw new IOException("Microphone read failed");
            }
            sum += input[current++];
            count++;
            phase += RATE;
            if (phase >= sourceRate) {
                output[offset + produced++] = (short) (sum / count);
                phase -= sourceRate;
                sum = count = 0;
            }
        }
        return produced;
    }

    int readBytes(byte[] output, int length) throws IOException {
        int size = read(forBytes, 0, Math.min(forBytes.length, length / 2));
        if (size <= 0) return size;
        for (int i = 0; i < size; i++) {
            output[i * 2] = (byte) forBytes[i];
            output[i * 2 + 1] = (byte) (forBytes[i] >> 8);
        }
        return size * 2;
    }

    void close() {
        try { source.stop(); } catch (RuntimeException ignored) {}
        source.release();
    }
}
