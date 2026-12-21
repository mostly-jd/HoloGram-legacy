package org.hologram.messenger.service;

import android.app.AlarmManager;
import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.os.IBinder;
import android.os.SystemClock;

import org.hologram.messenger.model.ChatItem;
import org.hologram.messenger.tdlib.TdLibManager;
import org.hologram.messenger.ui.ChatActivity;

public class TelegramBackgroundService extends Service {

    private static final int HEARTBEAT_REQUEST_CODE = 4101;
    private static final long HEARTBEAT_INTERVAL_MS = 5 * 60 * 1000L;

    @Override
    public void onCreate() {
        super.onCreate();
        TdLibManager.getInstance().init(this);
        scheduleHeartbeat();
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        TdLibManager.getInstance().init(this);
        scheduleHeartbeat();
        return START_STICKY;
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    private void scheduleHeartbeat() {
        AlarmManager am = (AlarmManager) getSystemService(Context.ALARM_SERVICE);
        if (am == null) return;
        Intent i = new Intent(this, TelegramBackgroundService.class);
        PendingIntent pi = PendingIntent.getService(
                this, HEARTBEAT_REQUEST_CODE, i, PendingIntent.FLAG_UPDATE_CURRENT);
        am.setInexactRepeating(
                AlarmManager.ELAPSED_REALTIME_WAKEUP,
                SystemClock.elapsedRealtime() + HEARTBEAT_INTERVAL_MS,
                HEARTBEAT_INTERVAL_MS,
                pi
        );
    }

    public static void showIncomingNotification(Context context, long chatId, String title, String text) {
        showIncomingNotification(context, chatId, title, text, false);
    }

    @SuppressWarnings("deprecation")
    public static void showIncomingNotification(Context context, long chatId, String title, String text, boolean silent) {
        ChatItem chat = TdLibManager.getInstance().getChat(chatId);
        if (TdLibManager.getInstance().isChatMuted(chat)) {
            return;
        }

        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        Intent openChat = new Intent(context, ChatActivity.class);
        openChat.putExtra(ChatActivity.EXTRA_CHAT_ID, chatId);
        openChat.putExtra(ChatActivity.EXTRA_CHAT_TITLE, title);
        openChat.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);

        PendingIntent pi = PendingIntent.getActivity(
                context,
                (int) (chatId & 0x7FFFFFFF),
                openChat,
                PendingIntent.FLAG_UPDATE_CURRENT
        );

        Notification.Builder builder = new Notification.Builder(context)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setContentTitle(title)
                .setContentText(text)
                .setTicker(title + ": " + text)
                .setWhen(System.currentTimeMillis())
                .setAutoCancel(true)
                .setContentIntent(pi);

        if (!silent && !TdLibManager.getInstance().isChatSilent(chat)) {
            builder.setDefaults(Notification.DEFAULT_SOUND | Notification.DEFAULT_VIBRATE);
        }

        nm.notify((int) (chatId & 0x7FFFFFFF), builder.getNotification());
    }
}