package org.hologram.messenger.util;

import android.media.MediaCodec;
import android.media.MediaCodecInfo;
import android.media.MediaCodecList;
import android.media.MediaFormat;
import android.os.SystemClock;

import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;

/** Byte-buffer camera recording works without an encoder surface on Jelly Bean. */
public final class RoundVideoRecording {
    public static final int SIDE = 320;
    public static final int MAX_SECONDS = 60;
    private static final long FRAME_INTERVAL_US = 66666L;
    private static final long CAPTURE_US = 59600000L;
    private static final String AVC = "video/avc";
    private static final String AAC = "audio/mp4a-latm";

    private final SquareFrame square;
    private byte[] latest;
    private byte[] working;
    private long latestPts = -1L;
    private long nextFrame;
    private volatile long startedAt;
    private volatile boolean stopping;
    private volatile boolean cancelled;

    public RoundVideoRecording(int width, int height, int rotation, boolean mirror) {
        square = new SquareFrame(width, height, rotation, mirror);
        latest = new byte[width * height * 3 / 2];
        working = new byte[latest.length];
    }

    public void stop(boolean cancel) {
        cancelled |= cancel;
        stopping = true;
    }

    public synchronized void previewFrame(byte[] pixels) {
        long start = startedAt;
        if (start == 0L || stopping || pixels.length < latest.length) return;
        long pts = (System.nanoTime() - start) / 1000L;
        if (pts > CAPTURE_US || pts + 4000L < nextFrame) return;
        System.arraycopy(pixels, 0, latest, 0, latest.length);
        nextFrame = Math.max(nextFrame + FRAME_INTERVAL_US, pts + FRAME_INTERVAL_US / 2);
        latestPts = pts;
    }

    private synchronized long takeFrame() {
        long value = latestPts;
        if (value < 0) return -1;
        byte[] swap = working;
        working = latest;
        latest = swap;
        latestPts = -1L;
        return value;
    }

    public int record(File output) throws IOException {
        Encoder video = null, audio = null;
        PcmMicrophone microphone = null;
        try (RoundVideoMuxer writer = RoundVideoMuxer.open(output, SIDE)) {
            video = openVideo();
            MediaFormat format = MediaFormat.createAudioFormat(AAC, LegacyMp4Writer.AUDIO_RATE, 1);
            format.setInteger(MediaFormat.KEY_AAC_PROFILE, MediaCodecInfo.CodecProfileLevel.AACObjectLC);
            format.setInteger(MediaFormat.KEY_BIT_RATE, 32000);
            format.setInteger(MediaFormat.KEY_MAX_INPUT_SIZE, 4096);
            audio = Encoder.open(MediaCodec.createEncoderByType(AAC), format, false, false);
            if (stopping) return 0;
            microphone = PcmMicrophone.open();
            byte[] pcm = new byte[2048];
            byte[] cropped = new byte[SIDE * SIDE * 3 / 2];
            long soundSamples = 0;
            long videoPts = -1;
            startedAt = System.nanoTime();
            while (!stopping && (System.nanoTime() - startedAt) / 1000L < CAPTURE_US) {
                video.drain(writer, 0L);
                audio.drain(writer, 0L);
                if (video.input >= 0 || video.acquire()) {
                    long pts = takeFrame();
                    if (pts >= 0) {
                        square.convert(working, cropped, video.planar);
                        video.queue(cropped, cropped.length, pts);
                        videoPts = pts;
                    }
                }
                if (audio.acquire()) {
                    int capacity = Math.min(pcm.length, audio.inputCapacity()) & ~1;
                    if (capacity == 0) throw new IOException("AAC buffer unavailable");
                    int n = microphone.readBytes(pcm, capacity);
                    if (n <= 0) throw new IOException("Microphone read failed");
                    n &= ~1;
                    audio.queue(pcm, n, soundSamples * 1000000L / LegacyMp4Writer.AUDIO_RATE);
                    soundSamples += n / 2;
                } else SystemClock.sleep(5L);
            }
            startedAt = 0L;
            if (cancelled || videoPts < 0 || soundSamples < LegacyMp4Writer.AUDIO_RATE / 3) return 0;
            long end = SystemClock.uptimeMillis() + 5000L;
            video.end(writer, end, videoPts + FRAME_INTERVAL_US);
            audio.end(writer, end, soundSamples * 1000000L / LegacyMp4Writer.AUDIO_RATE);
            while (!video.ended || !audio.ended) {
                if (cancelled) return 0;
                if (SystemClock.uptimeMillis() > end) throw new IOException("Could not finish recording");
                if (!video.ended) video.drain(writer, 5000L);
                if (!audio.ended) audio.drain(writer, 5000L);
            }
            writer.finish();
        } finally {
            startedAt = 0L;
            if (microphone != null) microphone.close();
            if (video != null) video.release();
            if (audio != null) audio.release();
        }
        return RoundVideoMuxer.verify(output, SIDE);
    }

    private static Encoder openVideo() throws IOException {
        int[] supported = {MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420SemiPlanar,
                MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar, 39, 0x7fa30c00};
        for (int i = 0; i < MediaCodecList.getCodecCount(); i++) {
            MediaCodecInfo info = MediaCodecList.getCodecInfoAt(i);
            if (!info.isEncoder()) continue;
            MediaCodecInfo.CodecCapabilities caps;
            try { caps = info.getCapabilitiesForType(AVC); }
            catch (IllegalArgumentException ignored) { continue; }
            for (int color : supported) {
                boolean available = false;
                for (int advertised : caps.colorFormats) if (advertised == color) available = true;
                if (!available) continue;
                boolean planar = color == MediaCodecInfo.CodecCapabilities.COLOR_FormatYUV420Planar;
                // Some KitKat OMX encoders reject a profile/level parameter while accepting defaults,
                // and others need an explicit baseline profile. Try the supported combinations.
                for (int variant = 0; variant < 3; variant++) {
                    MediaFormat format = MediaFormat.createVideoFormat(AVC, SIDE, SIDE);
                    format.setInteger(MediaFormat.KEY_COLOR_FORMAT, color);
                    format.setInteger(MediaFormat.KEY_BIT_RATE, 440000);
                    format.setInteger(MediaFormat.KEY_FRAME_RATE, 15);
                    format.setInteger(MediaFormat.KEY_I_FRAME_INTERVAL, 2);
                    if (variant == 1) {
                        format.setInteger("profile", MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
                    } else if (variant == 2) {
                        format.setInteger("profile", MediaCodecInfo.CodecProfileLevel.AVCProfileBaseline);
                        format.setInteger("level", MediaCodecInfo.CodecProfileLevel.AVCLevel31);
                    }
                    try { return Encoder.open(createCodec(info.getName()), format, true, planar); }
                    catch (IOException | RuntimeException ignored) { /* Try the next encoder. */ }
                }
            }
        }
        throw new IOException("No compatible H.264 encoder");
    }

    // New SDK stubs declare IOException here; API 16 stubs did not.
    private static MediaCodec createCodec(String name) throws IOException { return MediaCodec.createByCodecName(name); }

    private static final class Encoder {
        final MediaCodec codec;
        final boolean video;
        final boolean planar;
        final ByteBuffer[] inputs;
        ByteBuffer[] outputs;
        final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        int input = -1;
        boolean ended;

        private Encoder(MediaCodec codec, boolean video, boolean planar) {
            this.codec = codec;
            this.video = video;
            this.planar = planar;
            inputs = codec.getInputBuffers();
            outputs = codec.getOutputBuffers();
        }

        static Encoder open(MediaCodec codec, MediaFormat format, boolean video, boolean planar) {
            try {
                codec.configure(format, null, null, MediaCodec.CONFIGURE_FLAG_ENCODE);
                codec.start();
                return new Encoder(codec, video, planar);
            } catch (RuntimeException e) {
                codec.release();
                throw e;
            }
        }

        boolean acquire() {
            if (input < 0) input = codec.dequeueInputBuffer(0L);
            return input >= 0;
        }

        int inputCapacity() { return inputs[input].capacity(); }

        void queue(byte[] buf, int length, long pts) throws IOException {
            ByteBuffer target = inputs[input];
            target.clear();
            if (length > target.remaining()) throw new IOException("Encoder input buffer too small");
            target.put(buf, 0, length);
            codec.queueInputBuffer(input, 0, length, pts, 0);
            input = -1;
        }

        void end(RoundVideoMuxer writer, long deadline, long pts) throws IOException {
            while (!acquire()) {
                if (SystemClock.uptimeMillis() > deadline) throw new IOException("Encoder would not stop");
                drain(writer, 3000L);
            }
            codec.queueInputBuffer(input, 0, 0, pts, MediaCodec.BUFFER_FLAG_END_OF_STREAM);
            input = -1;
        }

        void drain(RoundVideoMuxer writer, long timeout) throws IOException {
            while (!ended) {
                int index = codec.dequeueOutputBuffer(info, timeout);
                if (index == MediaCodec.INFO_TRY_AGAIN_LATER) return;
                if (index == MediaCodec.INFO_OUTPUT_BUFFERS_CHANGED) {
                    outputs = codec.getOutputBuffers();
                } else if (index == MediaCodec.INFO_OUTPUT_FORMAT_CHANGED) {
                    writer.format(video, codec.getOutputFormat());
                } else if (index >= 0) {
                    try {
                        if (info.size > 0) {
                            ByteBuffer data = outputs[index];
                            data.clear();
                            data.position(info.offset);
                            data.limit(info.offset + info.size);
                            if ((info.flags & MediaCodec.BUFFER_FLAG_CODEC_CONFIG) != 0) {
                                writer.config(video, data);
                            } else writer.sample(video, data, info.presentationTimeUs, info.flags);
                        }
                        ended = (info.flags & MediaCodec.BUFFER_FLAG_END_OF_STREAM) != 0;
                    } finally {
                        codec.releaseOutputBuffer(index, false);
                    }
                } else return;
                timeout = 0L;
            }
        }

        void release() {
            try { codec.stop(); } catch (RuntimeException ignored) {}
            codec.release();
        }
    }

    /** Precomputed crop, rotation and circle mask; Android Camera supplies NV21 (VU order). */
    static final class SquareFrame {
        private final int[] luma = new int[SIDE * SIDE];
        private final int[] chroma = new int[SIDE * SIDE / 4];

        SquareFrame(int width, int height, int rotation, boolean mirror) {
            int crop = Math.min(width, height);
            int left = (width - crop) / 2;
            int top = (height - crop) / 2;
            for (int y = 0; y < SIDE; y++) for (int x = 0; x < SIDE; x++) {
                int dx = x * 2 + 1 - SIDE, dy = y * 2 + 1 - SIDE;
                boolean inside = dx * dx + dy * dy <= SIDE * SIDE;
                int a = mirror ? SIDE - 1 - x : x;
                int px, py;
                switch (rotation) {
                    case 90: px = y; py = SIDE - 1 - a; break;
                    case 180: px = SIDE - 1 - a; py = SIDE - 1 - y; break;
                    case 270: px = SIDE - 1 - y; py = a; break;
                    default: px = a; py = y;
                }
                int sx = left + px * crop / SIDE;
                int sy = top + py * crop / SIDE;
                luma[y * SIDE + x] = inside ? sy * width + sx : -1;
                if ((x & 1) == 0 && (y & 1) == 0) {
                    chroma[(y / 2) * (SIDE / 2) + x / 2] = inside ? width * height + (sy / 2) * width + (sx & ~1) : -1;
                }
            }
        }

        void convert(byte[] nv21, byte[] sample, boolean planar) {
            for (int i = 0; i < luma.length; i++) sample[i] = luma[i] >= 0 ? nv21[luma[i]] : 16;
            for (int i = 0; i < chroma.length; i++) {
                int at = chroma[i];
                byte u = at < 0 ? (byte) 128 : nv21[at + 1];
                byte v = at < 0 ? (byte) 128 : nv21[at];
                if (planar) {
                    sample[luma.length + i] = u;
                    sample[luma.length + chroma.length + i] = v;
                } else {
                    sample[luma.length + i * 2] = u;
                    sample[luma.length + i * 2 + 1] = v;
                }
            }
        }
    }
}
