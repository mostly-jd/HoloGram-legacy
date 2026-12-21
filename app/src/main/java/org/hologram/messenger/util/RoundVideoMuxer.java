package org.hologram.messenger.util;

import android.annotation.TargetApi;
import android.media.MediaCodec;
import android.media.MediaExtractor;
import android.media.MediaFormat;
import android.media.MediaMuxer;
import android.os.Build;

import java.io.Closeable;
import java.io.File;
import java.io.IOException;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

/** Uses the platform MP4 writer when available, with a Jelly Bean fallback. */
abstract class RoundVideoMuxer implements Closeable {
    static RoundVideoMuxer open(File file, int side) throws IOException {
        if (Build.VERSION.SDK_INT >= 18) return new Platform(file);
        return new Legacy(file, side);
    }

    abstract void format(boolean video, MediaFormat format) throws IOException;
    abstract void config(boolean video, ByteBuffer data);
    abstract void sample(boolean video, ByteBuffer data, long pts, int flags) throws IOException;
    abstract void finish() throws IOException;

    static int verify(File file, int side) throws IOException {
        MediaExtractor extractor = new MediaExtractor();
        try {
            extractor.setDataSource(file.getAbsolutePath());
            boolean audio = false, video = false;
            long durationUs = 0;
            for (int i = 0; i < extractor.getTrackCount(); i++) {
                MediaFormat format = extractor.getTrackFormat(i);
                String mime = format.getString(MediaFormat.KEY_MIME);
                if ("video/avc".equals(mime) && format.getInteger(MediaFormat.KEY_WIDTH) == side
                        && format.getInteger(MediaFormat.KEY_HEIGHT) == side) video = true;
                else if ("audio/mp4a-latm".equals(mime)) audio = true;
                else continue;
                if (format.containsKey(MediaFormat.KEY_DURATION)) {
                    durationUs = Math.max(durationUs, format.getLong(MediaFormat.KEY_DURATION));
                }
            }
            if (!video || !audio || durationUs < 250000 || durationUs > RoundVideoRecording.MAX_SECONDS * 1000000L) {
                throw new IOException("Invalid video note tracks or duration");
            }
            return (int) ((durationUs + 999999L) / 1000000L);
        } finally {
            extractor.release();
        }
    }

    private static final class Legacy extends RoundVideoMuxer {
        private final LegacyMp4Writer writer;

        Legacy(File file, int side) throws IOException { writer = new LegacyMp4Writer(file, side); }

        @Override void format(boolean video, MediaFormat format) {
            config(video, format.getByteBuffer("csd-0"));
            if (video) config(true, format.getByteBuffer("csd-1"));
        }
        @Override void config(boolean video, ByteBuffer data) {
            if (video) writer.videoConfig(data);
            else writer.audioConfig(data);
        }
        @Override void sample(boolean video, ByteBuffer data, long pts, int flags) throws IOException {
            if (video) writer.writeVideo(data, pts, (flags & MediaCodec.BUFFER_FLAG_SYNC_FRAME) != 0);
            else writer.writeAudio(data, pts);
        }
        @Override void finish() throws IOException { writer.finish(); }
        @Override public void close() throws IOException { writer.close(); }
    }

    @TargetApi(18)
    private static final class Platform extends RoundVideoMuxer {
        private static final int MAX_PENDING_BYTES = 1024 * 1024;
        private final MediaMuxer muxer;
        private final MediaCodec.BufferInfo info = new MediaCodec.BufferInfo();
        private final int[] tracks = {-1, -1};
        private final long[] lastPts = {-1, -1};
        private final List<Sample> pending = new ArrayList<>();
        private int pendingBytes;
        private boolean started;

        private static final class Sample {
            final int track, flags;
            final long pts;
            final ByteBuffer data;

            Sample(int track, ByteBuffer input, long pts, int flags) {
                this.track = track;
                data = ByteBuffer.allocateDirect(input.remaining());
                data.put(input).flip();
                this.pts = pts;
                this.flags = flags;
            }
        }

        Platform(File file) throws IOException {
            muxer = new MediaMuxer(file.getAbsolutePath(), MediaMuxer.OutputFormat.MUXER_OUTPUT_MPEG_4);
        }

        @Override void format(boolean video, MediaFormat format) {
            int track = video ? 0 : 1;
            if (tracks[track] >= 0) return;
            tracks[track] = muxer.addTrack(format);
            if (tracks[0] < 0 || tracks[1] < 0) return;
            muxer.start();
            started = true;
            for (Sample sample : pending) write(sample.track, sample.data, sample.pts, sample.flags);
            pending.clear();
        }

        @Override void config(boolean video, ByteBuffer data) { /* MediaMuxer takes CSD from the output format. */ }

        @Override void sample(boolean video, ByteBuffer data, long pts, int flags) throws IOException {
            int track = video ? 0 : 1;
            if (started) write(track, data, pts, flags);
            else {
                pendingBytes += data.remaining();
                if (pendingBytes > MAX_PENDING_BYTES || pending.size() >= 80) throw new IOException("Delayed codec format");
                pending.add(new Sample(track, data, pts, flags));
            }
        }

        private void write(int track, ByteBuffer data, long pts, int flags) {
            lastPts[track] = Math.max(pts, lastPts[track] + 1);
            info.set(data.position(), data.remaining(), lastPts[track], flags & MediaCodec.BUFFER_FLAG_SYNC_FRAME);
            muxer.writeSampleData(tracks[track], data, info);
        }

        @Override void finish() throws IOException {
            if (!started || lastPts[0] < 0 || lastPts[1] < 0) throw new IOException("Incomplete audio/video recording");
            started = false;
            muxer.stop();
        }

        @Override public void close() {
            try { muxer.release(); } catch (RuntimeException ignored) { /* An unfinished recording will be discarded. */ }
        }
    }
}
