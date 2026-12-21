package org.hologram.messenger.util;

import java.io.ByteArrayOutputStream;
import java.io.Closeable;
import java.io.DataOutputStream;
import java.io.File;
import java.io.IOException;
import java.io.RandomAccessFile;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.Arrays;
import java.util.List;

/** MP4 sample tables for a short baseline H.264 + AAC recording, without API 18 MediaMuxer. */
final class LegacyMp4Writer implements Closeable {
    static final int AUDIO_RATE = 16000;
    private static final int CLOCK = 1000000;
    private final RandomAccessFile file;
    private final int side;
    private final long mediaStart;
    private final Track video = new Track(66667);
    private final Track audio = new Track(64000);
    private byte[] sps, pps;
    private byte[] aacConfig = {0x14, 0x08};

    private static final class Sample {
        final int offset, size;
        final long pts;
        final boolean key;
        Sample(int offset, int size, long pts, boolean key) {
            this.offset = offset; this.size = size; this.pts = pts; this.key = key;
        }
    }

    private static final class Track {
        final List<Sample> samples = new ArrayList<>();
        final int lastDuration;
        Track(int lastDuration) { this.lastDuration = lastDuration; }
        int delta(int index) {
            if (index + 1 == samples.size()) return lastDuration;
            return (int) Math.max(1L, samples.get(index + 1).pts - samples.get(index).pts);
        }
        int duration() {
            if (samples.isEmpty()) return 0;
            return (int) (samples.get(samples.size() - 1).pts - samples.get(0).pts) + lastDuration;
        }
    }

    LegacyMp4Writer(File path, int side) throws IOException {
        this.side = side;
        file = new RandomAccessFile(path, "rw");
        try {
            file.setLength(0L);
            file.write(box("ftyp", out -> { out.writeBytes("isom"); out.writeInt(0x200); out.writeBytes("isomiso2avc1mp41"); }));
            mediaStart = file.getFilePointer();
            file.writeInt(0);
            file.writeBytes("mdat");
        } catch (IOException e) {
            file.close();
            throw e;
        }
    }

    void videoConfig(ByteBuffer config) {
        if (config == null || config.remaining() > 65535) return;
        byte[] raw = bytes(config);
        // A few camera encoders return an AVCDecoderConfigurationRecord rather than Annex B.
        if (raw.length >= 7 && raw[0] == 1 && (raw[4] & 0xfc) == 0xfc && (raw[5] & 0xe0) == 0xe0) {
            int at = 6;
            int sequenceCount = raw[5] & 31;
            for (int i = 0; i < 2; i++) {
                if (i > 0 && at >= raw.length) return;
                int count = i == 0 ? sequenceCount : raw[at++] & 255;
                for (int j = 0; j < count; j++) {
                    if (at + 2 > raw.length) return;
                    int length = ((raw[at] & 255) << 8) | (raw[at + 1] & 255);
                    at += 2;
                    if (length == 0 || length > raw.length - at) return;
                    retainConfig(Arrays.copyOfRange(raw, at, at + length));
                    at += length;
                }
            }
            return;
        }
        List<byte[]> units = nals(raw);
        for (byte[] nal : units) retainConfig(nal);
    }

    void audioConfig(ByteBuffer config) {
        if (config != null && config.remaining() >= 2 && config.remaining() <= 32) aacConfig = bytes(config);
    }

    void writeVideo(ByteBuffer input, long pts, boolean key) throws IOException {
        List<byte[]> units = nals(bytes(input));
        int offset = (int) file.getFilePointer();
        for (byte[] nal : units) {
            if (nal.length == 0) continue;
            int type = nal[0] & 31;
            if (type == 7 || type == 8) {
                retainConfig(nal);
            } else if (type != 9) {
                key |= type == 5;
                file.writeInt(nal.length);
                file.write(nal);
            }
        }
        int written = (int) file.getFilePointer() - offset;
        if (written > 0) append(video, offset, written, pts, key);
    }

    void writeAudio(ByteBuffer input, long pts) throws IOException {
        byte[] packet = bytes(input);
        if (packet.length == 0) return;
        int offset = (int) file.getFilePointer();
        file.write(packet);
        append(audio, offset, packet.length, pts, true);
    }

    private static void append(Track track, int offset, int bytes, long pts, boolean key) {
        if (!track.samples.isEmpty()) pts = Math.max(pts, track.samples.get(track.samples.size() - 1).pts + 1L);
        track.samples.add(new Sample(offset, bytes, pts, key));
    }

    private void retainConfig(byte[] nal) {
        if (nal.length < 2 || nal.length > 65535) return;
        if ((nal[0] & 31) == 7 && nal.length >= 4) sps = nal;
        if ((nal[0] & 31) == 8) pps = nal;
    }

    int finish() throws IOException {
        if (sps == null || pps == null || video.samples.isEmpty() || !video.samples.get(0).key
                || audio.samples.isEmpty()) throw new IOException("Incomplete audio/video recording");
        long end = file.getFilePointer();
        file.seek(mediaStart);
        file.writeInt((int) (end - mediaStart));
        file.seek(end);
        int duration = Math.max(video.duration(), audio.duration());
        file.write(box("moov", out -> {
            out.write(box("mvhd", movie -> {
                zeros(movie, 12);
                movie.writeInt(1000);
                movie.writeInt(toMillis(duration));
                movie.writeInt(0x10000); movie.writeShort(0x100); zeros(movie, 10);
                matrix(movie); zeros(movie, 24); movie.writeInt(3);
            }));
            out.write(track(video, true));
            out.write(track(audio, false));
        }));
        return (duration + CLOCK - 1) / CLOCK;
    }

    private byte[] track(Track track, boolean picture) throws IOException {
        return box("trak", trak -> {
            trak.write(box("tkhd", h -> {
                h.writeInt(7); zeros(h, 8); h.writeInt(picture ? 1 : 2); h.writeInt(0);
                h.writeInt(toMillis(track.duration())); zeros(h, 12); h.writeShort(picture ? 0 : 0x100); h.writeShort(0);
                matrix(h); h.writeInt(picture ? side << 16 : 0); h.writeInt(picture ? side << 16 : 0);
            }));
            trak.write(box("mdia", mdia -> {
                mdia.write(box("mdhd", h -> {
                    zeros(h, 12); h.writeInt(CLOCK); h.writeInt(track.duration()); h.writeShort(0x55c4); h.writeShort(0);
                }));
                mdia.write(box("hdlr", h -> {
                    zeros(h, 8); h.writeBytes(picture ? "vide" : "soun"); zeros(h, 12);
                    h.writeBytes(picture ? "VideoHandler" : "SoundHandler"); h.writeByte(0);
                }));
                mdia.write(box("minf", minf -> {
                    minf.write(box(picture ? "vmhd" : "smhd", h -> {
                        h.writeInt(picture ? 1 : 0); zeros(h, picture ? 8 : 4);
                    }));
                    minf.write(box("dinf", d -> d.write(box("dref", h -> {
                        h.writeInt(0); h.writeInt(1); h.write(box("url ", url -> url.writeInt(1)));
                    }))));
                    minf.write(sampleTable(track, picture));
                }));
            }));
        });
    }

    private byte[] sampleTable(Track track, boolean picture) throws IOException {
        return box("stbl", stbl -> {
            stbl.write(box("stsd", h -> {
                h.writeInt(0); h.writeInt(1); h.write(picture ? videoDescription() : audioDescription());
            }));
            stbl.write(box("stts", h -> {
                h.writeInt(0);
                int count = track.samples.size();
                h.writeInt(count);
                for (int i = 0; i < count; i++) { h.writeInt(1); h.writeInt(track.delta(i)); }
            }));
            stbl.write(box("stsc", h -> {
                h.writeInt(0); h.writeInt(1); h.writeInt(1); h.writeInt(1); h.writeInt(1);
            }));
            stbl.write(box("stsz", h -> {
                h.writeInt(0); h.writeInt(0); h.writeInt(track.samples.size());
                for (Sample sample : track.samples) h.writeInt(sample.size);
            }));
            stbl.write(box("stco", h -> {
                h.writeInt(0); h.writeInt(track.samples.size());
                for (Sample sample : track.samples) h.writeInt(sample.offset);
            }));
            if (picture) stbl.write(box("stss", h -> {
                int count = 0;
                for (Sample sample : track.samples) if (sample.key) count++;
                h.writeInt(0); h.writeInt(count);
                for (int i = 0; i < track.samples.size(); i++) if (track.samples.get(i).key) h.writeInt(i + 1);
            }));
        });
    }

    private byte[] videoDescription() throws IOException {
        return box("avc1", h -> {
            zeros(h, 6); h.writeShort(1); zeros(h, 16); h.writeShort(side); h.writeShort(side);
            h.writeInt(0x480000); h.writeInt(0x480000); h.writeInt(0); h.writeShort(1);
            zeros(h, 32); h.writeShort(24); h.writeShort(-1);
            h.write(box("avcC", c -> {
                c.writeByte(1); c.write(sps, 1, 3); c.writeByte(255); c.writeByte(225);
                c.writeShort(sps.length); c.write(sps); c.writeByte(1); c.writeShort(pps.length); c.write(pps);
            }));
        });
    }

    private byte[] audioDescription() throws IOException {
        byte[] details = descriptor(4, c -> {
            c.writeByte(0x40); c.writeByte(0x15); zeros(c, 3); c.writeInt(32000); c.writeInt(32000);
            c.write(descriptor(5, a -> a.write(aacConfig)));
        });
        return box("mp4a", h -> {
            zeros(h, 6); h.writeShort(1); zeros(h, 8); h.writeShort(1); h.writeShort(16); zeros(h, 4);
            h.writeInt(AUDIO_RATE << 16);
            h.write(box("esds", e -> {
                e.writeInt(0);
                e.write(descriptor(3, es -> {
                    es.writeShort(2); es.writeByte(0); es.write(details); es.write(descriptor(6, sl -> sl.writeByte(2)));
                }));
            }));
        });
    }

    private interface Body { void write(DataOutputStream out) throws IOException; }

    private static byte[] descriptor(int tag, Body body) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        body.write(new DataOutputStream(payload));
        ByteArrayOutputStream result = new ByteArrayOutputStream();
        result.write(tag); result.write(payload.size()); payload.writeTo(result);
        return result.toByteArray();
    }

    private static byte[] box(String type, Body body) throws IOException {
        ByteArrayOutputStream payload = new ByteArrayOutputStream();
        body.write(new DataOutputStream(payload));
        ByteArrayOutputStream result = new ByteArrayOutputStream(payload.size() + 8);
        DataOutputStream out = new DataOutputStream(result);
        out.writeInt(payload.size() + 8); out.writeBytes(type); payload.writeTo(out);
        return result.toByteArray();
    }

    private static int toMillis(int us) { return (us + 999) / 1000; }
    private static void zeros(DataOutputStream out, int length) throws IOException { out.write(new byte[length]); }
    private static void matrix(DataOutputStream out) throws IOException {
        out.writeInt(0x10000); out.writeInt(0); out.writeInt(0);
        out.writeInt(0); out.writeInt(0x10000); out.writeInt(0);
        out.writeInt(0); out.writeInt(0); out.writeInt(0x40000000);
    }

    private static byte[] bytes(ByteBuffer source) {
        ByteBuffer copy = source.duplicate();
        byte[] data = new byte[copy.remaining()]; copy.get(data); return data;
    }

    private static List<byte[]> nals(byte[] bytes) {
        List<byte[]> out = new ArrayList<>();
        // An AVCC length between 256 and 511 also begins with 00 00 01. Validate
        // the complete length-prefixed sample before interpreting start codes.
        if (hasLengths(bytes)) {
            int next = 0;
            while (next < bytes.length) {
                int size = length(bytes, next);
                next += 4;
                out.add(Arrays.copyOfRange(bytes, next, next + size));
                next += size;
            }
            return out;
        }
        int head = marker(bytes, 0);
        if (head == 0) {
            out.add(bytes);
            return out;
        }
        int start = head;
        for (int i = head; i < bytes.length; i++) {
            int mark = marker(bytes, i);
            if (mark == 0) continue;
            if (i > start) out.add(Arrays.copyOfRange(bytes, start, i));
            start = i + mark; i += mark - 1;
        }
        if (start < bytes.length) out.add(Arrays.copyOfRange(bytes, start, bytes.length));
        return out;
    }

    private static boolean hasLengths(byte[] data) {
        int offset = 0;
        while (data.length - offset >= 5) {
            int size = length(data, offset);
            offset += 4;
            int header = data[offset] & 255;
            if (size <= 0 || size > data.length - offset || header >= 128 || (header & 31) == 0) return false;
            offset += size;
        }
        return offset > 0 && offset == data.length;
    }

    private static int length(byte[] data, int offset) {
        return (data[offset] & 255) << 24 | (data[offset + 1] & 255) << 16
                | (data[offset + 2] & 255) << 8 | (data[offset + 3] & 255);
    }

    private static int marker(byte[] data, int i) {
        if (i + 2 >= data.length || data[i] != 0 || data[i + 1] != 0) return 0;
        if (data[i + 2] == 1) return 3;
        return i + 3 < data.length && data[i + 2] == 0 && data[i + 3] == 1 ? 4 : 0;
    }

    @Override public void close() throws IOException { file.close(); }
}
