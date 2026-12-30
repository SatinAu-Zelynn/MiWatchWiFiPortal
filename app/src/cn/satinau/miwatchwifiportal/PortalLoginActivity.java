/*
 * MiWatchWiFiPortal - Portal authentication WiFi support for Xiaomi Watch 6
 * Copyright (C) 2026  SatinAu
 *
 * This program is free software: you can redistribute it and/or modify
 * it under the terms of the GNU Lesser General Public License as published by
 * the Free Software Foundation, either version 3 of the License, or
 * (at your option) any later version.
 *
 * This program is distributed in the hope that it will be useful,
 * but WITHOUT ANY WARRANTY; without even the implied warranty of
 * MERCHANTABILITY or FITNESS FOR A PARTICULAR PURPOSE.  See the
 * GNU Lesser General Public License for more details.
 *
 * You should have received a copy of the GNU Lesser General Public License
 * along with this program.  If not, see <https://www.gnu.org/licenses/>.
 */
package cn.satinau.miwatchwifiportal;

import android.app.Activity;
import android.app.AlertDialog;
import android.content.ActivityNotFoundException;
import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.CaptivePortal;
import android.net.ConnectivityManager;
import android.net.Network;
import android.net.NetworkCapabilities;
import android.net.Uri;
import android.net.http.SslError;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.CookieManager;
import android.webkit.SslErrorHandler;
import android.webkit.WebChromeClient;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.TextView;
import android.widget.Toast;

import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * Handler for android.net.conn.CAPTIVE_PORTAL.
 * Binds probe traffic to the captive-portal WiFi Network, resolves the login URL,
 * launches Samsung Internet (or default browser) when WebView is unavailable,
 * and polls for HTTP 204 to call reportCaptivePortalDismissed().
 */
public class PortalLoginActivity extends Activity {
    private static final String DEFAULT_PROBE_URL = "http://connect.rom.miui.com/generate_204";
    private static final String SBROWSER_PKG = "com.sec.android.app.sbrowser";
    private static final String USER_AGENT =
            "Mozilla/5.0 (Linux; Android 15; M2609W1) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/130.0.0.0 Mobile Safari/537.36";

    private static final int CONNECT_TIMEOUT_MS = 5000;
    private static final int READ_TIMEOUT_MS = 5000;
    private static final int MAX_REDIRECT_HOPS = 4;
    private static final int MAX_POLL_COUNT = 60; // ~3 min at 3s interval
    private static final long POLL_INTERVAL_MS = 3000L;

    private static final Pattern META_REFRESH = Pattern.compile(
            "http-equiv\\s*=\\s*[\"']?refresh[\"']?[^>]*content\\s*=\\s*[\"']?[^;\"'>]*;\\s*url\\s*=\\s*[\"']?([^\"'>\\s]+)",
            Pattern.CASE_INSENSITIVE);
    private static final Pattern JS_REDIRECT = Pattern.compile(
            "(?:window\\.)?(?:top\\.)?(?:self\\.)?location(?:\\.href)?\\s*=\\s*[\"']([^\"']+)[\"']|location\\.replace\\(\\s*[\"']([^\"']+)[\"']",
            Pattern.CASE_INSENSITIVE);

    private ConnectivityManager cm;
    private Network wifiNetwork;
    private CaptivePortal captivePortal;
    private String probeUrl = DEFAULT_PROBE_URL;
    private String resolvedUrl = DEFAULT_PROBE_URL;

    private boolean hasWebView = false;
    private boolean autoBrowserJumped = false;
    private boolean portalDismissed = false;
    private boolean destroyed = false;
    private int pollCount = 0;

    private TextView statusText;
    private TextView urlText;
    private TextView proxyHintText;
    private ProgressBar progressBar;
    private WebView webView;

    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Runnable pollRunnable = this::pollConnectivity;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        cm = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        hasWebView = getPackageManager().hasSystemFeature(PackageManager.FEATURE_WEBVIEW);
        buildUi();
        handleIntent(getIntent());
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        autoBrowserJumped = false;
        portalDismissed = false;
        pollCount = 0;
        handleIntent(intent);
    }

    private void buildUi() {
        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        if (hasWebView) {
            try {
                buildWebViewUi(root);
                setContentView(root);
                return;
            } catch (Throwable ignored) {
                hasWebView = false;
                root.removeAllViews();
            }
        }
        buildBrowserFallbackUi(root);
        setContentView(root);
    }

    private void buildBrowserFallbackUi(LinearLayout root) {
        ScrollView scroll = new ScrollView(this);
        scroll.setBackgroundColor(Color.BLACK);

        LinearLayout card = new LinearLayout(this);
        card.setOrientation(LinearLayout.VERTICAL);
        card.setGravity(Gravity.CENTER_HORIZONTAL);
        int pad = dp(22);
        card.setPadding(pad, dp(22), pad, dp(34));

        TextView title = new TextView(this);
        title.setText("WiFi 认证登录");
        title.setTextColor(Color.WHITE);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        title.setGravity(Gravity.CENTER);
        card.addView(title);

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setIndeterminate(true);
        LinearLayout.LayoutParams plp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3));
        plp.setMargins(0, dp(6), 0, dp(6));
        card.addView(progressBar, plp);

        statusText = new TextView(this);
        statusText.setText("正在获取登录地址…");
        statusText.setTextColor(0xFF38BDF8);
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        statusText.setGravity(Gravity.CENTER);
        card.addView(statusText);

        urlText = new TextView(this);
        urlText.setText(DEFAULT_PROBE_URL);
        urlText.setTextColor(0xFFCBD5E1);
        urlText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        urlText.setGravity(Gravity.CENTER);
        urlText.setPadding(0, dp(5), 0, dp(6));
        card.addView(urlText);

        proxyHintText = new TextView(this);
        proxyHintText.setText("提示：检测到蓝牙代理(bt-rpmsg)，若浏览器打不开认证页，请临时断开手机蓝牙后重试。");
        proxyHintText.setTextColor(0xFFFBBF24);
        proxyHintText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        proxyHintText.setGravity(Gravity.CENTER);
        proxyHintText.setVisibility(View.GONE);
        proxyHintText.setPadding(0, 0, 0, dp(6));
        card.addView(proxyHintText);

        card.addView(makeFullBtn("重新打开浏览器", 0xFF2563EB, v -> openInExternalBrowser(resolvedUrl, true)));
        card.addView(makeFullBtn("重新检测认证状态", 0xFF059669, v -> recheckConnectivity()));
        card.addView(makeFullBtn("复制登录地址", 0xFF334155, v -> copyUrl(resolvedUrl)));
        card.addView(makeFullBtn("忽略此网络", 0xFF4B5563, v -> {
            if (captivePortal != null) {
                try {
                    captivePortal.ignoreNetwork();
                } catch (Throwable ignored) {}
            }
            finishAndRemoveTask();
        }));

        scroll.addView(card);
        root.addView(scroll, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
    }

    private void buildWebViewUi(LinearLayout root) {
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.VERTICAL);
        header.setBackgroundColor(0xFF14181F);
        int hp = dp(18);
        header.setPadding(hp, dp(10), hp, dp(4));

        statusText = new TextView(this);
        statusText.setText("正在获取登录地址…");
        statusText.setTextColor(Color.WHITE);
        statusText.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        statusText.setTypeface(Typeface.DEFAULT_BOLD);
        statusText.setGravity(Gravity.CENTER);
        statusText.setSingleLine(true);
        header.addView(statusText, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        btnRow.setGravity(Gravity.CENTER);
        btnRow.setPadding(0, dp(3), 0, dp(2));
        btnRow.addView(makeSmallBtn("浏览器", 0xFF2563EB, v -> openInExternalBrowser(resolvedUrl, true)));
        btnRow.addView(makeSmallBtn("检测", 0xFF059669, v -> recheckConnectivity()));
        btnRow.addView(makeSmallBtn("忽略", 0xFF4B5563, v -> {
            if (captivePortal != null) {
                try {
                    captivePortal.ignoreNetwork();
                } catch (Throwable ignored) {}
            }
            finishAndRemoveTask();
        }));
        header.addView(btnRow, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));
        root.addView(header, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT));

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setMax(100);
        progressBar.setIndeterminate(true);
        root.addView(progressBar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        WebSettings ws = webView.getSettings();
        ws.setJavaScriptEnabled(true);
        ws.setDomStorageEnabled(true);
        ws.setLoadWithOverviewMode(true);
        ws.setUseWideViewPort(true);
        ws.setBuiltInZoomControls(true);
        ws.setDisplayZoomControls(false);
        ws.setSupportZoom(true);
        ws.setMixedContentMode(WebSettings.MIXED_CONTENT_ALWAYS_ALLOW);
        CookieManager.getInstance().setAcceptCookie(true);
        CookieManager.getInstance().setAcceptThirdPartyCookies(webView, true);

        webView.setWebChromeClient(new WebChromeClient() {
            @Override
            public void onProgressChanged(WebView view, int newProgress) {
                progressBar.setIndeterminate(false);
                progressBar.setProgress(Math.min(100, newProgress));
            }
        });
        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                String scheme = uri != null ? uri.getScheme() : null;
                if (scheme == null) return false;
                if ("http".equalsIgnoreCase(scheme) || "https".equalsIgnoreCase(scheme)) {
                    resolvedUrl = uri.toString();
                    return false;
                }
                try {
                    Intent ext = new Intent(Intent.ACTION_VIEW, uri);
                    ext.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                    startActivity(ext);
                } catch (ActivityNotFoundException ignored) {}
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                if (url != null && url.startsWith("http")) {
                    resolvedUrl = url;
                }
                schedulePoll(2000L);
            }

            @Override
            public void onReceivedSslError(WebView view, SslErrorHandler handler, SslError error) {
                if (destroyed) {
                    handler.cancel();
                    return;
                }
                new AlertDialog.Builder(PortalLoginActivity.this)
                        .setTitle("SSL 证书提醒")
                        .setMessage("登录页证书校验失败，是否继续访问？")
                        .setPositiveButton("继续", (d, w) -> handler.proceed())
                        .setNegativeButton("取消", (d, w) -> handler.cancel())
                        .setOnCancelListener(d -> handler.cancel())
                        .show();
            }
        });
        root.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
    }

    private Button makeFullBtn(String label, int bgColor, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        b.setAllCaps(false);
        b.setBackgroundColor(bgColor);
        b.setPadding(dp(8), dp(6), dp(8), dp(6));
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.setMargins(0, dp(3), 0, dp(3));
        b.setLayoutParams(lp);
        b.setOnClickListener(listener);
        return b;
    }

    private Button makeSmallBtn(String label, int bgColor, View.OnClickListener listener) {
        Button b = new Button(this);
        b.setText(label);
        b.setTextColor(Color.WHITE);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        b.setAllCaps(false);
        b.setBackgroundColor(bgColor);
        int p = dp(6);
        b.setPadding(p, dp(2), p, dp(2));
        b.setMinimumWidth(0);
        b.setMinimumHeight(0);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.WRAP_CONTENT, dp(26));
        lp.setMargins(dp(3), 0, dp(3), 0);
        b.setLayoutParams(lp);
        b.setOnClickListener(listener);
        return b;
    }

    private void handleIntent(Intent intent) {
        if (intent == null) {
            finishAndRemoveTask();
            return;
        }
        captivePortal = intent.getParcelableExtra(ConnectivityManager.EXTRA_CAPTIVE_PORTAL, CaptivePortal.class);
        wifiNetwork = intent.getParcelableExtra(ConnectivityManager.EXTRA_NETWORK, Network.class);
        String extraUrl = intent.getStringExtra(ConnectivityManager.EXTRA_CAPTIVE_PORTAL_URL);
        probeUrl = (extraUrl != null && !extraUrl.trim().isEmpty()) ? extraUrl.trim() : DEFAULT_PROBE_URL;
        resolvedUrl = probeUrl;

        if (wifiNetwork == null) {
            wifiNetwork = findPortalWifiNetwork();
        }
        if (wifiNetwork != null && cm != null && hasWebView) {
            try {
                cm.bindProcessToNetwork(wifiNetwork);
            } catch (Throwable ignored) {}
        }
        if (proxyHintText != null) {
            proxyHintText.setVisibility(hasNonWifiDefault() ? View.VISIBLE : View.GONE);
        }
        statusText.setText(wifiNetwork != null ? "已绑定 WiFi，正在探测登录页…" : "正在探测网络状态…");
        if (urlText != null) {
            urlText.setText(probeUrl);
        }
        probeAndOpen();
    }

    private Network findPortalWifiNetwork() {
        if (cm == null) return null;
        Network unvalidatedWifi = null;
        for (Network n : cm.getAllNetworks()) {
            NetworkCapabilities nc = cm.getNetworkCapabilities(n);
            if (nc == null || !nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)) {
                continue;
            }
            if (nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_CAPTIVE_PORTAL)) {
                return n;
            }
            if (!nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED)) {
                unvalidatedWifi = n;
            }
        }
        return unvalidatedWifi;
    }

    private boolean hasNonWifiDefault() {
        if (cm == null) return false;
        Network active = cm.getActiveNetwork();
        if (active == null) return false;
        NetworkCapabilities nc = cm.getNetworkCapabilities(active);
        return nc != null && !nc.hasTransport(NetworkCapabilities.TRANSPORT_WIFI)
                && nc.hasCapability(NetworkCapabilities.NET_CAPABILITY_VALIDATED);
    }

    private void probeAndOpen() {
        progressBar.setIndeterminate(true);
        executor.execute(() -> {
            ProbeResult result = probePortal(probeUrl);
            mainHandler.post(() -> {
                if (destroyed) return;
                progressBar.setIndeterminate(false);
                progressBar.setProgress(100);
                if (result.isValidated) {
                    markAuthenticated();
                    return;
                }
                resolvedUrl = (result.targetUrl != null && !result.targetUrl.isEmpty())
                        ? result.targetUrl : probeUrl;
                statusText.setText("已跳转认证页 (" + hostOf(resolvedUrl) + ")");
                if (urlText != null) {
                    urlText.setText(resolvedUrl);
                }
                if (webView != null) {
                    webView.loadUrl(resolvedUrl);
                } else if (!autoBrowserJumped) {
                    autoBrowserJumped = true;
                    openInExternalBrowser(resolvedUrl, false);
                    schedulePoll(POLL_INTERVAL_MS);
                }
            });
        });
    }

    private void schedulePoll(long delayMs) {
        if (destroyed || portalDismissed || pollCount >= MAX_POLL_COUNT) return;
        mainHandler.removeCallbacks(pollRunnable);
        mainHandler.postDelayed(pollRunnable, delayMs);
    }

    private void pollConnectivity() {
        if (destroyed || portalDismissed || pollCount >= MAX_POLL_COUNT) return;
        pollCount++;
        executor.execute(() -> {
            ProbeResult result = probePortal(probeUrl);
            mainHandler.post(() -> {
                if (destroyed || portalDismissed) return;
                if (result.isValidated) {
                    markAuthenticated();
                } else {
                    if (result.targetUrl != null && !result.targetUrl.isEmpty()) {
                        resolvedUrl = result.targetUrl;
                        if (urlText != null) {
                            urlText.setText(resolvedUrl);
                        }
                    }
                    schedulePoll(POLL_INTERVAL_MS);
                }
            });
        });
    }

    private void recheckConnectivity() {
        if (destroyed || portalDismissed) return;
        statusText.setText("正在验证网络连通性…");
        executor.execute(() -> {
            ProbeResult result = probePortal(probeUrl);
            mainHandler.post(() -> {
                if (destroyed) return;
                if (result.isValidated) {
                    markAuthenticated();
                } else {
                    if (result.targetUrl != null && !result.targetUrl.isEmpty()) {
                        resolvedUrl = result.targetUrl;
                        if (urlText != null) {
                            urlText.setText(resolvedUrl);
                        }
                    }
                    statusText.setText("尚未通过认证 (" + hostOf(resolvedUrl) + ")");
                }
            });
        });
    }

    private void markAuthenticated() {
        if (portalDismissed) return;
        portalDismissed = true;
        mainHandler.removeCallbacks(pollRunnable);
        statusText.setText("认证完成，WiFi 已可用");
        if (captivePortal != null) {
            try {
                captivePortal.reportCaptivePortalDismissed();
            } catch (Throwable ignored) {}
        }
        Toast.makeText(this, "WiFi 认证完成", Toast.LENGTH_SHORT).show();
        mainHandler.postDelayed(() -> {
            if (!destroyed) finishAndRemoveTask();
        }, 1200L);
    }

    private void openInExternalBrowser(String url, boolean userInitiated) {
        if (url == null || !url.startsWith("http")) {
            url = probeUrl;
        }
        if (hasNonWifiDefault()) {
            Toast.makeText(this, "若浏览器打不开认证页，请临时断开手机蓝牙", Toast.LENGTH_LONG).show();
        }
        Intent view = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
        view.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        view.setPackage(SBROWSER_PKG);
        try {
            startActivity(view);
        } catch (ActivityNotFoundException e) {
            view.setPackage(null);
            try {
                startActivity(view);
            } catch (ActivityNotFoundException e2) {
                if (userInitiated) {
                    Toast.makeText(this, "未找到可用浏览器", Toast.LENGTH_SHORT).show();
                }
            }
        }
    }

    private void copyUrl(String url) {
        ClipboardManager cb = (ClipboardManager) getSystemService(Context.CLIPBOARD_SERVICE);
        if (cb != null) {
            cb.setPrimaryClip(ClipData.newPlainText("portal_url", url));
            Toast.makeText(this, "已复制登录地址", Toast.LENGTH_SHORT).show();
        }
    }

    private ProbeResult probePortal(String startUrl) {
        String current = startUrl;
        String lastGoodUrl = startUrl;
        for (int hop = 0; hop < MAX_REDIRECT_HOPS; hop++) {
            HttpURLConnection conn = null;
            try {
                URL url = new URL(current);
                conn = (wifiNetwork != null)
                        ? (HttpURLConnection) wifiNetwork.openConnection(url)
                        : (HttpURLConnection) url.openConnection();
                conn.setInstanceFollowRedirects(false);
                conn.setConnectTimeout(CONNECT_TIMEOUT_MS);
                conn.setReadTimeout(READ_TIMEOUT_MS);
                conn.setUseCaches(false);
                conn.setRequestProperty("User-Agent", USER_AGENT);
                int code = conn.getResponseCode();
                if (code == 204) {
                    return new ProbeResult(true, current);
                }
                if (code >= 300 && code < 400) {
                    String loc = conn.getHeaderField("Location");
                    if (loc != null && !loc.isEmpty()) {
                        String next = new URL(url, loc).toString();
                        lastGoodUrl = next;
                        if (!next.equals(current)) {
                            current = next;
                            continue;
                        }
                    }
                    return new ProbeResult(false, lastGoodUrl);
                }
                if (code == 200) {
                    String body = readSmall(conn.getInputStream(), 16384);
                    if (body.trim().isEmpty()) {
                        return new ProbeResult(true, current);
                    }
                    Matcher m1 = META_REFRESH.matcher(body);
                    if (m1.find()) {
                        return new ProbeResult(false, new URL(url, m1.group(1)).toString());
                    }
                    Matcher m2 = JS_REDIRECT.matcher(body);
                    if (m2.find()) {
                        String g = m2.group(1) != null ? m2.group(1) : m2.group(2);
                        if (g != null && !g.isEmpty()) {
                            return new ProbeResult(false, new URL(url, g).toString());
                        }
                    }
                    return new ProbeResult(false, current);
                }
                return new ProbeResult(false, lastGoodUrl);
            } catch (Throwable t) {
                return new ProbeResult(false, lastGoodUrl);
            } finally {
                if (conn != null) {
                    conn.disconnect();
                }
            }
        }
        return new ProbeResult(false, lastGoodUrl);
    }

    private static String readSmall(InputStream is, int maxBytes) throws Exception {
        ByteArrayOutputStream bos = new ByteArrayOutputStream();
        byte[] buf = new byte[1024];
        int total = 0;
        int n;
        while (total < maxBytes && (n = is.read(buf, 0, Math.min(buf.length, maxBytes - total))) != -1) {
            bos.write(buf, 0, n);
            total += n;
        }
        return new String(bos.toByteArray(), StandardCharsets.UTF_8);
    }

    private static String hostOf(String url) {
        try {
            String h = Uri.parse(url).getHost();
            return h != null ? h : url;
        } catch (Throwable t) {
            return url;
        }
    }

    private int dp(int v) {
        return Math.round(TypedValue.applyDimension(
                TypedValue.COMPLEX_UNIT_DIP, v, getResources().getDisplayMetrics()));
    }

    @Override
    protected void onDestroy() {
        destroyed = true;
        mainHandler.removeCallbacks(pollRunnable);
        executor.shutdownNow();
        if (cm != null && hasWebView) {
            try {
                cm.bindProcessToNetwork(null);
            } catch (Throwable ignored) {}
        }
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private static final class ProbeResult {
        final boolean isValidated;
        final String targetUrl;

        ProbeResult(boolean isValidated, String targetUrl) {
            this.isValidated = isValidated;
            this.targetUrl = targetUrl;
        }
    }
}
