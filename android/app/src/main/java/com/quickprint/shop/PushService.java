package com.quickprint.shop;

import android.app.Notification;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.content.Context;
import android.content.Intent;
import android.os.Build;

import com.google.firebase.messaging.FirebaseMessagingService;
import com.google.firebase.messaging.RemoteMessage;

import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;

/** Receives Google push messages so an order alert arrives even when the app is closed. */
public class PushService extends FirebaseMessagingService {

    @Override
    public void onNewToken(String token) {
        sendTokenToShop(token);
    }

    @Override
    public void onMessageReceived(RemoteMessage message) {
        String title = "New order";
        String body = "";
        if (message.getNotification() != null) {
            if (message.getNotification().getTitle() != null) title = message.getNotification().getTitle();
            if (message.getNotification().getBody() != null) body = message.getNotification().getBody();
        }
        if (message.getData().size() > 0) {
            if (message.getData().get("title") != null) title = message.getData().get("title");
            if (message.getData().get("body") != null) body = message.getData().get("body");
        }
        show(this, title, body);
    }

    /** The app tells the shop server which phone to notify. */
    static void sendTokenToShop(final String token) {
        new Thread(new Runnable() {
            @Override
            public void run() {
                try {
                    String base = ShopPrefs.serverUrl(com.quickprint.shop.MainActivity.getContext());
                    if (base == null || base.isEmpty()) return;
                    URL url = new URL(base + "/api/push/fcm");
                    HttpURLConnection conn = (HttpURLConnection) url.openConnection();
                    conn.setRequestMethod("POST");
                    conn.setDoOutput(true);
                    conn.setRequestProperty("Content-Type", "application/json");
                    String body = "{\"token\":\"" + token + "\"}";
                    OutputStream out = conn.getOutputStream();
                    out.write(body.getBytes("UTF-8"));
                    out.close();
                    conn.getResponseCode();
                    conn.disconnect();
                } catch (Exception ignored) { }
            }
        }).start();
    }

    static void show(Context context, String title, String body) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;
        OrderWatchService.createChannels(context);

        Intent open = new Intent(context, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pending = PendingIntent.getActivity(context, 0, open,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, OrderWatchService.CHANNEL_ORDERS)
                : new Notification.Builder(context);

        builder.setContentTitle(title)
                .setContentText(body)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .setDefaults(Notification.DEFAULT_SOUND | Notification.DEFAULT_VIBRATE)
                .setPriority(Notification.PRIORITY_HIGH);

        nm.notify((int) (System.currentTimeMillis() % 100000), builder.build());
    }
}
