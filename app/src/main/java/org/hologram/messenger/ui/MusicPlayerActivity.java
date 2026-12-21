package org.hologram.messenger.ui;

import android.app.ActionBar;
import android.app.Activity;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.GradientDrawable;
import android.graphics.drawable.StateListDrawable;
import android.media.AudioManager;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.text.TextUtils;
import android.util.DisplayMetrics;
import android.view.Gravity;
import android.view.Menu;
import android.view.MenuItem;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.ImageButton;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.SeekBar;
import android.widget.TextView;

import org.hologram.messenger.R;
import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.model.MessageItem;
import org.hologram.messenger.service.MusicPlaybackService;
import org.hologram.messenger.service.MusicPlaybackService.State;
import org.hologram.messenger.service.MusicPlaybackService.Track;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.util.BitmapMemoryCache;
import org.hologram.messenger.util.MediaExport;

import java.util.ArrayList;
import java.util.Collections;
import java.util.List;

public final class MusicPlayerActivity extends Activity {
    private static final int MENU_SAVE = 1;
    private static final int MENU_CHAT = 2;
    private static final int MENU_STOP = 3;
    private final Handler handler = new Handler(Looper.getMainLooper());
    private final Runnable stateChanged = this::render;
    private final Runnable tick = new Runnable() {
        @Override public void run() {
            if (service == null || service.getState() != State.PLAYING) return;
            updateTime();
            handler.postDelayed(this, 450L);
        }
    };
    private MusicPlaybackService service;
    private boolean bound, seeking;
    private int menuFlags, accent, muted, artworkSize;
    private Track lastTrack;
    private String artworkPath;
    private ImageView cover;
    private TextView artworkFallback, title, artist, status, position, duration, queueHeader;
    private SeekBar seekBar;
    private ImageButton play, previous, next;
    private Button shuffle, repeat;
    private PlaylistAdapter playlist;

    private final ServiceConnection connection = new ServiceConnection() {
        @Override public void onServiceConnected(ComponentName name, IBinder binder) {
            if (service != null) service.unwatch(stateChanged);
            service = ((MusicPlaybackService.LocalBinder) binder).service();
            service.watch(stateChanged);
            render();
        }

        @Override public void onServiceDisconnected(ComponentName name) {
            if (service != null) service.unwatch(stateChanged);
            service = null;
            render();
        }
    };

    public static Intent forSong(Context context, MessageItem song) {
        return MusicPlaybackService.putSong(new Intent(context, MusicPlayerActivity.class), song);
    }

    public static Intent forQueue(Context context, MessageItem song, List<MessageItem> tracks) {
        return MusicPlaybackService.putQueue(new Intent(context, MusicPlayerActivity.class), song, tracks);
    }

    @Override protected void onCreate(Bundle state) {
        ThemeManager.applyTheme(this);
        super.onCreate(state);
        setVolumeControlStream(AudioManager.STREAM_MUSIC);
        ActionBar bar = getActionBar();
        if (bar != null) bar.setDisplayHomeAsUpEnabled(true);

        accent = ThemeManager.getAccentColor(this);
        muted = ThemeManager.getSecondaryTextColor(this);
        ListView list = new ListView(this);
        list.setHeaderDividersEnabled(false);
        View controls = getLayoutInflater().inflate(R.layout.activity_music_player, list, false);
        list.addHeaderView(controls, null, false);
        playlist = new PlaylistAdapter();
        list.setAdapter(playlist);
        list.setOnItemClickListener((parent, view, row, id) -> {
            int index = row - list.getHeaderViewsCount();
            if (service != null && index >= 0) startService(playbackIntent(MusicPlaybackService.ACTION_PICK)
                    .putExtra(MusicPlaybackService.EXTRA_TRACK_INDEX, index));
        });
        setContentView(list);

        cover = (ImageView) controls.findViewById(R.id.music_art);
        artworkFallback = (TextView) controls.findViewById(R.id.music_art_fallback);
        artworkFallback.setTextColor(accent);
        View frame = controls.findViewById(R.id.music_art_frame);
        DisplayMetrics display = getResources().getDisplayMetrics();
        artworkSize = Math.max(dp(84), Math.min(dp(248), Math.min(display.widthPixels - dp(48), display.heightPixels / 3)));
        frame.getLayoutParams().width = artworkSize;
        frame.getLayoutParams().height = artworkSize;
        frame.setBackground(HoloViews.shape(this, ThemeManager.isHoloDark() ? 0xff0d1c24 : 0xffdaeef6, 4, accent));
        seekBar = (SeekBar) controls.findViewById(R.id.music_seek);
        title = (TextView) controls.findViewById(R.id.music_title);
        artist = (TextView) controls.findViewById(R.id.music_artist);
        artist.setTextColor(muted);
        status = (TextView) controls.findViewById(R.id.music_status);
        status.setTextColor(accent);
        position = (TextView) controls.findViewById(R.id.music_position);
        position.setTextColor(accent);
        duration = (TextView) controls.findViewById(R.id.music_duration);
        duration.setTextColor(muted);
        queueHeader = (TextView) controls.findViewById(R.id.music_queue_header);
        queueHeader.setTextColor(accent);
        play = (ImageButton) controls.findViewById(R.id.music_play_pause);
        previous = (ImageButton) controls.findViewById(R.id.music_previous);
        next = (ImageButton) controls.findViewById(R.id.music_next);
        shuffle = (Button) controls.findViewById(R.id.music_shuffle);
        repeat = (Button) controls.findViewById(R.id.music_repeat);
        play.setBackground(playBackground());
        play.setColorFilter(Color.WHITE);
        previous.setOnClickListener(v -> sendAction(MusicPlaybackService.ACTION_PREVIOUS));
        next.setOnClickListener(v -> sendAction(MusicPlaybackService.ACTION_NEXT));
        play.setOnClickListener(v -> sendAction(MusicPlaybackService.ACTION_TOGGLE));
        shuffle.setOnClickListener(v -> { if (service != null) service.toggleShuffle(); });
        repeat.setOnClickListener(v -> { if (service != null) service.cycleRepeat(); });
        seekBar.setOnSeekBarChangeListener(new SeekBar.OnSeekBarChangeListener() {
            @Override public void onProgressChanged(SeekBar bar, int millis, boolean fromUser) {
                if (!fromUser) return;
                setText(position, formatTime(millis));
                if (!seeking && service != null) service.seekTo(millis); // Keyboard and accessibility.
            }
            @Override public void onStartTrackingTouch(SeekBar bar) { seeking = true; }
            @Override public void onStopTrackingTouch(SeekBar bar) {
                if (service != null) service.seekTo(bar.getProgress());
                seeking = false;
            }
        });
        if (state == null) playSelectedSong(getIntent());
        render();
    }

    private StateListDrawable playBackground() {
        StateListDrawable background = new StateListDrawable();
        background.addState(new int[]{-android.R.attr.state_enabled}, circle(0xff45606a));
        background.addState(new int[]{android.R.attr.state_pressed}, circle(0xff005a7b));
        background.addState(new int[]{android.R.attr.state_focused}, circle(0xff005a7b));
        background.addState(new int[0], circle(0xff007ca9));
        return background;
    }

    private static GradientDrawable circle(int color) {
        GradientDrawable background = new GradientDrawable();
        background.setShape(GradientDrawable.OVAL);
        background.setColor(color);
        return background;
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        playSelectedSong(intent);
    }

    private void playSelectedSong(Intent intent) {
        if (MusicPlaybackService.hasSong(intent)) startService(playbackIntent(MusicPlaybackService.ACTION_PLAY).putExtras(intent));
    }

    private Intent playbackIntent(String action) { return new Intent(this, MusicPlaybackService.class).setAction(action); }
    private void sendAction(String action) { if (service != null) startService(playbackIntent(action)); }

    @Override protected void onStart() {
        super.onStart();
        bound = bindService(new Intent(this, MusicPlaybackService.class), connection, BIND_AUTO_CREATE);
    }

    @Override protected void onStop() {
        handler.removeCallbacks(tick);
        if (service != null) service.unwatch(stateChanged);
        if (bound) unbindService(connection);
        bound = false;
        service = null;
        seeking = false;
        super.onStop();
    }

    private void render() {
        State state = service == null ? State.IDLE : service.getState();
        boolean ready = state == State.PLAYING || state == State.PAUSED;
        Track current = service == null ? null : service.getCurrentTrack();
        if (lastTrack != current) seeking = false;
        boolean music = current != null && !service.isVoice();
        String performer = service == null ? null : service.getArtist();
        setText(title, current == null ? getText(R.string.music_empty) : current.title);
        setText(artist, TextUtils.isEmpty(performer) ? (music ? getText(R.string.music_unknown_artist) : "") : performer);
        artist.setVisibility(artist.length() == 0 ? View.GONE : View.VISIBLE);

        CharSequence detail = "";
        if (state == State.DOWNLOADING) {
            int percent = service.getProgress();
            detail = percent < 0 ? getText(R.string.music_downloading) : getString(R.string.music_download_progress, percent);
        } else if (state == State.PREPARING) detail = getText(R.string.music_preparing);
        else if (state == State.ERROR) detail = getText(service.getError());
        setText(status, detail);
        status.setVisibility(detail.length() == 0 ? View.GONE : View.VISIBLE);

        String art = service == null ? null : service.getArtwork();
        if (!TextUtils.equals(art, artworkPath) || current != lastTrack) {
            artworkPath = art;
            Bitmap bitmap = art == null ? null : BitmapMemoryCache.getInstance().getBitmap(art, artworkSize, artworkSize);
            cover.setImageBitmap(bitmap);
            cover.setVisibility(bitmap == null ? View.GONE : View.VISIBLE);
            artworkFallback.setVisibility(bitmap == null ? View.VISIBLE : View.GONE);
        }
        int length = service == null ? 0 : service.getDuration();
        if (seekBar.getMax() != length) seekBar.setMax(length);
        seekBar.setEnabled(ready && length > 0);
        setText(duration, formatTime(length));
        updateTime();
        int label = state == State.PLAYING ? R.string.music_pause : R.string.music_play;
        play.setImageResource(state == State.PLAYING ? android.R.drawable.ic_media_pause : android.R.drawable.ic_media_play);
        play.setContentDescription(getText(label));
        play.setEnabled(ready || state == State.ERROR || state == State.FINISHED);
        previous.setEnabled(ready || (music && service.canStep(-1)));
        previous.setColorFilter(previous.isEnabled() ? accent : muted);
        next.setEnabled(music && service.canStep(1));
        next.setColorFilter(next.isEnabled() ? accent : muted);
        shuffle.setEnabled(music && service.getQueue().size() > 1);
        shuffle.setTextColor(music && service.isShuffled() && shuffle.isEnabled() ? accent : muted);
        shuffle.setSelected(music && service.isShuffled());
        repeat.setEnabled(music);
        int mode = music ? service.getRepeat() : 0;
        repeat.setText(mode == 2 ? "↻¹" : "↻");
        repeat.setTextColor(mode == 0 ? muted : accent);
        repeat.setContentDescription(getText(mode == 0 ? R.string.music_repeat_off : mode == 1 ? R.string.music_repeat_all : R.string.music_repeat_one));

        playlist.submit(music ? service.getQueue() : Collections.emptyList(), current);
        queueHeader.setVisibility(music ? View.VISIBLE : View.GONE);
        if (current != lastTrack) {
            MessageItem media = service == null ? null : service.currentMedia();
            updateMenu((service != null && service.canSaveTrack() ? 1 : 0) | (media != null && media.chatId != 0 && media.id > 0 ? 2 : 0)
                    | (current != null ? 4 : 0));
            lastTrack = current;
        }

        handler.removeCallbacks(tick);
        if (state == State.PLAYING) handler.postDelayed(tick, 450L);
    }

    private void updateTime() {
        if (seeking) return;
        int time = service == null ? 0 : service.getPosition();
        if (seekBar.getProgress() != time) seekBar.setProgress(time);
        setText(position, formatTime(time));
    }

    private void updateMenu(int flags) {
        if (flags != menuFlags) { menuFlags = flags; invalidateOptionsMenu(); }
    }

    private static void setText(TextView view, CharSequence value) {
        if (!TextUtils.equals(view.getText(), value)) view.setText(value);
    }

    private static String formatTime(int millis) {
        String formatted = MessageItem.formatDuration(millis / 1000);
        return formatted.isEmpty() ? "0:00" : formatted;
    }

    private int dp(int value) { return HoloViews.dp(this, value); }

    @Override public boolean onOptionsItemSelected(MenuItem item) {
        if (item.getItemId() == android.R.id.home) { finish(); return true; }
        if (service == null) return super.onOptionsItemSelected(item);
        if (item.getItemId() == MENU_SAVE) {
            MediaExport.save(this, service.currentMedia());
            return true;
        } else if (item.getItemId() == MENU_STOP) {
            sendAction(MusicPlaybackService.ACTION_STOP);
            return true;
        } else if (item.getItemId() == MENU_CHAT) {
            MessageItem media = service.currentMedia();
            if (media != null && media.chatId != 0L) {
                ChatItem chat = TdLibManager.getInstance().getChat(media.chatId);
                startActivity(new Intent(this, ChatActivity.class).putExtra(ChatActivity.EXTRA_CHAT_ID, media.chatId)
                        .putExtra(ChatActivity.EXTRA_CHAT_TITLE, chat == null ? null : chat.title)
                        .putExtra(ChatActivity.EXTRA_FOCUS_MESSAGE_ID, media.id));
            }
            return true;
        }
        return super.onOptionsItemSelected(item);
    }

    @Override public boolean onCreateOptionsMenu(Menu menu) {
        if ((menuFlags & 1) != 0) menu.add(0, MENU_SAVE, 0, R.string.save_to_downloads);
        if ((menuFlags & 2) != 0) menu.add(0, MENU_CHAT, 1, R.string.music_show_in_chat);
        if ((menuFlags & 4) != 0) menu.add(0, MENU_STOP, 2, R.string.music_stop);
        return true;
    }

    @Override public void onRequestPermissionsResult(int request, String[] permissions, int[] results) {
        super.onRequestPermissionsResult(request, permissions, results);
        MediaExport.onPermissionResult(this, request, results);
    }

    private final class PlaylistAdapter extends BaseAdapter {
        private final List<Track> tracks = new ArrayList<>();
        private Track current;
        void submit(List<Track> next, Track active) {
            if (current == active && tracks.equals(next)) return;
            current = active;
            tracks.clear();
            tracks.addAll(next);
            notifyDataSetChanged();
        }
        @Override public int getCount() { return tracks.size(); }
        @Override public Track getItem(int position) { return tracks.get(position); }
        @Override public long getItemId(int position) { return position; }
        @Override public View getView(int position, View view, ViewGroup parent) {
            Row row = view == null ? new Row() : (Row) view;
            Track track = getItem(position);
            boolean active = track == current;
            row.setBackgroundColor(active ? ThemeManager.getSelectionColor(MusicPlayerActivity.this) : Color.TRANSPARENT);
            row.number.setText(active ? "▶" : String.valueOf(position + 1));
            row.name.setText(track.title);
            row.name.setTextColor(active ? accent : ThemeManager.getPrimaryTextColor(MusicPlayerActivity.this));
            row.sub.setText(active ? getText(R.string.music_now_playing) : track.artist);
            row.sub.setVisibility(row.sub.length() == 0 ? View.GONE : View.VISIBLE);
            row.length.setText(MessageItem.formatDuration(track.seconds));
            return row;
        }
    }

    private final class Row extends LinearLayout {
        final TextView number, name, sub, length;
        Row() {
            super(MusicPlayerActivity.this);
            setGravity(Gravity.CENTER_VERTICAL);
            setMinimumHeight(dp(54));
            setPadding(dp(16), dp(6), dp(16), dp(6));
            number = rowText(14, accent);
            addView(number, new LayoutParams(dp(30), -2));
            LinearLayout title = new LinearLayout(getContext());
            title.setOrientation(VERTICAL);
            name = rowText(15, ThemeManager.getPrimaryTextColor(getContext()));
            name.setTypeface(null, Typeface.BOLD);
            sub = rowText(12, muted);
            title.addView(name);
            title.addView(sub);
            addView(title, new LayoutParams(0, -2, 1));
            length = rowText(12, muted);
            length.setPadding(dp(8), 0, 0, 0);
            addView(length);
        }
        private TextView rowText(int size, int color) {
            TextView text = new TextView(getContext());
            text.setTextColor(color);
            text.setTextSize(size);
            text.setSingleLine();
            text.setEllipsize(TextUtils.TruncateAt.END);
            return text;
        }
    }
}
