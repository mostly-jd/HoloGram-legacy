package org.hologram.messenger.service;

import android.app.Notification;
import android.app.PendingIntent;
import android.app.Service;
import android.content.BroadcastReceiver;
import android.content.Context;
import android.content.Intent;
import android.content.IntentFilter;
import android.media.AudioManager;
import android.media.MediaPlayer;
import android.os.Binder;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.hologram.messenger.R;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.tdlib.UpdateListener;
import org.hologram.messenger.ui.MusicPlayerActivity;
import org.hologram.messenger.util.OpusPlayback;

import java.io.File;
import java.io.FileInputStream;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collections;
import java.util.List;
import java.util.Locale;

/** Owns the one music decoder and keeps it playing across screen changes. Runs on the main thread. */
public final class MusicPlaybackService extends Service implements UpdateListener, AudioManager.OnAudioFocusChangeListener {
    public static final String ACTION_PLAY = "org.hologram.messenger.music.PLAY";
    public static final String ACTION_TOGGLE = "org.hologram.messenger.music.TOGGLE";
    public static final String ACTION_STOP = "org.hologram.messenger.music.STOP";
    public static final String ACTION_NEXT = "org.hologram.messenger.music.NEXT";
    public static final String ACTION_PREVIOUS = "org.hologram.messenger.music.PREVIOUS";
    public static final String ACTION_PICK = "org.hologram.messenger.music.PICK";
    public static final String EXTRA_TRACK_INDEX = "track_index";
    private static final String EXTRA_TITLE = "song_title";
    private static final String EXTRA_ARTIST = "song_artist";
    private static final String EXTRA_PATH = "song_path";
    private static final String EXTRA_DURATION = "song_duration";
    private static final String EXTRA_FILE_ID = "song_file_id";
    private static final String EXTRA_CHAT_ID = "song_chat_id";
    private static final String EXTRA_MESSAGE_ID = "song_message_id";
    private static final String EXTRA_NAME = "song_filename";
    private static final String EXTRA_MIME = "song_mime";
    private static final String EXTRA_SAVE = "song_can_save";
    private static final String EXTRA_TYPE = "song_media_type";
    private static final String EXTRA_INCOMING = "song_incoming";
    private static final String EXTRA_ART_PATH = "song_art_path";
    private static final String EXTRA_ART_ID = "song_art_id";
    private static final String EXTRA_QUEUE = "song_queue";
    private static final int NOTIFICATION_ID = -371;
    private static final int QUEUE_LIMIT = 50;

    public enum State { IDLE, DOWNLOADING, PREPARING, PLAYING, PAUSED, FINISHED, ERROR }

    public final class LocalBinder extends Binder {
        public MusicPlaybackService service() { return MusicPlaybackService.this; }
    }

    private final IBinder binder = new LocalBinder();
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final List<Runnable> uiListeners = new ArrayList<>();
    private final List<Track> queue = new ArrayList<>();
    private final List<Track> order = new ArrayList<>();
    private final List<Track> queueView = Collections.unmodifiableList(queue);
    private final Runnable downloadTimeout = () -> fail(R.string.music_download_failed);
    private final BroadcastReceiver headphones = new BroadcastReceiver() {
        @Override public void onReceive(Context context, Intent intent) {
            if (state == State.PLAYING) pause(true);
        }
    };

    private State state = State.IDLE;
    private MediaPlayer player;
    private AudioManager audioManager;
    private boolean holdsFocus;
    private boolean resumeOnFocus;
    private Track current;
    private boolean shuffle;
    private int repeat;
    private String queueTag;
    private String title;
    private String artist;
    private String path;
    private String fileName;
    private String mime;
    private int mediaType;
    private boolean canSave;
    private boolean markPlayed;
    private volatile long playbackGeneration;
    private File legacyWave;
    private int duration;
    private int fileId;
    private long chatId;
    private long messageId;
    private int progress = -1;
    private int error;
    private String artwork;
    private int artworkId;

    public static final class Track {
        public final String title, artist;
        public final int seconds;
        private final long chat, message;
        private final int file;
        private final Bundle data;

        private Track(Bundle data) {
            this.data = data;
            title = data.getString(EXTRA_TITLE, "");
            artist = data.getString(EXTRA_ARTIST, "");
            seconds = data.getInt(EXTRA_DURATION);
            chat = data.getLong(EXTRA_CHAT_ID);
            message = data.getLong(EXTRA_MESSAGE_ID);
            file = data.getInt(EXTRA_FILE_ID);
        }

        private boolean same(Track track) { return track != null && chat == track.chat && message == track.message && file == track.file; }
    }

    public static Intent putSong(Intent intent, MessageItem song) {
        return intent.putExtras(songData(song));
    }

    public static Intent putQueue(Intent intent, MessageItem song, List<MessageItem> candidates) {
        if (song.mediaType == MessageItem.MEDIA_AUDIO) {
            ArrayList<Bundle> songs = new ArrayList<>();
            for (MessageItem message : candidates) {
                if (message.mediaType == MessageItem.MEDIA_AUDIO && songs.size() < QUEUE_LIMIT - 1) songs.add(songData(message));
            }
            intent.putParcelableArrayListExtra(EXTRA_QUEUE, songs);
        }
        return putSong(intent, song);
    }

    private static Bundle songData(MessageItem song) {
        Bundle data = new Bundle();
        data.putString(EXTRA_TITLE, song.getAudioTitle());
        data.putString(EXTRA_ARTIST, song.audioArtist);
        data.putString(EXTRA_PATH, song.fullMediaPath);
        data.putString(EXTRA_NAME, song.mediaFileName);
        data.putString(EXTRA_MIME, song.mediaMimeType);
        data.putString(EXTRA_ART_PATH, song.mediaPhotoPath);
        data.putInt(EXTRA_ART_ID, song.mediaFileId);
        data.putInt(EXTRA_DURATION, song.mediaDuration);
        data.putInt(EXTRA_FILE_ID, song.fullMediaFileId);
        data.putInt(EXTRA_TYPE, song.mediaType);
        data.putLong(EXTRA_CHAT_ID, song.chatId);
        data.putLong(EXTRA_MESSAGE_ID, song.id);
        data.putBoolean(EXTRA_SAVE, song.canSaveMedia);
        data.putBoolean(EXTRA_INCOMING, !song.isOutgoing);
        return data;
    }

    public static boolean hasSong(Intent intent) { return intent.hasExtra(EXTRA_TITLE); }

    @Override public void onCreate() {
        super.onCreate();
        audioManager = (AudioManager) getSystemService(Context.AUDIO_SERVICE);
        registerReceiver(headphones, new IntentFilter(AudioManager.ACTION_AUDIO_BECOMING_NOISY));
        TdLibManager.getInstance().addListener(this);
    }

    @Override public IBinder onBind(Intent intent) { return binder; }

    @Override public int onStartCommand(Intent intent, int flags, int startId) {
        String action = intent == null ? null : intent.getAction();
        if (ACTION_PLAY.equals(action) && hasSong(intent)) selectSong(intent);
        else if (ACTION_TOGGLE.equals(action)) togglePlayback();
        else if (ACTION_STOP.equals(action)) stopPlayback();
        else if (ACTION_PREVIOUS.equals(action)) previous();
        else if (ACTION_NEXT.equals(action)) next();
        else if (ACTION_PICK.equals(action)) {
            int index = intent.getIntExtra(EXTRA_TRACK_INDEX, -1);
            if (index >= 0 && index < queue.size()) playTrack(queue.get(index));
        }
        else stopSelf();
        return START_NOT_STICKY;
    }

    private void selectSong(Intent intent) {
        Track chosen = new Track(intent.getExtras());
        if (chosen.same(current)) {
            if (state == State.FINISHED || state == State.ERROR) openSong();
            return;
        }
        cancelQueueLookup();
        queue.clear();
        ArrayList<Bundle> candidates = intent.getParcelableArrayListExtra(EXTRA_QUEUE);
        if (candidates != null) for (Bundle song : candidates) {
            if (queue.size() >= QUEUE_LIMIT - 1) break;
            if (song != null) addQueueTrack(new Track(song), chosen);
        }
        if (!queue.contains(chosen)) queue.add(chosen);
        rebuildOrder(chosen);
        selectTrack(chosen);
        if (candidates == null && mediaType == MessageItem.MEDIA_AUDIO && chatId != 0L && messageId > 0L) {
            queueTag = TdLibManager.getInstance().requestChatMedia(chatId, "Audio", messageId, -15, 40,
                    (tag, songs, cursor, error) -> {
                        if (!tag.equals(queueTag)) return;
                        queueTag = null;
                        if (songs == null || current != chosen) return;
                        queue.clear();
                        for (int i = songs.size() - 1; i >= 0; i--) {
                            MessageItem item = songs.get(i);
                            if (item.mediaType == MessageItem.MEDIA_AUDIO) addQueueTrack(new Track(songData(item)), chosen);
                        }
                        if (!queue.contains(chosen)) queue.add(chosen);
                        rebuildOrder(chosen);
                        if (isPrepared() || state == State.DOWNLOADING || state == State.PREPARING) updateNotification();
                        else notifyUi();
                    });
        }
    }

    private void addQueueTrack(Track candidate, Track chosen) {
        Track track = candidate.same(chosen) ? chosen : candidate;
        for (Track existing : queue) if (track.same(existing)) return;
        queue.add(track);
    }

    private void cancelQueueLookup() {
        if (queueTag != null) TdLibManager.getInstance().cancelAction(queueTag);
        queueTag = null;
    }

    private void rebuildOrder(Track playing) {
        order.clear();
        order.addAll(queue);
        if (shuffle && playing != null) {
            order.remove(playing);
            Collections.shuffle(order);
            order.add(0, playing);
        }
    }

    private void selectTrack(Track track) {
        handler.removeCallbacks(downloadTimeout);
        current = track;
        Bundle data = track.data;
        chatId = track.chat;
        messageId = track.message;
        title = track.title;
        artist = track.artist;
        path = data.getString(EXTRA_PATH);
        fileName = data.getString(EXTRA_NAME);
        mime = data.getString(EXTRA_MIME);
        canSave = data.getBoolean(EXTRA_SAVE, true);
        mediaType = data.getInt(EXTRA_TYPE, MessageItem.MEDIA_AUDIO);
        markPlayed = mediaType == MessageItem.MEDIA_VOICE && data.getBoolean(EXTRA_INCOMING, false);
        fileId = track.file;
        artworkId = data.getInt(EXTRA_ART_ID);
        artwork = data.getString(EXTRA_ART_PATH);
        if (artwork == null && artworkId > 0) artwork = TdLibManager.getInstance().getCompletedFilePath(artworkId);
        if (artwork == null && artworkId > 0) TdLibManager.getInstance().downloadFile(artworkId, 8);
        duration = (int) Math.min(Integer.MAX_VALUE, Math.max(0, track.seconds) * 1000L);
        openSong();
    }

    private void openSong() {
        progress = -1;
        error = 0;
        if (path == null || !new File(path).isFile()) path = TdLibManager.getInstance().getCompletedFilePath(fileId);
        if (path != null && new File(path).isFile()) {
            prepare(path);
        } else if (fileId > 0) {
            releasePlayer();
            state = State.DOWNLOADING;
            updateNotification();
            restartDownloadTimer();
            TdLibManager.getInstance().downloadFile(fileId, 32);
        } else {
            fail(R.string.music_download_failed);
        }
    }

    private void prepare(String localPath) {
        handler.removeCallbacks(downloadTimeout);
        releasePlayer();
        path = localPath;
        state = State.PREPARING;
        updateNotification();
        String lower = localPath.toLowerCase(Locale.US);
        if (Build.VERSION.SDK_INT < 21 && mediaType == MessageItem.MEDIA_VOICE
                && ("audio/ogg".equals(mime) || lower.endsWith(".ogg") || lower.endsWith(".opus"))) {
            long generation = playbackGeneration;
            new Thread(() -> {
                File decoded = null;
                try { decoded = OpusPlayback.toWave(new File(localPath), getCacheDir(), () -> playbackGeneration != generation); }
                catch (IOException | RuntimeException | LinkageError ignored) {}
                File ready = decoded;
                handler.post(() -> {
                    if (generation != playbackGeneration || state != State.PREPARING) {
                        if (ready != null) ready.delete();
                        return;
                    }
                    legacyWave = ready;
                    prepareInput(ready == null ? localPath : ready.getAbsolutePath());
                });
            }, "OpusPlayback").start();
            return;
        }
        prepareInput(localPath);
    }

    private void prepareInput(String inputPath) {
        try (FileInputStream input = new FileInputStream(inputPath)) {
            MediaPlayer preparing = new MediaPlayer();
            player = preparing;
            preparing.setAudioStreamType(AudioManager.STREAM_MUSIC);
            preparing.setDataSource(input.getFD());
            preparing.setOnPreparedListener(mp -> {
                if (mp != player) return;
                duration = Math.max(0, mp.getDuration());
                state = State.PAUSED;
                startPlaying();
            });
            preparing.setOnErrorListener((mp, what, extra) -> {
                if (mp == player) fail(R.string.music_playback_failed);
                return true;
            });
            preparing.setOnCompletionListener(mp -> {
                if (mp != player) return;
                if (step(1, true)) return;
                releasePlayer();
                state = State.FINISHED;
                stopForeground(true);
                stopSelf();
                notifyUi();
            });
            preparing.prepareAsync();
        } catch (IOException | RuntimeException e) {
            fail(R.string.music_playback_failed);
        }
    }

    public void togglePlayback() {
        switch (state) {
            case PLAYING: pause(true); break;
            case PAUSED: startPlaying(); break;
            case FINISHED:
            case ERROR: openSong(); break;
            case IDLE: stopSelf(); break;
            default: break;
        }
    }

    private void startPlaying() {
        if (player == null || state != State.PAUSED) return;
        resumeOnFocus = false;
        holdsFocus = audioManager == null || holdsFocus || audioManager.requestAudioFocus(this,
                AudioManager.STREAM_MUSIC, AudioManager.AUDIOFOCUS_GAIN) == AudioManager.AUDIOFOCUS_REQUEST_GRANTED;
        if (holdsFocus) {
            player.start();
            state = State.PLAYING;
            if (markPlayed) {
                markPlayed = false;
                TdLibManager.getInstance().openMessageContent(chatId, messageId);
            }
        }
        updateNotification();
    }

    private void pause(boolean abandonFocus) {
        if (state != State.PLAYING || player == null) return;
        player.pause();
        state = State.PAUSED;
        if (abandonFocus) releaseFocus();
        updateNotification();
    }

    @Override public void onAudioFocusChange(int change) {
        if (change == AudioManager.AUDIOFOCUS_GAIN) {
            if (resumeOnFocus) {
                holdsFocus = true;
                startPlaying();
            }
        } else if (change < 0) {
            if (state == State.PLAYING) {
                resumeOnFocus = change != AudioManager.AUDIOFOCUS_LOSS;
                if (resumeOnFocus) holdsFocus = false;
                pause(!resumeOnFocus);
            } else if (change == AudioManager.AUDIOFOCUS_LOSS) {
                releaseFocus();
            }
        }
    }

    private void releaseFocus() {
        if ((holdsFocus || resumeOnFocus) && audioManager != null) audioManager.abandonAudioFocus(this);
        holdsFocus = false;
        resumeOnFocus = false;
    }

    private void releasePlayer() {
        playbackGeneration++;
        if (player != null) {
            MediaPlayer old = player;
            player = null;
            old.release();
        }
        if (legacyWave != null) {
            legacyWave.delete();
            legacyWave = null;
        }
        releaseFocus();
    }

    private void fail(int message) {
        handler.removeCallbacks(downloadTimeout);
        releasePlayer();
        error = message;
        state = State.ERROR;
        stopForeground(true);
        stopSelf();
        notifyUi();
    }

    public void stopPlayback() {
        handler.removeCallbacks(downloadTimeout);
        cancelQueueLookup();
        releasePlayer();
        current = null;
        queue.clear();
        order.clear();
        title = null;
        artist = null;
        path = null;
        fileId = 0;
        artwork = null;
        artworkId = 0;
        duration = 0;
        state = State.IDLE;
        stopForeground(true);
        stopSelf();
        notifyUi();
    }

    private void updateNotification() {
        Intent screen = new Intent(this, MusicPlayerActivity.class);
        screen.addFlags(Intent.FLAG_ACTIVITY_CLEAR_TOP | Intent.FLAG_ACTIVITY_SINGLE_TOP);
        Notification.Builder notification = new Notification.Builder(this)
                .setSmallIcon(android.R.drawable.ic_media_play).setContentTitle(title)
                .setContentText(state == State.DOWNLOADING ? getText(R.string.music_downloading) : artist)
                .setContentIntent(PendingIntent.getActivity(this, 0, screen, PendingIntent.FLAG_UPDATE_CURRENT))
                .setOngoing(true).setOnlyAlertOnce(true);
        if (isPrepared()) {
            boolean playing = state == State.PLAYING;
            if (canStep(-1)) notification.addAction(android.R.drawable.ic_media_previous, getText(R.string.music_previous), musicAction(ACTION_PREVIOUS));
            notification.addAction(playing ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play,
                    getText(playing ? R.string.music_pause : R.string.music_play), musicAction(ACTION_TOGGLE));
        }
        if (isPrepared() && canStep(1)) notification.addAction(android.R.drawable.ic_media_next, getText(R.string.music_next), musicAction(ACTION_NEXT));
        else notification.addAction(android.R.drawable.ic_menu_close_clear_cancel, getText(R.string.music_stop), musicAction(ACTION_STOP));
        startForeground(NOTIFICATION_ID, notification.build());
        notifyUi();
    }

    private PendingIntent musicAction(String action) {
        return PendingIntent.getService(this, 0, new Intent(this, MusicPlaybackService.class).setAction(action),
                PendingIntent.FLAG_UPDATE_CURRENT);
    }

    private void restartDownloadTimer() {
        handler.removeCallbacks(downloadTimeout);
        handler.postDelayed(downloadTimeout, 90000L);
    }

    @Override public void onFileDownloaded(int id, String localPath) {
        if (id == artworkId && id > 0) {
            artwork = localPath;
            notifyUi();
        }
        if (state != State.DOWNLOADING || id != fileId) return;
        if (localPath != null && new File(localPath).isFile()) prepare(localPath);
        else fail(R.string.music_download_failed);
    }

    @Override public void onFileDownloadProgress(int id, int downloaded, int size) {
        if (id != fileId || state != State.DOWNLOADING) return;
        if (size > 0) {
            int percent = (int) Math.max(0L, Math.min(100L, downloaded * 100L / size));
            if (percent != progress) { progress = percent; notifyUi(); }
        }
        restartDownloadTimer();
    }

    @Override public void onFileDownloadFailed(int id) {
        if (id == fileId && state == State.DOWNLOADING) fail(R.string.music_download_failed);
    }

    public boolean canSaveTrack() { return title != null && canSave && (fileId > 0 || path != null); }

    public MessageItem currentMedia() {
        if (title == null) return null;
        MessageItem media = new MessageItem(messageId, chatId);
        media.mediaType = mediaType;
        media.mediaMimeType = mime;
        media.mediaFileName = fileName;
        media.fullMediaFileId = fileId;
        media.fullMediaPath = path;
        media.canSaveMedia = canSave;
        return media;
    }

    @Override public void onAuthorizationStateChanged(String authState, String hint) {
        if ("authorizationStateLoggingOut".equals(authState) || "authorizationStateClosed".equals(authState)
                || "authorizationStateWaitPhoneNumber".equals(authState)) stopPlayback();
    }

    public State getState() { return state; }
    public String getTitle() { return title; }
    public String getArtist() { return artist; }
    public int getDuration() { return duration; }
    public int getProgress() { return progress; }
    public int getError() { return error; }
    public String getArtwork() { return artwork; }
    public List<Track> getQueue() { return queueView; }
    public Track getCurrentTrack() { return current; }
    public void watch(Runnable listener) { uiListeners.add(listener); }
    public void unwatch(Runnable listener) { uiListeners.remove(listener); }
    private void notifyUi() { for (Runnable listener : uiListeners) listener.run(); }

    public boolean isShuffled() { return shuffle; }
    public int getRepeat() { return repeat; }
    public boolean isVoice() { return mediaType == MessageItem.MEDIA_VOICE; }

    public void toggleShuffle() {
        shuffle = !shuffle;
        rebuildOrder(current);
        if (isPrepared()) updateNotification(); else notifyUi();
    }

    public void cycleRepeat() {
        repeat = (repeat + 1) % 3;
        if (isPrepared()) updateNotification(); else notifyUi();
    }

    public void playTrack(Track track) {
        if (track != null && order.contains(track)) {
            if (track == current) togglePlayback();
            else selectTrack(track);
        }
    }

    public boolean canStep(int direction) { return adjacent(direction) >= 0; }

    private int adjacent(int direction) {
        int index = order.indexOf(current);
        if (index < 0 || order.size() < 2) return -1;
        int next = index + direction;
        if (repeat == 1) return (next + order.size()) % order.size();
        return next >= 0 && next < order.size() ? next : -1;
    }

    private boolean step(int direction, boolean automatic) {
        if (automatic && current != null && mediaType == MessageItem.MEDIA_AUDIO && repeat == 2) {
            openSong();
            return true;
        }
        int next = adjacent(direction);
        if (next < 0 && automatic && current != null && mediaType == MessageItem.MEDIA_AUDIO && repeat == 1) {
            openSong();
            return true;
        }
        if (next < 0) return false;
        selectTrack(order.get(next));
        return true;
    }

    public void previous() { if (getPosition() > 3000 || !step(-1, false)) seekTo(0); }
    public void next() { step(1, false); }
    public boolean isPrepared() { return state == State.PLAYING || state == State.PAUSED; }
    public int getPosition() { return isPrepared() && player != null ? player.getCurrentPosition() : 0; }

    public void seekTo(int millis) {
        if (isPrepared() && player != null) player.seekTo(Math.max(0, Math.min(duration, millis)));
    }

    @Override public void onDestroy() {
        cancelQueueLookup();
        TdLibManager.getInstance().removeListener(this);
        unregisterReceiver(headphones);
        handler.removeCallbacks(downloadTimeout);
        releasePlayer();
        stopForeground(true);
        super.onDestroy();
    }

    @Override public void onConnectionStateChanged(String stateText) {}
    @Override public void onChatsUpdated() {}
    @Override public void onNewMessage(MessageItem message) {}
    @Override public void onHistoryLoaded(long chatId, List<MessageItem> messages) {}
    @Override public void onMessageFetched(MessageItem message) {}
    @Override public void onMessagesDeleted(long chatId, long[] messageIds) {}
    @Override public void onError(int code, String message) {}
}
