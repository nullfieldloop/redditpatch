/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import android.annotation.SuppressLint;
import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.graphics.Color;
import android.graphics.Insets;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.graphics.drawable.GradientDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.Html;
import android.text.TextUtils;
import android.text.method.LinkMovementMethod;
import android.util.Base64;
import android.util.LruCache;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.Menu;
import android.view.View;
import android.view.ViewGroup;
import android.view.WindowInsets;
import android.webkit.CookieManager;
import android.webkit.WebResourceRequest;
import android.webkit.WebSettings;
import android.webkit.WebView;
import android.webkit.WebViewClient;
import android.widget.AbsListView;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.FrameLayout;
import android.widget.ImageView;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.PopupMenu;
import android.widget.MediaController;
import android.widget.ProgressBar;
import android.widget.ScrollView;
import android.widget.VideoView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.ByteArrayOutputStream;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayDeque;
import java.util.ArrayList;
import java.util.Deque;
import java.util.HashSet;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native r/all feed Activity styled after the official Reddit app, backed by Reddit's OAuth2 API
 * (oauth.reddit.com). Posts open in the Reddit app itself.
 *
 * <p>Sign-in uses the same method as rifpatch: an in-app WebView login against
 * {@code www.reddit.com/api/v1/authorize.compact} with a known-working installed-app client
 * (overridable via patch options or the setup panel), intercepting the redirect URI in-process.
 */
public final class RAllActivity extends Activity {
    static final String EXTRA_RETURNING = "redditpatch_rall_returning";
    private static final long FEED_CACHE_TTL_MS = 30L * 60L * 1000L;

    /** Survives the Activity being destroyed while a post is open, so returning restores the feed and scroll. */
    private static final class FeedCache {
        String path;
        String account;
        String sort;
        String time;
        String after;
        List<PostItem> posts;
        int firstVisible;
        int topOffset;
        long savedAt;
    }

    private static volatile FeedCache feedCache;
    // Reddit dark theme palette.
    private static final int C_BG = Color.parseColor("#0E1113");
    private static final int C_DIVIDER = Color.parseColor("#1F2629");
    private static final int C_TEXT = Color.parseColor("#F2F4F5");
    private static final int C_TEXT_2 = Color.parseColor("#8BA2AD");
    private static final int C_PILL = Color.parseColor("#1D2529");
    private static final int C_PILL_ACTIVE = Color.parseColor("#2A3236");
    private static final int C_ACCENT = Color.parseColor("#FF4500");
    private static final int C_NSFW = Color.parseColor("#E00055");
    private static final int C_MEDIA_BG = Color.parseColor("#181C1F");

    private static final String PREFS_NAME = "redditpatch_rall_oauth";
    private static final String KEY_CLIENT_ID = "client_id";
    private static final String KEY_ACCESS_TOKEN = "access_token";
    private static final String KEY_REFRESH_TOKEN = "refresh_token";
    private static final String KEY_EXPIRES_AT = "expires_at";
    private static final String KEY_OAUTH_STATE = "oauth_state";
    private static final String KEY_REDIRECT_URI = "redirect_uri";
    private static final String KEY_TOKEN_CLIENT_ID = "token_client_id";
    private static final String KEY_MIGRATED_V3 = "migrated_rif_login_v3";
    private static final String KEY_COMPACT = "compact_view";
    private static final String KEY_SORT = "sort";
    private static final String KEY_TIME = "time";
    private static final String KEY_LAST_ACCOUNT = "last_account";
    private static final String KEY_DEVICE_ID = "anon_device_id";
    private static final String KEY_PENDING_ACCOUNT = "pending_login_account";
    private static final String ANON = IncognitoQuickToggleHelper.ANONYMOUS_ACCOUNT;
    private static final String[] TOKEN_KEYS = {
        "access_token", "refresh_token", "expires_at", "token_client_id",
    };

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final ExecutorService imageExecutor = Executors.newFixedThreadPool(3);
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<PostItem> posts = new ArrayList<>();
    private final Set<String> revealed = new HashSet<>();
    private final LruCache<String, Bitmap> imageCache = new LruCache<String, Bitmap>(
        (int) Math.min(Runtime.getRuntime().maxMemory() / 1024 / 8, 48 * 1024)) {
        @Override
        protected int sizeOf(String key, Bitmap value) {
            return Math.max(1, value.getByteCount() / 1024);
        }
    };

    private String sort = "hot";
    private String time = "day";
    private boolean compactView = false;
    private String afterToken = null;
    private boolean loading = false;
    private boolean loadFailed = false;
    private int screenWidth;

    private TextView statusView;
    private TextView sortSubtitle;
    private TextView incognitoButton;
    private TextView incognitoBanner;
    private TextView signInBanner;
    private TextView accountLabel;
    /** Reddit identity r/all is currently shown for: a username, or {@link #ANON}. */
    private String account = ANON;
    private TextView footerView;
    private ProgressBar progressBar;
    private boolean userRefresh;
    private LinearLayout setupPanel;
    private EditText clientIdInput;
    private EditText redirectUriInput;
    private FrameLayout contentFrame;
    private LinearLayout loginOverlay;
    private WebView loginWebView;
    private boolean redirectHandled;
    private ListView listView;
    private TextView titleView;
    /** Listing currently shown: "/r/all" or "/r/<sub>". */
    private String currentPath = "/r/all";
    /** Feeds you navigated away from inside r/all (subreddits), restored by Back. */
    private final Deque<Snapshot> navStack = new ArrayDeque<>();
    /** Where you were before Refresh / jumping to the top; restored by the forward pill. */
    private Snapshot forwardSnapshot;
    private LinearLayout forwardPill;
    /** Full-screen layers (post view, media viewer) above the feed, top-most last. */
    private final List<View> overlays = new ArrayList<>();
    private VideoView activeVideo;
    private PostAdapter adapter;

    public static final class PostItem {
        public String id = "";
        public String title = "";
        public String subreddit = "";
        public String subredditIcon;
        public int subredditColor;
        public String author = "";
        public String domain = "";
        public String permalink = "";
        public String url = "";
        public String selftext = "";
        public String flair = "";
        public long createdUtc;
        public int score;
        public int numComments;
        public boolean over18;
        public boolean spoiler;
        public boolean isSelf;
        public boolean isVideo;
        public boolean isGallery;
        public String previewUrl;
        public int previewW;
        public int previewH;
        public String thumbnailUrl;
        public int likes;              // 1 up, -1 down, 0 none
        public boolean archived;
        public boolean locked;
        public String selftextHtml = "";
        public String videoUrl;        // HLS (with audio) when available
        public String videoFallback;   // progressive MP4 (may lack audio)
        public boolean isGif;
        public List<String> galleryUrls;
    }

    public static final class PageResult {
        public final List<PostItem> items;
        public final String after;

        public PageResult(List<PostItem> items, String after) {
            this.items = items;
            this.after = after;
        }
    }

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        migrateLegacyPrefs();
        SharedPreferences prefs = getPrefs();
        compactView = prefs.getBoolean(KEY_COMPACT, false);
        sort = prefs.getString(KEY_SORT, "hot");
        time = prefs.getString(KEY_TIME, "day");
        screenWidth = getResources().getDisplayMetrics().widthPixels;

        // Draw edge-to-edge and pad for the status/navigation bars ourselves so the toolbar is never covered.
        try {
            getWindow().setDecorFitsSystemWindows(false);
            getWindow().setStatusBarColor(Color.TRANSPARENT);
            getWindow().setNavigationBarColor(Color.TRANSPARENT);
        } catch (Throwable ignored) {
        }

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(C_BG);

        root.addView(buildToolbar(), new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, dp(56)
        ));

        View toolbarDivider = new View(this);
        toolbarDivider.setBackgroundColor(C_DIVIDER);
        root.addView(toolbarDivider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

        progressBar = new ProgressBar(this, null, android.R.attr.progressBarStyleHorizontal);
        progressBar.setIndeterminate(true);
        progressBar.setIndeterminateTintList(android.content.res.ColorStateList.valueOf(C_ACCENT));
        progressBar.setVisibility(View.INVISIBLE);
        root.addView(progressBar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(3)));

        incognitoBanner = new TextView(this);
        incognitoBanner.setText("🕶  You're browsing anonymously — posts open in Incognito");
        incognitoBanner.setTextColor(C_TEXT);
        incognitoBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        incognitoBanner.setBackgroundColor(Color.parseColor("#2B1F3D"));
        incognitoBanner.setPadding(dp(16), dp(6), dp(16), dp(6));
        incognitoBanner.setVisibility(View.GONE);
        root.addView(incognitoBanner);

        signInBanner = new TextView(this);
        signInBanner.setTextColor(C_TEXT);
        signInBanner.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        signInBanner.setBackgroundColor(Color.parseColor("#13262E"));
        signInBanner.setPadding(dp(16), dp(8), dp(16), dp(8));
        signInBanner.setVisibility(View.GONE);
        signInBanner.setOnClickListener(v -> startOAuthLogin());
        root.addView(signInBanner);

        setupPanel = buildSetupPanel();
        setupPanel.setVisibility(View.GONE);
        root.addView(setupPanel, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        statusView = new TextView(this);
        statusView.setTextColor(C_TEXT_2);
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusView.setPadding(dp(16), dp(10), dp(16), dp(10));
        statusView.setVisibility(View.GONE);
        root.addView(statusView);

        listView = new ListView(this);
        listView.setBackgroundColor(C_BG);
        listView.setCacheColorHint(C_BG);
        listView.setDivider(new ColorDrawable(C_DIVIDER));
        listView.setDividerHeight(Math.max(1, dp(1) / 2));
        listView.setSelector(new ColorDrawable(Color.TRANSPARENT));

        footerView = new TextView(this);
        footerView.setGravity(Gravity.CENTER);
        footerView.setTextColor(C_TEXT_2);
        footerView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        footerView.setPadding(0, dp(18), 0, dp(18));
        footerView.setOnClickListener(v -> {
            if (loadFailed) loadPage(posts.isEmpty());
        });
        listView.addFooterView(footerView, null, false);

        adapter = new PostAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < posts.size()) openPost(posts.get(position));
        });
        listView.setOnScrollListener(new AbsListView.OnScrollListener() {
            @Override
            public void onScrollStateChanged(AbsListView view, int scrollState) {}

            @Override
            public void onScroll(AbsListView view, int first, int visible, int total) {
                if (!loading && !loadFailed && afterToken != null && total > 0 && first + visible >= total - 5) {
                    loadPage(false);
                }
            }
        });

        root.addView(listView, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ));

        contentFrame = new FrameLayout(this);
        contentFrame.setBackgroundColor(C_BG);
        contentFrame.addView(root, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
        ));
        contentFrame.setOnApplyWindowInsetsListener((v, insets) -> {
            Insets bars = insets.getInsets(WindowInsets.Type.systemBars() | WindowInsets.Type.displayCutout());
            Insets ime = insets.getInsets(WindowInsets.Type.ime());
            v.setPadding(bars.left, bars.top, bars.right, Math.max(bars.bottom, ime.bottom));
            return WindowInsets.CONSUMED;
        });
        setContentView(contentFrame);
        buildForwardPill();
        // targetSdk 36 enables predictive back: onBackPressed() is no longer called for the system Back gesture.
        if (android.os.Build.VERSION.SDK_INT >= 33) {
            getOnBackInvokedDispatcher().registerOnBackInvokedCallback(
                android.window.OnBackInvokedDispatcher.PRIORITY_DEFAULT, this::handleBack);
        }
        updateSortLabel();
        IncognitoQuickToggleHelper.syncPersistenceWithLiveSession();
        account = resolveAccount();
        updateAccountUi();
        if (!restoreFromCache()) loadPage(true);
    }

    private boolean restoreFromCache() {
        FeedCache c = feedCache;
        if (c == null || c.posts == null || c.posts.isEmpty()) return false;
        if (System.currentTimeMillis() - c.savedAt > FEED_CACHE_TTL_MS) return false;
        if (!account.equals(c.account) || !sort.equals(c.sort) || !time.equals(c.time)) return false;
        currentPath = c.path == null ? "/r/all" : c.path;
        updateTitle();
        posts.clear();
        posts.addAll(c.posts);
        afterToken = c.after;
        adapter.notifyDataSetChanged();
        footerView.setText(afterToken != null ? "Loading…" : "You've reached the end");
        statusView.setVisibility(View.GONE);
        final int first = c.firstVisible;
        final int top = c.topOffset;
        listView.post(() -> listView.setSelectionFromTop(first, top));
        return true;
    }

    private void saveToCache() {
        if (posts.isEmpty()) return;
        FeedCache c = new FeedCache();
        c.path = currentPath;
        c.account = account;
        c.sort = sort;
        c.time = time;
        c.after = afterToken;
        c.posts = new ArrayList<>(posts);
        c.firstVisible = listView.getFirstVisiblePosition();
        View top = listView.getChildAt(0);
        c.topOffset = top == null ? 0 : top.getTop() - listView.getPaddingTop();
        c.savedAt = System.currentTimeMillis();
        feedCache = c;
    }

    @Override
    protected void onPause() {
        super.onPause();
        if (activeVideo != null) {
            try {
                activeVideo.pause();
            } catch (Throwable ignored) {
            }
        }
        saveToCache();
    }

    /** Leave r/all on purpose: Reddit's Home pager goes back to the tab you came from. */
    private void exitRAll() {
        // Keep the feed cache so the "Forward to r/all" bar can bring the user back to the same spot.
        saveToCache();
        RAllFeedHelper.onExplicitExit();
        finish();
    }

    private void refreshFeed() {
        rememberPositionForForward();
        userRefresh = true;
        feedCache = null;
        revealed.clear();
        listView.smoothScrollToPosition(0);
        loadPage(true);
    }

    @Override
    protected void onResume() {
        super.onResume();
        IncognitoQuickToggleHelper.syncPersistenceWithLiveSession();
        refreshAccountContext();
    }

    /** Re-reads the active Reddit identity (account switch / Incognito) and reloads r/all if it changed. */
    private void refreshAccountContext() {
        if (account == null) return;
        String next = resolveAccount();
        boolean changed = !next.equals(account);
        account = next;
        updateAccountUi();
        if (changed) {
            posts.clear();
            adapter.notifyDataSetChanged();
            loadPage(true);
        }
    }

    private String resolveAccount() {
        String key = null;
        try {
            key = IncognitoQuickToggleHelper.currentAccountKey();
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllActivity", t);
        }
        SharedPreferences prefs = getPrefs();
        if (key == null) key = prefs.getString(KEY_LAST_ACCOUNT, ANON);
        prefs.edit().putString(KEY_LAST_ACCOUNT, key).apply();
        if (!ANON.equals(key)) migrateLegacyTokensTo(key);
        return key;
    }

    private void updateAccountUi() {
        boolean anonymous = ANON.equals(account);
        boolean incognito = false;
        try {
            incognito = IncognitoQuickToggleHelper.isIncognitoActive();
        } catch (Throwable ignored) {
        }
        if (accountLabel != null) {
            accountLabel.setText(anonymous ? (incognito ? "Incognito · anonymous" : "Anonymous")
                : hasUserToken(account) ? "u/" + account : "u/" + account + " · not signed in");
        }
        if (signInBanner != null) {
            boolean suggest = !anonymous && !hasUserToken(account);
            signInBanner.setVisibility(suggest ? View.VISIBLE : View.GONE);
            if (suggest) {
                signInBanner.setText("Showing r/all anonymously. Tap to sign in as u/" + account
                    + " for your account's r/all (one time per account).");
            }
        }
        updateIncognitoState();
    }

    @Override
    protected void onDestroy() {
        dismissLoginWebView();
        super.onDestroy();
        executor.shutdownNow();
        imageExecutor.shutdownNow();
    }

    // region Toolbar

    private View buildToolbar() {
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        toolbar.setBackgroundColor(C_BG);
        toolbar.setPadding(dp(4), 0, dp(4), 0);

        TextView back = makeIconButton("←");
        back.setOnClickListener(v -> handleBack());
        toolbar.addView(back);

        LinearLayout titleCol = new LinearLayout(this);
        titleCol.setOrientation(LinearLayout.VERTICAL);
        titleCol.setGravity(Gravity.CENTER_VERTICAL);
        titleCol.setPadding(dp(4), 0, dp(4), 0);
        titleCol.setOnClickListener(v -> scrollToTopRememberingPosition());

        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        titleRow.setGravity(Gravity.CENTER_VERTICAL);
        ImageView allIcon = new ImageView(this);
        GradientDrawable allBg = new GradientDrawable();
        allBg.setShape(GradientDrawable.OVAL);
        allBg.setColor(C_ACCENT);
        allIcon.setBackground(allBg);
        titleRow.addView(allIcon, new LinearLayout.LayoutParams(dp(22), dp(22)));
        TextView title = new TextView(this);
        titleView = title;
        title.setText("r/all");
        title.setTextColor(C_TEXT);
        title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 18);
        title.setTypeface(Typeface.DEFAULT_BOLD);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        tLp.leftMargin = dp(8);
        titleRow.addView(title, tLp);
        titleCol.addView(titleRow);
        accountLabel = new TextView(this);
        accountLabel.setTextColor(C_TEXT_2);
        accountLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        accountLabel.setSingleLine(true);
        accountLabel.setEllipsize(TextUtils.TruncateAt.END);
        accountLabel.setPadding(dp(30), 0, 0, 0);
        titleCol.addView(accountLabel);

        toolbar.addView(titleCol, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT, 1f));

        sortSubtitle = new TextView(this);
        sortSubtitle.setTextColor(C_TEXT);
        sortSubtitle.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        sortSubtitle.setTypeface(Typeface.DEFAULT_BOLD);
        sortSubtitle.setGravity(Gravity.CENTER);
        sortSubtitle.setPadding(dp(12), 0, dp(12), 0);
        sortSubtitle.setBackground(pill(C_PILL));
        sortSubtitle.setOnClickListener(this::showSortMenu);
        LinearLayout.LayoutParams sortLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, dp(34));
        sortLp.rightMargin = dp(4);
        toolbar.addView(sortSubtitle, sortLp);

        TextView refresh = makeIconButton("↻");
        refresh.setOnClickListener(v -> refreshFeed());
        toolbar.addView(refresh);

        incognitoButton = makeIconButton("🕶");
        incognitoButton.setOnClickListener(v -> toggleIncognito());
        toolbar.addView(incognitoButton);

        TextView overflow = makeIconButton("⋮");
        overflow.setOnClickListener(this::showOverflowMenu);
        toolbar.addView(overflow);
        return toolbar;
    }

    private TextView makeIconButton(String glyph) {
        TextView b = new TextView(this);
        b.setText(glyph);
        b.setTextColor(C_TEXT);
        b.setTextSize(TypedValue.COMPLEX_UNIT_SP, 20);
        b.setGravity(Gravity.CENTER);
        b.setLayoutParams(new LinearLayout.LayoutParams(dp(40), dp(44)));
        GradientDrawable ripple = new GradientDrawable();
        ripple.setShape(GradientDrawable.OVAL);
        ripple.setColor(Color.TRANSPARENT);
        b.setBackground(ripple);
        return b;
    }

    /** Kept for the login overlay close button. */
    private Button makeToolbarButton(String label) {
        Button btn = new Button(this);
        btn.setText(label);
        btn.setAllCaps(false);
        btn.setTextColor(C_TEXT);
        btn.setBackgroundColor(Color.TRANSPARENT);
        btn.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        btn.setMinWidth(dp(44));
        btn.setMinimumWidth(dp(44));
        return btn;
    }

    private void showSortMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        Menu m = menu.getMenu();
        m.add(0, 1, 0, "Hot");
        m.add(0, 2, 1, "New");
        m.add(0, 3, 2, "Rising");
        Menu top = m.addSubMenu(0, 4, 3, "Top");
        String[] times = {"hour", "day", "week", "month", "year", "all"};
        for (int i = 0; i < times.length; i++) {
            top.add(1, 100 + i, i, RAllFormat.timeLabel(times[i]));
        }
        Menu controversial = m.addSubMenu(0, 5, 4, "Controversial");
        for (int i = 0; i < times.length; i++) {
            controversial.add(2, 200 + i, i, RAllFormat.timeLabel(times[i]));
        }
        menu.setOnMenuItemClickListener(item -> {
            int id = item.getItemId();
            if (id == 1) setSort("hot", time);
            else if (id == 2) setSort("new", time);
            else if (id == 3) setSort("rising", time);
            else if (id >= 100 && id < 106) setSort("top", times[id - 100]);
            else if (id >= 200 && id < 206) setSort("controversial", times[id - 200]);
            else return false;
            return true;
        });
        menu.show();
    }

    private void setSort(String newSort, String newTime) {
        sort = newSort;
        time = newTime;
        getPrefs().edit().putString(KEY_SORT, sort).putString(KEY_TIME, time).apply();
        updateSortLabel();
        loadPage(true);
        listView.setSelection(0);
    }

    private void showOverflowMenu(View anchor) {
        PopupMenu menu = new PopupMenu(this, anchor);
        Menu m = menu.getMenu();
        m.add(0, 1, 0, "Return to r/all after posts").setCheckable(true)
            .setChecked(RAllFeedHelper.isReturnToRAllEnabled());
        m.add(0, 2, 1, compactView ? "Card view" : "Compact view");
        m.add(0, 3, 2, IncognitoQuickToggleHelper.isIncognitoActive() ? "Exit Incognito" : "Go Incognito");
        m.add(0, 4, 3, "Sign-in settings");
        m.add(0, 5, 4, "Open posts inside r/all").setCheckable(true)
            .setChecked(RAllFeedHelper.isOpenPostsInsideEnabled());
        m.add(0, 6, 5, "Bring back Popular (r/all as own tab)").setCheckable(true)
            .setChecked(RAllFeedHelper.isSeparateTabEnabled());
        m.add(0, 7, 6, "All redditpatch settings…");
        menu.setOnMenuItemClickListener(item -> {
            switch (item.getItemId()) {
                case 1: {
                    boolean enable = !RAllFeedHelper.isReturnToRAllEnabled();
                    RAllFeedHelper.setReturnToRAllEnabled(enable);
                    Toast.makeText(this, enable
                        ? "Closing a post returns to r/all"
                        : "Closing a post returns to Reddit's home feed", Toast.LENGTH_SHORT).show();
                    return true;
                }
                case 2:
                    compactView = !compactView;
                    getPrefs().edit().putBoolean(KEY_COMPACT, compactView).apply();
                    adapter.notifyDataSetChanged();
                    return true;
                case 3:
                    toggleIncognito();
                    return true;
                case 4:
                    toggleSetupPanel();
                    return true;
                case 5:
                    RAllFeedHelper.setOpenPostsInsideEnabled(!RAllFeedHelper.isOpenPostsInsideEnabled());
                    Toast.makeText(this, RAllFeedHelper.isOpenPostsInsideEnabled()
                        ? "Posts open inside r/all" : "Posts open in Reddit", Toast.LENGTH_SHORT).show();
                    return true;
                case 6: {
                    boolean enable = !RAllFeedHelper.isSeparateTabEnabled();
                    RAllFeedHelper.setSeparateTabEnabled(enable);
                    Toast.makeText(this, (enable
                        ? "Popular stays as-is and r/all gets its own tab"
                        : "r/all replaces the Popular tab") + " — restart Reddit to apply", Toast.LENGTH_LONG).show();
                    return true;
                }
                case 7:
                    MorpheSettingsBridge.openSettings(this);
                    return true;
                default:
                    return false;
            }
        });
        menu.show();
    }

    private void updateSortLabel() {
        if (sortSubtitle != null) sortSubtitle.setText(RAllFormat.sortLabel(sort, time) + "  ▾");
    }

    // endregion

    // region Incognito

    private void toggleIncognito() {
        if (!IncognitoQuickToggleHelper.isQuickToggleReady()) {
            Toast.makeText(this, "Open Reddit's home feed once, then try again — Incognito isn't ready yet.",
                Toast.LENGTH_LONG).show();
            return;
        }
        boolean wasIncognito = IncognitoQuickToggleHelper.isIncognitoActive();
        boolean ok;
        RAllFeedHelper.markReopenAfterSessionSwitch();
        try {
            ok = IncognitoQuickToggleHelper.triggerQuickToggle();
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllActivity", t);
            ok = false;
        }
        if (!ok) {
            RAllFeedHelper.cancelReopenAfterSessionSwitch();
            Toast.makeText(this, "Couldn't switch Incognito from here. Use the toggle in Reddit's menu.",
                Toast.LENGTH_LONG).show();
            return;
        }
        Toast.makeText(this, wasIncognito ? "Leaving Incognito…" : "Going Incognito…", Toast.LENGTH_SHORT).show();
        // Reddit rebuilds its main screen for the new session, which covers r/all; come back once it settles.
        RAllFeedHelper.markReopenAfterSessionSwitch();
        // The session switch is asynchronous; refresh the indicator once it settles.
        mainHandler.postDelayed(this::refreshAccountContext, 800);
        mainHandler.postDelayed(this::refreshAccountContext, 2500);
    }

    private void updateIncognitoState() {
        if (incognitoButton == null) return;
        boolean on;
        try {
            on = IncognitoQuickToggleHelper.isIncognitoActive();
        } catch (Throwable t) {
            on = false;
        }
        GradientDrawable bg = new GradientDrawable();
        bg.setShape(GradientDrawable.OVAL);
        bg.setColor(on ? Color.parseColor("#5B3E8C") : Color.TRANSPARENT);
        incognitoButton.setBackground(bg);
        incognitoButton.setAlpha(on ? 1f : 0.75f);
        incognitoBanner.setVisibility(on ? View.VISIBLE : View.GONE);
    }

    // endregion

    // region Sign-in (rifpatch login method)

    private LinearLayout buildSetupPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Color.parseColor("#161B1E"));
        panel.setPadding(dp(14), dp(12), dp(14), dp(12));

        TextView help = new TextView(this);
        help.setText(
            "r/all follows the Reddit account you're using: each account signs in once (same login method "
                + "as rifpatch); Incognito and logged-out browsing load r/all anonymously.\n"
                + "Advanced: leave the fields below empty to use the patch defaults, or enter your own "
                + "installed-app Client ID and its redirect URI."
        );
        help.setTextColor(Color.parseColor("#CCCCCC"));
        help.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        panel.addView(help);

        clientIdInput = makeSetupInput("Client ID (default: " + RAllOAuth.getDefaultClientId() + ")");
        clientIdInput.setText(getPrefs().getString(KEY_CLIENT_ID, ""));
        panel.addView(clientIdInput, setupInputParams());

        redirectUriInput = makeSetupInput("Redirect URI (default: " + RAllOAuth.getDefaultRedirectUri() + ")");
        redirectUriInput.setText(getPrefs().getString(KEY_REDIRECT_URI, ""));
        panel.addView(redirectUriInput, setupInputParams());

        LinearLayout btnRow = new LinearLayout(this);
        btnRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout.LayoutParams rowLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        rowLp.topMargin = dp(8);

        Button signInBtn = new Button(this);
        signInBtn.setText("Sign in with Reddit");
        signInBtn.setAllCaps(false);
        signInBtn.setTextColor(Color.WHITE);
        signInBtn.setBackgroundColor(Color.parseColor("#FF4500"));
        signInBtn.setOnClickListener(v -> startOAuthLogin());
        btnRow.addView(signInBtn, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));

        Button signOutBtn = new Button(this);
        signOutBtn.setText("Sign out");
        signOutBtn.setAllCaps(false);
        signOutBtn.setTextColor(Color.parseColor("#CCCCCC"));
        signOutBtn.setBackgroundColor(Color.parseColor("#333333"));
        signOutBtn.setOnClickListener(v -> {
            if (ANON.equals(account)) {
                Toast.makeText(this, "Not signed in — r/all is anonymous", Toast.LENGTH_SHORT).show();
                return;
            }
            clearTokens(account);
            clearLoginCookies();
            Toast.makeText(this, "Signed u/" + account + " out of r/all", Toast.LENGTH_SHORT).show();
            updateAccountUi();
            loadPage(true);
        });
        LinearLayout.LayoutParams signOutLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        signOutLp.leftMargin = dp(8);
        btnRow.addView(signOutBtn, signOutLp);

        Button defaultsBtn = new Button(this);
        defaultsBtn.setText("Use defaults");
        defaultsBtn.setAllCaps(false);
        defaultsBtn.setTextColor(Color.parseColor("#CCCCCC"));
        defaultsBtn.setBackgroundColor(Color.parseColor("#333333"));
        defaultsBtn.setOnClickListener(v -> resetToDefaults());
        LinearLayout.LayoutParams defaultsLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        defaultsLp.leftMargin = dp(8);
        btnRow.addView(defaultsBtn, defaultsLp);

        panel.addView(btnRow, rowLp);
        return panel;
    }

    private EditText makeSetupInput(String hint) {
        EditText input = new EditText(this);
        input.setHint(hint);
        input.setHintTextColor(Color.parseColor("#777777"));
        input.setTextColor(Color.WHITE);
        input.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        input.setSingleLine(true);
        return input;
    }

    private LinearLayout.LayoutParams setupInputParams() {
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        lp.topMargin = dp(8);
        return lp;
    }

    private void toggleSetupPanel() {
        setupPanel.setVisibility(setupPanel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
    }

    private SharedPreferences getPrefs() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
    }

    /**
     * Before the rifpatch login port, a user-supplied client ID always used {@link RAllOAuth#LEGACY_REDIRECT_URI}.
     * If that legacy setup produced working tokens, keep it (pin the legacy redirect URI). Otherwise it never
     * worked, so drop it and fall back to the rifpatch defaults.
     */
    private void migrateLegacyPrefs() {
        SharedPreferences prefs = getPrefs();
        if (prefs.getBoolean(KEY_MIGRATED_V3, false)) return;
        SharedPreferences.Editor ed = prefs.edit().putBoolean(KEY_MIGRATED_V3, true);
        String legacyClientId = prefs.getString(KEY_CLIENT_ID, "");
        String savedRedirect = prefs.getString(KEY_REDIRECT_URI, "");
        boolean legacyRedirect = TextUtils.isEmpty(savedRedirect)
            || RAllOAuth.LEGACY_REDIRECT_URI.equals(savedRedirect.trim());
        if (!TextUtils.isEmpty(legacyClientId) && legacyRedirect) {
            if (hasLegacyToken()) {
                ed.putString(KEY_REDIRECT_URI, RAllOAuth.LEGACY_REDIRECT_URI);
            } else {
                ed.remove(KEY_CLIENT_ID).remove(KEY_REDIRECT_URI);
            }
        }
        ed.apply();
    }

    private void resetToDefaults() {
        getPrefs().edit().remove(KEY_CLIENT_ID).remove(KEY_REDIRECT_URI).apply();
        clearAllTokens();
        clientIdInput.setText("");
        redirectUriInput.setText("");
        Toast.makeText(this, "Using default r/all login settings", Toast.LENGTH_SHORT).show();
        updateAccountUi();
        loadPage(true);
    }

    private String clientId() {
        return RAllOAuth.orDefault(getPrefs().getString(KEY_CLIENT_ID, ""), RAllOAuth.getDefaultClientId());
    }

    private String redirectUri() {
        return RAllOAuth.orDefault(getPrefs().getString(KEY_REDIRECT_URI, ""), RAllOAuth.getDefaultRedirectUri());
    }

    private String userAgent() {
        return RAllOAuth.getDefaultUserAgent();
    }

    /** Per-account preference key, e.g. {@code refresh_token|someuser}. */
    private static String acctKey(String base, String acct) {
        return base + "|" + acct.toLowerCase(java.util.Locale.US);
    }

    private boolean hasLegacyToken() {
        SharedPreferences prefs = getPrefs();
        return !TextUtils.isEmpty(prefs.getString(KEY_REFRESH_TOKEN, null))
            || !TextUtils.isEmpty(prefs.getString(KEY_ACCESS_TOKEN, null));
    }

    /** Tokens saved before per-account support belong to whichever account was active; adopt them once. */
    private void migrateLegacyTokensTo(String acct) {
        SharedPreferences prefs = getPrefs();
        if (!hasLegacyToken()) return;
        SharedPreferences.Editor ed = prefs.edit();
        if (!hasUserToken(acct)) {
            ed.putString(acctKey(KEY_ACCESS_TOKEN, acct), prefs.getString(KEY_ACCESS_TOKEN, ""))
                .putString(acctKey(KEY_REFRESH_TOKEN, acct), prefs.getString(KEY_REFRESH_TOKEN, ""))
                .putLong(acctKey(KEY_EXPIRES_AT, acct), prefs.getLong(KEY_EXPIRES_AT, 0L))
                .putString(acctKey(KEY_TOKEN_CLIENT_ID, acct), prefs.getString(KEY_TOKEN_CLIENT_ID, ""));
        }
        ed.remove(KEY_ACCESS_TOKEN).remove(KEY_REFRESH_TOKEN).remove(KEY_EXPIRES_AT).remove(KEY_TOKEN_CLIENT_ID)
            .apply();
    }

    private boolean hasUserToken(String acct) {
        if (acct == null || ANON.equals(acct)) return false;
        SharedPreferences prefs = getPrefs();
        return !TextUtils.isEmpty(prefs.getString(acctKey(KEY_REFRESH_TOKEN, acct), null))
            || !TextUtils.isEmpty(prefs.getString(acctKey(KEY_ACCESS_TOKEN, acct), null));
    }

    /** The identity whose token loads the feed: the account if it signed in to r/all, otherwise anonymous. */
    private String feedAccount() {
        return hasUserToken(account) ? account : ANON;
    }

    private void clearTokens(String acct) {
        SharedPreferences.Editor ed = getPrefs().edit();
        for (String k : TOKEN_KEYS) ed.remove(acctKey(k, acct));
        ed.apply();
    }

    private void clearAllTokens() {
        SharedPreferences prefs = getPrefs();
        SharedPreferences.Editor ed = prefs.edit();
        for (String key : prefs.getAll().keySet()) {
            for (String k : TOKEN_KEYS) {
                if (key.equals(k) || key.startsWith(k + "|")) ed.remove(key);
            }
        }
        ed.apply();
    }

    private String anonymousDeviceId() {
        SharedPreferences prefs = getPrefs();
        String id = prefs.getString(KEY_DEVICE_ID, null);
        if (TextUtils.isEmpty(id)) {
            id = UUID.randomUUID().toString().replace("-", "").substring(0, 30);
            prefs.edit().putString(KEY_DEVICE_ID, id).apply();
        }
        return id;
    }

    private static void clearLoginCookies() {
        try {
            CookieManager cm = CookieManager.getInstance();
            cm.removeAllCookies(null);
            cm.flush();
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllActivity", t);
        }
    }

    private void startOAuthLogin() {
        if (ANON.equals(account)) {
            Toast.makeText(this, "You're in Incognito / logged out — r/all is shown anonymously. "
                + "Switch to an account to sign in.", Toast.LENGTH_LONG).show();
            return;
        }
        String typedClientId = textOf(clientIdInput);
        String typedRedirect = textOf(redirectUriInput);
        if (!typedClientId.isEmpty() && !RAllOAuth.isValidClientId(typedClientId)) {
            Toast.makeText(this, "That Client ID doesn't look valid", Toast.LENGTH_SHORT).show();
            return;
        }
        String previousClientId = clientId();
        String state = UUID.randomUUID().toString();
        getPrefs().edit()
            .putString(KEY_PENDING_ACCOUNT, account)
            .putString(KEY_CLIENT_ID, typedClientId)
            .putString(KEY_REDIRECT_URI, typedRedirect)
            .putString(KEY_OAUTH_STATE, state)
            .apply();
        if (!previousClientId.equals(clientId())) {
            // Tokens are bound to the client that issued them.
            clearAllTokens();
        }
        final String authUrl = RAllOAuth.buildAuthorizeUrl(clientId(), redirectUri(), state);
        // Start from a clean web session so the login form is shown for the intended account
        // instead of silently authorizing whichever account the WebView last used.
        try {
            CookieManager.getInstance().removeAllCookies(done -> {
                if (!isFinishing() && !isDestroyed()) showLoginWebView(authUrl);
            });
        } catch (Throwable t) {
            showLoginWebView(authUrl);
        }
    }

    private static String textOf(EditText input) {
        return input == null || input.getText() == null ? "" : input.getText().toString().trim();
    }

    /** In-app login WebView, configured like rifpatch's ModifyWebViewPatch. */
    @SuppressLint("SetJavaScriptEnabled")
    private void showLoginWebView(String authUrl) {
        dismissLoginWebView();
        redirectHandled = false;
        try {
            WebView webView = new WebView(this);
            WebSettings ws = webView.getSettings();
            ws.setJavaScriptEnabled(true);
            ws.setDomStorageEnabled(true);
            ws.setUserAgentString(RAllOAuth.WEBVIEW_USER_AGENT);
            CookieManager.getInstance().setAcceptCookie(true);
            webView.setBackgroundColor(Color.BLACK);
            webView.setWebViewClient(new WebViewClient() {
                @Override
                public boolean shouldOverrideUrlLoading(WebView view, WebResourceRequest request) {
                    return interceptRedirect(request.getUrl().toString());
                }

                @Override
                public void onPageStarted(WebView view, String url, Bitmap favicon) {
                    if (interceptRedirect(url)) {
                        view.stopLoading();
                    }
                }

                @Override
                public void onPageFinished(WebView view, String url) {
                    if (url != null && (url.contains("reddit.com/login") || url.contains("reddit.com/api/v1/authorize"))) {
                        view.evaluateJavascript(RAllOAuth.DISMISS_CONSENT_JS, null);
                        view.evaluateJavascript(RAllOAuth.FORCE_ALLOW_JS, null);
                    }
                }
            });

            LinearLayout overlay = new LinearLayout(this);
            overlay.setOrientation(LinearLayout.VERTICAL);
            overlay.setBackgroundColor(Color.BLACK);
            overlay.setClickable(true);

            LinearLayout bar = new LinearLayout(this);
            bar.setOrientation(LinearLayout.HORIZONTAL);
            bar.setGravity(Gravity.CENTER_VERTICAL);
            bar.setBackgroundColor(Color.parseColor("#141414"));
            bar.setPadding(dp(8), dp(6), dp(8), dp(6));
            Button close = makeToolbarButton("✕");
            close.setOnClickListener(v -> {
                dismissLoginWebView();
                statusView.setText("Sign-in cancelled. Use ⋮ → Sign-in settings to try again.");
                statusView.setVisibility(View.VISIBLE);
            });
            bar.addView(close);
            TextView label = new TextView(this);
            label.setText("Sign in as u/" + account + " for r/all\nclient " + clientId() + " · " + redirectUri());
            label.setTextColor(Color.WHITE);
            label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
            LinearLayout.LayoutParams labelLp = new LinearLayout.LayoutParams(
                0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
            );
            labelLp.leftMargin = dp(8);
            bar.addView(label, labelLp);
            overlay.addView(bar, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
            ));
            overlay.addView(webView, new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
            ));

            contentFrame.addView(overlay, new FrameLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT
            ));
            loginOverlay = overlay;
            loginWebView = webView;
            webView.loadUrl(authUrl);
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllActivity", t);
            dismissLoginWebView();
            Toast.makeText(this, "Could not open the Reddit sign-in page", Toast.LENGTH_SHORT).show();
        }
    }

    private void dismissLoginWebView() {
        if (loginOverlay != null) {
            contentFrame.removeView(loginOverlay);
            loginOverlay = null;
        }
        if (loginWebView != null) {
            try {
                loginWebView.stopLoading();
                loginWebView.destroy();
            } catch (Throwable ignored) {
            }
            loginWebView = null;
        }
    }

    @Override
    public void onBackPressed() {
        handleBack();
    }

    /**
     * Single back handler (system Back gesture via OnBackInvokedCallback, legacy onBackPressed, and the ← button):
     * login page → overlays (media, post) → subreddit navigation → leave r/all.
     */
    private void handleBack() {
        if (loginWebView != null) {
            if (loginWebView.canGoBack()) {
                loginWebView.goBack();
            } else {
                dismissLoginWebView();
            }
            return;
        }
        if (!overlays.isEmpty()) {
            popOverlay();
            return;
        }
        if (!navStack.isEmpty()) {
            restoreSnapshot(navStack.pop());
            return;
        }
        exitRAll();
    }

    /** Returns true (and consumes the navigation) when the WebView hits the OAuth redirect URI. */
    private boolean interceptRedirect(String url) {
        if (!RAllOAuth.isRedirect(url, redirectUri())) return false;
        if (redirectHandled) return true;
        redirectHandled = true;
        mainHandler.post(() -> {
            dismissLoginWebView();
            handleRedirect(RAllOAuth.parseRedirectParams(url));
        });
        return true;
    }

    private void handleRedirect(Map<String, String> params) {
        String error = params.get("error");
        if (!TextUtils.isEmpty(error)) {
            statusView.setText("Reddit sign-in cancelled/failed: " + error);
            statusView.setVisibility(View.VISIBLE);
            setupPanel.setVisibility(View.VISIBLE);
            return;
        }
        String code = params.get("code");
        String state = params.get("state");
        String expectedState = getPrefs().getString(KEY_OAUTH_STATE, null);
        if (TextUtils.isEmpty(code)) {
            statusView.setText("Reddit sign-in returned no authorization code.");
            statusView.setVisibility(View.VISIBLE);
            return;
        }
        if (TextUtils.isEmpty(expectedState) || !expectedState.equals(state)) {
            statusView.setText("Sign-in state mismatch. Please try again.");
            statusView.setVisibility(View.VISIBLE);
            return;
        }
        getPrefs().edit().remove(KEY_OAUTH_STATE).apply();

        final String clientId = clientId();
        final String redirectUri = redirectUri();
        statusView.setText("Completing Reddit sign-in...");
        statusView.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                JSONObject tokenJson = postTokenRequest(clientId,
                    RAllOAuth.buildCodeExchangeBody(code, redirectUri));
                String intended = getPrefs().getString(KEY_PENDING_ACCOUNT, account);
                String signedInAs = fetchUsername(tokenJson.optString("access_token", ""));
                String owner = TextUtils.isEmpty(signedInAs) ? intended : signedInAs;
                saveTokenResponse(owner, clientId, tokenJson);
                getPrefs().edit().remove(KEY_PENDING_ACCOUNT).apply();
                mainHandler.post(() -> {
                    setupPanel.setVisibility(View.GONE);
                    if (!owner.equalsIgnoreCase(account)) {
                        Toast.makeText(this, "Signed in as u/" + owner + ", but Reddit is using u/" + account
                            + ". Saved for u/" + owner + " — sign in again with u/" + account + ".",
                            Toast.LENGTH_LONG).show();
                    } else {
                        Toast.makeText(this, "r/all signed in as u/" + owner, Toast.LENGTH_SHORT).show();
                    }
                    updateAccountUi();
                    loadPage(true);
                });
            } catch (Throwable t) {
                CrashLogHelper.logException("RAllActivity", t);
                mainHandler.post(() -> {
                    statusView.setText("Reddit sign-in failed: " + t.getMessage());
                    statusView.setVisibility(View.VISIBLE);
                    setupPanel.setVisibility(View.VISIBLE);
                });
            }
        });
    }

    private String getValidAccessToken(String acct) throws Exception {
        SharedPreferences prefs = getPrefs();
        String access = prefs.getString(acctKey(KEY_ACCESS_TOKEN, acct), null);
        String refresh = prefs.getString(acctKey(KEY_REFRESH_TOKEN, acct), null);
        long expiresAt = prefs.getLong(acctKey(KEY_EXPIRES_AT, acct), 0L);
        // Refresh with the client that issued the token (legacy tokens: the saved client ID).
        String tokenClientId = RAllOAuth.orDefault(prefs.getString(acctKey(KEY_TOKEN_CLIENT_ID, acct), ""), clientId());

        if (!TextUtils.isEmpty(access) && System.currentTimeMillis() < expiresAt - 60_000L) {
            return access;
        }
        if (ANON.equals(acct)) {
            // Userless "installed client" token: not tied to any Reddit account (Incognito-safe).
            JSONObject tokenJson = postTokenRequest(clientId(),
                RAllOAuth.buildInstalledClientBody(anonymousDeviceId()));
            saveTokenResponse(ANON, clientId(), tokenJson);
            return tokenJson.optString("access_token", "");
        }
        if (TextUtils.isEmpty(refresh)) {
            clearTokens(acct);
            throw new IllegalStateException("r/all sign-in for u/" + acct + " expired");
        }
        JSONObject tokenJson;
        try {
            tokenJson = postTokenRequest(tokenClientId, RAllOAuth.buildRefreshBody(refresh));
        } catch (IllegalStateException e) {
            String msg = String.valueOf(e.getMessage());
            if (msg.startsWith("HTTP 400") || msg.startsWith("HTTP 401") || msg.contains("invalid_grant")) {
                clearTokens(acct); // Revoked: fall back to anonymous until the user signs in again.
            }
            throw e;
        }
        saveTokenResponse(acct, tokenClientId, tokenJson);
        return tokenJson.optString("access_token", "");
    }

    /** Returns the username a token belongs to (needs the identity scope), or null. */
    private String fetchUsername(String accessToken) {
        try {
            JSONObject me = new JSONObject(fetchAuthorizedJson("https://oauth.reddit.com/api/v1/me",
                accessToken, userAgent()));
            String name = me.optString("name", "");
            return name.isEmpty() ? null : name;
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllActivity", t);
            return null;
        }
    }

    private JSONObject postTokenRequest(String clientId, String formBody) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(RAllOAuth.ACCESS_TOKEN_URL);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            String basic = Base64.encodeToString(
                (clientId + ":").getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP
            );
            conn.setRequestProperty("Authorization", "Basic " + basic);
            conn.setRequestProperty("User-Agent", userAgent());
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            byte[] bytes = formBody.getBytes(StandardCharsets.UTF_8);
            try (OutputStream os = conn.getOutputStream()) {
                os.write(bytes);
            }
            int code = conn.getResponseCode();
            String resp = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("HTTP " + code + ": " + resp);
            }
            JSONObject json = new JSONObject(resp);
            if (json.has("error")) {
                throw new IllegalStateException("token error: " + json.optString("error"));
            }
            return json;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void saveTokenResponse(String acct, String clientId, JSONObject json) {
        String access = json.optString("access_token", "");
        String refresh = json.optString("refresh_token", "");
        long expiresIn = json.optLong("expires_in", 3600L);
        SharedPreferences.Editor ed = getPrefs().edit()
            .putString(acctKey(KEY_ACCESS_TOKEN, acct), access)
            .putString(acctKey(KEY_TOKEN_CLIENT_ID, acct), clientId)
            .putLong(acctKey(KEY_EXPIRES_AT, acct), System.currentTimeMillis() + expiresIn * 1000L);
        if (!refresh.isEmpty()) {
            ed.putString(acctKey(KEY_REFRESH_TOKEN, acct), refresh);
        }
        ed.commit();
    }

    // endregion

    // region Feed loading

    private void loadPage(boolean reset) {
        if (loading && !reset) return;
        loading = true;
        loadFailed = false;
        final int generation = ++loadGeneration;
        if (reset) {
            afterToken = null;
            statusView.setVisibility(View.GONE);
            if (posts.isEmpty()) {
                statusView.setText("Loading r/all…");
                statusView.setVisibility(View.VISIBLE);
            }
        }
        footerView.setText("Loading…");
        if (reset) progressBar.setVisibility(View.VISIBLE);

        final String feedAcct = feedAccount();
        final String path = currentPath;
        final String s = sort;
        final String t = time;
        final String after = reset ? null : afterToken;

        executor.execute(() -> {
            try {
                String token = getValidAccessToken(feedAcct);
                String url = RAllFormat.buildListingUrl("https://oauth.reddit.com", path, s, t, after);
                String json = fetchAuthorizedJson(url, token, userAgent());
                PageResult result = parseListingJson(json);
                mainHandler.post(() -> {
                    if (generation != loadGeneration) return;
                    loading = false;
                    progressBar.setVisibility(View.INVISIBLE);
                    if (reset) {
                        posts.clear();
                        revealed.clear();
                    }
                    posts.addAll(result.items);
                    afterToken = result.after;
                    adapter.notifyDataSetChanged();
                    statusView.setVisibility(posts.isEmpty() ? View.VISIBLE : View.GONE);
                    if (posts.isEmpty()) statusView.setText("No posts returned.");
                    footerView.setText(afterToken != null ? "Loading…" : "You've reached the end");
                    if (reset) {
                        listView.setSelection(0);
                        saveToCache();
                    }
                    if (reset && userRefresh) {
                        userRefresh = false;
                        Toast.makeText(RAllActivity.this, "r/all refreshed", Toast.LENGTH_SHORT).show();
                    }
                });
            } catch (Throwable e) {
                CrashLogHelper.logException("RAllActivity", e);
                mainHandler.post(() -> {
                    if (generation != loadGeneration) return;
                    loading = false;
                    progressBar.setVisibility(View.INVISIBLE);
                    if (reset && userRefresh) {
                        userRefresh = false;
                        Toast.makeText(RAllActivity.this, "Refresh failed: " + e.getMessage(), Toast.LENGTH_SHORT).show();
                    }
                    if (!ANON.equals(feedAcct) && !hasUserToken(feedAcct)) {
                        // The account's r/all sign-in was revoked/expired: show anonymous r/all instead.
                        updateAccountUi();
                        loadPage(reset);
                        return;
                    }
                    loadFailed = true;
                    if (posts.isEmpty()) {
                        statusView.setText("Failed to load r/all: " + e.getMessage());
                        statusView.setVisibility(View.VISIBLE);
                    }
                    footerView.setText("Couldn't load posts. Tap to retry.");
                });
            }
        });
    }

    private int loadGeneration = 0;

    private void openPost(PostItem item) {
        if (item == null || TextUtils.isEmpty(item.permalink)) return;
        if (RAllFeedHelper.isOpenPostsInsideEnabled()) {
            showPostView(item);
            return;
        }
        openPostInReddit(item);
    }

    private void openPostInReddit(PostItem item) {
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(absolutePermalink(item)));
            intent.setPackage(getPackageName());
            saveToCache();
            RAllFeedHelper.markOpeningFromRAll();
            startActivity(intent);
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllActivity", t);
            Toast.makeText(this, "Could not open post", Toast.LENGTH_SHORT).show();
        }
    }

    private void openSubreddit(PostItem item) {
        if (RAllFeedHelper.isOpenPostsInsideEnabled()) {
            while (!overlays.isEmpty()) popOverlay();
            navigateTo("/r/" + item.subreddit);
            return;
        }
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW,
                Uri.parse("https://www.reddit.com/r/" + item.subreddit + "/"));
            intent.setPackage(getPackageName());
            saveToCache();
            RAllFeedHelper.markOpeningFromRAll();
            startActivity(intent);
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllActivity", t);
        }
    }

    private void sharePost(PostItem item) {
        try {
            Intent send = new Intent(Intent.ACTION_SEND);
            send.setType("text/plain");
            send.putExtra(Intent.EXTRA_SUBJECT, item.title);
            send.putExtra(Intent.EXTRA_TEXT, absolutePermalink(item));
            startActivity(Intent.createChooser(send, "Share post"));
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllActivity", t);
        }
    }

    private static String absolutePermalink(PostItem item) {
        return item.permalink.startsWith("http") ? item.permalink : "https://www.reddit.com" + item.permalink;
    }

    public static String buildFeedUrl(String baseUrl, String sort, String after) {
        return RAllFormat.buildFeedUrl(baseUrl, sort, null, after);
    }

    public static PageResult parseListingJson(String jsonText) throws Exception {
        JSONObject root = new JSONObject(jsonText);
        JSONObject data = root.optJSONObject("data");
        List<PostItem> items = new ArrayList<>();
        String after = null;
        if (data != null) {
            if (!data.isNull("after")) after = data.optString("after", null);
            JSONArray children = data.optJSONArray("children");
            if (children != null) {
                for (int i = 0; i < children.length(); i++) {
                    JSONObject child = children.optJSONObject(i);
                    JSONObject post = child == null ? null : child.optJSONObject("data");
                    if (post == null) continue;
                    items.add(parsePost(post));
                }
            }
        }
        return new PageResult(items, after);
    }

    private static PostItem parsePost(JSONObject post) {
        PostItem p = new PostItem();
        p.id = post.optString("name", post.optString("id", ""));
        p.title = post.optString("title", "");
        p.subreddit = post.optString("subreddit", "");
        p.author = post.optString("author", "");
        p.domain = post.optString("domain", "");
        p.permalink = post.optString("permalink", "");
        p.url = post.optString("url", "");
        p.selftext = post.optString("selftext", "");
        p.flair = post.isNull("link_flair_text") ? "" : post.optString("link_flair_text", "");
        p.createdUtc = (long) post.optDouble("created_utc", 0);
        p.score = post.optInt("score", 0);
        p.numComments = post.optInt("num_comments", 0);
        p.over18 = post.optBoolean("over_18", false);
        p.spoiler = post.optBoolean("spoiler", false);
        p.isSelf = post.optBoolean("is_self", false);
        p.isVideo = post.optBoolean("is_video", false);
        p.isGallery = post.optBoolean("is_gallery", false);

        JSONObject sr = post.optJSONObject("sr_detail");
        if (sr != null) {
            String icon = RAllFormat.cleanUrl(sr.optString("community_icon", ""));
            if (icon == null) icon = RAllFormat.cleanUrl(sr.optString("icon_img", ""));
            p.subredditIcon = icon;
            p.subredditColor = parseColor(sr.optString("primary_color", ""),
                parseColor(sr.optString("key_color", ""), 0));
        }

        JSONObject preview = post.optJSONObject("preview");
        JSONArray images = preview == null ? null : preview.optJSONArray("images");
        JSONObject image = images == null ? null : images.optJSONObject(0);
        if (image != null) {
            JSONObject best = image.optJSONObject("source");
            JSONArray res = image.optJSONArray("resolutions");
            if (res != null) {
                // Pick the smallest resolution that is at least ~1080px wide (or the largest available).
                JSONObject pick = null;
                for (int i = 0; i < res.length(); i++) {
                    JSONObject r = res.optJSONObject(i);
                    if (r == null) continue;
                    pick = r;
                    if (r.optInt("width", 0) >= 960) break;
                }
                if (pick != null && (best == null || pick.optInt("width", 0) >= 640)) best = pick;
            }
            if (best != null) {
                p.previewUrl = RAllFormat.cleanUrl(best.optString("url", ""));
                p.previewW = best.optInt("width", 0);
                p.previewH = best.optInt("height", 0);
            }
        }
        if (p.previewUrl == null && p.isGallery) {
            JSONObject meta = post.optJSONObject("media_metadata");
            if (meta != null && meta.keys().hasNext()) {
                JSONObject first = meta.optJSONObject(meta.keys().next());
                JSONObject s = first == null ? null : first.optJSONObject("s");
                if (s != null) {
                    p.previewUrl = RAllFormat.cleanUrl(s.optString("u", s.optString("gif", "")));
                    p.previewW = s.optInt("x", 0);
                    p.previewH = s.optInt("y", 0);
                }
            }
        }
        p.thumbnailUrl = RAllFormat.cleanUrl(post.optString("thumbnail", ""));
        p.likes = post.isNull("likes") ? 0 : (post.optBoolean("likes") ? 1 : -1);
        p.archived = post.optBoolean("archived", false);
        p.locked = post.optBoolean("locked", false);
        p.selftextHtml = post.isNull("selftext_html") ? "" : post.optString("selftext_html", "");
        parseMedia(post, p);
        if (p.videoUrl == null && p.videoFallback == null) {
            JSONArray xposts = post.optJSONArray("crosspost_parent_list");
            JSONObject parent = xposts == null ? null : xposts.optJSONObject(0);
            if (parent != null) parseMedia(parent, p);
        }
        return p;
    }

    /** Extracts playable video and gallery URLs. */
    private static void parseMedia(JSONObject post, PostItem p) {
        JSONObject media = post.optJSONObject("secure_media");
        if (media == null) media = post.optJSONObject("media");
        JSONObject rv = media == null ? null : media.optJSONObject("reddit_video");
        JSONObject preview = post.optJSONObject("preview");
        if (rv == null && preview != null) rv = preview.optJSONObject("reddit_video_preview");
        if (rv != null) {
            p.videoUrl = RAllFormat.cleanUrl(rv.optString("hls_url", ""));
            p.videoFallback = RAllFormat.cleanUrl(rv.optString("fallback_url", ""));
            p.isGif = rv.optBoolean("is_gif", false);
            p.isVideo = true;
        } else if (preview != null) {
            JSONArray images = preview.optJSONArray("images");
            JSONObject image = images == null ? null : images.optJSONObject(0);
            JSONObject variants = image == null ? null : image.optJSONObject("variants");
            JSONObject mp4 = variants == null ? null : variants.optJSONObject("mp4");
            JSONObject src = mp4 == null ? null : mp4.optJSONObject("source");
            if (src != null) {
                p.videoFallback = RAllFormat.cleanUrl(src.optString("url", ""));
                p.isGif = true;
                p.isVideo = p.videoFallback != null;
            }
        }
        JSONObject meta = post.optJSONObject("media_metadata");
        JSONObject gallery = post.optJSONObject("gallery_data");
        JSONArray items = gallery == null ? null : gallery.optJSONArray("items");
        if (meta != null && items != null) {
            List<String> urls = new ArrayList<>();
            for (int i = 0; i < items.length(); i++) {
                JSONObject it = items.optJSONObject(i);
                JSONObject m = it == null ? null : meta.optJSONObject(it.optString("media_id", ""));
                JSONObject s = m == null ? null : m.optJSONObject("s");
                if (s == null) continue;
                String u = RAllFormat.cleanUrl(s.optString("u", s.optString("gif", "")));
                if (u != null) urls.add(u);
            }
            if (!urls.isEmpty()) {
                p.galleryUrls = urls;
                p.isGallery = true;
            }
        }
    }

    private static int parseColor(String hex, int fallback) {
        try {
            return TextUtils.isEmpty(hex) ? fallback : Color.parseColor(hex);
        } catch (Throwable t) {
            return fallback;
        }
    }

    private static String fetchAuthorizedJson(String urlStr, String bearerToken, String userAgent) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", userAgent);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
            conn.setUseCaches(false);
            conn.setRequestProperty("Cache-Control", "no-cache");
            int code = conn.getResponseCode();
            String body = readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            if (code < 200 || code >= 300) {
                throw new IllegalStateException("oauth HTTP " + code);
            }
            return body;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private static String readStream(InputStream is) throws Exception {
        if (is == null) return "";
        try (BufferedReader reader = new BufferedReader(new InputStreamReader(is, StandardCharsets.UTF_8))) {
            StringBuilder sb = new StringBuilder();
            String line;
            while ((line = reader.readLine()) != null) {
                sb.append(line);
            }
            return sb.toString();
        }
    }

    // endregion

    // region Images

    private void loadImage(ImageView view, String url, int targetWidth) {
        view.setTag(url);
        if (url == null) {
            view.setImageDrawable(null);
            return;
        }
        Bitmap cached = imageCache.get(url);
        if (cached != null) {
            view.setImageBitmap(cached);
            return;
        }
        view.setImageDrawable(null);
        imageExecutor.execute(() -> {
            Bitmap bmp = downloadBitmap(url, targetWidth);
            if (bmp == null) return;
            imageCache.put(url, bmp);
            mainHandler.post(() -> {
                if (url.equals(view.getTag())) view.setImageBitmap(bmp);
            });
        });
    }

    private static Bitmap downloadBitmap(String url, int targetWidth) {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(url).openConnection();
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(15000);
            conn.setRequestProperty("User-Agent", RAllOAuth.WEBVIEW_USER_AGENT);
            if (conn.getResponseCode() != 200) return null;
            ByteArrayOutputStream out = new ByteArrayOutputStream();
            try (InputStream in = conn.getInputStream()) {
                byte[] buf = new byte[16384];
                int n;
                while ((n = in.read(buf)) > 0) out.write(buf, 0, n);
            }
            byte[] bytes = out.toByteArray();
            BitmapFactory.Options bounds = new BitmapFactory.Options();
            bounds.inJustDecodeBounds = true;
            BitmapFactory.decodeByteArray(bytes, 0, bytes.length, bounds);
            int sample = 1;
            while (targetWidth > 0 && bounds.outWidth / (sample * 2) >= targetWidth) sample *= 2;
            BitmapFactory.Options opts = new BitmapFactory.Options();
            opts.inSampleSize = sample;
            return BitmapFactory.decodeByteArray(bytes, 0, bytes.length, opts);
        } catch (Throwable t) {
            return null;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // endregion

    // region Post rows

    private GradientDrawable pill(int color) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(20));
        return d;
    }

    private GradientDrawable rounded(int color, int radiusDp) {
        GradientDrawable d = new GradientDrawable();
        d.setColor(color);
        d.setCornerRadius(dp(radiusDp));
        return d;
    }

    private TextView makePill(String text) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(C_TEXT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        t.setPadding(dp(12), 0, dp(12), 0);
        t.setBackground(pill(C_PILL));
        return t;
    }

    private TextView makeTag(String text, int color) {
        TextView t = new TextView(this);
        t.setText(text);
        t.setTextColor(Color.WHITE);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 10);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setPadding(dp(6), dp(1), dp(6), dp(1));
        t.setBackground(rounded(color, 4));
        return t;
    }

    private static final class RowHolder {
        ImageView subIcon;
        TextView subLetter;
        TextView header;
        LinearLayout tags;
        TextView title;
        TextView flair;
        TextView body;
        FrameLayout media;
        ImageView mediaImage;
        TextView mediaOverlay;
        TextView mediaLabel;
        ImageView thumb;
        TextView score;
        TextView up;
        TextView down;
        TextView comments;
        TextView share;
    }

    private View buildRow() {
        RowHolder h = new RowHolder();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.VERTICAL);
        row.setPadding(dp(16), dp(12), dp(16), dp(10));
        row.setBackgroundColor(C_BG);

        // Header: icon · r/sub · 5h   [NSFW]
        LinearLayout header = new LinearLayout(this);
        header.setOrientation(LinearLayout.HORIZONTAL);
        header.setGravity(Gravity.CENTER_VERTICAL);

        FrameLayout iconFrame = new FrameLayout(this);
        h.subLetter = new TextView(this);
        h.subLetter.setGravity(Gravity.CENTER);
        h.subLetter.setTextColor(Color.WHITE);
        h.subLetter.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        h.subLetter.setTypeface(Typeface.DEFAULT_BOLD);
        iconFrame.addView(h.subLetter, new FrameLayout.LayoutParams(dp(24), dp(24)));
        h.subIcon = new ImageView(this);
        h.subIcon.setScaleType(ImageView.ScaleType.CENTER_CROP);
        GradientDrawable oval = new GradientDrawable();
        oval.setShape(GradientDrawable.OVAL);
        oval.setColor(Color.TRANSPARENT);
        h.subIcon.setBackground(oval);
        h.subIcon.setClipToOutline(true);
        iconFrame.addView(h.subIcon, new FrameLayout.LayoutParams(dp(24), dp(24)));
        header.addView(iconFrame, new LinearLayout.LayoutParams(dp(24), dp(24)));

        h.header = new TextView(this);
        h.header.setTextColor(C_TEXT_2);
        h.header.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        h.header.setSingleLine(true);
        h.header.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams hLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        hLp.leftMargin = dp(8);
        header.addView(h.header, hLp);

        h.tags = new LinearLayout(this);
        h.tags.setOrientation(LinearLayout.HORIZONTAL);
        header.addView(h.tags);
        row.addView(header);

        // Title + optional compact thumbnail
        LinearLayout titleRow = new LinearLayout(this);
        titleRow.setOrientation(LinearLayout.HORIZONTAL);
        LinearLayout textCol = new LinearLayout(this);
        textCol.setOrientation(LinearLayout.VERTICAL);

        h.title = new TextView(this);
        h.title.setTextColor(C_TEXT);
        h.title.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        h.title.setTypeface(Typeface.create("sans-serif-medium", Typeface.NORMAL));
        h.title.setLineSpacing(dp(2), 1f);
        h.title.setMaxLines(4);
        h.title.setEllipsize(TextUtils.TruncateAt.END);
        textCol.addView(h.title);

        h.flair = new TextView(this);
        h.flair.setTextColor(C_TEXT);
        h.flair.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        h.flair.setPadding(dp(8), dp(2), dp(8), dp(2));
        h.flair.setBackground(pill(C_PILL_ACTIVE));
        h.flair.setSingleLine(true);
        h.flair.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams flairLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        flairLp.topMargin = dp(6);
        textCol.addView(h.flair, flairLp);

        h.body = new TextView(this);
        h.body.setTextColor(C_TEXT_2);
        h.body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        h.body.setMaxLines(3);
        h.body.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(6);
        textCol.addView(h.body, bodyLp);

        LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        colLp.topMargin = dp(8);
        titleRow.addView(textCol, colLp);

        h.thumb = new ImageView(this);
        h.thumb.setScaleType(ImageView.ScaleType.CENTER_CROP);
        h.thumb.setBackground(rounded(C_MEDIA_BG, 8));
        h.thumb.setClipToOutline(true);
        LinearLayout.LayoutParams thumbLp = new LinearLayout.LayoutParams(dp(72), dp(72));
        thumbLp.leftMargin = dp(12);
        thumbLp.topMargin = dp(8);
        titleRow.addView(h.thumb, thumbLp);
        row.addView(titleRow);

        // Large media (card view)
        h.media = new FrameLayout(this);
        h.media.setBackground(rounded(C_MEDIA_BG, 16));
        h.media.setClipToOutline(true);
        h.mediaImage = new ImageView(this);
        h.mediaImage.setScaleType(ImageView.ScaleType.CENTER_CROP);
        h.media.addView(h.mediaImage, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        h.mediaOverlay = new TextView(this);
        h.mediaOverlay.setGravity(Gravity.CENTER);
        h.mediaOverlay.setTextColor(Color.WHITE);
        h.mediaOverlay.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        h.mediaOverlay.setTypeface(Typeface.DEFAULT_BOLD);
        h.media.addView(h.mediaOverlay, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        h.mediaLabel = new TextView(this);
        h.mediaLabel.setTextColor(Color.WHITE);
        h.mediaLabel.setTextSize(TypedValue.COMPLEX_UNIT_SP, 11);
        h.mediaLabel.setTypeface(Typeface.DEFAULT_BOLD);
        h.mediaLabel.setPadding(dp(8), dp(3), dp(8), dp(3));
        h.mediaLabel.setBackground(rounded(Color.parseColor("#B3000000"), 12));
        FrameLayout.LayoutParams labelLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.BOTTOM | Gravity.START);
        labelLp.setMargins(dp(10), dp(10), dp(10), dp(10));
        h.media.addView(h.mediaLabel, labelLp);
        LinearLayout.LayoutParams mediaLp = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(200));
        mediaLp.topMargin = dp(10);
        row.addView(h.media, mediaLp);

        // Action pills
        LinearLayout actions = new LinearLayout(this);
        actions.setOrientation(LinearLayout.HORIZONTAL);
        actions.setGravity(Gravity.CENTER_VERTICAL);
        LinearLayout votePill = new LinearLayout(this);
        votePill.setOrientation(LinearLayout.HORIZONTAL);
        votePill.setGravity(Gravity.CENTER_VERTICAL);
        votePill.setBackground(pill(C_PILL));
        h.up = makeVoteArrow("⇧");
        h.score = new TextView(this);
        h.score.setTextColor(C_TEXT);
        h.score.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        h.score.setTypeface(Typeface.DEFAULT_BOLD);
        h.score.setGravity(Gravity.CENTER);
        h.down = makeVoteArrow("⇩");
        votePill.addView(h.up, new LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.MATCH_PARENT));
        votePill.addView(h.score, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.MATCH_PARENT));
        votePill.addView(h.down, new LinearLayout.LayoutParams(dp(34), ViewGroup.LayoutParams.MATCH_PARENT));
        h.comments = makePill("");
        h.share = makePill("↗  Share");
        LinearLayout.LayoutParams p1 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        actions.addView(votePill, p1);
        LinearLayout.LayoutParams p2 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        p2.leftMargin = dp(8);
        actions.addView(h.comments, p2);
        LinearLayout.LayoutParams p3 = new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32));
        p3.leftMargin = dp(8);
        actions.addView(h.share, p3);
        LinearLayout.LayoutParams actLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        actLp.topMargin = dp(10);
        row.addView(actions, actLp);

        row.setTag(h);
        return row;
    }

    private void bindRow(View row, PostItem item) {
        bindRow(row, item, false);
    }

    private void bindRow(View row, PostItem item, boolean detail) {
        RowHolder h = (RowHolder) row.getTag();
        boolean compact = compactView && !detail;
        long now = System.currentTimeMillis() / 1000L;

        // Subreddit icon (falls back to a coloured letter avatar).
        String letter = item.subreddit.isEmpty() ? "r" : item.subreddit.substring(0, 1).toUpperCase();
        h.subLetter.setText(letter);
        GradientDrawable letterBg = new GradientDrawable();
        letterBg.setShape(GradientDrawable.OVAL);
        letterBg.setColor(item.subredditColor != 0 ? item.subredditColor : avatarColor(item.subreddit));
        h.subLetter.setBackground(letterBg);
        loadImage(h.subIcon, item.subredditIcon, dp(24));

        h.header.setText("r/" + item.subreddit + " • " + RAllFormat.timeAgo(item.createdUtc, now)
            + (detail && !TextUtils.isEmpty(item.author) ? " • u/" + item.author : ""));
        h.header.setOnClickListener(v -> openSubreddit(item));
        h.tags.removeAllViews();
        if (item.over18) addTag(h, "NSFW", C_NSFW);
        if (item.spoiler) addTag(h, "SPOILER", Color.parseColor("#3C4A52"));

        h.title.setText(item.title);
        h.title.setMaxLines(detail ? Integer.MAX_VALUE : 4);
        h.flair.setVisibility(TextUtils.isEmpty(item.flair) ? View.GONE : View.VISIBLE);
        h.flair.setText(item.flair);

        boolean obscured = (item.over18 || item.spoiler) && !revealed.contains(item.id);
        boolean hasPreview = item.previewUrl != null && item.previewW > 0 && item.previewH > 0;
        boolean showBody = !compact && item.isSelf && !TextUtils.isEmpty(item.selftext);
        h.body.setVisibility(showBody ? View.VISIBLE : View.GONE);
        if (showBody && detail) {
            h.body.setMaxLines(Integer.MAX_VALUE);
            h.body.setTextColor(C_TEXT);
            h.body.setText(renderHtml(item.selftextHtml, item.selftext));
            h.body.setMovementMethod(LinkMovementMethod.getInstance());
        } else if (showBody) {
            h.body.setMaxLines(3);
            h.body.setTextColor(C_TEXT_2);
            h.body.setMovementMethod(null);
            h.body.setText(item.selftext.trim());
        }

        if (compact || (!hasPreview && !item.isSelf)) {
            // Compact row: small thumbnail on the right.
            h.media.setVisibility(View.GONE);
            String thumbUrl = hasPreview ? item.previewUrl : item.thumbnailUrl;
            boolean showThumb = thumbUrl != null && !item.isSelf;
            h.thumb.setVisibility(showThumb ? View.VISIBLE : View.GONE);
            if (showThumb) {
                if (obscured) {
                    h.thumb.setTag(null);
                    h.thumb.setImageDrawable(new ColorDrawable(C_PILL_ACTIVE));
                } else {
                    loadImage(h.thumb, thumbUrl, dp(72) * 2);
                }
                h.thumb.setOnClickListener(v -> openMedia(item));
            }
        } else if (hasPreview) {
            h.thumb.setVisibility(View.GONE);
            h.media.setVisibility(View.VISIBLE);
            int width = screenWidth - dp(32);
            int height = (int) Math.min(width * 1.25f, Math.max(width * 0.5f, width * (item.previewH / (float) item.previewW)));
            ViewGroup.LayoutParams lp = h.media.getLayoutParams();
            lp.height = height;
            h.media.setLayoutParams(lp);
            if (obscured) {
                h.mediaImage.setTag(null);
                h.mediaImage.setImageDrawable(null);
                h.mediaOverlay.setVisibility(View.VISIBLE);
                h.mediaOverlay.setText(item.over18 ? "NSFW\nTap to view" : "Spoiler\nTap to view");
                h.mediaOverlay.setBackgroundColor(Color.parseColor("#2A3236"));
                h.media.setOnClickListener(v -> {
                    revealed.add(item.id);
                    adapter.notifyDataSetChanged();
                });
            } else {
                h.mediaOverlay.setVisibility(View.GONE);
                h.media.setOnClickListener(v -> {
                    if (detail || item.isVideo || item.isGallery || isImagePost(item)) openMedia(item);
                    else openPost(item);
                });
                loadImage(h.mediaImage, item.previewUrl, width);
            }
            String label = item.isVideo ? (item.isGif ? "▶  GIF" : "▶  Video")
                : item.isGallery ? "▦  Gallery " + (item.galleryUrls == null ? "" : item.galleryUrls.size())
                : (item.domain.startsWith("i.") || item.domain.startsWith("self.")) ? null : item.domain;
            h.mediaLabel.setVisibility(label == null ? View.GONE : View.VISIBLE);
            h.mediaLabel.setText(label);
        } else {
            h.thumb.setVisibility(View.GONE);
            h.media.setVisibility(View.GONE);
        }

        bindVotes(h, item);
        h.comments.setText("💬  " + RAllFormat.formatCount(item.numComments));
        h.comments.setOnClickListener(v -> openPost(item));
        h.share.setOnClickListener(v -> sharePost(item));
    }

    private void addTag(RowHolder h, String text, int color) {
        TextView tag = makeTag(text, color);
        LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        lp.leftMargin = dp(6);
        h.tags.addView(tag, lp);
    }

    private static int avatarColor(String name) {
        int[] palette = {
            Color.parseColor("#FF4500"), Color.parseColor("#0079D3"), Color.parseColor("#46D160"),
            Color.parseColor("#FFB000"), Color.parseColor("#7193FF"), Color.parseColor("#FF66AC"),
            Color.parseColor("#00A6A5"), Color.parseColor("#9147FF"),
        };
        return palette[Math.abs(name.hashCode() % palette.length)];
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }

    // region In-r/all navigation & forward pill

    private static final class Snapshot {
        String path;
        String sort;
        String time;
        String after;
        List<PostItem> posts;
        int first;
        int top;
    }

    private Snapshot snapshot() {
        Snapshot sn = new Snapshot();
        sn.path = currentPath;
        sn.sort = sort;
        sn.time = time;
        sn.after = afterToken;
        sn.posts = new ArrayList<>(posts);
        sn.first = listView.getFirstVisiblePosition();
        View top = listView.getChildAt(0);
        sn.top = top == null ? 0 : top.getTop() - listView.getPaddingTop();
        return sn;
    }

    private void restoreSnapshot(Snapshot sn) {
        loadGeneration++; // drop any in-flight load for the feed we're leaving
        loading = false;
        loadFailed = false;
        progressBar.setVisibility(View.INVISIBLE);
        currentPath = sn.path;
        sort = sn.sort;
        time = sn.time;
        posts.clear();
        posts.addAll(sn.posts);
        afterToken = sn.after;
        adapter.notifyDataSetChanged();
        updateTitle();
        updateSortLabel();
        statusView.setVisibility(posts.isEmpty() ? View.VISIBLE : View.GONE);
        footerView.setText(afterToken != null ? "Loading…" : "You've reached the end");
        final int first = sn.first;
        final int top = sn.top;
        listView.post(() -> listView.setSelectionFromTop(first, top));
        if (posts.isEmpty()) loadPage(true);
    }

    /** Opens a subreddit (or other listing) inside r/all; Back returns to the previous feed and position. */
    private void navigateTo(String path) {
        if (path.equalsIgnoreCase(currentPath)) return;
        navStack.push(snapshot());
        hideForwardPill();
        currentPath = path;
        posts.clear();
        afterToken = null;
        adapter.notifyDataSetChanged();
        updateTitle();
        listView.setSelection(0);
        loadPage(true);
    }

    private void updateTitle() {
        if (titleView != null) titleView.setText(RAllFormat.pathTitle(currentPath));
    }

    private void scrollToTopRememberingPosition() {
        if (listView == null) return;
        rememberPositionForForward();
        listView.setSelection(0);
    }

    /** Saves the current feed position so the forward pill can bring the user back to it. */
    private void rememberPositionForForward() {
        if (posts.isEmpty() || listView.getFirstVisiblePosition() < 1) return;
        forwardSnapshot = snapshot();
        showForwardPill();
    }

    private void buildForwardPill() {
        LinearLayout pillView = new LinearLayout(this);
        pillView.setOrientation(LinearLayout.HORIZONTAL);
        pillView.setGravity(Gravity.CENTER_VERTICAL);
        pillView.setPadding(dp(16), dp(4), dp(4), dp(4));
        pillView.setBackground(pill(C_ACCENT));
        pillView.setElevation(dp(8));
        TextView label = new TextView(this);
        label.setText("↓  Back to where you were");
        label.setTextColor(Color.WHITE);
        label.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        label.setTypeface(Typeface.DEFAULT_BOLD);
        pillView.addView(label);
        TextView close = new TextView(this);
        close.setText("✕");
        close.setTextColor(Color.WHITE);
        close.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        close.setGravity(Gravity.CENTER);
        LinearLayout.LayoutParams closeLp = new LinearLayout.LayoutParams(dp(36), dp(36));
        closeLp.leftMargin = dp(4);
        pillView.addView(close, closeLp);
        View.OnClickListener go = v -> {
            Snapshot sn = forwardSnapshot;
            hideForwardPill();
            if (sn != null) restoreSnapshot(sn);
        };
        pillView.setOnClickListener(go);
        label.setOnClickListener(go);
        close.setOnClickListener(v -> hideForwardPill());
        FrameLayout.LayoutParams lp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT,
            Gravity.BOTTOM | Gravity.CENTER_HORIZONTAL);
        lp.bottomMargin = dp(24);
        pillView.setVisibility(View.GONE);
        contentFrame.addView(pillView, lp);
        forwardPill = pillView;
    }

    private void showForwardPill() {
        if (forwardPill == null) return;
        forwardPill.setVisibility(View.VISIBLE);
        forwardPill.bringToFront();
    }

    private void hideForwardPill() {
        forwardSnapshot = null;
        if (forwardPill != null) forwardPill.setVisibility(View.GONE);
    }

    // endregion

    // region Voting

    private TextView makeVoteArrow(String glyph) {
        TextView t = new TextView(this);
        t.setText(glyph);
        t.setTextColor(C_TEXT_2);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setGravity(Gravity.CENTER);
        return t;
    }

    private static final int C_UPVOTE = Color.parseColor("#FF4500");
    private static final int C_DOWNVOTE = Color.parseColor("#7193FF");

    private void bindVotes(RowHolder h, PostItem item) {
        h.score.setText(RAllFormat.formatCount(item.score));
        h.score.setTextColor(item.likes > 0 ? C_UPVOTE : item.likes < 0 ? C_DOWNVOTE : C_TEXT);
        h.up.setTextColor(item.likes > 0 ? C_UPVOTE : C_TEXT_2);
        h.down.setTextColor(item.likes < 0 ? C_DOWNVOTE : C_TEXT_2);
        h.up.setOnClickListener(v -> votePost(item, item.likes == 1 ? 0 : 1));
        h.down.setOnClickListener(v -> votePost(item, item.likes == -1 ? 0 : -1));
    }

    private boolean canVote(boolean archived) {
        if (!hasUserToken(account)) {
            Toast.makeText(this, ANON.equals(account)
                ? "Voting needs an account — you're browsing anonymously"
                : "Sign in as u/" + account + " (banner at the top) to vote", Toast.LENGTH_LONG).show();
            return false;
        }
        if (archived) {
            Toast.makeText(this, "This is archived — voting is closed", Toast.LENGTH_SHORT).show();
            return false;
        }
        return true;
    }

    private void votePost(PostItem item, int dir) {
        if (!canVote(item.archived)) return;
        final int oldLikes = item.likes;
        item.score += dir - oldLikes;
        item.likes = dir;
        notifyVoteChanged();
        sendVote(item.id, dir, error -> {
            item.score -= dir - oldLikes;
            item.likes = oldLikes;
            notifyVoteChanged();
            showVoteError(error);
        });
    }

    private void voteComment(RAllComments.CommentItem c, int dir, Runnable changed) {
        if (!canVote(c.archived)) return;
        final int oldLikes = c.likes;
        c.score += dir - oldLikes;
        c.likes = dir;
        changed.run();
        sendVote(c.id, dir, error -> {
            c.score -= dir - oldLikes;
            c.likes = oldLikes;
            changed.run();
            showVoteError(error);
        });
    }

    private void notifyVoteChanged() {
        adapter.notifyDataSetChanged();
        if (postHeaderRefresher != null) postHeaderRefresher.run();
    }

    private void showVoteError(String error) {
        if (error != null && error.startsWith("HTTP 403")) {
            Toast.makeText(this, "Voting needs a fresh sign-in — signing in again for u/" + account,
                Toast.LENGTH_LONG).show();
            startOAuthLogin();
        } else {
            Toast.makeText(this, "Vote failed: " + error, Toast.LENGTH_SHORT).show();
        }
    }

    private interface ErrorCallback {
        void onError(String error);
    }

    /** POST /api/vote with dir 1, 0 or -1; reports failures on the main thread. */
    private void sendVote(String fullname, int dir, ErrorCallback onError) {
        final String acct = account;
        executor.execute(() -> {
            String error = null;
            try {
                String token = getValidAccessToken(acct);
                String body = "id=" + RAllOAuth.encode(fullname) + "&dir=" + dir + "&rank=2";
                int code = postAuthorized("https://oauth.reddit.com/api/vote", body, token);
                if (code < 200 || code >= 300) error = "HTTP " + code;
            } catch (Throwable t) {
                CrashLogHelper.logException("RAllActivity", t);
                error = String.valueOf(t.getMessage());
            }
            final String e = error;
            if (e != null) mainHandler.post(() -> onError.onError(e));
        });
    }

    private int postAuthorized(String urlStr, String formBody, String token) throws Exception {
        HttpURLConnection conn = null;
        try {
            conn = (HttpURLConnection) new URL(urlStr).openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setUseCaches(false);
            conn.setRequestProperty("Authorization", "Bearer " + token);
            conn.setRequestProperty("User-Agent", userAgent());
            conn.setRequestProperty("Content-Type", "application/x-www-form-urlencoded");
            try (OutputStream os = conn.getOutputStream()) {
                os.write(formBody.getBytes(StandardCharsets.UTF_8));
            }
            int code = conn.getResponseCode();
            readStream(code >= 200 && code < 300 ? conn.getInputStream() : conn.getErrorStream());
            return code;
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    // endregion

    // region Overlays: media viewer & video player

    private void pushOverlay(View v) {
        v.setClickable(true);
        contentFrame.addView(v, new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.MATCH_PARENT));
        overlays.add(v);
        if (forwardPill != null) forwardPill.setVisibility(View.GONE);
    }

    private void popOverlay() {
        if (overlays.isEmpty()) return;
        View v = overlays.remove(overlays.size() - 1);
        if (activeVideo != null && isDescendant(v, activeVideo)) {
            try {
                activeVideo.stopPlayback();
            } catch (Throwable ignored) {
            }
            activeVideo = null;
        }
        if (v == postOverlay) {
            postOverlay = null;
            postHeaderRefresher = null;
            adapter.notifyDataSetChanged();
        }
        contentFrame.removeView(v);
        if (overlays.isEmpty() && forwardSnapshot != null) showForwardPill();
    }

    private static boolean isDescendant(View root, View target) {
        for (View v = target; v != null; v = v.getParent() instanceof View ? (View) v.getParent() : null) {
            if (v == root) return true;
        }
        return false;
    }

    private LinearLayout overlayBar(String titleText, LinearLayout parent) {
        LinearLayout bar = new LinearLayout(this);
        bar.setOrientation(LinearLayout.HORIZONTAL);
        bar.setGravity(Gravity.CENTER_VERTICAL);
        bar.setPadding(dp(4), 0, dp(4), 0);
        TextView close = makeIconButton("←");
        close.setOnClickListener(v -> popOverlay());
        bar.addView(close);
        TextView t = new TextView(this);
        t.setText(titleText);
        t.setTextColor(C_TEXT);
        t.setTextSize(TypedValue.COMPLEX_UNIT_SP, 16);
        t.setTypeface(Typeface.DEFAULT_BOLD);
        t.setSingleLine(true);
        t.setEllipsize(TextUtils.TruncateAt.END);
        LinearLayout.LayoutParams tLp = new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f);
        tLp.leftMargin = dp(4);
        bar.addView(t, tLp);
        parent.addView(bar, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, dp(56)));
        return bar;
    }

    private boolean isImagePost(PostItem p) {
        if (p.isSelf || p.isVideo || p.isGallery) return false;
        String u = p.url == null ? "" : p.url.toLowerCase(java.util.Locale.US);
        return p.domain.startsWith("i.") || u.matches(".*\\.(jpe?g|png|gif|webp)(\\?.*)?$");
    }

    /** Opens a post's media inside r/all: video/GIF player, image or gallery viewer, or the external link. */
    private void openMedia(PostItem item) {
        if (item.isVideo && (item.videoUrl != null || item.videoFallback != null)) {
            showVideo(item);
        } else if (item.isGallery && item.galleryUrls != null && !item.galleryUrls.isEmpty()) {
            showImages(item.galleryUrls, item.title);
        } else if (isImagePost(item)) {
            String u = item.url != null && item.url.matches("(?i).*\\.(jpe?g|png|webp)(\\?.*)?$") ? item.url
                : item.previewUrl;
            List<String> one = new ArrayList<>();
            one.add(u);
            showImages(one, item.title);
        } else if (!item.isSelf && !TextUtils.isEmpty(item.url) && !item.url.contains("reddit.com/")) {
            try {
                startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(item.url)));
            } catch (Throwable t) {
                Toast.makeText(this, "No app can open this link", Toast.LENGTH_SHORT).show();
            }
        } else {
            openPost(item);
        }
    }

    private void showImages(List<String> urls, String titleText) {
        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setBackgroundColor(Color.BLACK);
        overlayBar(urls.size() > 1 ? urls.size() + " images · " + titleText : titleText, overlay);
        ScrollView scroll = new ScrollView(this);
        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        for (String u : urls) {
            ImageView iv = new ImageView(this);
            iv.setAdjustViewBounds(true);
            iv.setScaleType(ImageView.ScaleType.FIT_CENTER);
            iv.setMinimumHeight(dp(200));
            LinearLayout.LayoutParams lp = new LinearLayout.LayoutParams(
                ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
            lp.bottomMargin = dp(8);
            col.addView(iv, lp);
            loadImage(iv, u, screenWidth);
        }
        scroll.addView(col);
        overlay.addView(scroll, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));
        pushOverlay(overlay);
    }

    private void showVideo(PostItem item) {
        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setBackgroundColor(Color.BLACK);
        LinearLayout bar = overlayBar(item.title, overlay);
        TextView inReddit = makeIconButton("↗");
        inReddit.setOnClickListener(v -> openPostInReddit(item));
        bar.addView(inReddit);

        FrameLayout stage = new FrameLayout(this);
        VideoView video = new VideoView(this);
        FrameLayout.LayoutParams vLp = new FrameLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT, Gravity.CENTER);
        stage.addView(video, vLp);
        ProgressBar spinner = new ProgressBar(this);
        stage.addView(spinner, new FrameLayout.LayoutParams(dp(48), dp(48), Gravity.CENTER));
        overlay.addView(stage, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        MediaController controller = new MediaController(this);
        controller.setAnchorView(stage);
        video.setMediaController(controller);
        final String[] sources = {item.videoUrl, item.videoFallback};
        final int[] attempt = {item.videoUrl != null ? 0 : 1};
        video.setOnPreparedListener(mp -> {
            spinner.setVisibility(View.GONE);
            mp.setLooping(item.isGif);
            video.start();
            if (!item.isGif) controller.show(2500);
        });
        video.setOnErrorListener((mp, what, extra) -> {
            if (attempt[0] == 0 && sources[1] != null) {
                attempt[0] = 1;
                video.setVideoURI(Uri.parse(sources[1]));
                return true;
            }
            spinner.setVisibility(View.GONE);
            Toast.makeText(this, "Couldn't play this video here", Toast.LENGTH_SHORT).show();
            return true;
        });
        video.setOnClickListener(v -> controller.show(2500));
        activeVideo = video;
        pushOverlay(overlay);
        video.setVideoURI(Uri.parse(sources[attempt[0]]));
    }

    // endregion

    // region Post view (comments)

    private View postOverlay;
    private Runnable postHeaderRefresher;

    private void showPostView(PostItem item) {
        LinearLayout overlay = new LinearLayout(this);
        overlay.setOrientation(LinearLayout.VERTICAL);
        overlay.setBackgroundColor(C_BG);
        LinearLayout bar = overlayBar("r/" + item.subreddit, overlay);
        TextView inReddit = makeIconButton("↗");
        inReddit.setOnClickListener(v -> openPostInReddit(item));
        bar.addView(inReddit);
        View divider = new View(this);
        divider.setBackgroundColor(C_DIVIDER);
        overlay.addView(divider, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 1));

        ListView list = new ListView(this);
        list.setBackgroundColor(C_BG);
        list.setCacheColorHint(C_BG);
        list.setDivider(null);
        list.setSelector(new ColorDrawable(Color.TRANSPARENT));

        View header = buildRow();
        bindRow(header, item, true);
        list.addHeaderView(header, null, false);
        postHeaderRefresher = () -> bindRow(header, item, true);

        TextView commentsStatus = new TextView(this);
        commentsStatus.setTextColor(C_TEXT_2);
        commentsStatus.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        commentsStatus.setPadding(dp(16), dp(14), dp(16), dp(14));
        commentsStatus.setText("Loading comments…");
        commentsStatus.setBackgroundColor(C_BG);
        list.addHeaderView(commentsStatus, null, false);

        final List<RAllComments.CommentItem> all = new ArrayList<>();
        final List<RAllComments.CommentItem> visible = new ArrayList<>();
        final BaseAdapter[] ref = new BaseAdapter[1];
        final Runnable recompute = () -> {
            visible.clear();
            for (int i = 0; i < all.size(); i++) {
                if (!RAllComments.isHidden(all, i)) visible.add(all.get(i));
            }
            ref[0].notifyDataSetChanged();
        };
        BaseAdapter commentAdapter = new BaseAdapter() {
            @Override public int getCount() { return visible.size(); }
            @Override public Object getItem(int position) { return visible.get(position); }
            @Override public long getItemId(int position) { return position; }
            @Override
            public View getView(int position, View convertView, ViewGroup parent) {
                View row = convertView != null ? convertView : buildCommentRow();
                bindCommentRow(row, visible.get(position), item, all, recompute);
                return row;
            }
        };
        ref[0] = commentAdapter;
        list.setAdapter(commentAdapter);
        overlay.addView(list, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f));

        postOverlay = overlay;
        pushOverlay(overlay);

        final String acct = feedAccount();
        executor.execute(() -> {
            try {
                String token = getValidAccessToken(acct);
                String json = fetchAuthorizedJson(
                    RAllFormat.buildCommentsUrl("https://oauth.reddit.com", item.permalink, "confidence"),
                    token, userAgent());
                RAllComments.Result result = RAllComments.parse(json, item.permalink);
                PostItem fresh = result.post == null ? null : parsePost(result.post);
                mainHandler.post(() -> {
                    if (postOverlay != overlay) return;
                    if (fresh != null) mergeFresh(item, fresh);
                    bindRow(header, item, true);
                    all.clear();
                    all.addAll(result.comments);
                    recompute.run();
                    commentsStatus.setText(all.isEmpty() ? "No comments yet."
                        : RAllFormat.formatCount(item.numComments) + " comments · tap a comment to collapse it");
                });
            } catch (Throwable t) {
                CrashLogHelper.logException("RAllActivity", t);
                mainHandler.post(() -> commentsStatus.setText("Couldn't load comments: " + t.getMessage()));
            }
        });
    }

    private static void mergeFresh(PostItem item, PostItem fresh) {
        item.score = fresh.score;
        item.likes = fresh.likes;
        item.numComments = fresh.numComments;
        item.archived = fresh.archived;
        item.locked = fresh.locked;
        if (!TextUtils.isEmpty(fresh.selftextHtml)) item.selftextHtml = fresh.selftextHtml;
        if (!TextUtils.isEmpty(fresh.selftext)) item.selftext = fresh.selftext;
        if (item.videoUrl == null) item.videoUrl = fresh.videoUrl;
        if (item.videoFallback == null) item.videoFallback = fresh.videoFallback;
        if (item.galleryUrls == null) item.galleryUrls = fresh.galleryUrls;
        if (TextUtils.isEmpty(item.author)) item.author = fresh.author;
    }

    private static final int[] DEPTH_COLORS = {
        Color.parseColor("#0079D3"), Color.parseColor("#46D160"), Color.parseColor("#FFB000"),
        Color.parseColor("#FF66AC"), Color.parseColor("#7193FF"), Color.parseColor("#00A6A5"),
    };

    private static final class CommentHolder {
        View indent;
        View bar;
        TextView meta;
        TextView body;
        TextView up;
        TextView score;
        TextView down;
        LinearLayout actions;
    }

    private View buildCommentRow() {
        CommentHolder h = new CommentHolder();
        LinearLayout row = new LinearLayout(this);
        row.setOrientation(LinearLayout.HORIZONTAL);
        row.setPadding(dp(12), dp(8), dp(16), dp(4));
        h.indent = new View(this);
        row.addView(h.indent, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.MATCH_PARENT));
        h.bar = new View(this);
        LinearLayout.LayoutParams barLp = new LinearLayout.LayoutParams(dp(2), ViewGroup.LayoutParams.MATCH_PARENT);
        barLp.rightMargin = dp(10);
        row.addView(h.bar, barLp);

        LinearLayout col = new LinearLayout(this);
        col.setOrientation(LinearLayout.VERTICAL);
        h.meta = new TextView(this);
        h.meta.setTextColor(C_TEXT_2);
        h.meta.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        col.addView(h.meta);
        h.body = new TextView(this);
        h.body.setTextColor(C_TEXT);
        h.body.setTextSize(TypedValue.COMPLEX_UNIT_SP, 14);
        h.body.setLineSpacing(dp(2), 1f);
        h.body.setMovementMethod(LinkMovementMethod.getInstance());
        LinearLayout.LayoutParams bodyLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT);
        bodyLp.topMargin = dp(2);
        col.addView(h.body, bodyLp);
        h.actions = new LinearLayout(this);
        h.actions.setOrientation(LinearLayout.HORIZONTAL);
        h.actions.setGravity(Gravity.CENTER_VERTICAL);
        h.up = makeVoteArrow("⇧");
        h.score = new TextView(this);
        h.score.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
        h.score.setTypeface(Typeface.DEFAULT_BOLD);
        h.score.setGravity(Gravity.CENTER);
        h.down = makeVoteArrow("⇩");
        h.actions.addView(h.up, new LinearLayout.LayoutParams(dp(36), dp(32)));
        h.actions.addView(h.score, new LinearLayout.LayoutParams(ViewGroup.LayoutParams.WRAP_CONTENT, dp(32)));
        h.actions.addView(h.down, new LinearLayout.LayoutParams(dp(36), dp(32)));
        col.addView(h.actions);
        row.addView(col, new LinearLayout.LayoutParams(0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f));
        row.setTag(h);
        return row;
    }

    private void bindCommentRow(View row, RAllComments.CommentItem c, PostItem post,
                                List<RAllComments.CommentItem> all, Runnable recompute) {
        CommentHolder h = (CommentHolder) row.getTag();
        ViewGroup.LayoutParams ilp = h.indent.getLayoutParams();
        ilp.width = dp(12) * Math.min(c.depth, 8);
        h.indent.setLayoutParams(ilp);
        h.bar.setBackgroundColor(c.depth == 0 ? Color.TRANSPARENT : DEPTH_COLORS[(c.depth - 1) % DEPTH_COLORS.length]);

        if (c.isMore) {
            h.meta.setText("");
            h.meta.setVisibility(View.GONE);
            h.body.setTextColor(Color.parseColor("#4FBCFF"));
            h.body.setText(c.moreCount > 0 ? "View " + c.moreCount + " more replies in Reddit ›" : "Continue thread in Reddit ›");
            h.actions.setVisibility(View.GONE);
            View.OnClickListener open = v -> openPostInReddit(post);
            row.setOnClickListener(open);
            h.body.setOnClickListener(open);
            return;
        }
        long now = System.currentTimeMillis() / 1000L;
        h.meta.setVisibility(View.VISIBLE);
        String meta = "u/" + c.author + (c.submitter ? "  OP" : "") + " • " + RAllFormat.timeAgo(c.createdUtc, now)
            + (c.stickied ? " • pinned" : "");
        if (c.collapsed) {
            int hidden = 0;
            int idx = all.indexOf(c);
            for (int i = idx + 1; i < all.size() && all.get(i).depth > c.depth; i++) hidden++;
            meta += hidden > 0 ? "  [+" + hidden + "]" : "  [collapsed]";
        }
        h.meta.setText(meta);
        h.meta.setTextColor(c.submitter ? Color.parseColor("#4FBCFF") : C_TEXT_2);
        h.body.setTextColor(C_TEXT);
        h.body.setVisibility(c.collapsed ? View.GONE : View.VISIBLE);
        h.body.setText(renderHtml(c.bodyHtml, c.body));
        h.actions.setVisibility(c.collapsed ? View.GONE : View.VISIBLE);
        h.score.setText(c.scoreHidden ? "•" : RAllFormat.formatCount(c.score));
        h.score.setTextColor(c.likes > 0 ? C_UPVOTE : c.likes < 0 ? C_DOWNVOTE : C_TEXT_2);
        h.up.setTextColor(c.likes > 0 ? C_UPVOTE : C_TEXT_2);
        h.down.setTextColor(c.likes < 0 ? C_DOWNVOTE : C_TEXT_2);
        h.up.setOnClickListener(v -> voteComment(c, c.likes == 1 ? 0 : 1, recompute));
        h.down.setOnClickListener(v -> voteComment(c, c.likes == -1 ? 0 : -1, recompute));
        View.OnClickListener toggle = v -> {
            c.collapsed = !c.collapsed;
            recompute.run();
        };
        row.setOnClickListener(toggle);
        h.body.setOnClickListener(toggle);
        h.meta.setOnClickListener(toggle);
    }

    private static CharSequence renderHtml(String html, String fallback) {
        if (TextUtils.isEmpty(html)) return fallback == null ? "" : fallback;
        try {
            CharSequence out = Html.fromHtml(html, Html.FROM_HTML_MODE_COMPACT);
            int end = out.length();
            while (end > 0 && Character.isWhitespace(out.charAt(end - 1))) end--;
            return out.subSequence(0, end);
        } catch (Throwable t) {
            return fallback == null ? "" : fallback;
        }
    }

    // endregion

    private final class PostAdapter extends BaseAdapter {
        @Override
        public int getCount() {
            return posts.size();
        }

        @Override
        public Object getItem(int position) {
            return posts.get(position);
        }

        @Override
        public long getItemId(int position) {
            return position;
        }

        @Override
        public View getView(int position, View convertView, ViewGroup parent) {
            View row = convertView != null ? convertView : buildRow();
            bindRow(row, posts.get(position));
            return row;
        }
    }

    // endregion
}
