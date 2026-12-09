/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import android.app.Activity;
import android.content.Intent;
import android.content.SharedPreferences;
import android.graphics.Color;
import android.graphics.Typeface;
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.Base64;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.EditText;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStream;
import java.io.InputStreamReader;
import java.io.OutputStream;
import java.net.HttpURLConnection;
import java.net.URL;
import java.net.URLEncoder;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.UUID;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native RIF-style r/all feed Activity backed by Reddit's OAuth2 API (oauth.reddit.com)
 * using a user-supplied personal-use Reddit "installed app" client_id.
 */
public final class RAllActivity extends Activity {
    private static final String[] SORTS = {"hot", "new", "top", "rising"};
    private static final String USER_AGENT = "android:app.morphe.redditpatch:v0.1.0 (by /u/redditpatch)";
    public static final String REDIRECT_URI = "redditpatch://oauth";

    private static final String PREFS_NAME = "redditpatch_rall_oauth";
    private static final String KEY_CLIENT_ID = "client_id";
    private static final String KEY_ACCESS_TOKEN = "access_token";
    private static final String KEY_REFRESH_TOKEN = "refresh_token";
    private static final String KEY_EXPIRES_AT = "expires_at";
    private static final String KEY_OAUTH_STATE = "oauth_state";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<PostItem> posts = new ArrayList<>();

    private int sortIndex = 0;
    private String afterToken = null;
    private boolean loading = false;

    private TextView statusView;
    private Button sortButton;
    private Button loadMoreButton;
    private LinearLayout setupPanel;
    private EditText clientIdInput;
    private ListView listView;
    private PostAdapter adapter;

    public static final class PostItem {
        public final String title;
        public final String subreddit;
        public final String domain;
        public final String permalink;
        public final int score;
        public final int numComments;
        public final boolean over18;

        public PostItem(String title, String subreddit, String domain, String permalink,
                        int score, int numComments, boolean over18) {
            this.title = title;
            this.subreddit = subreddit;
            this.domain = domain;
            this.permalink = permalink;
            this.score = score;
            this.numComments = numComments;
            this.over18 = over18;
        }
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

        LinearLayout root = new LinearLayout(this);
        root.setOrientation(LinearLayout.VERTICAL);
        root.setBackgroundColor(Color.BLACK);

        // Top RIF-style toolbar
        LinearLayout toolbar = new LinearLayout(this);
        toolbar.setOrientation(LinearLayout.HORIZONTAL);
        toolbar.setBackgroundColor(Color.parseColor("#141414"));
        toolbar.setGravity(Gravity.CENTER_VERTICAL);
        int pad = dp(8);
        toolbar.setPadding(pad, dp(10), pad, dp(10));

        Button backBtn = makeToolbarButton("←");
        backBtn.setOnClickListener(v -> finish());
        toolbar.addView(backBtn);

        TextView titleView = new TextView(this);
        titleView.setText("r/all");
        titleView.setTextColor(Color.WHITE);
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
            loadPage(true);
        });
        toolbar.addView(sortButton);

        Button refreshBtn = makeToolbarButton("↻");
        refreshBtn.setOnClickListener(v -> loadPage(true));
        toolbar.addView(refreshBtn);

        Button setupBtn = makeToolbarButton("⚙");
        setupBtn.setOnClickListener(v -> toggleSetupPanel());
        toolbar.addView(setupBtn);

        root.addView(toolbar, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        // Inline one-time OAuth setup panel
        setupPanel = buildSetupPanel();
        root.addView(setupPanel, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        statusView = new TextView(this);
        statusView.setTextColor(Color.parseColor("#AAAAAA"));
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusView.setPadding(dp(12), dp(8), dp(12), dp(8));
        statusView.setVisibility(View.GONE);
        root.addView(statusView);

        listView = new ListView(this);
        listView.setBackgroundColor(Color.BLACK);
        listView.setDivider(new ColorDrawable(Color.parseColor("#222222")));
        listView.setDividerHeight(1);

        loadMoreButton = new Button(this);
        loadMoreButton.setText("Load more");
        loadMoreButton.setTextColor(Color.WHITE);
        loadMoreButton.setBackgroundColor(Color.parseColor("#1E1E1E"));
        loadMoreButton.setOnClickListener(v -> loadPage(false));
        listView.addFooterView(loadMoreButton);

        adapter = new PostAdapter();
        listView.setAdapter(adapter);
        listView.setOnItemClickListener((parent, view, position, id) -> {
            if (position >= 0 && position < posts.size()) {
                openPost(posts.get(position));
            }
        });

        root.addView(listView, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, 0, 1f
        ));

        setContentView(root);
        updateSortLabel();

        if (!handleOAuthRedirect(getIntent())) {
            if (hasOAuthToken()) {
                setupPanel.setVisibility(View.GONE);
                loadPage(true);
            } else {
                setupPanel.setVisibility(View.VISIBLE);
                statusView.setText("Sign in once with your Reddit personal-use Client ID to load r/all.");
                statusView.setVisibility(View.VISIBLE);
            }
        }
    }

    @Override
    protected void onNewIntent(Intent intent) {
        super.onNewIntent(intent);
        setIntent(intent);
        handleOAuthRedirect(intent);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
    }

    private LinearLayout buildSetupPanel() {
        LinearLayout panel = new LinearLayout(this);
        panel.setOrientation(LinearLayout.VERTICAL);
        panel.setBackgroundColor(Color.parseColor("#1A1A1A"));
        panel.setPadding(dp(14), dp(12), dp(14), dp(12));

        TextView help = new TextView(this);
        help.setText(
            "One-time r/all OAuth setup (works across all accounts & Incognito):\n"
                + "1. Open reddit.com/prefs/apps -> Create an \"installed app\"\n"
                + "2. Set redirect uri to: " + REDIRECT_URI + "\n"
                + "3. Paste the Client ID (under \"installed app\") below and tap Sign in."
        );
        help.setTextColor(Color.parseColor("#CCCCCC"));
        help.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        panel.addView(help);

        clientIdInput = new EditText(this);
        clientIdInput.setHint("Paste Reddit Client ID");
        clientIdInput.setHintTextColor(Color.parseColor("#777777"));
        clientIdInput.setTextColor(Color.WHITE);
        clientIdInput.setSingleLine(true);
        clientIdInput.setText(getPrefs().getString(KEY_CLIENT_ID, ""));
        LinearLayout.LayoutParams inputLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        inputLp.topMargin = dp(8);
        panel.addView(clientIdInput, inputLp);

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

        Button clearBtn = new Button(this);
        clearBtn.setText("Clear");
        clearBtn.setAllCaps(false);
        clearBtn.setTextColor(Color.parseColor("#CCCCCC"));
        clearBtn.setBackgroundColor(Color.parseColor("#333333"));
        clearBtn.setOnClickListener(v -> {
            getPrefs().edit()
                .remove(KEY_ACCESS_TOKEN)
                .remove(KEY_REFRESH_TOKEN)
                .remove(KEY_EXPIRES_AT)
                .apply();
            posts.clear();
            adapter.notifyDataSetChanged();
            Toast.makeText(this, "Cleared r/all OAuth token", Toast.LENGTH_SHORT).show();
        });
        LinearLayout.LayoutParams clearLp = new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.WRAP_CONTENT, ViewGroup.LayoutParams.WRAP_CONTENT
        );
        clearLp.leftMargin = dp(8);
        btnRow.addView(clearBtn, clearLp);

        panel.addView(btnRow, rowLp);
        return panel;
    }

    private void toggleSetupPanel() {
        setupPanel.setVisibility(setupPanel.getVisibility() == View.VISIBLE ? View.GONE : View.VISIBLE);
    }

    private SharedPreferences getPrefs() {
        return getSharedPreferences(PREFS_NAME, MODE_PRIVATE);
    }

    private boolean hasOAuthToken() {
        SharedPreferences prefs = getPrefs();
        String clientId = prefs.getString(KEY_CLIENT_ID, null);
        String refresh = prefs.getString(KEY_REFRESH_TOKEN, null);
        String access = prefs.getString(KEY_ACCESS_TOKEN, null);
        return !TextUtils.isEmpty(clientId) && (!TextUtils.isEmpty(refresh) || !TextUtils.isEmpty(access));
    }

    private void startOAuthLogin() {
        String clientId = clientIdInput.getText() == null ? "" : clientIdInput.getText().toString().trim();
        if (clientId.isEmpty()) {
            Toast.makeText(this, "Please enter your Reddit Client ID first", Toast.LENGTH_SHORT).show();
            return;
        }
        String state = UUID.randomUUID().toString();
        getPrefs().edit()
            .putString(KEY_CLIENT_ID, clientId)
            .putString(KEY_OAUTH_STATE, state)
            .apply();

        String authUrl = "https://www.reddit.com/api/v1/authorize.compact"
            + "?client_id=" + urlEncode(clientId)
            + "&response_type=code"
            + "&state=" + urlEncode(state)
            + "&redirect_uri=" + urlEncode(REDIRECT_URI)
            + "&duration=permanent"
            + "&scope=read";
        try {
            startActivity(new Intent(Intent.ACTION_VIEW, Uri.parse(authUrl)));
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllActivity", t);
            Toast.makeText(this, "Could not open browser for sign-in", Toast.LENGTH_SHORT).show();
        }
    }

    private boolean handleOAuthRedirect(Intent intent) {
        if (intent == null || intent.getData() == null) return false;
        Uri data = intent.getData();
        if (!"redditpatch".equals(data.getScheme()) || !"oauth".equals(data.getHost())) {
            return false;
        }
        String error = data.getQueryParameter("error");
        if (!TextUtils.isEmpty(error)) {
            statusView.setText("OAuth sign-in cancelled/failed: " + error);
            statusView.setVisibility(View.VISIBLE);
            setupPanel.setVisibility(View.VISIBLE);
            return true;
        }
        String code = data.getQueryParameter("code");
        String state = data.getQueryParameter("state");
        String expectedState = getPrefs().getString(KEY_OAUTH_STATE, null);
        String clientId = getPrefs().getString(KEY_CLIENT_ID, null);
        if (TextUtils.isEmpty(code) || TextUtils.isEmpty(clientId)) {
            return false;
        }
        if (!TextUtils.isEmpty(expectedState) && !expectedState.equals(state)) {
            statusView.setText("OAuth state mismatch. Please try signing in again.");
            statusView.setVisibility(View.VISIBLE);
            return true;
        }

        statusView.setText("Completing Reddit OAuth sign-in...");
        statusView.setVisibility(View.VISIBLE);
        executor.execute(() -> {
            try {
                exchangeCodeForToken(clientId, code);
                mainHandler.post(() -> {
                    setupPanel.setVisibility(View.GONE);
                    Toast.makeText(this, "Signed in for r/all", Toast.LENGTH_SHORT).show();
                    loadPage(true);
                });
            } catch (Throwable t) {
                CrashLogHelper.logException("RAllActivity", t);
                mainHandler.post(() -> {
                    statusView.setText("OAuth token exchange failed: " + t.getMessage());
                    statusView.setVisibility(View.VISIBLE);
                    setupPanel.setVisibility(View.VISIBLE);
                });
            }
        });
        return true;
    }

    private void exchangeCodeForToken(String clientId, String code) throws Exception {
        String body = "grant_type=authorization_code"
            + "&code=" + urlEncode(code)
            + "&redirect_uri=" + urlEncode(REDIRECT_URI);
        JSONObject tokenJson = postTokenRequest(clientId, body);
        saveTokenResponse(tokenJson);
    }

    private String getValidAccessToken() throws Exception {
        SharedPreferences prefs = getPrefs();
        String clientId = prefs.getString(KEY_CLIENT_ID, null);
        String access = prefs.getString(KEY_ACCESS_TOKEN, null);
        String refresh = prefs.getString(KEY_REFRESH_TOKEN, null);
        long expiresAt = prefs.getLong(KEY_EXPIRES_AT, 0L);

        if (TextUtils.isEmpty(clientId)) {
            throw new IllegalStateException("Tap ⚙ to configure your Reddit Client ID");
        }
        if (!TextUtils.isEmpty(access) && System.currentTimeMillis() < expiresAt - 60_000L) {
            return access;
        }
        if (TextUtils.isEmpty(refresh)) {
            throw new IllegalStateException("Tap ⚙ to sign in with Reddit");
        }
        String body = "grant_type=refresh_token&refresh_token=" + urlEncode(refresh);
        JSONObject tokenJson = postTokenRequest(clientId, body);
        saveTokenResponse(tokenJson);
        return getPrefs().getString(KEY_ACCESS_TOKEN, null);
    }

    private JSONObject postTokenRequest(String clientId, String formBody) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL("https://www.reddit.com/api/v1/access_token");
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("POST");
            conn.setDoOutput(true);
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            String basic = Base64.encodeToString(
                (clientId + ":").getBytes(StandardCharsets.UTF_8), Base64.NO_WRAP
            );
            conn.setRequestProperty("Authorization", "Basic " + basic);
            conn.setRequestProperty("User-Agent", USER_AGENT);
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
            return new JSONObject(resp);
        } finally {
            if (conn != null) conn.disconnect();
        }
    }

    private void saveTokenResponse(JSONObject json) {
        String access = json.optString("access_token", "");
        String refresh = json.optString("refresh_token", "");
        long expiresIn = json.optLong("expires_in", 3600L);
        SharedPreferences.Editor ed = getPrefs().edit()
            .putString(KEY_ACCESS_TOKEN, access)
            .putLong(KEY_EXPIRES_AT, System.currentTimeMillis() + expiresIn * 1000L);
        if (!refresh.isEmpty()) {
            ed.putString(KEY_REFRESH_TOKEN, refresh);
        }
        ed.apply();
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

    private void loadPage(boolean reset) {
        if (loading) return;
        if (!hasOAuthToken()) {
            setupPanel.setVisibility(View.VISIBLE);
            statusView.setText("Tap Sign in with Reddit above to load r/all.");
            statusView.setVisibility(View.VISIBLE);
            return;
        }
        loading = true;
        if (reset) {
            afterToken = null;
            statusView.setText("Loading r/all (" + SORTS[sortIndex] + ")...");
            statusView.setVisibility(View.VISIBLE);
        } else {
            loadMoreButton.setText("Loading...");
        }

        final String sort = SORTS[sortIndex];
        final String after = reset ? null : afterToken;

        executor.execute(() -> {
            try {
                String token = getValidAccessToken();
                String url = buildFeedUrl("https://oauth.reddit.com", sort, after);
                String json = fetchAuthorizedJson(url, token);
                PageResult result = parseListingJson(json);
                mainHandler.post(() -> {
                    loading = false;
                    if (reset) {
                        posts.clear();
                    }
                    posts.addAll(result.items);
                    afterToken = result.after;
                    adapter.notifyDataSetChanged();
                    statusView.setVisibility(posts.isEmpty() ? View.VISIBLE : View.GONE);
                    if (posts.isEmpty()) {
                        statusView.setText("No posts returned.");
                    }
                    loadMoreButton.setText(afterToken != null ? "Load more" : "End of feed");
                    loadMoreButton.setEnabled(afterToken != null);
                });
            } catch (Throwable t) {
                CrashLogHelper.logException("RAllActivity", t);
                mainHandler.post(() -> {
                    loading = false;
                    statusView.setText("Failed to load r/all: " + t.getMessage());
                    statusView.setVisibility(View.VISIBLE);
                    loadMoreButton.setText("Retry");
                    loadMoreButton.setEnabled(true);
                });
            }
        });
    }

    private void openPost(PostItem item) {
        if (item == null || TextUtils.isEmpty(item.permalink)) return;
        try {
            String url = item.permalink.startsWith("http")
                ? item.permalink
                : "https://www.reddit.com" + item.permalink;
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(url));
            intent.setPackage(getPackageName());
            startActivity(intent);
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllActivity", t);
            Toast.makeText(this, "Could not open post", Toast.LENGTH_SHORT).show();
        }
    }

    public static String buildFeedUrl(String baseUrl, String sort, String after) {
        StringBuilder sb = new StringBuilder();
        sb.append(baseUrl).append("/r/all/").append(sort).append(".json?raw_json=1&limit=25");
        if (after != null && !after.isEmpty()) {
            sb.append("&after=").append(after);
        }
        return sb.toString();
    }

    public static PageResult parseListingJson(String jsonText) throws Exception {
        JSONObject root = new JSONObject(jsonText);
        JSONObject data = root.optJSONObject("data");
        List<PostItem> items = new ArrayList<>();
        String after = null;
        if (data != null) {
            if (!data.isNull("after")) {
                after = data.optString("after", null);
            }
            JSONArray children = data.optJSONArray("children");
            if (children != null) {
                for (int i = 0; i < children.length(); i++) {
                    JSONObject child = children.optJSONObject(i);
                    if (child == null) continue;
                    JSONObject post = child.optJSONObject("data");
                    if (post == null) continue;
                    String title = post.optString("title", "");
                    String sub = post.optString("subreddit", "");
                    String domain = post.optString("domain", "");
                    String permalink = post.optString("permalink", "");
                    int score = post.optInt("score", 0);
                    int comments = post.optInt("num_comments", 0);
                    boolean over18 = post.optBoolean("over_18", false);
                    items.add(new PostItem(title, sub, domain, permalink, score, comments, over18));
                }
            }
        }
        return new PageResult(items, after);
    }

    public static String formatScore(int score) {
        if (score >= 10000) {
            return String.format(Locale.US, "%.1fk", score / 1000.0);
        }
        return String.valueOf(score);
    }

    private static String fetchAuthorizedJson(String urlStr, String bearerToken) throws Exception {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/json");
            conn.setRequestProperty("Authorization", "Bearer " + bearerToken);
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

    private static String urlEncode(String s) {
        try {
            return URLEncoder.encode(s, "UTF-8");
        } catch (Throwable t) {
            return s;
        }
    }

    private int dp(int value) {
        return Math.round(TypedValue.applyDimension(
            TypedValue.COMPLEX_UNIT_DIP, value, getResources().getDisplayMetrics()
        ));
    }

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
            LinearLayout row;
            TextView scoreView;
            TextView titleView;
            TextView metaView;

            if (convertView == null) {
                row = new LinearLayout(RAllActivity.this);
                row.setOrientation(LinearLayout.HORIZONTAL);
                row.setGravity(Gravity.CENTER_VERTICAL);
                row.setPadding(dp(8), dp(8), dp(10), dp(8));

                scoreView = new TextView(RAllActivity.this);
                scoreView.setTextColor(Color.parseColor("#FF8B60"));
                scoreView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                scoreView.setTypeface(Typeface.DEFAULT_BOLD);
                scoreView.setGravity(Gravity.CENTER);
                LinearLayout.LayoutParams scoreLp = new LinearLayout.LayoutParams(
                    dp(48), ViewGroup.LayoutParams.WRAP_CONTENT
                );
                row.addView(scoreView, scoreLp);

                LinearLayout textCol = new LinearLayout(RAllActivity.this);
                textCol.setOrientation(LinearLayout.VERTICAL);
                LinearLayout.LayoutParams colLp = new LinearLayout.LayoutParams(
                    0, ViewGroup.LayoutParams.WRAP_CONTENT, 1f
                );
                colLp.setMargins(dp(6), 0, 0, 0);

                titleView = new TextView(RAllActivity.this);
                titleView.setTextColor(Color.parseColor("#E8E8E8"));
                titleView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 15);
                titleView.setMaxLines(3);
                titleView.setEllipsize(TextUtils.TruncateAt.END);
                textCol.addView(titleView);

                metaView = new TextView(RAllActivity.this);
                metaView.setTextColor(Color.parseColor("#9E9E9E"));
                metaView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 12);
                metaView.setMaxLines(1);
                metaView.setEllipsize(TextUtils.TruncateAt.END);
                LinearLayout.LayoutParams metaLp = new LinearLayout.LayoutParams(
                    ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
                );
                metaLp.topMargin = dp(2);
                textCol.addView(metaView, metaLp);

                row.addView(textCol, colLp);
                row.setTag(new TextView[]{scoreView, titleView, metaView});
            } else {
                row = (LinearLayout) convertView;
                TextView[] holder = (TextView[]) row.getTag();
                scoreView = holder[0];
                titleView = holder[1];
                metaView = holder[2];
            }

            PostItem item = posts.get(position);
            scoreView.setText(formatScore(item.score));
            titleView.setText(item.over18 ? "[NSFW] " + item.title : item.title);
            metaView.setText("r/" + item.subreddit + " • " + item.numComments + " comments • " + item.domain);
            return row;
        }
    }
}
