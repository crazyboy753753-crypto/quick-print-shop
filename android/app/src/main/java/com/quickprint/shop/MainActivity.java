package com.quickprint.shop;

import android.Manifest;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.print.PrintAttributes;
import android.print.PrintDocumentAdapter;
import android.print.PrintManager;
import android.provider.MediaStore;
import android.util.Base64;
import android.view.KeyEvent;
import android.view.View;
import android.webkit.CookieManager;
import android.webkit.DownloadListener;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.ProgressBar;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.File;
import java.io.FileOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;

/**
 * Quick Print Shop — runs the dashboard either from the bundled page (offline)
 * or from the shop's own server. The shell only adds file picking, camera,
 * printing, sharing and barcode lookup.
 */
public class MainActivity extends Activity {

    private static final String OFFLINE_ASSET = "web/offline.html";
    private static final String APP_ORIGIN = "https://quickprint.local/";
    private static final int REQUEST_FILES = 12;
    private static final int REQUEST_CAMERA = 21;
    private static final int REQUEST_NOTIFY = 41;
    private static final int REQUEST_SETUP = 31;

    private static Context appContext;
    private WebView web;
    private ProgressBar progress;
    private WebView activePrintView;
    private ValueCallback<Uri[]> fileCallback;
    private String serverUrl = "";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);
        appContext = getApplicationContext();

        web = findViewById(R.id.web);
        progress = findViewById(R.id.progress);

        configureWebView();

        if (ShopPrefs.isServer(this) && !ShopPrefs.serverUrl(this).isEmpty()) {
            serverUrl = ShopPrefs.serverUrl(this);
            web.loadUrl(serverUrl + "/owner");
            registerForPush();
        } else if (!ShopPrefs.isServer(this) && ShopPrefs.serverUrl(this).isEmpty() && !getSharedPreferences("quick_print_shop", MODE_PRIVATE).getBoolean("asked", false)) {
            getSharedPreferences("quick_print_shop", MODE_PRIVATE).edit().putBoolean("asked", true).apply();
            startActivityForResult(new Intent(this, SetupActivity.class), REQUEST_SETUP);
        } else {
            loadOffline();
        }
    }

    public static Context getContext() {
        return appContext;
    }

    private void registerForPush() {
        try {
            com.google.firebase.messaging.FirebaseMessaging.getInstance().getToken()
                .addOnCompleteListener(new com.google.android.gms.tasks.OnCompleteListener<String>() {
                    @Override
                    public void onComplete(com.google.android.gms.tasks.Task<String> task) {
                        if (task.isSuccessful() && task.getResult() != null) {
                            PushService.sendTokenToShop(task.getResult());
                        }
                    }
                });
        } catch (Exception ignored) { }
    }

    private void loadOffline() {
        try {
            InputStream in = getAssets().open(OFFLINE_ASSET);
            ByteArrayOutputStream buffer = new ByteArrayOutputStream();
            byte[] chunk = new byte[8192];
            int read;
            while ((read = in.read(chunk)) > 0) buffer.write(chunk, 0, read);
            in.close();
            progress.setVisibility(View.GONE);
            web.loadDataWithBaseURL(APP_ORIGIN, buffer.toString("UTF-8"), "text/html", "UTF-8", null);
        } catch (Exception e) {
            toastOnUi("The shop data is missing from the app. Please reinstall.");
        }
    }

    private void startWatcher() {
        if (!ShopPrefs.isServer(this) || ShopPrefs.watchKey(this).isEmpty()) return;
        try {
            OrderWatchService.createChannels(this);
            Intent service = new Intent(this, OrderWatchService.class);
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) startForegroundService(service);
            else startService(service);
        } catch (Exception e) {
            toastOnUi("Could not start order alerts");
        }
    }

    private void openSetup() {
        startActivityForResult(new Intent(this, SetupActivity.class), REQUEST_SETUP);
    }

    private void configureWebView() {
        WebSettings s = web.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setAllowFileAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        web.addJavascriptInterface(new AppBridge(), "AndroidBridge");
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(web, true);

        web.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                return handleUrl(request.getUrl().toString());
            }

            @SuppressWarnings("deprecation")
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, String url) {
                return handleUrl(url);
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                progress.setVisibility(View.GONE);
            }

            @Override
            public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
                progress.setVisibility(View.GONE);
            }
        });

        web.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                if (newProgress < 100) {
                    progress.setVisibility(View.VISIBLE);
                    progress.setProgress(newProgress);
                } else {
                    progress.setVisibility(View.GONE);
                }
            }

            @Override
            public void onPermissionRequest(final PermissionRequest request) {
                runOnUiThread(new Runnable() {
                    @Override
                    public void run() {
                        for (String resource : request.getResources()) {
                            if (PermissionRequest.RESOURCE_VIDEO_CAPTURE.equals(resource)) {
                                request.grant(new String[]{resource});
                                return;
                            }
                        }
                        request.deny();
                    }
                });
            }

            @Override
            public boolean onShowFileChooser(WebView view, ValueCallback<Uri[]> callback, FileChooserParams params) {
                if (fileCallback != null) fileCallback.onReceiveValue(null);
                fileCallback = callback;
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("*/*");
                intent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true);
                try {
                    startActivityForResult(Intent.createChooser(intent, "Select the file"), REQUEST_FILES);
                    return true;
                } catch (Exception e) {
                    fileCallback = null;
                    toastOnUi("No file manager found on this phone");
                    return false;
                }
            }
        });

        web.setDownloadListener(new DownloadListener() {
            @Override
            public void onDownloadStart(String url, String userAgent, String contentDisposition, String mimeType, long contentLength) {
                try {
                    String name = URLUtil.guessFileName(url, contentDisposition, mimeType);
                    DownloadManager.Request request = new DownloadManager.Request(Uri.parse(url));
                    request.addRequestHeader("User-Agent", userAgent);
                    String cookie = CookieManager.getInstance().getCookie(url);
                    if (cookie != null) request.addRequestHeader("Cookie", cookie);
                    request.setTitle(name);
                    request.setNotificationVisibility(DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                    request.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, name);
                    DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                    if (dm != null) {
                        dm.enqueue(request);
                        toastOnUi("Downloading " + name);
                        return;
                    }
                    throw new IllegalStateException("no download manager");
                } catch (Exception e) {
                    openExternal(url);
                }
            }
        });
    }

    private boolean handleUrl(String url) {
        if (url == null) return false;
        if (url.startsWith("file://") || url.startsWith("about:")) return false;
        if (url.startsWith(APP_ORIGIN)) return false;
        if (!serverUrl.isEmpty() && url.startsWith(serverUrl)) return false;
        if (url.startsWith("tel:") || url.startsWith("mailto:") || url.startsWith("sms:")
                || url.startsWith("whatsapp:") || url.startsWith("intent:") || url.startsWith("geo:")) {
            openExternal(url);
            return true;
        }
        openExternal(url);
        return true;
    }

    private void openExternal(String url) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            startActivity(intent);
        } catch (Exception e) {
            toastOnUi("Nothing on this phone can open that link");
        }
    }

    @Override
    protected void onActivityResult(int requestCode, int resultCode, Intent data) {
        if (requestCode == REQUEST_FILES) {
            if (fileCallback == null) return;
            Uri[] results = null;
            if (resultCode == RESULT_OK && data != null) {
                if (data.getClipData() != null) {
                    int count = data.getClipData().getItemCount();
                    results = new Uri[count];
                    for (int i = 0; i < count; i++) results[i] = data.getClipData().getItemAt(i).getUri();
                } else if (data.getData() != null) {
                    results = new Uri[]{data.getData()};
                }
            }
            fileCallback.onReceiveValue(results);
            fileCallback = null;
            return;
        }
        if (requestCode == REQUEST_SETUP) {
            if (ShopPrefs.isServer(this) && !ShopPrefs.serverUrl(this).isEmpty()) {
                serverUrl = ShopPrefs.serverUrl(this);
                web.loadUrl(serverUrl + "/owner");
            } else {
                loadOffline();
            }
            return;
        }
        super.onActivityResult(requestCode, resultCode, data);
    }

    @Override
    public void onRequestPermissionsResult(int requestCode, String[] permissions, int[] grantResults) {
        if (requestCode == REQUEST_CAMERA) {
            boolean granted = grantResults.length > 0 && grantResults[0] == PackageManager.PERMISSION_GRANTED;
            notifyCamera(granted);
            return;
        }
        super.onRequestPermissionsResult(requestCode, permissions, grantResults);
    }

    private void notifyCamera(final boolean granted) {
        if (web == null) return;
        web.post(new Runnable() {
            @Override
            public void run() {
                web.evaluateJavascript("window.__cameraResult && window.__cameraResult(" + granted + ")", null);
            }
        });
    }

    private void toastOnUi(final String message) {
        runOnUiThread(new Runnable() {
            @Override
            public void run() {
                Toast.makeText(MainActivity.this, message, Toast.LENGTH_SHORT).show();
            }
        });
    }

    private String safeEncode(String value) {
        try {
            return URLEncoder.encode(value, "UTF-8");
        } catch (Exception e) {
            return value;
        }
    }

    private String fetchJson(String urlText) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlText);
            conn = (HttpURLConnection) url.openConnection();
            conn.setConnectTimeout(3500);
            conn.setReadTimeout(3500);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("User-Agent", "QuickPrintShop/1.1");
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) return "";
            StringBuilder body = new StringBuilder();
            BufferedReader reader = new BufferedReader(new InputStreamReader(conn.getInputStream(), "UTF-8"));
            String line;
            while ((line = reader.readLine()) != null) body.append(line);
            reader.close();
            return body.toString();
        } catch (Exception e) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        if (keyCode == KeyEvent.KEYCODE_BACK && web != null && web.canGoBack()) {
            web.goBack();
            return true;
        }
        return super.onKeyDown(keyCode, event);
    }

    @Override
    protected void onDestroy() {
        if (activePrintView != null) {
            activePrintView.destroy();
            activePrintView = null;
        }
        if (web != null) {
            web.destroy();
            web = null;
        }
        super.onDestroy();
    }

    /* ------------------------------------------------------------ bridge */

    public class AppBridge {

        @JavascriptInterface
        public void shareText(final String text) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        Intent send = new Intent(Intent.ACTION_SEND);
                        send.setType("text/plain");
                        send.putExtra(Intent.EXTRA_SUBJECT, "Bill from Quick Print Shop");
                        send.putExtra(Intent.EXTRA_TEXT, text);
                        Intent chooser = Intent.createChooser(send, "Share bill");
                        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(chooser);
                    } catch (Exception e) {
                        toastOnUi("No app available to share");
                    }
                }
            });
        }

        @JavascriptInterface
        public void sharePdf(final String base64, final String name) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        byte[] bytes = Base64.decode(base64, Base64.DEFAULT);
                        Uri uri;
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            ContentValues values = new ContentValues();
                            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                            values.put(MediaStore.MediaColumns.MIME_TYPE, "application/pdf");
                            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS + "/QuickPrintShop");
                            uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                            if (uri == null) throw new IllegalStateException("no download location");
                            OutputStream out = getContentResolver().openOutputStream(uri);
                            out.write(bytes);
                            out.close();
                        } else {
                            File dir = new File(Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS), "QuickPrintShop");
                            if (!dir.exists()) dir.mkdirs();
                            File file = new File(dir, name);
                            FileOutputStream out = new FileOutputStream(file);
                            out.write(bytes);
                            out.close();
                            toastOnUi("PDF saved to Downloads/QuickPrintShop/" + name);
                            return;
                        }
                        Intent send = new Intent(Intent.ACTION_SEND);
                        send.setType("application/pdf");
                        send.putExtra(Intent.EXTRA_STREAM, uri);
                        send.putExtra(Intent.EXTRA_SUBJECT, "Bill from Quick Print Shop");
                        send.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                        Intent chooser = Intent.createChooser(send, "Share bill PDF");
                        chooser.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                        startActivity(chooser);
                    } catch (Exception e) {
                        toastOnUi("Could not share the PDF");
                    }
                }
            });
        }

        @JavascriptInterface
        public void shareWhatsApp(final String number, final String text) {
            try {
                openExternal("https://wa.me/" + number + "?text=" + URLEncoder.encode(text, "UTF-8"));
            } catch (Exception e) {
                toastOnUi("Could not open WhatsApp");
            }
        }

        @JavascriptInterface
        public void printHtml(final String html) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        final WebView printView = new WebView(MainActivity.this);
                        printView.setWebViewClient(new WebViewClient() {
                            @Override
                            public void onPageFinished(WebView view, String url) {
                                try {
                                    PrintManager pm = (PrintManager) getSystemService(Context.PRINT_SERVICE);
                                    PrintDocumentAdapter adapter = view.createPrintDocumentAdapter("QuickPrintShop");
                                    PrintAttributes attrs = new PrintAttributes.Builder()
                                            .setMediaSize(PrintAttributes.MediaSize.ISO_A5)
                                            .setMinMargins(PrintAttributes.Margins.NO_MARGINS)
                                            .build();
                                    pm.print("Quick Print Shop", adapter, attrs);
                                } catch (Exception e) {
                                    toastOnUi("Printing is not available on this phone");
                                }
                            }
                        });
                        activePrintView = printView;
                        printView.loadDataWithBaseURL(null, html, "text/html", "UTF-8", null);
                    } catch (Exception e) {
                        toastOnUi("Could not start printing");
                    }
                }
            });
        }

        @JavascriptInterface
        public void saveFile(final String name, final String content) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    try {
                        byte[] bytes = content.getBytes("UTF-8");
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                            ContentValues values = new ContentValues();
                            values.put(MediaStore.MediaColumns.DISPLAY_NAME, name);
                            values.put(MediaStore.MediaColumns.MIME_TYPE, "text/csv");
                            values.put(MediaStore.MediaColumns.RELATIVE_PATH, Environment.DIRECTORY_DOWNLOADS);
                            Uri uri = getContentResolver().insert(MediaStore.Downloads.EXTERNAL_CONTENT_URI, values);
                            if (uri == null) throw new IllegalStateException("no download location");
                            OutputStream out = getContentResolver().openOutputStream(uri);
                            out.write(bytes);
                            out.close();
                        } else {
                            File dir = Environment.getExternalStoragePublicDirectory(Environment.DIRECTORY_DOWNLOADS);
                            if (!dir.exists()) dir.mkdirs();
                            File file = new File(dir, name);
                            FileOutputStream out = new FileOutputStream(file);
                            out.write(bytes);
                            out.close();
                        }
                        toastOnUi("Saved to Downloads/" + name);
                    } catch (Exception e) {
                        toastOnUi("Could not save the file");
                    }
                }
            });
        }

        @JavascriptInterface
        public void requestCamera() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (checkSelfPermission(Manifest.permission.CAMERA) == PackageManager.PERMISSION_GRANTED) {
                        notifyCamera(true);
                    } else {
                        requestPermissions(new String[]{Manifest.permission.CAMERA}, REQUEST_CAMERA);
                    }
                }
            });
        }

        @JavascriptInterface
        public void startOrderWatch(final String key) {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    if (key == null || key.isEmpty()) return;
                    ShopPrefs.setWatchKey(MainActivity.this, key);
                    if (Build.VERSION.SDK_INT >= 33
                            && checkSelfPermission("android.permission.POST_NOTIFICATIONS") != PackageManager.PERMISSION_GRANTED) {
                        requestPermissions(new String[]{"android.permission.POST_NOTIFICATIONS"}, REQUEST_NOTIFY);
                    }
                    startWatcher();
                }
            });
        }

        @JavascriptInterface
        public void stopOrderWatch() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    stopService(new Intent(MainActivity.this, OrderWatchService.class));
                }
            });
        }

        @JavascriptInterface
        public void openServerSetup() {
            runOnUiThread(new Runnable() {
                @Override
                public void run() {
                    openSetup();
                }
            });
        }

        @JavascriptInterface
        public void lookupBarcode(final String code) {
            new Thread(new Runnable() {
                @Override
                public void run() {
                    String payload = "{\"error\":\"notfound\"}";
                    boolean networkFailed = false;

                    String upc = fetchJson("https://api.upcitemdb.com/prod/trial/lookup?upc=" + safeEncode(code));
                    if (upc != null) {
                        try {
                            JSONObject root = new JSONObject(upc);
                            JSONArray items = root.optJSONArray("items");
                            if (items != null && items.length() > 0) {
                                JSONObject item = items.getJSONObject(0);
                                String name = (item.optString("brand", "") + " " + item.optString("title", ""))
                                        .replaceAll("\\s+", " ").trim();
                                if (!name.isEmpty()) {
                                    JSONObject out = new JSONObject();
                                    out.put("name", name.length() > 70 ? name.substring(0, 70) : name);
                                    out.put("description", item.optString("description", ""));
                                    out.put("price", item.optDouble("lowest_recorded_price", 0));
                                    payload = out.toString();
                                }
                            }
                        } catch (Exception ignored) { }
                    } else {
                        networkFailed = true;
                    }

                    if (payload.contains("notfound")) {
                        String off = fetchJson("https://world.openfoodfacts.org/api/v2/product/" + safeEncode(code) + ".json");
                        if (off != null) {
                            try {
                                JSONObject root = new JSONObject(off);
                                if (root.optInt("status", 0) == 1) {
                                    JSONObject product = root.optJSONObject("product");
                                    if (product != null) {
                                        String name = (product.optString("brands", "") + " " + product.optString("product_name", ""))
                                                .replaceAll("\\s+", " ").trim();
                                        if (!name.isEmpty()) {
                                            JSONObject out = new JSONObject();
                                            out.put("name", name.length() > 70 ? name.substring(0, 70) : name);
                                            out.put("description", product.optString("generic_name", ""));
                                            out.put("price", 0);
                                            payload = out.toString();
                                        }
                                    }
                                }
                            } catch (Exception ignored) { }
                        }
                    }

                    if (payload.contains("notfound") && networkFailed) {
                        payload = "{\"error\":\"offline\"}";
                    }

                    final String result = payload;
                    runOnUiThread(new Runnable() {
                        @Override
                        public void run() {
                            if (web != null) {
                                web.evaluateJavascript("window.__barcodeInfo && window.__barcodeInfo(" + result + ")", null);
                            }
                        }
                    });
                }
            }).start();
        }

        @JavascriptInterface
        public String appVersion() {
            return "1.1";
        }

        @JavascriptInterface
        public boolean isOfflineMode() {
            return !ShopPrefs.isServer(MainActivity.this);
        }
    }
}
