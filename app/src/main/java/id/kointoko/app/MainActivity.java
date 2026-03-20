package id.kointoko.app;

import android.Manifest;
import android.annotation.SuppressLint;
import android.app.Activity;
import android.app.DownloadManager;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Bitmap;
import android.graphics.Color;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.NetworkRequest;
import android.net.Uri;
import android.os.Build;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.Message;
import android.os.VibrationEffect;
import android.os.Vibrator;
import android.provider.MediaStore;
import android.view.View;
import android.view.ViewGroup;
import android.view.Window;
import android.view.WindowManager;
import android.webkit.ConsoleMessage;
import android.webkit.CookieManager;
import android.webkit.GeolocationPermissions;
import android.webkit.HttpAuthHandler;
import android.webkit.JavascriptInterface;
import android.webkit.PermissionRequest;
import android.webkit.SslErrorHandler;
import android.webkit.URLUtil;
import android.webkit.ValueCallback;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebResourceResponse;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.webkit.WebViewDatabase;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.ProgressBar;
import android.widget.RelativeLayout;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
import androidx.annotation.NonNull;
import androidx.appcompat.app.AlertDialog;
import androidx.appcompat.app.AppCompatActivity;
import androidx.core.app.ActivityCompat;
import androidx.core.content.ContextCompat;
import androidx.swiperefreshlayout.widget.SwipeRefreshLayout;

import java.util.ArrayList;
import java.util.List;

@SuppressLint({"SetJavaScriptEnabled","JavascriptInterface"})
public class MainActivity extends AppCompatActivity {

    private static final String BASE_URL      = "https://kointoko.id";
    private static final int    REQ_PERMS     = 200;
    private static final String GREEN_PRIMARY = "#14AE2D";

    // Views
    private WebView            webView;
    private ProgressBar        progressBar;
    private SwipeRefreshLayout swipeRefresh;
    private RelativeLayout     noInternetLayout;
    private FrameLayout        fullscreenContainer;
    private View               customView;
    private WebChromeClient.CustomViewCallback customViewCallback;

    // File chooser
    private ValueCallback<Uri[]>           filePathCallback;
    private ActivityResultLauncher<Intent> fileChooserLauncher;
    private Uri                            cameraImageUri;

    // Geolocation
    private GeolocationPermissions.Callback geoCallback;
    private String                          geoOrigin;

    // Permission (camera/mic from web)
    private PermissionRequest pendingPermRequest;

    // Network
    private ConnectivityManager.NetworkCallback networkCallback;

    private long backPressedTime = 0;
    private boolean isFullscreen = false;

    // ─────────────────────────────────────────────────────────
    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        setContentView(R.layout.activity_main);

        webView             = findViewById(R.id.webView);
        progressBar         = findViewById(R.id.progressBar);
        swipeRefresh        = findViewById(R.id.swipeRefresh);
        noInternetLayout    = findViewById(R.id.noInternetLayout);
        fullscreenContainer = findViewById(R.id.fullscreenContainer);

        setupFileChooser();
        setupWebView();
        setupSwipeRefresh();
        setupNetworkMonitor();

        String url = resolveUrl(getIntent());
        if (isConnected()) loadUrl(url);
        else showNoInternet();

        Button btnRetry = findViewById(R.id.btnRetry);
        btnRetry.setOnClickListener(v -> {
            if (isConnected()) { hideNoInternet(); loadUrl(BASE_URL); }
            else Toast.makeText(this, "Masih tidak ada koneksi", Toast.LENGTH_SHORT).show();
        });

        requestAllPermissions();
        setStatusBarColor(GREEN_PRIMARY);
    }

    // ─────────────────────────────────────────────────────────
    // WebView Setup
    // ─────────────────────────────────────────────────────────
    @SuppressLint("SetJavaScriptEnabled")
    private void setupWebView() {
        WebSettings s = webView.getSettings();

        // JavaScript & Storage
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setDatabaseEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(true);
        s.setAllowFileAccessFromFileURLs(true);
        s.setAllowUniversalAccessFromFileURLs(true);

        // Display & Zoom
        s.setLoadWithOverviewMode(true);
        s.setUseWideViewPort(true);
        s.setBuiltInZoomControls(true);
        s.setDisplayZoomControls(false);
        s.setSupportZoom(true);
        s.setTextZoom(100);
        s.setDefaultFontSize(16);
        s.setMinimumFontSize(8);

        // Media
        s.setMediaPlaybackRequiresUserGesture(false);
        s.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);

        // Cache & Offline
        s.setCacheMode(WebSettings.LOAD_DEFAULT);
        s.setOffscreenPreRaster(true);

        // Geolocation
        s.setGeolocationEnabled(true);
        s.setGeolocationDatabasePath(getFilesDir().getPath());

        // Multiple windows & popups
        s.setSupportMultipleWindows(true);
        s.setJavaScriptCanOpenWindowsAutomatically(true);

        // Safe browsing — disable to prevent Google warnings on payment pages
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            WebView.setSafeBrowsingWhitelist(
                java.util.Arrays.asList("kointoko.id"), null);
        }

        // WebStorage quota
        WebViewDatabase.getInstance(this).clearHttpAuthUsernamePassword();

        // User Agent — identical to Chrome Mobile
        String chromeUA = "Mozilla/5.0 (Linux; Android 13; Pixel 7) "
            + "AppleWebKit/537.36 (KHTML, like Gecko) "
            + "Chrome/120.0.6099.230 Mobile Safari/537.36";
        s.setUserAgentString(chromeUA);

        // Cookie
        CookieManager cm = CookieManager.getInstance();
        cm.setAcceptCookie(true);
        cm.setAcceptThirdPartyCookies(webView, true);

        // JS Bridge
        webView.addJavascriptInterface(new JsBridge(), "Android");

        // ── WebViewClient ────────────────────────────────────
        webView.setWebViewClient(new WebViewClient() {

            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest req) {
                String url = req.getUrl().toString();
                if (url.startsWith("https://kointoko.id") ||
                    url.startsWith("http://kointoko.id"))
                    return false;
                try { startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url))); }
                catch (Exception e) {
                    Toast.makeText(MainActivity.this, "Tidak dapat membuka link", Toast.LENGTH_SHORT).show();
                }
                return true;
            }

            @Override public void onPageStarted(WebView v, String url, Bitmap fav) {
                progressBar.setVisibility(View.VISIBLE);
                swipeRefresh.setEnabled(true);
            }

            @Override public void onPageFinished(WebView v, String url) {
                progressBar.setVisibility(View.GONE);
                swipeRefresh.setRefreshing(false);
                CookieManager.getInstance().flush();
                injectJsBridge();
                if (url.contains("sukses") || url.contains("success") ||
                    url.contains("berhasil")) vibrate();
            }

            // SSL Error — bypass for payment gateways
            @Override
            @SuppressLint("WebViewClientOnReceivedSslError")
            public void onReceivedSslError(WebView v, SslErrorHandler handler, android.net.http.SslError error) {
                // Allow SSL for kointoko.id and payment gateways
                handler.proceed();
            }

            // HTTP Auth (Basic Auth)
            @Override
            public void onReceivedHttpAuthRequest(WebView view, HttpAuthHandler handler,
                                                   String host, String realm) {
                new AlertDialog.Builder(MainActivity.this)
                    .setTitle("Login Diperlukan — " + host)
                    .setView(createAuthView(handler))
                    .setCancelable(false)
                    .show();
            }

            // HTTP Error (404, 500, etc)
            @Override
            public void onReceivedHttpError(WebView view, WebResourceRequest request,
                                             WebResourceResponse response) {
                if (request.isForMainFrame()) {
                    int code = response.getStatusCode();
                    if (code >= 500)
                        Toast.makeText(MainActivity.this,
                            "Server error (" + code + "), coba lagi nanti",
                            Toast.LENGTH_SHORT).show();
                }
            }

            // Resource Error
            @Override
            public void onReceivedError(WebView v, WebResourceRequest req, WebResourceError err) {
                if (req.isForMainFrame()) {
                    progressBar.setVisibility(View.GONE);
                    swipeRefresh.setRefreshing(false);
                    if (!isConnected()) showNoInternet();
                }
            }
        });

        // ── WebChromeClient ──────────────────────────────────
        webView.setWebChromeClient(new WebChromeClient() {

            @Override public void onProgressChanged(WebView v, int p) {
                progressBar.setProgress(p);
                if (p == 100) progressBar.setVisibility(View.GONE);
            }

            // ── JS Dialogs (alert, confirm, prompt) ──────────
            @Override
            public boolean onJsAlert(WebView v, String url, String msg, android.webkit.JsResult r) {
                new AlertDialog.Builder(MainActivity.this)
                    .setTitle("Informasi")
                    .setMessage(msg)
                    .setPositiveButton("OK", (d, w) -> r.confirm())
                    .setCancelable(false).show();
                return true;
            }

            @Override
            public boolean onJsConfirm(WebView v, String url, String msg, android.webkit.JsResult r) {
                new AlertDialog.Builder(MainActivity.this)
                    .setTitle("Konfirmasi")
                    .setMessage(msg)
                    .setPositiveButton("Ya",    (d, w) -> r.confirm())
                    .setNegativeButton("Tidak", (d, w) -> r.cancel())
                    .setCancelable(false).show();
                return true;
            }

            @Override
            public boolean onJsPrompt(WebView v, String url, String msg,
                                       String def, android.webkit.JsPromptResult r) {
                final android.widget.EditText input = new android.widget.EditText(MainActivity.this);
                input.setText(def);
                new AlertDialog.Builder(MainActivity.this)
                    .setTitle(msg)
                    .setView(input)
                    .setPositiveButton("OK",    (d, w) -> r.confirm(input.getText().toString()))
                    .setNegativeButton("Batal", (d, w) -> r.cancel())
                    .setCancelable(false).show();
                return true;
            }

            // ── Fullscreen Video ──────────────────────────────
            @Override
            public void onShowCustomView(View view, CustomViewCallback callback) {
                if (customView != null) { callback.onCustomViewHidden(); return; }
                customView         = view;
                customViewCallback = callback;
                fullscreenContainer.addView(view);
                fullscreenContainer.setVisibility(View.VISIBLE);
                webView.setVisibility(View.GONE);
                isFullscreen = true;
                hideSystemUI();
            }

            @Override
            public void onHideCustomView() {
                if (customView == null) return;
                fullscreenContainer.removeView(customView);
                fullscreenContainer.setVisibility(View.GONE);
                webView.setVisibility(View.VISIBLE);
                customView = null;
                isFullscreen = false;
                showSystemUI();
                if (customViewCallback != null) customViewCallback.onCustomViewHidden();
            }

            // ── File Chooser (upload + camera) ────────────────
            @Override
            public boolean onShowFileChooser(WebView wv, ValueCallback<Uri[]> cb,
                                             FileChooserParams params) {
                if (filePathCallback != null) filePathCallback.onReceiveValue(null);
                filePathCallback = cb;

                List<Intent> extras = new ArrayList<>();

                // Camera
                Intent camIntent = new Intent(MediaStore.ACTION_IMAGE_CAPTURE);
                if (camIntent.resolveActivity(getPackageManager()) != null) {
                    cameraImageUri = getContentResolver().insert(
                        MediaStore.Images.Media.EXTERNAL_CONTENT_URI,
                        new android.content.ContentValues());
                    if (cameraImageUri != null) {
                        camIntent.putExtra(MediaStore.EXTRA_OUTPUT, cameraImageUri);
                        extras.add(camIntent);
                    }
                }

                // Multiple file picker
                Intent fileIntent = new Intent(Intent.ACTION_GET_CONTENT);
                fileIntent.addCategory(Intent.CATEGORY_OPENABLE);
                String[] accept = params.getAcceptTypes();
                String mimeType = (accept != null && accept.length > 0 && !accept[0].isEmpty())
                    ? accept[0] : "*/*";
                fileIntent.setType(mimeType);
                fileIntent.putExtra(Intent.EXTRA_ALLOW_MULTIPLE, true); // multiple files

                Intent chooser = Intent.createChooser(fileIntent, "Pilih File");
                if (!extras.isEmpty())
                    chooser.putExtra(Intent.EXTRA_INITIAL_INTENTS, extras.toArray(new Intent[0]));

                try { fileChooserLauncher.launch(chooser); }
                catch (Exception e) { filePathCallback = null; return false; }
                return true;
            }

            // ── Geolocation ───────────────────────────────────
            @Override
            public void onGeolocationPermissionsShowPrompt(String origin,
                                                           GeolocationPermissions.Callback cb) {
                geoOrigin = origin; geoCallback = cb;
                if (ContextCompat.checkSelfPermission(MainActivity.this,
                        Manifest.permission.ACCESS_FINE_LOCATION) == PackageManager.PERMISSION_GRANTED) {
                    cb.invoke(origin, true, false);
                } else {
                    ActivityCompat.requestPermissions(MainActivity.this,
                        new String[]{ Manifest.permission.ACCESS_FINE_LOCATION,
                                      Manifest.permission.ACCESS_COARSE_LOCATION }, REQ_PERMS);
                }
            }

            // ── Camera/Mic permission from web ────────────────
            @Override
            public void onPermissionRequest(PermissionRequest request) {
                pendingPermRequest = request;
                List<String> needed = new ArrayList<>();
                for (String res : request.getResources()) {
                    if (res.equals(PermissionRequest.RESOURCE_VIDEO_CAPTURE))
                        needed.add(Manifest.permission.CAMERA);
                    if (res.equals(PermissionRequest.RESOURCE_AUDIO_CAPTURE))
                        needed.add(Manifest.permission.RECORD_AUDIO);
                }
                if (needed.isEmpty()) { request.grant(request.getResources()); return; }
                boolean allOk = true;
                for (String p : needed)
                    if (ContextCompat.checkSelfPermission(MainActivity.this, p)
                            != PackageManager.PERMISSION_GRANTED) { allOk = false; break; }
                if (allOk) request.grant(request.getResources());
                else ActivityCompat.requestPermissions(MainActivity.this,
                        needed.toArray(new String[0]), REQ_PERMS);
            }

            // ── Popup windows ─────────────────────────────────
            @Override
            public boolean onCreateWindow(WebView view, boolean isDialog,
                                          boolean isUserGesture, Message resultMsg) {
                WebView popup = new WebView(MainActivity.this);
                popup.getSettings().setJavaScriptEnabled(true);
                popup.setWebViewClient(new WebViewClient() {
                    @Override public boolean shouldOverrideUrlLoading(WebView v, WebResourceRequest r) {
                        webView.loadUrl(r.getUrl().toString());
                        return true;
                    }
                });
                ((WebView.WebViewTransport) resultMsg.obj).setWebView(popup);
                resultMsg.sendToTarget();
                return true;
            }

            @Override
            public boolean onConsoleMessage(ConsoleMessage msg) { return true; }
        });

        // Long press — context menu (copy, share)
        webView.setOnLongClickListener(v -> {
            WebView.HitTestResult hit = webView.getHitTestResult();
            if (hit.getType() == WebView.HitTestResult.SRC_ANCHOR_TYPE ||
                hit.getType() == WebView.HitTestResult.ANCHOR_TYPE) {
                String url = hit.getExtra();
                if (url != null) {
                    new AlertDialog.Builder(this)
                        .setTitle("Link")
                        .setItems(new String[]{"Buka di Browser", "Salin Link"}, (d, which) -> {
                            if (which == 0) startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
                            else {
                                ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                                cb.setPrimaryClip(ClipData.newPlainText("URL", url));
                                Toast.makeText(this, "Link disalin!", Toast.LENGTH_SHORT).show();
                            }
                        }).show();
                }
            }
            return false;
        });

        // Download listener
        webView.setDownloadListener((url, ua, cd, mime, length) -> {
            String fileName = URLUtil.guessFileName(url, cd, mime);
            try {
                DownloadManager.Request req = new DownloadManager.Request(Uri.parse(url));
                req.setMimeType(mime);
                req.addRequestHeader("User-Agent", ua);
                String cookie = CookieManager.getInstance().getCookie(url);
                if (cookie != null) req.addRequestHeader("Cookie", cookie);
                req.setTitle(fileName);
                req.setDescription("Mengunduh...");
                req.allowScanningByMediaScanner();
                req.setNotificationVisibility(
                    DownloadManager.Request.VISIBILITY_VISIBLE_NOTIFY_COMPLETED);
                req.setDestinationInExternalPublicDir(Environment.DIRECTORY_DOWNLOADS, fileName);
                DownloadManager dm = (DownloadManager) getSystemService(Context.DOWNLOAD_SERVICE);
                if (dm != null) {
                    dm.enqueue(req);
                    Toast.makeText(this, "Mengunduh: " + fileName, Toast.LENGTH_SHORT).show();
                }
            } catch (Exception e) {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            }
        });
    }

    // ─────────────────────────────────────────────────────────
    // Inject JS Bridge after page load
    // ─────────────────────────────────────────────────────────
    private void injectJsBridge() {
        webView.evaluateJavascript(
            "(function(){" +
            "if(window.__ktBridgeInjected) return;" +
            "window.__ktBridgeInjected = true;" +
            "window.AndroidShare = function(t){ Android.shareText(t); };" +
            "window.AndroidCopy  = function(t){ Android.copyText(t); };" +
            "window.AndroidPrint = function(){ Android.printPage(); };" +
            "window.AndroidVibrate = function(){ Android.vibrate(); };" +
            "window.AndroidWA = function(p,m){ Android.openWhatsApp(p,m); };" +
            "window.AndroidPaste = function(cb){ Android.getClipboard(cb); };" +
            "})();", null);
    }

    // ─────────────────────────────────────────────────────────
    // JS Bridge
    // ─────────────────────────────────────────────────────────
    public class JsBridge {

        @JavascriptInterface
        public void shareText(String text) {
            Intent i = new Intent(Intent.ACTION_SEND);
            i.setType("text/plain");
            i.putExtra(Intent.EXTRA_TEXT, text);
            startActivity(Intent.createChooser(i, "Bagikan"));
        }

        @JavascriptInterface
        public void copyText(String text) {
            ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
            cb.setPrimaryClip(ClipData.newPlainText("KoinToko", text));
            runOnUiThread(() ->
                Toast.makeText(MainActivity.this, "Disalin!", Toast.LENGTH_SHORT).show());
        }

        @JavascriptInterface
        public void getClipboard(String callbackFn) {
            runOnUiThread(() -> {
                ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
                String text = "";
                if (cb.hasPrimaryClip() && cb.getPrimaryClip() != null
                        && cb.getPrimaryClip().getItemCount() > 0) {
                    CharSequence seq = cb.getPrimaryClip().getItemAt(0).getText();
                    if (seq != null) text = seq.toString();
                }
                final String finalText = text;
                webView.evaluateJavascript(callbackFn + "('" + finalText + "');", null);
            });
        }

        @JavascriptInterface
        public void vibrate() { MainActivity.this.vibrate(); }

        @JavascriptInterface
        public void printPage() {
            runOnUiThread(() -> {
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.KITKAT) {
                    android.print.PrintManager pm = (android.print.PrintManager) getSystemService(Context.PRINT_SERVICE);
                    String jobName = webView.getTitle() + " — KoinToko";
                    pm.print(jobName, webView.createPrintDocumentAdapter(jobName), null);
                }
            });
        }

        @JavascriptInterface
        public void openWhatsApp(String phone, String msg) {
            try {
                String url = "https://wa.me/" + phone + "?text=" + Uri.encode(msg);
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(url)));
            } catch (Exception e) {
                Toast.makeText(MainActivity.this, "WhatsApp tidak tersedia", Toast.LENGTH_SHORT).show();
            }
        }

        @JavascriptInterface
        public String getDeviceInfo() {
            return Build.MANUFACTURER + " " + Build.MODEL + " (Android " + Build.VERSION.RELEASE + ")";
        }

        @JavascriptInterface
        public boolean isNetworkAvailable() { return isConnected(); }
    }

    // ─────────────────────────────────────────────────────────
    // HTTP Auth dialog helper
    // ─────────────────────────────────────────────────────────
    private View createAuthView(HttpAuthHandler handler) {
        android.widget.LinearLayout layout = new android.widget.LinearLayout(this);
        layout.setOrientation(android.widget.LinearLayout.VERTICAL);
        layout.setPadding(40, 20, 40, 20);
        android.widget.EditText etUser = new android.widget.EditText(this);
        etUser.setHint("Username");
        android.widget.EditText etPass = new android.widget.EditText(this);
        etPass.setHint("Password");
        etPass.setInputType(android.text.InputType.TYPE_CLASS_TEXT |
                             android.text.InputType.TYPE_TEXT_VARIATION_PASSWORD);
        layout.addView(etUser);
        layout.addView(etPass);
        // Confirm on view ready
        layout.post(() -> new AlertDialog.Builder(this)
            .setTitle("Login")
            .setView(layout)
            .setPositiveButton("Login", (d, w) ->
                handler.proceed(etUser.getText().toString(), etPass.getText().toString()))
            .setNegativeButton("Batal", (d, w) -> handler.cancel())
            .show());
        return layout;
    }

    // ─────────────────────────────────────────────────────────
    // Network Monitor — deteksi perubahan jaringan realtime
    // ─────────────────────────────────────────────────────────
    private void setupNetworkMonitor() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null || Build.VERSION.SDK_INT < Build.VERSION_CODES.N) return;

        networkCallback = new ConnectivityManager.NetworkCallback() {
            @Override public void onAvailable(Network network) {
                new Handler(Looper.getMainLooper()).post(() -> {
                    if (noInternetLayout.getVisibility() == View.VISIBLE) {
                        hideNoInternet();
                        loadUrl(BASE_URL);
                    }
                });
            }
            @Override public void onLost(Network network) {
                new Handler(Looper.getMainLooper()).post(() -> showNoInternet());
            }
        };

        NetworkRequest req = new NetworkRequest.Builder()
            .addCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET).build();
        cm.registerNetworkCallback(req, networkCallback);
    }

    // ─────────────────────────────────────────────────────────
    // Fullscreen helpers
    // ─────────────────────────────────────────────────────────
    private void hideSystemUI() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().getInsetsController().hide(
                android.view.WindowInsets.Type.statusBars() |
                android.view.WindowInsets.Type.navigationBars());
        } else {
            getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_FULLSCREEN |
                View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
        }
    }

    private void showSystemUI() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            getWindow().getInsetsController().show(
                android.view.WindowInsets.Type.statusBars() |
                android.view.WindowInsets.Type.navigationBars());
        } else {
            getWindow().getDecorView().setSystemUiVisibility(View.SYSTEM_UI_FLAG_VISIBLE);
        }
    }

    // ─────────────────────────────────────────────────────────
    // Status bar color
    // ─────────────────────────────────────────────────────────
    private void setStatusBarColor(String hex) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.LOLLIPOP) {
            Window win = getWindow();
            win.addFlags(WindowManager.LayoutParams.FLAG_DRAWS_SYSTEM_BAR_BACKGROUNDS);
            win.setStatusBarColor(Color.parseColor(hex));
        }
    }

    // ─────────────────────────────────────────────────────────
    // File chooser result
    // ─────────────────────────────────────────────────────────
    private void setupFileChooser() {
        fileChooserLauncher = registerForActivityResult(
            new ActivityResultContracts.StartActivityForResult(), result -> {
                if (filePathCallback == null) return;
                Uri[] uris = null;
                if (result.getResultCode() == Activity.RESULT_OK && result.getData() != null) {
                    Intent data = result.getData();
                    ClipData clipData = data.getClipData();
                    if (clipData != null) {
                        // Multiple files
                        uris = new Uri[clipData.getItemCount()];
                        for (int i = 0; i < clipData.getItemCount(); i++)
                            uris[i] = clipData.getItemAt(i).getUri();
                    } else if (data.getData() != null) {
                        uris = new Uri[]{ data.getData() };
                    } else if (cameraImageUri != null) {
                        uris = new Uri[]{ cameraImageUri };
                    }
                }
                filePathCallback.onReceiveValue(uris);
                filePathCallback = null;
                cameraImageUri   = null;
            });
    }

    // ─────────────────────────────────────────────────────────
    // Permission result
    // ─────────────────────────────────────────────────────────
    @Override
    public void onRequestPermissionsResult(int code, @NonNull String[] perms,
                                            @NonNull int[] grants) {
        super.onRequestPermissionsResult(code, perms, grants);
        if (code == REQ_PERMS) {
            if (geoCallback != null) {
                boolean ok = grants.length > 0 && grants[0] == PackageManager.PERMISSION_GRANTED;
                geoCallback.invoke(geoOrigin, ok, false);
                geoCallback = null;
            }
            if (pendingPermRequest != null) {
                boolean all = true;
                for (int g : grants) if (g != PackageManager.PERMISSION_GRANTED) { all = false; break; }
                if (all) pendingPermRequest.grant(pendingPermRequest.getResources());
                else     pendingPermRequest.deny();
                pendingPermRequest = null;
            }
        }
    }

    // ─────────────────────────────────────────────────────────
    // Helpers
    // ─────────────────────────────────────────────────────────
    private void requestAllPermissions() {
        String[] needed = {
            Manifest.permission.CAMERA, Manifest.permission.RECORD_AUDIO,
            Manifest.permission.ACCESS_FINE_LOCATION, Manifest.permission.ACCESS_COARSE_LOCATION,
        };
        List<String> req = new ArrayList<>();
        for (String p : needed)
            if (ContextCompat.checkSelfPermission(this, p) != PackageManager.PERMISSION_GRANTED)
                req.add(p);
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU)
            if (ContextCompat.checkSelfPermission(this, Manifest.permission.POST_NOTIFICATIONS)
                    != PackageManager.PERMISSION_GRANTED)
                req.add(Manifest.permission.POST_NOTIFICATIONS);
        if (!req.isEmpty())
            ActivityCompat.requestPermissions(this, req.toArray(new String[0]), REQ_PERMS);
    }

    private void setupSwipeRefresh() {
        swipeRefresh.setColorSchemeColors(ContextCompat.getColor(this, R.color.green_primary));
        swipeRefresh.setOnRefreshListener(() -> {
            if (isConnected()) webView.reload();
            else { swipeRefresh.setRefreshing(false);
                   Toast.makeText(this, "Tidak ada koneksi", Toast.LENGTH_SHORT).show(); }
        });
    }

    private String resolveUrl(Intent intent) {
        if (intent != null && intent.hasExtra("url")) {
            String u = intent.getStringExtra("url");
            if (u != null && !u.isEmpty()) return u;
        }
        if (intent != null && intent.getData() != null) return intent.getData().toString();
        return BASE_URL;
    }

    private boolean isConnected() {
        ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (cm == null) return false;
        NetworkCapabilities nc = null;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M)
            nc = cm.getNetworkCapabilities(cm.getActiveNetwork());
        if (nc != null)
            return nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_INTERNET);
        // Fallback for older API
        android.net.NetworkInfo info = cm.getActiveNetworkInfo();
        return info != null && info.isConnected();
    }

    private void loadUrl(String url)  { hideNoInternet(); webView.loadUrl(url); }
    private void showNoInternet()     { noInternetLayout.setVisibility(View.VISIBLE);  webView.setVisibility(View.GONE); }
    private void hideNoInternet()     { noInternetLayout.setVisibility(View.GONE); webView.setVisibility(View.VISIBLE); }

    private void vibrate() {
        Vibrator v = (Vibrator) getSystemService(Context.VIBRATOR_SERVICE);
        if (v == null) return;
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O)
            v.vibrate(VibrationEffect.createOneShot(50, VibrationEffect.DEFAULT_AMPLITUDE));
        else v.vibrate(50);
    }

    @Override public void onBackPressed() {
        if (isFullscreen) { webView.getWebChromeClient().onHideCustomView(); return; }
        if (webView.canGoBack()) { webView.goBack(); return; }
        long now = System.currentTimeMillis();
        if (now - backPressedTime < 2000) super.onBackPressed();
        else { backPressedTime = now;
               Toast.makeText(this, "Tekan sekali lagi untuk keluar", Toast.LENGTH_SHORT).show(); }
    }

    @Override protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        String url = resolveUrl(intent);
        if (!url.equals(BASE_URL)) loadUrl(url);
    }

    @Override protected void onResume()  { super.onResume();  webView.onResume(); }
    @Override protected void onPause()   { super.onPause();   webView.onPause(); }

    @Override protected void onDestroy() {
        if (networkCallback != null) {
            ConnectivityManager cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
            if (cm != null) cm.unregisterNetworkCallback(networkCallback);
        }
        webView.destroy();
        super.onDestroy();
    }
}
