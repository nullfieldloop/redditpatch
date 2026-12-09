/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import android.app.Activity;
import android.content.Intent;
import android.graphics.Color;
import android.graphics.Typeface;
import android.net.Uri;
import android.os.Bundle;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.ViewGroup;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.TextView;
import android.widget.Toast;

import java.util.Locale;

/**
 * Native RIF-style r/all Activity backed by an embedded WebView loading old.reddit.com/r/all.
 * Tapping any post opens it natively inside Reddit (RIF), while Back returns to r/all without
 * refreshing or bouncing back to For You.
 */
public final class RAllActivity extends Activity {
    public static final String EXTRA_BEARER_TOKEN = "redditpatch_bearer_token";
    private static final String[] SORTS = {"hot", "new", "top", "rising"};

    private static final String DARK_RIF_CSS =
        "html,body,.content,.listing-page,#siteTable,.thing,.entry{background:#121212!important;color:#E8E8E8!important;}" +
        "#header,.side,.footer-parent,.debuginfo,.promotedlink,.infobar,.premium-banner-outer{display:none!important;}" +
        ".content{margin:0!important;padding:0!important;}" +
        ".thing{border-bottom:1px solid #2A2A2A!important;padding:8px 10px!important;margin:0!important;}" +
        "a.title{color:#E8E8E8!important;font-size:15px!important;line-height:1.3!important;}" +
        "a.title:visited{color:#9E9E9E!important;}" +
        ".tagline,.tagline a,.domain,.domain a,.flat-list li a{color:#9E9E9E!important;font-size:12px!important;}" +
        ".score{color:#FF8B60!important;font-weight:bold!important;}" +
        ".nav-buttons{padding:12px!important;text-align:center!important;}" +
        ".nextprev a{background:#262626!important;color:#FFFFFF!important;border:1px solid #3A3A3A!important;padding:6px 14px!important;}";

    private int sortIndex = 0;
    private Button sortButton;
    private WebView webView;

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.parseColor("#121212"));

        // Top RIF-style toolbar
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setBackgroundColor(Color.parseColor("#1F1F1F"));
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(8);
        toolbar.setPadding(pad, dp(10), pad, dp(10));

        Button backBtn = makeToolbarButton("←");
        backBtn.setOnClickListener(v -> finish());
        toolbar.addView(backBtn);

        TextView titleView = new TextView(this);
        titleView.setText("r/all");
        titleView.setTextColor(Color.parseColor("#FFFFFF"));
        titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        titleView.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams titleLp = new LinearLayout.LayoutParams(
            0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
        );
        titleLp.setMargins(dp(8), 0, dp(8), 0);
        toolbar.addView(titleView, titleLp);

        sortButton = makeToolbarButton("Hot ▾");
        sortButton.setOnClickListener(v -> {
            sortIndex = (sortIndex + 1) % SORTS.length;
            updateSortLabel();
            loadCurrentSort();
        });
        toolbar.addView(sortButton);

        Button refreshBtn = makeToolbarButton("↻");
        refreshBtn.setOnClickListener(v -> {
            if (webView != null) {
                webView.reload();
            }
        });
        toolbar.addView(refreshBtn);

        root.addView(toolbar, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        webView = new WebView(this);
        webView.setBackgroundColor(Color.parseColor("#121212"));
        WebSettings settings = webView.getSettings();
        settings.setJavaScriptEnabled(true);
        settings.setDomStorageEnabled(true);
        settings.setLoadsImagesAutomatically(true);
        settings.setUseWideViewPort(false);
        settings.setLoadWithOverviewMode(false);
        settings.setSupportMultipleWindows(false);

        webView.setWebViewClient(new WebViewClient() {
            @Override
            public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                Uri uri = request.getUrl();
                if (uri == null) return false;
                String url = uri.toString();
                if (isCommentsUrl(url)) {
                    openInRedditApp(url);
                    return true;
                }
                if (isRedditHost(uri.getHost())) {
                    return false;
                }
                openInRedditApp(url);
                return true;
            }

            @Override
            public void onPageFinished(WebView view, String url) {
                super.onPageFinished(view, url);
                String js = "(function(){" +
                    "var s=document.getElementById('rif-dark-css');" +
                    "if(!s){s=document.createElement('style');s.id='rif-dark-css';" +
                    "s.textContent='" + DARK_RIF_CSS.replace("'", "\\'") + "';" +
                    "document.head.appendChild(s);}" +
                    "})();";
                view.evaluateJavascript(js, null);
            }
        });

        root.addView(webView, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ));

        setContentView(root);
        updateSortLabel();
        loadCurrentSort();
    }

    @Override
    public void onBackPressed() {
        if (webView != null && webView.canGoBack()) {
            webView.goBack();
        } else {
            super.onBackPressed();
        }
    }

    @Override
    protected void onDestroy() {
        if (webView != null) {
            webView.destroy();
            webView = null;
        }
        super.onDestroy();
    }

    private void loadCurrentSort() {
        if (webView != null) {
            webView.loadUrl(buildWebFeedUrl(SORTS[sortIndex]));
        }
    }

    private void openInRedditApp(String url) {
        try {
            String normalized = url.replace("://old.reddit.com/", "://www.reddit.com/");
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(normalized));
            if (normalized.contains("reddit.com/")) {
                intent.setPackage(getPackageName());
            }
            startActivity(intent);
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllActivity", t);
            Toast.makeText(this, "Could not open link", Toast.LENGTH_SHORT).show();
        }
    }

    public static String buildWebFeedUrl(String sort) {
        return "https://old.reddit.com/r/all/" + sort + "/";
    }

    public static boolean isCommentsUrl(String url) {
        if (url == null) return false;
        String lower = url.toLowerCase(Locale.US);
        return lower.contains("reddit.com/") && lower.contains("/comments/");
    }

    public static boolean isRedditHost(String host) {
        if (host == null) return false;
        String lower = host.toLowerCase(Locale.US);
        return lower.equals("reddit.com")
            || lower.endsWith(".reddit.com")
            || lower.equals("redd.it")
            || lower.endsWith(".redd.it");
    }

    private Button makeToolbarButton(String label) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextColor(Color.parseColor("#E8E8E8"));
        btn.setBackgroundColor(Color.TRANSPARENT);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        btn.setMinWidth(dp(40));
        btn.setMinimumWidth(dp(40));
        return btn;
    }

    private void updateSortLabel() {
        String s = SORTS[sortIndex];
        String cap = s.substring(0, 1).toUpperCase(Locale.US) + s.substring(1);
        sortButton.setText(cap + " ▾");
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }
}
