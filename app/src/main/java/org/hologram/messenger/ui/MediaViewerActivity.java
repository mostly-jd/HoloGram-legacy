package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Matrix;
import android.graphics.Paint;
import android.graphics.Path;
import android.graphics.PointF;
import android.graphics.SurfaceTexture;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.net.Uri;
import android.os.Bundle;
import android.util.DisplayMetrics;
import android.view.GestureDetector;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.MotionEvent;
import android.view.ScaleGestureDetector;
import android.view.Surface;
import android.view.TextureView;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowManager;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.TextView;
import android.widget.Toast;

import org.hologram.messenger.R;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.tdlib.UpdateListener;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.hologram.messenger.util.MediaExport;
import org.hologram.messenger.util.MediaFileProvider;

import java.io.File;
import java.util.ArrayList;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.UUID;

public class MediaViewerActivity extends Activity implements UpdateListener {

    public static final String EXTRA_MEDIA_TYPE = "media_type";
    public static final String EXTRA_PREVIEW_PATH = "preview_path";
    public static final String EXTRA_PREVIEW_FILE_ID = "preview_file_id";
    public static final String EXTRA_FULL_PATH = "full_path";
    public static final String EXTRA_FULL_FILE_ID = "full_file_id";
    public static final String EXTRA_CAPTION = "caption";
    public static final String EXTRA_FILE_NAME = "file_name";
    public static final String EXTRA_MIME_TYPE = "mime_type";
    public static final String EXTRA_CHAT_ID = "chat_id";
    public static final String EXTRA_MESSAGE_ID = "message_id";
    public static final String EXTRA_MARK_VIEWED = "mark_viewed";
    public static final String EXTRA_CAN_SAVE = "can_save_media";
    private static final String EXTRA_ENTITIES = "caption_entities";
    private static final String EXTRA_ALBUM_TOKEN = "album_token";
    private static final String EXTRA_ALBUM_INDEX = "album_index";
    private static final Map<String, List<MessageItem>> ALBUM_SESSIONS = new HashMap<>();

    public static Intent forAlbum(Context context, List<MessageItem> album, int index) {
        String token = UUID.randomUUID().toString();
        ALBUM_SESSIONS.put(token, new ArrayList<>(album));
        return new Intent(context, MediaViewerActivity.class)
                .putExtra(EXTRA_ALBUM_TOKEN, token)
                .putExtra(EXTRA_ALBUM_INDEX, index);
    }

    public static Intent forMedia(Context context, MessageItem media) {
        boolean markViewed = !media.isOutgoing
                && (media.mediaType == MessageItem.MEDIA_VIDEO_NOTE || media.isViewOnce);
        return new Intent(context, MediaViewerActivity.class).putExtra(EXTRA_MEDIA_TYPE, media.mediaType)
                .putExtra(EXTRA_PREVIEW_PATH, media.mediaPhotoPath).putExtra(EXTRA_PREVIEW_FILE_ID, media.mediaFileId)
                .putExtra(EXTRA_FULL_PATH, media.fullMediaPath).putExtra(EXTRA_FULL_FILE_ID, media.fullMediaFileId)
                .putExtra(EXTRA_CAPTION, media.text).putExtra(EXTRA_ENTITIES, media.entitiesJson)
                .putExtra(EXTRA_FILE_NAME, media.mediaFileName).putExtra(EXTRA_MIME_TYPE, media.mediaMimeType)
                .putExtra(EXTRA_CHAT_ID, media.chatId).putExtra(EXTRA_MESSAGE_ID, media.id)
                .putExtra(EXTRA_MARK_VIEWED, markViewed)
                .putExtra(EXTRA_CAN_SAVE, media.canSaveMedia || ThemeManager.isBypassProtected());
    }

    private static final int MENU_SAVE = 1;
    private static final int MENU_EXTERNAL = 2;

    private int mediaType;
    private String previewPath;
    private int previewFileId;
    private String fullPath;
    private int fullFileId;
    private String caption;
    private String captionEntities;
    private List<MessageItem> albumList;
    private String albumToken;
    private int albumIndex;
    private LinearLayout albumNav;
    private TextView albumIndexText;
    private String fileName;
    private String mimeType;
    private long chatId;
    private long messageId;
    private boolean markViewed;
    private boolean canSaveMedia;
    private String playingVideoPath;
    private String pendingVideoPath;
    private int playbackPosition;
    private boolean videoPrepared;

    private FrameLayout root;
    private ZoomableImageView imageView;
    private FrameLayout videoContainer;
    private TextureView videoTexture;
    private VideoNoteMask videoNoteMask;
    private MediaPlayer mediaPlayer;
    private Surface videoSurface;
    private ProgressBar progressBar;
    private TextView tvStatus;
    private TextView tvCaption;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        setTheme(android.R.style.Theme_Holo);
        super.onCreate(savedInstanceState);

        Intent intent = getIntent();
        albumToken = intent.getStringExtra(EXTRA_ALBUM_TOKEN);
        if (albumToken != null) {
            albumList = ALBUM_SESSIONS.get(albumToken);
            albumIndex = intent.getIntExtra(EXTRA_ALBUM_INDEX, 0);
        }
        if (albumList != null && !albumList.isEmpty()) {
            if (albumIndex < 0) albumIndex = 0;
            if (albumIndex >= albumList.size()) albumIndex = albumList.size() - 1;
            bindMediaFields(albumList.get(albumIndex));
        } else {
            mediaType = intent.getIntExtra(EXTRA_MEDIA_TYPE, MessageItem.MEDIA_PHOTO);
            previewPath = intent.getStringExtra(EXTRA_PREVIEW_PATH);
            previewFileId = intent.getIntExtra(EXTRA_PREVIEW_FILE_ID, 0);
            fullPath = intent.getStringExtra(EXTRA_FULL_PATH);
            fullFileId = intent.getIntExtra(EXTRA_FULL_FILE_ID, 0);
            caption = intent.getStringExtra(EXTRA_CAPTION);
            captionEntities = intent.getStringExtra(EXTRA_ENTITIES);
            fileName = intent.getStringExtra(EXTRA_FILE_NAME);
            mimeType = intent.getStringExtra(EXTRA_MIME_TYPE);
            chatId = intent.getLongExtra(EXTRA_CHAT_ID, 0L);
            messageId = intent.getLongExtra(EXTRA_MESSAGE_ID, 0L);
            markViewed = intent.getBooleanExtra(EXTRA_MARK_VIEWED, false);
            canSaveMedia = intent.getBooleanExtra(EXTRA_CAN_SAVE, true);
        }
        if (!canSaveMedia && !ThemeManager.isBypassProtected()) {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_SECURE);
        }

        ActionBar ab = getActionBar();
        if (ab != null) {
            ab.setDisplayHomeAsUpEnabled(true);
        }
        updateViewerTitle();

        root = new FrameLayout(this);
        root.setBackgroundColor(Color.BLACK);

        imageView = new ZoomableImageView(this);
        root.addView(imageView, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));

        videoContainer = new FrameLayout(this);
        videoContainer.setVisibility(View.GONE);
        root.addView(videoContainer, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT, Gravity.CENTER));

        videoTexture = new TextureView(this);
        videoContainer.addView(videoTexture, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        if (mediaType == MessageItem.MEDIA_VIDEO_NOTE) {
            videoNoteMask = new VideoNoteMask(this);
            videoNoteMask.setVisibility(View.GONE);
            videoContainer.addView(videoNoteMask, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        }
        videoTexture.setSurfaceTextureListener(new TextureView.SurfaceTextureListener() {
            @Override public void onSurfaceTextureAvailable(SurfaceTexture surface, int width, int height) {
                if (pendingVideoPath != null && !videoPrepared) startPlayer(pendingVideoPath, surface);
            }
            @Override public void onSurfaceTextureSizeChanged(SurfaceTexture surface, int width, int height) {}
            @Override public boolean onSurfaceTextureDestroyed(SurfaceTexture surface) {
                releasePlayer();
                return true;
            }
            @Override public void onSurfaceTextureUpdated(SurfaceTexture surface) {}
        });
        videoTexture.setOnClickListener(v -> toggleVideoPlayback());

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setVisibility(View.GONE);
        FrameLayout.LayoutParams plp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        plp.gravity = Gravity.TOP;
        root.addView(progressBar, plp);

        tvStatus = new TextView(this);
        tvStatus.setTextColor(ThemeManager.getAccentColor(this));
        tvStatus.setBackgroundColor(Color.parseColor("#AA000000"));
        tvStatus.setPadding(16, 10, 16, 10);
        tvStatus.setTextSize(13f);
        tvStatus.setVisibility(View.GONE);
        FrameLayout.LayoutParams slp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        slp.gravity = Gravity.CENTER;
        root.addView(tvStatus, slp);

        tvCaption = new TextView(this);
        tvCaption.setTextColor(Color.WHITE);
        tvCaption.setBackgroundColor(Color.parseColor("#AA000000"));
        tvCaption.setPadding(20, 14, 20, 14);
        tvCaption.setTextSize(14f);
        updateCaptionView();
        FrameLayout.LayoutParams clp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        clp.gravity = Gravity.BOTTOM;
        root.addView(tvCaption, clp);

        albumNav = new LinearLayout(this);
        albumNav.setOrientation(LinearLayout.HORIZONTAL);
        albumNav.setGravity(Gravity.CENTER_VERTICAL);
        albumNav.setBackgroundColor(Color.parseColor("#88000000"));
        Button prev = new Button(this);
        prev.setText("‹");
        prev.setTextSize(22);
        prev.setTextColor(Color.WHITE);
        prev.setBackgroundColor(Color.TRANSPARENT);
        prev.setOnClickListener(v -> showAlbumItem(albumIndex - 1));
        albumNav.addView(prev, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        albumIndexText = new TextView(this);
        albumIndexText.setTextColor(Color.WHITE);
        albumIndexText.setPadding(24, 0, 24, 0);
        albumIndexText.setTextSize(14);
        albumNav.addView(albumIndexText, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        Button next = new Button(this);
        next.setText("›");
        next.setTextSize(22);
        next.setTextColor(Color.WHITE);
        next.setBackgroundColor(Color.TRANSPARENT);
        next.setOnClickListener(v -> showAlbumItem(albumIndex + 1));
        albumNav.addView(next, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT,
                ViewGroup.LayoutParams.WRAP_CONTENT));
        FrameLayout.LayoutParams nlp = new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        nlp.gravity = Gravity.BOTTOM;
        nlp.bottomMargin = HoloViews.dp(this, 64);
        root.addView(albumNav, nlp);
        updateAlbumNavigation();

        setContentView(root);
    }

    private void bindMediaFields(MessageItem media) {
        mediaType = media.mediaType;
        previewPath = media.mediaPhotoPath;
        previewFileId = media.mediaFileId;
        fullPath = media.fullMediaPath;
        fullFileId = media.fullMediaFileId;
        caption = media.text;
        captionEntities = media.entitiesJson;
        fileName = media.mediaFileName;
        mimeType = media.mediaMimeType;
        chatId = media.chatId;
        messageId = media.id;
        markViewed = !media.isOutgoing && (media.mediaType == MessageItem.MEDIA_VIDEO_NOTE || media.isViewOnce);
        canSaveMedia = media.canSaveMedia || ThemeManager.isBypassProtected();
    }

    private void updateViewerTitle() {
        ActionBar ab = getActionBar();
        if (ab == null) return;
        String title;
        if (mediaType == MessageItem.MEDIA_VIDEO_NOTE) title = getString(R.string.title_video_note);
        else if (mediaType == MessageItem.MEDIA_VIDEO) title = "Video";
        else if (mediaType == MessageItem.MEDIA_ANIMATION) title = "GIF";
        else if (mediaType == MessageItem.MEDIA_DOCUMENT) title = fileName != null ? fileName : "File";
        else title = "Photo";
        if (albumList != null && albumList.size() > 1) title += "  " + (albumIndex + 1) + "/" + albumList.size();
        ab.setTitle(title);
    }

    private void updateCaptionView() {
        if (tvCaption == null) return;
        if (caption != null && caption.trim().length() > 0) {
            tvCaption.setText(org.hologram.messenger.util.TextFormatHelper.applyEntities(this, caption, captionEntities));
            tvCaption.setLinkTextColor(ThemeManager.getAccentColor(this));
            tvCaption.setMovementMethod(android.text.method.LinkMovementMethod.getInstance());
            tvCaption.setVisibility(View.VISIBLE);
        } else {
            tvCaption.setText("");
            tvCaption.setVisibility(View.GONE);
        }
    }

    private void updateAlbumNavigation() {
        if (albumNav == null) return;
        boolean show = albumList != null && albumList.size() > 1;
        albumNav.setVisibility(show ? View.VISIBLE : View.GONE);
        if (show && albumIndexText != null) {
            albumIndexText.setText((albumIndex + 1) + " / " + albumList.size());
        }
    }

    private void showAlbumItem(int newIndex) {
        if (albumList == null || newIndex < 0 || newIndex >= albumList.size() || newIndex == albumIndex) return;
        releasePlayer();
        playingVideoPath = null;
        pendingVideoPath = null;
        videoPrepared = false;
        playbackPosition = 0;
        imageView.setImageDrawable(null);
        imageView.setVisibility(View.GONE);
        videoContainer.setVisibility(View.GONE);
        progressBar.setVisibility(View.GONE);
        tvStatus.setVisibility(View.GONE);
        albumIndex = newIndex;
        bindMediaFields(albumList.get(albumIndex));
        updateViewerTitle();
        updateCaptionView();
        updateAlbumNavigation();
        resolveAndDisplayMedia();
        invalidateOptionsMenu();
    }

    @Override
    protected void onResume() {
        super.onResume();
        TdLibManager.getInstance().addListener(this);
        resolveAndDisplayMedia();
    }

    @Override
    protected void onPause() {
        TdLibManager.getInstance().removeListener(this);
        if (mediaPlayer != null) {
            try { playbackPosition = mediaPlayer.getCurrentPosition(); } catch (RuntimeException ignored) {}
        }
        releasePlayer();
        playingVideoPath = null;
        pendingVideoPath = null;
        videoPrepared = false;
        super.onPause();
    }

    @Override
    protected void onDestroy() {
        if (isFinishing() && albumToken != null) ALBUM_SESSIONS.remove(albumToken);
        super.onDestroy();
    }

    private void releasePlayer() {
        MediaPlayer player = mediaPlayer;
        mediaPlayer = null;
        videoPrepared = false;
        if (player != null) {
            try { player.stop(); } catch (RuntimeException ignored) {}
            try { player.reset(); } catch (RuntimeException ignored) {}
            try { player.release(); } catch (RuntimeException ignored) {}
        }
        Surface surface = videoSurface;
        videoSurface = null;
        if (surface != null) {
            try { surface.release(); } catch (RuntimeException ignored) {}
        }
    }

    private void resolveAndDisplayMedia() {
        if ((fullPath == null || !isReadableFile(fullPath)) && fullFileId > 0) {
            fullPath = TdLibManager.getInstance().getCompletedFilePath(fullFileId);
        }
        if (previewPath == null && previewFileId > 0) {
            previewPath = TdLibManager.getInstance().getCompletedFilePath(previewFileId);
        }
        if (mediaType == MessageItem.MEDIA_PHOTO && fullPath == null && chatId != 0L && messageId != 0L) {
            fullPath = TdLibManager.getInstance().getPreservedViewOncePath(chatId, messageId);
        }

        if (mediaType != MessageItem.MEDIA_VIDEO_NOTE && previewPath != null && isReadableFile(previewPath)) {
            loadBitmapIntoViewer(previewPath);
        }

        if (mediaType == MessageItem.MEDIA_PHOTO || mediaType == MessageItem.MEDIA_STICKER) {
            if (fullPath != null && isReadableFile(fullPath)) {
                loadBitmapIntoViewer(fullPath);
            } else if (fullFileId > 0) {
                progressBar.setVisibility(View.VISIBLE);
                TdLibManager.getInstance().downloadFile(fullFileId, 32);
            } else if (previewFileId > 0 && (previewPath == null || !isReadableFile(previewPath))) {
                progressBar.setVisibility(View.VISIBLE);
                TdLibManager.getInstance().downloadFile(previewFileId, 32);
            }
        } else if (isVideoMedia()) {
            if (fullPath != null && isReadableFile(fullPath)) {
                playVideoFile(fullPath);
            } else if (fullFileId > 0) {
                progressBar.setVisibility(View.VISIBLE);
                tvStatus.setVisibility(View.VISIBLE);
                tvStatus.setText("Downloading video...");
                TdLibManager.getInstance().downloadFile(fullFileId, 32);
            } else {
                tvStatus.setVisibility(View.VISIBLE);
                tvStatus.setText(R.string.video_playback_failed);
            }
        } else if (mediaType == MessageItem.MEDIA_DOCUMENT) {
            if (fullPath != null && isReadableFile(fullPath)) {
                openExternally(fullPath, mimeType != null ? mimeType : "*/*");
                finish();
            } else if (fullFileId > 0) {
                progressBar.setVisibility(View.VISIBLE);
                tvStatus.setVisibility(View.VISIBLE);
                tvStatus.setText("Downloading file...");
                TdLibManager.getInstance().downloadFile(fullFileId, 32);
            }
        }
    }

    private static boolean isReadableFile(String path) {
        if (path == null || path.isEmpty()) return false;
        File file = new File(path);
        return file.isFile() && file.canRead() && file.length() > 0;
    }

    private boolean isVideoMedia() {
        return mediaType == MessageItem.MEDIA_VIDEO || mediaType == MessageItem.MEDIA_ANIMATION
                || mediaType == MessageItem.MEDIA_VIDEO_NOTE;
    }

    private void loadBitmapIntoViewer(String path) {
        DisplayMetrics dm = getResources().getDisplayMetrics();
        int maxDim = Math.max(dm.widthPixels, dm.heightPixels);
        if (maxDim < 800) maxDim = 800;
        if (maxDim > 1280) maxDim = 1280;
        Bitmap bmp = BitmapMemoryCache.getInstance().getBitmap(path, maxDim, maxDim);
        if (bmp != null) {
            imageView.setVisibility(View.VISIBLE);
            imageView.setImageBitmapFit(bmp);
            progressBar.setVisibility(View.GONE);
            tvStatus.setVisibility(View.GONE);
            if (markViewed) {
                markViewed = false;
                TdLibManager.getInstance().openMessageContent(chatId, messageId);
            }
        }
    }

    private void playVideoFile(final String path) {
        if (path == null || path.equals(playingVideoPath)) return;
        if (!isReadableFile(path)) {
            tvStatus.setText(R.string.video_playback_failed);
            tvStatus.setVisibility(View.VISIBLE);
            return;
        }
        releasePlayer();
        playingVideoPath = path;
        pendingVideoPath = path;
        playbackPosition = 0;
        videoPrepared = false;
        progressBar.setIndeterminate(true);
        progressBar.setVisibility(View.VISIBLE);
        tvStatus.setVisibility(View.VISIBLE);
        tvStatus.setText("Opening video...");
        imageView.setVisibility(View.GONE);
        videoContainer.setVisibility(View.VISIBLE);
        if (videoNoteMask != null) videoNoteMask.setVisibility(View.VISIBLE);
        if (videoTexture.isAvailable() && videoTexture.getSurfaceTexture() != null) {
            startPlayer(path, videoTexture.getSurfaceTexture());
        }
    }

    private void startPlayer(final String path, SurfaceTexture texture) {
        releasePlayer();
        try {
            final MediaPlayer player = new MediaPlayer();
            mediaPlayer = player;
            player.setAudioStreamType(AudioManager.STREAM_MUSIC);
            player.setDataSource(path);
            if (texture != null) {
                videoSurface = new Surface(texture);
                player.setSurface(videoSurface);
            }
            player.setOnPreparedListener(mp -> {
                if (mp != mediaPlayer) return;
                videoPrepared = true;
                progressBar.setVisibility(View.GONE);
                tvStatus.setVisibility(View.GONE);
                applyVideoLayout(mp.getVideoWidth(), mp.getVideoHeight());
                if (mediaType == MessageItem.MEDIA_ANIMATION) mp.setLooping(true);
                if (playbackPosition > 0) mp.seekTo(playbackPosition);
                mp.start();
                if (markViewed) {
                    markViewed = false;
                    TdLibManager.getInstance().openMessageContent(chatId, messageId);
                }
            });
            player.setOnErrorListener((mp, what, extra) -> {
                progressBar.setVisibility(View.GONE);
                tvStatus.setVisibility(View.VISIBLE);
                tvStatus.setText(R.string.video_playback_failed + " (" + what + "/" + extra + ")");
                if (mp == mediaPlayer) {
                    releasePlayer();
                }
                return true;
            });
            player.setOnVideoSizeChangedListener((mp, width, height) -> applyVideoLayout(width, height));
            player.setOnCompletionListener(mp -> {
                if (mp != mediaPlayer) return;
                if (mediaType == MessageItem.MEDIA_ANIMATION) {
                    mp.seekTo(0);
                    mp.start();
                }
            });
            player.prepareAsync();
        } catch (Exception e) {
            progressBar.setVisibility(View.GONE);
            tvStatus.setVisibility(View.VISIBLE);
            tvStatus.setText(R.string.video_playback_failed);
            releasePlayer();
        }
    }

    private void toggleVideoPlayback() {
        MediaPlayer player = mediaPlayer;
        if (player == null || !videoPrepared) return;
        try {
            if (player.isPlaying()) player.pause();
            else player.start();
        } catch (RuntimeException ignored) {}
    }

    /** Sizes the video container to the clip's aspect ratio (square for round videos). */
    private void applyVideoLayout(int videoWidth, int videoHeight) {
        int rootWidth = root.getWidth();
        int rootHeight = root.getHeight();
        if (rootWidth <= 0 || rootHeight <= 0) {
            DisplayMetrics dm = getResources().getDisplayMetrics();
            rootWidth = dm.widthPixels;
            rootHeight = dm.heightPixels;
        }
        int targetWidth;
        int targetHeight;
        if (mediaType == MessageItem.MEDIA_VIDEO_NOTE) {
            int side = Math.max(1, Math.min(rootWidth, rootHeight) * 3 / 4);
            targetWidth = side;
            targetHeight = side;
        } else {
            int vw = videoWidth > 0 ? videoWidth : 16;
            int vh = videoHeight > 0 ? videoHeight : 9;
            float scale = Math.min((float) rootWidth / vw, (float) rootHeight / vh);
            targetWidth = Math.max(1, Math.round(vw * scale));
            targetHeight = Math.max(1, Math.round(vh * scale));
        }
        ViewGroup.LayoutParams params = videoContainer.getLayoutParams();
        if (params.width != targetWidth || params.height != targetHeight) {
            params.width = targetWidth;
            params.height = targetHeight;
            videoContainer.setLayoutParams(params);
        }
        root.requestLayout();
    }

    private void openExternally(String path, String type) {
        if (!canSaveMedia) {
            Toast.makeText(this, R.string.media_export_unavailable, Toast.LENGTH_SHORT).show();
            return;
        }
        try {
            Intent view = new Intent(Intent.ACTION_VIEW);
            view.setDataAndType(MediaFileProvider.share(path, type), type);
            view.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
            startActivity(view);
        } catch (Exception e) {
            Toast.makeText(this, "No external app found for this file", Toast.LENGTH_SHORT).show();
        }
    }

    private void saveToStorage() {
        MessageItem media = new MessageItem(messageId, chatId);
        media.mediaType = mediaType;
        media.fullMediaFileId = fullFileId;
        media.fullMediaPath = fullPath;
        media.mediaFileName = fileName;
        media.mediaMimeType = mimeType;
        media.canSaveMedia = canSaveMedia;
        MediaExport.save(this, media);
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        MediaExport.onPermissionResult(this, request, results);
    }

    @Override
    public boolean onCreateOptionsMenu(Menu menu) {
        if (!canSaveMedia) return super.onCreateOptionsMenu(menu);
        if (fullFileId > 0 || fullPath != null) {
            menu.add(0, MENU_SAVE, 0, R.string.save_to_downloads).setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        }
        menu.add(0, MENU_EXTERNAL, 1, "Open External").setShowAsAction(MenuItem.SHOW_AS_ACTION_NEVER);
        return true;
    }

    @Override
    public boolean onOptionsItemSelected(MenuItem item) {
        int id = item.getItemId();
        if (id == android.R.id.home) {
            finish();
            return true;
        } else if (id == MENU_SAVE && canSaveMedia) {
            saveToStorage();
            return true;
        } else if (id == MENU_EXTERNAL && canSaveMedia) {
            String src = (fullPath != null && new File(fullPath).exists()) ? fullPath : previewPath;
            if (src != null) openExternally(src, mimeType != null ? mimeType : "*/*");
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override
    public void onFileDownloaded(int fileId, String localPath) {
        if (fileId == fullFileId) {
            fullPath = localPath;
            progressBar.setVisibility(View.GONE);
            tvStatus.setVisibility(View.GONE);
            if (mediaType == MessageItem.MEDIA_PHOTO || mediaType == MessageItem.MEDIA_STICKER) {
                loadBitmapIntoViewer(localPath);
            } else if (isVideoMedia()) {
                playVideoFile(localPath);
            } else if (mediaType == MessageItem.MEDIA_DOCUMENT) {
                openExternally(localPath, mimeType != null ? mimeType : "*/*");
                finish();
            }
        } else if (mediaType != MessageItem.MEDIA_VIDEO_NOTE && fileId == previewFileId && fullPath == null) {
            previewPath = localPath;
            loadBitmapIntoViewer(localPath);
        }
    }

    @Override
    public void onFileDownloadProgress(int fileId, int downloadedSize, int expectedSize) {
        if (fileId == fullFileId && expectedSize > 0) {
            int pct = (int) ((downloadedSize * 100L) / expectedSize);
            progressBar.setIndeterminate(false);
            progressBar.setMax(100);
            progressBar.setProgress(pct);
            tvStatus.setVisibility(View.VISIBLE);
            tvStatus.setText("Downloading: " + pct + "%");
        }
    }

    @Override public void onAuthorizationStateChanged(String s, String h) {}
    @Override public void onConnectionStateChanged(String s) {}
    @Override public void onChatsUpdated() {}
    @Override public void onNewMessage(MessageItem m) {}
    @Override public void onHistoryLoaded(long c, List<MessageItem> m) {}
    @Override public void onMessageFetched(MessageItem m) {}
    @Override public void onMessagesDeleted(long c, long[] ids) {
        if (chatId != c || messageId == 0 || canSaveMedia) return;
        for (long id : ids) {
            if (id == messageId) {
                finish();
                return;
            }
        }
    }
    @Override public void onError(int code, String msg) { Toast.makeText(this, msg, Toast.LENGTH_SHORT).show(); }

    /** Draws an opaque mask outside the circle over the TextureView for round videos. */
    private static final class VideoNoteMask extends View {
        private final Paint paint = new Paint(Paint.ANTI_ALIAS_FLAG);
        private final Path mask = new Path();

        VideoNoteMask(Context context) {
            super(context);
            paint.setColor(Color.BLACK);
            mask.setFillType(Path.FillType.EVEN_ODD);
            setClickable(false);
            setFocusable(false);
        }

        @Override
        protected void onDraw(Canvas canvas) {
            float radius = Math.min(getWidth(), getHeight()) / 2f;
            if (radius <= 0) return;
            mask.rewind();
            mask.addRect(0, 0, getWidth(), getHeight(), Path.Direction.CW);
            mask.addCircle(getWidth() / 2f, getHeight() / 2f, radius, Path.Direction.CW);
            canvas.drawPath(mask, paint);
        }
    }

    private static final class ZoomableImageView extends ImageView {
        private final Matrix matrix = new Matrix();
        private final float[] mVals = new float[9];
        private final PointF last = new PointF();
        private float minScale = 1f;
        private float maxScale = 5f;
        private int bmWidth = 0;
        private int bmHeight = 0;
        private boolean dragging = false;
        private final ScaleGestureDetector scaleDetector;
        private final GestureDetector tapDetector;

        ZoomableImageView(Context context) {
            super(context);
            setScaleType(ScaleType.MATRIX);
            scaleDetector = new ScaleGestureDetector(context, new ScaleGestureDetector.SimpleOnScaleGestureListener() {
                @Override
                public boolean onScale(ScaleGestureDetector detector) {
                    float scaleFactor = detector.getScaleFactor();
                    float curScale = getCurrentScale();
                    float target = curScale * scaleFactor;
                    if (target < minScale) scaleFactor = minScale / curScale;
                    else if (target > maxScale) scaleFactor = maxScale / curScale;
                    matrix.postScale(scaleFactor, scaleFactor, detector.getFocusX(), detector.getFocusY());
                    fixTranslation();
                    setImageMatrix(matrix);
                    return true;
                }
            });
            tapDetector = new GestureDetector(context, new GestureDetector.SimpleOnGestureListener() {
                @Override
                public boolean onDoubleTap(MotionEvent e) {
                    float cur = getCurrentScale();
                    float target = (cur > minScale * 1.4f) ? minScale : (minScale * 2.5f);
                    float factor = target / cur;
                    matrix.postScale(factor, factor, e.getX(), e.getY());
                    fixTranslation();
                    setImageMatrix(matrix);
                    return true;
                }
            });
        }

        void setImageBitmapFit(Bitmap bm) {
            setImageBitmap(bm);
            if (bm != null) {
                bmWidth = bm.getWidth();
                bmHeight = bm.getHeight();
                fitToView();
            }
        }

        @Override
        protected void onSizeChanged(int w, int h, int oldw, int oldh) {
            super.onSizeChanged(w, h, oldw, oldh);
            fitToView();
        }

        private void fitToView() {
            int vw = getWidth();
            int vh = getHeight();
            if (vw <= 0 || vh <= 0 || bmWidth <= 0 || bmHeight <= 0) return;
            float scale = Math.min((float) vw / bmWidth, (float) vh / bmHeight);
            minScale = scale;
            maxScale = scale * 5f;
            matrix.reset();
            matrix.postScale(scale, scale);
            float dx = (vw - bmWidth * scale) * 0.5f;
            float dy = (vh - bmHeight * scale) * 0.5f;
            matrix.postTranslate(dx, dy);
            setImageMatrix(matrix);
        }

        private float getCurrentScale() {
            matrix.getValues(mVals);
            return mVals[Matrix.MSCALE_X];
        }

        private void fixTranslation() {
            int vw = getWidth();
            int vh = getHeight();
            if (vw <= 0 || vh <= 0 || bmWidth <= 0 || bmHeight <= 0) return;
            matrix.getValues(mVals);
            float scale = mVals[Matrix.MSCALE_X];
            float tx = mVals[Matrix.MTRANS_X];
            float ty = mVals[Matrix.MTRANS_Y];
            float sw = bmWidth * scale;
            float sh = bmHeight * scale;
            float dx = 0f, dy = 0f;
            if (sw <= vw) dx = (vw - sw) * 0.5f - tx;
            else if (tx > 0) dx = -tx;
            else if (tx + sw < vw) dx = vw - (tx + sw);
            if (sh <= vh) dy = (vh - sh) * 0.5f - ty;
            else if (ty > 0) dy = -ty;
            else if (ty + sh < vh) dy = vh - (ty + sh);
            matrix.postTranslate(dx, dy);
        }

        @Override
        public boolean onTouchEvent(MotionEvent event) {
            scaleDetector.onTouchEvent(event);
            tapDetector.onTouchEvent(event);
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                    last.set(event.getX(), event.getY());
                    dragging = true;
                    break;
                case MotionEvent.ACTION_MOVE:
                    if (dragging && !scaleDetector.isInProgress() && getCurrentScale() > minScale * 1.02f) {
                        matrix.postTranslate(event.getX() - last.x, event.getY() - last.y);
                        fixTranslation();
                        setImageMatrix(matrix);
                    }
                    last.set(event.getX(), event.getY());
                    break;
                case MotionEvent.ACTION_UP:
                case MotionEvent.ACTION_CANCEL:
                    dragging = false;
                    break;
            }
            return true;
        }
    }
}
