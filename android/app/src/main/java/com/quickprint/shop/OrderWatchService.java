package com.quickprint.shop;

import android.app.Notification;
import android.app.NotificationChannel;
import android.app.NotificationManager;
import android.app.PendingIntent;
import android.app.Service;
import android.content.Context;
import android.content.Intent;
import android.content.SharedPreferences;
import android.os.Build;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * Watches the shop server in the background and raises a phone notification
 * whenever a customer sends a new order — even if the app is closed.
 */
public class OrderWatchService extends Service {

    public static final String CHANNEL_WATCH = "order_watch";
    public static final String CHANNEL_ORDERS = "orders";
    private static final int FOREGROUND_ID = 101;
    private static final long INTERVAL_MS = 60 * 1000;

    private final Handler handler = new Handler(Looper.getMainLooper());
    private boolean running = false;
    private volatile boolean fetching = false;

    private final Runnable tick = new Runnable() {
        @Override
        public void run() {
            checkOnce();
            if (running) handler.postDelayed(this, INTERVAL_MS);
        }
    };

    @Override
    public void onCreate() {
        super.onCreate();
        createChannels(this);
    }

    @Override
    public int onStartCommand(Intent intent, int flags, int startId) {
        startForeground(FOREGROUND_ID, buildWatchNotification(this));
        if (!running) {
            running = true;
            handler.post(tick);
        }
        return START_STICKY;
    }

    @Override
    public void onDestroy() {
        running = false;
        handler.removeCallbacks(tick);
        super.onDestroy();
    }

    @Override
    public IBinder onBind(Intent intent) {
        return null;
    }

    /* --------------------------------------------------------------- work */

    private void checkOnce() {
        if (fetching) return;
        final String base = ShopPrefs.serverUrl(this);
        final String key = ShopPrefs.watchKey(this);
        if (base.isEmpty() || key.isEmpty()) return;

        fetching = true;
        new Thread(new Runnable() {
            @Override
            public void run() {
                HttpURLConnection conn = null;
                try {
                    String since = ShopPrefs.lastSeen(OrderWatchService.this);
                    String url = base + "/api/feed?key=" + URLEncoder.encode(key, "UTF-8")
                            + (since.isEmpty() ? "" : "&since=" + URLEncoder.encode(since, "UTF-8"));
                    conn = (HttpURLConnection) new URL(url).openConnection();
                    conn.setConnectTimeout(8000);
                    conn.setReadTimeout(8000);
                    if (conn.getResponseCode() != 200) return;

                    StringBuilder body = new StringBuilder();
                    BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
                    String line;
                    while ((line = reader.readLine()) != null) body.append(line);
                    reader.close();

                    JSONObject json = new JSONObject(body.toString());
                    JSONArray orders = json.optJSONArray("orders");
                    String latest = json.optString("latest", "");

                    if (orders != null && orders.length() > 0) {
                        for (int i = 0; i < orders.length(); i++) {
                            JSONObject o = orders.getJSONObject(i);
                            notifyOrder(OrderWatchService.this, o.optString("id", ""), o.optString("name", "Customer"), o.optDouble("total", 0));
                        }
                    }
                    if (!latest.isEmpty()) ShopPrefs.setLastSeen(OrderWatchService.this, latest);
                } catch (Exception ignored) {
                    // offline or server asleep — try again next minute
                } finally {
                    if (conn != null) conn.disconnect();
                    fetching = false;
                }
            }
        }).start();
    }

    /* -------------------------------------------------------- notifications */

    static void createChannels(Context context) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.O) return;
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        NotificationChannel watch = new NotificationChannel(CHANNEL_WATCH, "Order watching", NotificationManager.IMPORTANCE_MIN);
        watch.setDescription("Keeps checking for new orders");
        watch.setShowBadge(false);
        nm.createNotificationChannel(watch);

        NotificationChannel orders = new NotificationChannel(CHANNEL_ORDERS, "New orders", NotificationManager.IMPORTANCE_HIGH);
        orders.setDescription("Alerts when a customer sends an order");
        orders.enableVibration(true);
        nm.createNotificationChannel(orders);
    }

    private static Notification buildWatchNotification(Context context) {
        Intent open = new Intent(context, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pending = PendingIntent.getActivity(context, 0, open,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, CHANNEL_WATCH)
                : new Notification.Builder(context);

        return builder
                .setContentTitle("Quick Print Shop")
                .setContentText("Watching for new orders")
                .setSmallIcon(android.R.drawable.stat_notify_sync)
                .setOngoing(true)
                .setContentIntent(pending)
                .build();
    }

    static void notifyOrder(Context context, String id, String name, double total) {
        NotificationManager nm = (NotificationManager) context.getSystemService(Context.NOTIFICATION_SERVICE);
        if (nm == null) return;

        Intent open = new Intent(context, MainActivity.class);
        open.setFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_CLEAR_TOP);
        PendingIntent pending = PendingIntent.getActivity(context, id.hashCode() & 0xffff, open,
                Build.VERSION.SDK_INT >= Build.VERSION_CODES.M ? PendingIntent.FLAG_IMMUTABLE : 0);

        Notification.Builder builder = Build.VERSION.SDK_INT >= Build.VERSION_CODES.O
                ? new Notification.Builder(context, CHANNEL_ORDERS)
                : new Notification.Builder(context);

        builder.setContentTitle("New order — " + name)
                .setContentText("Rs " + Math.round(total) + " · " + id)
                .setSmallIcon(android.R.drawable.stat_notify_chat)
                .setAutoCancel(true)
                .setContentIntent(pending)
                .setDefaults(Notification.DEFAULT_SOUND | Notification.DEFAULT_VIBRATE)
                .setPriority(Notification.PRIORITY_HIGH);

        nm.notify((id == null ? String.valueOf(System.currentTimeMillis()) : id).hashCode() & 0xffff, builder.build());
    }
}
