package org.hologram.messenger.ui;

import android.Manifest;
import android.app.ActionBar;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.ImageFormat;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.SurfaceTexture;
import android.hardware.Camera;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.SystemClock;
import android.util.Log;
import android.view.Gravity;
import android.view.MenuItem;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.ScrollView;
import android.widget.TextView;

import org.hologram.messenger.R;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.service.MusicPlaybackService;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.util.RoundVideoRecording;
import org.hologram.messenger.util.VoiceRecording;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;

@SuppressWarnings("deprecation")
public final class RecordingActivity extends Activity implements TextureView.SurfaceTextureListener {
    public static final String EXTRA_VIDEO = "record_video";
    public static final String EXTRA_CHAT_ID = "record_chat_id";
    public static final String EXTRA_REPLY_ID = "record_reply_id";
    public static final String EXTRA_TOPIC_ID = "record_topic_id";
    public static final String EXTRA_THREAD_ID = "record_thread_id";
    private static final int PERMISSIONS = 303;

    private final Handler main = new Handler(Looper.getMainLooper());
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (job == null || stopping) return;
            int secs = (int) ((SystemClock.elapsedRealtime() - startedAt) / 1000L);
            int max = video ? RoundVideoRecording.MAX_SECONDS : VoiceRecording.MAX_SECONDS;
            status.setText(getString(R.string.record_elapsed, time(Math.min(max, secs)), time(max)));
            if (secs >= max) stop(false);
            else main.postDelayed(this, 250L);
        }
    };
    private boolean video, resumed, stopping, destroyed, transferred, previewVoice;
    private int cameraId = -1;
    private boolean requestedPermissions, waitingForPermissions;
    private String sendingTag;
    private Camera camera;
    private TextureView preview;
    private int frameWidth, frameHeight, rotation;
    private boolean front;
    private File result;
    private int duration;
    private long startedAt;
    private volatile Job job;
    private TextView status;
    private Button record, play, send, flip;

    private static final class Job {
        final RoundVideoRecording round;
        final VoiceRecording voice;
        final File file;
        volatile boolean discarded;

        Job(File file, RoundVideoRecording round) {
            this.file = file;
            this.round = round;
            voice = round == null ? new VoiceRecording() : null;
        }

        void stop(boolean cancel) {
            discarded |= cancel;
            if (round != null) round.stop(cancel);
            else voice.stop(cancel);
        }

        int run() throws IOException { return round == null ? voice.record(file) : round.record(file); }
    }

    @Override protected void onCreate(Bundle state) {
        ThemeManager.applyTheme(this);
        super.onCreate(state);
        video = getIntent().getBooleanExtra(EXTRA_VIDEO, false);
        setTitle(video ? R.string.record_telescope : R.string.record_voice);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        ActionBar bar = getActionBar();
        if (bar != null) bar.setDisplayHomeAsUpEnabled(true);

        LinearLayout body = new LinearLayout(this);
        body.setOrientation(LinearLayout.VERTICAL);
        body.setGravity(Gravity.CENTER_HORIZONTAL);
        body.setPadding(dp(12), dp(12), dp(12), dp(8));
        if (video) {
            FrameLayout cameraBox = new FrameLayout(this);
            cameraBox.setBackgroundColor(Color.BLACK);
            int size = Math.min(dp(236), getResources().getDisplayMetrics().widthPixels - dp(24));
            body.addView(cameraBox, new LinearLayout.LayoutParams(size, size));
            preview = new TextureView(this);
            preview.setSurfaceTextureListener(this);
            cameraBox.addView(preview, new FrameLayout.LayoutParams(-1, -1));
            cameraBox.addView(new PreviewMask(this), new FrameLayout.LayoutParams(-1, -1));
            if (Camera.getNumberOfCameras() > 1) flip = button(body, R.string.record_flip_camera, this::flipCamera);
        }
        status = new TextView(this);
        status.setGravity(Gravity.CENTER);
        status.setPadding(0, dp(8), 0, dp(8));
        status.setText(video ? R.string.record_camera_loading : R.string.record_ready);
        body.addView(status, new LinearLayout.LayoutParams(-1, -2));
        record = button(body, R.string.record_start, this::recordClicked);
        play = button(body, R.string.record_preview, this::review);
        send = button(body, R.string.record_send, this::sendRecording);
        updateButtons();
        ScrollView scroll = new ScrollView(this);
        scroll.addView(body);
        setContentView(scroll);
    }

    private Button button(LinearLayout body, int label, Runnable click) {
        Button button = new Button(this);
        button.setText(label);
        button.setOnClickListener(v -> click.run());
        body.addView(button, new LinearLayout.LayoutParams(-1, -2));
        return button;
    }

    private int dp(int size) { return Math.round(size * getResources().getDisplayMetrics().density); }

    private void recordClicked() {
        if (job != null) {
            stop(false);
            return;
        }
        if (sendingTag != null) return;
        if (!hasPermissions()) { requestCapturePermissions(); return; }
        if (video && camera == null) return;
        discardResult();
        File file = null;
        try {
            // TDLib may resume an upload after a process restart; a cache file is not durable enough.
            File directory = new File(getFilesDir(), "recordings");
            if (!directory.isDirectory() && !directory.mkdirs()) throw new IOException("Cannot store recordings");
            file = File.createTempFile(video ? "telescope-" : "voice-note-", video ? ".mp4" : ".ogg", directory);
            Job worker = new Job(file, video ? new RoundVideoRecording(frameWidth, frameHeight, rotation, front) : null);
            job = worker;
            stopping = false;
            startedAt = SystemClock.elapsedRealtime();
            tick.run();
            updateButtons();
            new Thread(() -> {
                int recorded = 0;
                try { recorded = worker.run(); }
                catch (IOException | RuntimeException | OutOfMemoryError | LinkageError e) {
                    Log.w("RecordingActivity", "Could not record media", e);
                }
                int seconds = recorded;
                main.post(() -> finished(worker, seconds));
            }, video ? "TelescopeCapture" : "VoiceCapture").start();
        } catch (IOException | RuntimeException | OutOfMemoryError e) {
            if (file != null) file.delete();
            job = null;
            status.setText(R.string.record_failed);
            updateButtons();
        }
    }

    private void stop(boolean cancel) {
        Job current = job;
        if (current == null) return;
        current.stop(cancel);
        stopping = true;
        main.removeCallbacks(tick);
        if (!cancel) status.setText(R.string.record_encoding);
        updateButtons();
    }

    private void finished(Job worker, int seconds) {
        if (destroyed || worker != job) {
            worker.file.delete();
            return;
        }
        job = null;
        stopping = false;
        main.removeCallbacks(tick);
        if (worker.discarded || seconds <= 0 || worker.file.length() == 0) {
            worker.file.delete();
            status.setText(worker.discarded ? R.string.record_ready : R.string.record_failed);
        } else {
            result = worker.file;
            duration = seconds;
            status.setText(getString(R.string.record_done, time(seconds)));
        }
        updateButtons();
    }

    private void updateButtons() {
        record.setText(job != null ? R.string.record_stop : (result == null ? R.string.record_start : R.string.record_again));
        boolean ready = sendingTag == null;
        boolean permitted = hasPermissions();
        if (!permitted) record.setText(R.string.record_allow_access);
        record.setEnabled(ready && !stopping && !waitingForPermissions && (!permitted || job != null || !video || camera != null));
        play.setVisibility(result == null ? View.GONE : View.VISIBLE);
        send.setVisibility(result == null ? View.GONE : View.VISIBLE);
        play.setEnabled(ready);
        send.setEnabled(ready);
        if (flip != null) flip.setEnabled(ready && job == null && permitted);
    }

    private void review() {
        if (result == null) return;
        if (video) {
            startActivity(new Intent(this, MediaViewerActivity.class)
                    .putExtra(MediaViewerActivity.EXTRA_MEDIA_TYPE, MessageItem.MEDIA_VIDEO_NOTE)
                    .putExtra(MediaViewerActivity.EXTRA_FULL_PATH, result.getAbsolutePath())
                    .putExtra(MediaViewerActivity.EXTRA_CAN_SAVE, false));
        } else {
            MessageItem note = new MessageItem(SystemClock.elapsedRealtime(), 0L);
            note.mediaType = MessageItem.MEDIA_VOICE;
            note.fullMediaPath = result.getAbsolutePath();
            note.mediaMimeType = "audio/ogg";
            note.mediaDuration = duration;
            note.isOutgoing = true;
            note.canSaveMedia = false;
            previewVoice = true;
            startActivity(MusicPlayerActivity.forSong(this, note));
        }
    }

    private void sendRecording() {
        if (result == null || sendingTag != null) return;
        long chat = getIntent().getLongExtra(EXTRA_CHAT_ID, 0L);
        long replyTo = getIntent().getLongExtra(EXTRA_REPLY_ID, 0L);
        int topicId = getIntent().getIntExtra(EXTRA_TOPIC_ID, 0);
        long threadId = getIntent().getLongExtra(EXTRA_THREAD_ID, 0L);
        TdLibManager.ActionReply sendReply = (tag, response) -> {
            if (!tag.equals(sendingTag)) return;
            sendingTag = null;
            boolean accepted = response != null && "message".equals(response.optString("@type"));
            // An explicit rejection releases our file. A timeout is ambiguous; keep it for TDLib.
            transferred |= accepted || response == null;
            if (destroyed) {
                if (!transferred) discardResult();
                return;
            }
            if (accepted) {
                setResult(RESULT_OK);
                finish();
            } else {
                if (response != null) Log.w("RecordingActivity", "Send failed: " + response);
                status.setText(response != null && response.optInt("code") != 406
                        ? response.optString("message", getString(R.string.attachment_send_failed))
                        : getString(R.string.attachment_send_failed));
                updateButtons();
            }
        };
        sendingTag = threadId > 0L
                ? TdLibManager.getInstance().sendRecordingInThread(chat, threadId, result, duration,
                        RoundVideoRecording.SIDE, video, replyTo, sendReply)
                : TdLibManager.getInstance().sendRecording(chat, result, duration, RoundVideoRecording.SIDE, video,
                        replyTo, topicId, sendReply);
        status.setText(sendingTag == null ? R.string.attachment_send_failed : R.string.message_sending);
        if (sendingTag == null) Log.w("RecordingActivity", "sendRecording returned null (chat=" + chat + " video=" + video
                + " duration=" + duration + " size=" + (result == null ? -1 : result.length()) + ")");
        updateButtons();
    }

    private void discardResult() {
        if (previewVoice) {
            stopService(new Intent(this, MusicPlaybackService.class));
            previewVoice = false;
        }
        if (!transferred && sendingTag == null && result != null) result.delete();
        result = null;
        transferred = false;
    }

    @Override protected void onResume() {
        super.onResume();
        resumed = true;
        if (!hasPermissions()) {
            status.setText(video ? R.string.record_camera_permission : R.string.record_mic_permission);
            if (!requestedPermissions) requestCapturePermissions();
        } else if (preview != null && preview.isAvailable()) openCamera(preview.getSurfaceTexture());
        else if (!video && result == null && job == null) status.setText(R.string.record_ready);
        updateButtons();
    }

    private boolean hasPermissions() {
        return Build.VERSION.SDK_INT < 23 || (checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED
                && (!video || checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED));
    }

    private void requestCapturePermissions() {
        if (Build.VERSION.SDK_INT < 23 || waitingForPermissions || hasPermissions()) return;
        ArrayList<String> needed = new ArrayList<>(2);
        if (checkSelfPermission(Manifest.permission.RECORD_AUDIO) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.RECORD_AUDIO);
        if (video && checkSelfPermission(Manifest.permission.CAMERA) != PackageManager.PERMISSION_GRANTED) needed.add(Manifest.permission.CAMERA);
        requestedPermissions = waitingForPermissions = true;
        requestPermissions(needed.toArray(new String[0]), PERMISSIONS);
        updateButtons();
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        if (request != PERMISSIONS) return;
        waitingForPermissions = false;
        if (hasPermissions()) {
            if (resumed && video && preview.isAvailable()) openCamera(preview.getSurfaceTexture());
            else if (!video) status.setText(R.string.record_ready);
        } else status.setText(video ? R.string.record_camera_permission : R.string.record_mic_permission);
        updateButtons();
    }

    @Override protected void onPause() {
        resumed = false;
        if (job != null) stop(true);
        releaseCamera();
        super.onPause();
    }

    @Override protected void onDestroy() {
        destroyed = true;
        main.removeCallbacks(tick);
        if (job != null) job.stop(true);
        if (sendingTag == null) discardResult();
        super.onDestroy();
    }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() != android.R.id.home) return super.onOptionsItemSelected(item);
        finish();
        return true;
    }

    @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int w, int h) { if (resumed) openCamera(surface); }
    @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int w, int h) { fitPreview(); }
    @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
    @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
        if (job != null) stop(true);
        releaseCamera();
        return true;
    }

    private void flipCamera() {
        if (job != null || sendingTag != null || !preview.isAvailable()) return;
        releaseCamera();
        cameraId = (cameraId + 1) % Camera.getNumberOfCameras();
        openCamera(preview.getSurfaceTexture());
    }

    private void openCamera(SurfaceTexture surface) {
        if (camera != null || !hasPermissions()) return;
        try {
            int count = Camera.getNumberOfCameras();
            if (count == 0) throw new IOException("No camera");
            Camera.CameraInfo info = new Camera.CameraInfo();
            if (cameraId < 0) {
                cameraId = 0;
                for (int i = 0; i < count; i++) {
                    Camera.getCameraInfo(i, info);
                    if (info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT) { cameraId = i; break; }
                }
            }
            try { camera = Camera.open(cameraId); }
            catch (RuntimeException e) {
                if (cameraId == 0) throw e;
                cameraId = 0;
                camera = Camera.open(cameraId);
            }
            Camera.getCameraInfo(cameraId, info);
            front = info.facing == Camera.CameraInfo.CAMERA_FACING_FRONT;
            int display = getWindowManager().getDefaultDisplay().getRotation();
            int degrees = display == Surface.ROTATION_90 ? 90 : (display == Surface.ROTATION_180 ? 180 : (display == Surface.ROTATION_270 ? 270 : 0));
            rotation = front ? (info.orientation + degrees) % 360 : (info.orientation - degrees + 360) % 360;
            camera.setDisplayOrientation(front ? (360 - rotation) % 360 : rotation);
            Camera.Parameters parameters = camera.getParameters();
            Camera.Size best = null;
            int score = Integer.MAX_VALUE;
            for (Camera.Size size : parameters.getSupportedPreviewSizes()) {
                if ((size.width & 1) != 0 || (size.height & 1) != 0) continue;
                int distance = Math.abs(Math.max(size.width, size.height) - 640)
                        + Math.abs(Math.min(size.width, size.height) - 480);
                if (distance < score) { best = size; score = distance; }
            }
            if (best == null) throw new IOException("No supported NV21 preview size");
            frameWidth = best.width;
            frameHeight = best.height;
            parameters.setPreviewSize(frameWidth, frameHeight);
            parameters.setPreviewFormat(ImageFormat.NV21);
            camera.setParameters(parameters);
            camera.setPreviewTexture(surface);
            fitPreview();
            int bytes = frameWidth * frameHeight * 3 / 2;
            camera.addCallbackBuffer(new byte[bytes]);
            camera.addCallbackBuffer(new byte[bytes]);
            camera.setPreviewCallbackWithBuffer((data, source) -> {
                Job recording = job;
                if (data != null && recording != null && recording.round != null) recording.round.previewFrame(data);
                if (data != null && camera == source) source.addCallbackBuffer(data);
            });
            camera.startPreview();
            if (result == null && job == null) status.setText(R.string.record_ready);
        } catch (IOException | RuntimeException e) {
            releaseCamera();
            if (result == null) status.setText(R.string.record_camera_unavailable);
        }
        updateButtons();
    }

    private void fitPreview() {
        if (camera == null || frameWidth <= 0 || frameHeight <= 0) return;
        boolean rotated = rotation % 180 != 0;
        float aspect = rotated ? frameHeight / (float) frameWidth : frameWidth / (float) frameHeight;
        Matrix transform = new Matrix();
        transform.setScale(Math.max(1f, aspect), Math.max(1f, 1f / aspect),
                preview.getWidth() * .5f, preview.getHeight() * .5f);
        preview.setTransform(transform);
    }

    private void releaseCamera() {
        Camera old = camera;
        camera = null;
        if (old == null) return;
        try { old.setPreviewCallbackWithBuffer(null); old.stopPreview(); }
        catch (RuntimeException ignored) {}
        old.release();
    }

    private static String time(int seconds) {
        String value = MessageItem.formatDuration(seconds);
        return value.isEmpty() ? "0:00" : value;
    }

    private static final class PreviewMask extends View {
        private final Path shape = new Path();
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        PreviewMask(Context context) { super(context); paint.setColor(Color.BLACK); }
        @Override protected void onSizeChanged(int w, int h, int oldW, int oldH) {
            shape.reset();
            shape.setFillType(Path.FillType.EVEN_ODD);
            shape.addRect(0, 0, w, h, Path.Direction.CW);
            shape.addCircle(w / 2f, h / 2f, Math.min(w, h) / 2f, Path.Direction.CW);
        }
        @Override protected void onDraw(Canvas canvas) { canvas.drawPath(shape, paint); }
    }
}
