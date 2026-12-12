package com.quickprint.shop;

import android.content.Context;
import android.content.SharedPreferences;

/** Remembers whether the shop runs on this phone or on a server. */
final class ShopPrefs {
    private static final String FILE = "quick_print_shop";
    private static final String KEY_MODE = "mode";
    private static final String KEY_URL = "server_url";

    private ShopPrefs() {}

    private static SharedPreferences prefs(Context context) {
        return context.getApplicationContext().getSharedPreferences(FILE, Context.MODE_PRIVATE);
    }

    static boolean isServer(Context context) {
        return "server".equals(prefs(context).getString(KEY_MODE, "offline"));
    }

    static String serverUrl(Context context) {
        return prefs(context).getString(KEY_URL, "");
    }

    static void setServer(Context context, String url) {
        prefs(context).edit().putString(KEY_MODE, "server").putString(KEY_URL, url).apply();
    }

    static String watchKey(Context context) {
        return prefs(context).getString("watch_key", "");
    }

    static void setWatchKey(Context context, String key) {
        prefs(context).edit().putString("watch_key", key == null ? "" : key).apply();
    }

    static String lastSeen(Context context) {
        return prefs(context).getString("last_seen", "");
    }

    static void setLastSeen(Context context, String value) {
        prefs(context).edit().putString("last_seen", value == null ? "" : value).apply();
    }

    static void setOffline(Context context) {
        prefs(context).edit().putString(KEY_MODE, "offline").apply();
    }

    /** Turns what the user typed into a clean https URL. */
    static String normalise(String raw) {
        String url = String.valueOf(raw == null ? "" : raw).trim();
        if (url.isEmpty()) return "";
        if (!url.startsWith("http://") && !url.startsWith("https://")) url = "https://" + url;
        while (url.endsWith("/")) url = url.substring(0, url.length() - 1);
        return url;
    }
}
