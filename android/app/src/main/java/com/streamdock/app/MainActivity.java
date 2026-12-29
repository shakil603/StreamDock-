package com.streamdock.app;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.net.Uri;
import android.os.Bundle;
import android.util.Log;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.webkit.JavascriptInterface;
import android.webkit.RenderProcessGoneDetail;
import android.webkit.WebResourceError;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.LinearLayout;
import android.widget.TextView;

/**
 * StreamDock — single-activity shell around the bundled offline UI.
 *
 * Crash-safety rules that this activity follows:
 *  - every entry point is wrapped in try/catch; a failure shows an in-app
 *    "Reload" screen instead of letting the process die ("keeps stopping");
 *  - if the WebView renderer dies we tear it down and rebuild it instead of
 *    re-throwing (the classic RenderProcessGone crash);
 *  - the UI is loaded from packaged assets only, so there is no network call
 *    that can hang forever;
 *  - configuration changes are handled in the manifest so the activity is not
 *    destroyed/recreated (a common source of state-related crashes).
 */
public class MainActivity extends Activity {

    private static final String TAG = "StreamDock";
    private static final String START_URL = "file:///android_asset/www/index.html";

    private FrameLayout root;
    private WebView webView;

    /* ------------------------------------------------------------------ */
    /* lifecycle                                                           */
    /* ------------------------------------------------------------------ */

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        try {
            root = new FrameLayout(this);
            root.setBackgroundColor(Color.WHITE);
            setContentView(root, new ViewGroup.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
            installWebView(savedInstanceState);
        } catch (Throwable t) {
            Log.e(TAG, "onCreate failed", t);
            showFatalScreen("StreamDock could not start.\nTap Reload to try again.");
        }
    }

    @Override
    protected void onSaveInstanceState(Bundle outState) {
        super.onSaveInstanceState(outState);
        if (webView != null) {
            try {
                webView.saveState(outState);
            } catch (Throwable t) {
                Log.w(TAG, "saveState failed", t);
            }
        }
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (webView != null) {
            try { webView.onPause(); } catch (Throwable ignored) { }
        }
    }

    @Override
    protected void onResume() {
        super.onResume();
        if (webView != null) {
            try { webView.onResume(); } catch (Throwable ignored) { }
        }
    }

    @Override
    protected void onDestroy() {
        destroyWebView();
        super.onDestroy();
    }

    /* ------------------------------------------------------------------ */
    /* back handling                                                       */
    /* ------------------------------------------------------------------ */

    @Override
    @SuppressWarnings("deprecation")
    public void onBackPressed() {
        if (webView == null) {
            super.onBackPressed();
            return;
        }
        try {
            webView.evaluateJavascript(
                    "(function(){try{return !!(window.streamdockBack&&window.streamdockBack());}"
                            + "catch(e){return false;}})()",
                    value -> {
                        // "true"  -> the UI handled it (went back one screen)
                        // anything else -> nothing left in the UI, leave the app
                        if (!"true".equals(value)) {
                            leaveApp();
                        }
                    });
        } catch (Throwable t) {
            Log.w(TAG, "back failed", t);
            leaveApp();
        }
    }

    private void leaveApp() {
        try {
            if (webView != null && webView.canGoBack()) {
                webView.goBack();
                return;
            }
        } catch (Throwable ignored) { }
        try {
            finish();
        } catch (Throwable t) {
            Log.w(TAG, "finish failed", t);
        }
    }

    /* ------------------------------------------------------------------ */
    /* WebView setup                                                       */
    /* ------------------------------------------------------------------ */

    @SuppressLint({"SetJavaScriptEnabled", "AddJavascriptInterface"})
    private void installWebView(Bundle savedInstanceState) {
        if (root == null) return;

        webView = new WebView(this);
        webView.setBackgroundColor(Color.WHITE);
        webView.setOverScrollMode(View.OVER_SCROLL_NEVER);
        webView.setHapticFeedbackEnabled(false);
        webView.setLongClickable(false);
        webView.setOnLongClickListener(v -> true); // no selection / context menus
        webView.setLayoutParams(new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT,
                ViewGroup.LayoutParams.MATCH_PARENT));

        WebSettings s = webView.getSettings();
        s.setJavaScriptEnabled(true);
        s.setDomStorageEnabled(true);
        s.setAllowFileAccess(true);
        s.setAllowContentAccess(false);
        s.setAllowFileAccessFromFileURLs(false);
        s.setAllowUniversalAccessFromFileURLs(false);
        s.setSupportZoom(false);
        s.setBuiltInZoomControls(false);
        s.setDisplayZoomControls(false);
        s.setMediaPlaybackRequiresUserGesture(true);
        s.setJavaScriptCanOpenWindowsAutomatically(false);
        s.setCacheMode(WebSettings.LOAD_CACHE_ELSE_NETWORK);
        try {
            // Everything the app needs is packaged; no request may ever hang.
            s.setBlockNetworkLoads(true);
        } catch (Throwable t) {
            Log.w(TAG, "blockNetworkLoads unavailable", t);
        }

        webView.addJavascriptInterface(new Bridge(), "AndroidBridge");
        webView.setWebViewClient(new Client());
        WebView.setWebContentsDebuggingEnabled(false);

        root.addView(webView);

        if (savedInstanceState != null) {
            try {
                if (webView.restoreState(savedInstanceState) != null) return;
            } catch (Throwable t) {
                Log.w(TAG, "restoreState failed", t);
            }
        }
        loadUi();
    }

    private void loadUi() {
        try {
            webView.loadUrl(START_URL);
        } catch (Throwable t) {
            Log.e(TAG, "loadUrl failed", t);
            showFatalScreen("The StreamDock UI could not be loaded.\nTap Reload to try again.");
        }
    }

    private void destroyWebView() {
        if (webView == null) return;
        try {
            if (root != null) root.removeView(webView);
            webView.stopLoading();
            webView.setWebViewClient(null);
            webView.destroy();
        } catch (Throwable t) {
            Log.w(TAG, "destroy failed", t);
        } finally {
            webView = null;
        }
    }

    /* ------------------------------------------------------------------ */
    /* WebView client                                                      */
    /* ------------------------------------------------------------------ */

    private class Client extends WebViewClient {

        @Override
        public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
            try {
                Uri url = request.getUrl();
                if (url == null) return true;
                String scheme = url.getScheme() == null ? "" : url.getScheme();
                if (scheme.equals("file")) return false; // our own assets
                // Anything else (http/https/tg/intent…) is handed to the system
                // browser instead of being loaded inside the app.
                try {
                    startActivity(new Intent(Intent.ACTION_VIEW, url));
                } catch (Throwable t) {
                    Log.w(TAG, "cannot open " + url, t);
                }
                return true;
            } catch (Throwable t) {
                Log.w(TAG, "shouldOverrideUrlLoading failed", t);
                return true;
            }
        }

        @Override
        public void onReceivedError(WebView view, WebResourceRequest request, WebResourceError error) {
            try {
                if (request != null && request.isForMainFrame()) {
                    showFatalScreen("The StreamDock UI could not be loaded.\nTap Reload to try again.");
                }
            } catch (Throwable t) {
                Log.w(TAG, "onReceivedError failed", t);
            }
        }

        @Override
        public boolean onRenderProcessGone(WebView view, RenderProcessGoneDetail detail) {
            // The WebView renderer crashed. Rebuild it instead of letting the
            // exception propagate and kill the app process.
            Log.e(TAG, "renderer gone, didCrash=" + (detail != null && detail.didCrash()));
            try {
                if (webView != null) {
                    if (root != null) root.removeView(webView);
                    webView.destroy();
                }
            } catch (Throwable t) {
                Log.w(TAG, "renderer cleanup failed", t);
            } finally {
                webView = null;
            }
            showFatalScreen("StreamDock hit a display problem and recovered.\nTap Reload to continue.");
            return true; // we handled it — do not kill the process
        }
    }

    /* ------------------------------------------------------------------ */
    /* JS bridge                                                           */
    /* ------------------------------------------------------------------ */

    private class Bridge {
        @JavascriptInterface
        public void onBackHandled(boolean handled) {
            Log.d(TAG, "back handled by UI: " + handled);
        }

        @JavascriptInterface
        public String appVersion() {
            return "1.0.1";
        }
    }

    /* ------------------------------------------------------------------ */
    /* fatal (recoverable) screen                                          */
    /* ------------------------------------------------------------------ */

    private void showFatalScreen(String message) {
        try {
            destroyWebView();
            if (root == null) {
                root = new FrameLayout(this);
                setContentView(root);
            }
            root.removeAllViews();

            LinearLayout box = new LinearLayout(this);
            box.setOrientation(LinearLayout.VERTICAL);
            box.setGravity(Gravity.CENTER);
            int pad = (int) (24 * getResources().getDisplayMetrics().density);
            box.setPadding(pad, pad, pad, pad);
            box.setBackgroundColor(Color.WHITE);

            TextView title = new TextView(this);
            title.setText("StreamDock");
            title.setTextSize(20f);
            title.setTextColor(Color.parseColor("#1B1D22"));
            title.setGravity(Gravity.CENTER);

            TextView body = new TextView(this);
            body.setText(message);
            body.setTextSize(14f);
            body.setTextColor(Color.parseColor("#8A8F99"));
            body.setGravity(Gravity.CENTER);
            body.setPadding(0, pad / 3, 0, pad);

            Button reload = new Button(this);
            reload.setText("Reload");
            reload.setAllCaps(false);
            reload.setOnClickListener(v -> {
                try {
                    root.removeAllViews();
                    installWebView(null);
                } catch (Throwable t) {
                    Log.e(TAG, "reload failed", t);
                    showFatalScreen("Still not working. Please close and reopen the app.");
                }
            });

            box.addView(title);
            box.addView(body);
            box.addView(reload);
            root.addView(box, new FrameLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT,
                    ViewGroup.LayoutParams.MATCH_PARENT));
        } catch (Throwable t) {
            Log.e(TAG, "showFatalScreen failed", t);
        }
    }
}
