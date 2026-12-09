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
import android.graphics.drawable.ColorDrawable;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.text.TextUtils;
import android.util.TypedValue;
import android.view.Gravity;
import android.view.View;
import android.view.ViewGroup;
import android.widget.BaseAdapter;
import android.widget.Button;
import android.widget.LinearLayout;
import android.widget.ListView;
import android.widget.TextView;
import android.widget.Toast;

import org.json.JSONArray;
import org.json.JSONObject;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.net.HttpURLConnection;
import java.net.URL;
import java.nio.charset.StandardCharsets;
import java.util.ArrayList;
import java.util.List;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

/**
 * Native RIF-style r/all feed Activity backed by Reddit's public JSON endpoint.
 * Bypasses Reddit 2026.49.0's internal deep-link redirect from /r/all back to Home/For You.
 */
public final class RAllActivity extends Activity {
    public static final String EXTRA_BEARER_TOKEN = "redditpatch_bearer_token";
    private static final String[] SORTS = {"hot", "new", "top", "rising"};
    private static final String USER_AGENT = "Reddit/Version 2026.49.0/Build 2649050/Android 15";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<PostItem> posts = new ArrayList<>();

    private String bearerToken = null;
    private int sortIndex = 0;
    private String afterToken = null;
    private boolean loading = false;

    private TextView statusView;
    private Button sortButton;
    private Button loadMoreButton;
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
        Intent launchIntent = getIntent();
        if (launchIntent != null) {
            bearerToken = launchIntent.getStringExtra(EXTRA_BEARER_TOKEN);
        }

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
            loadPage(true);
        });
        toolbar.addView(sortButton);

        Button refreshBtn = makeToolbarButton("↻");
        refreshBtn.setOnClickListener(v -> loadPage(true));
        toolbar.addView(refreshBtn);

        root.addView(toolbar, new LinearLayout.LayoutParams(
            ViewGroup.LayoutParams.MATCH_PARENT, ViewGroup.LayoutParams.WRAP_CONTENT
        ));

        statusView = new TextView(this);
        statusView.setTextColor(Color.parseColor("#AAAAAA"));
        statusView.setTextSize(TypedValue.COMPLEX_UNIT_SP, 13);
        statusView.setPadding(dp(12), dp(8), dp(12), dp(8));
        statusView.setVisibility(View.GONE);
        root.addView(statusView);

        ListView listView = new ListView(this);
        listView.setBackgroundColor(Color.parseColor("#121212"));
        listView.setDivider(new ColorDrawable(Color.parseColor("#2A2A2A")));
        listView.setDividerHeight(1);

        loadMoreButton = new Button(this);
        loadMoreButton.setText("Load more");
        loadMoreButton.setTextColor(Color.parseColor("#FFFFFF"));
        loadMoreButton.setBackgroundColor(Color.parseColor("#262626"));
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
        loadPage(true);
    }

    @Override
    protected void onDestroy() {
        super.onDestroy();
        executor.shutdownNow();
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
                StringBuilder diag = new StringBuilder();
                String json = null;
                if (bearerToken != null && !bearerToken.isEmpty()) {
                    json = fetchJson(buildOAuthFeedUrl(sort, after, true), bearerToken, diag);
                    if (json == null) {
                        json = fetchJson(buildOAuthFeedUrl(sort, after, false), bearerToken, diag);
                    }
                }
                if (json == null) {
                    json = fetchJson(buildFeedUrl("https://www.reddit.com", sort, after), null, diag);
                }
                if (json == null) {
                    throw new IllegalStateException("Unable to load r/all (" + diag + ")");
                }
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

    public static String buildOAuthFeedUrl(String sort, String after, boolean withJsonExt) {
        StringBuilder sb = new StringBuilder();
        sb.append("https://oauth.reddit.com/r/all/").append(sort);
        if (withJsonExt) {
            sb.append(".json");
        }
        sb.append("?raw_json=1&limit=25");
        if (after != null && !after.isEmpty()) {
            sb.append("&after=").append(after);
        }
        return sb.toString();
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

    private static String fetchJson(String urlStr, String token, StringBuilder diag) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", "application/json");
            if (token != null && !token.isEmpty()) {
                String authHeader = token.regionMatches(true, 0, "Bearer ", 0, 7)
                    ? token
                    : "Bearer " + token;
                conn.setRequestProperty("Authorization", authHeader);
            }
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                if (diag != null) {
                    if (diag.length() > 0) diag.append("; ");
                    diag.append(url.getHost()).append(" HTTP ").append(code);
                }
                return null;
            }
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8)
            )) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line);
                }
                return sb.toString();
            }
        } catch (Throwable t) {
            if (diag != null) {
                if (diag.length() > 0) diag.append("; ");
                diag.append(t.getClass().getSimpleName()).append(": ").append(t.getMessage());
            }
            return null;
        } finally {
            if (conn != null) {
                conn.disconnect();
            }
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
