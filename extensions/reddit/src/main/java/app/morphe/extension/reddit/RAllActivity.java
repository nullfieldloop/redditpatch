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
import android.util.Xml;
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
import org.xmlpull.v1.XmlPullParser;

import java.io.BufferedReader;
import java.io.InputStreamReader;
import java.io.StringReader;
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
    private static final String[] SORTS = {"hot", "new", "top", "rising"};
    private static final String USER_AGENT =
        "Mozilla/5.0 (Linux; Android 15; Pixel 9) AppleWebKit/537.36 (KHTML, like Gecko) Chrome/131.0.0.0 Mobile Safari/537.36";

    private final ExecutorService executor = Executors.newSingleThreadExecutor();
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final List<PostItem> posts = new ArrayList<>();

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
        listView.setBackgroundColor(Color.BLACK);
        listView.setDivider(new ColorDrawable(Color.parseColor("#222222")));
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
                StringBuilder errors = new StringBuilder();
                PageResult result = null;
                String rss = fetchText(buildRssUrl("https://www.reddit.com", sort, after), "application/atom+xml, application/xml, text/xml", "www.rss", errors);
                if (rss == null) {
                    rss = fetchText(buildRssUrl("https://old.reddit.com", sort, after), "application/atom+xml, application/xml, text/xml", "old.rss", errors);
                }
                if (rss != null) {
                    result = parseAtomRss(rss);
                }
                if (result == null || result.items.isEmpty()) {
                    String json = fetchText(buildFeedUrl("https://www.reddit.com", sort, after), "application/json", "www.json", errors);
                    if (json == null) {
                        json = fetchText(buildFeedUrl("https://old.reddit.com", sort, after), "application/json", "old.json", errors);
                    }
                    if (json != null) {
                        result = parseListingJson(json);
                    }
                }
                if (result == null) {
                    throw new IllegalStateException("Unable to load r/all (" + errors + ")");
                }
                final PageResult finalResult = result;
                mainHandler.post(() -> {
                    loading = false;
                    if (reset) {
                        posts.clear();
                    }
                    posts.addAll(finalResult.items);
                    afterToken = finalResult.after;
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

    public static String buildRssUrl(String baseUrl, String sort, String after) {
        StringBuilder sb = new StringBuilder();
        sb.append(baseUrl).append("/r/all");
        if (!"hot".equals(sort)) {
            sb.append("/").append(sort);
        }
        sb.append(".rss?limit=25");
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

    public static PageResult parseAtomRss(String xmlText) throws Exception {
        XmlPullParser parser = Xml.newPullParser();
        parser.setFeature(XmlPullParser.FEATURE_PROCESS_NAMESPACES, false);
        parser.setInput(new StringReader(xmlText));

        List<PostItem> items = new ArrayList<>();
        String lastId = null;

        boolean inEntry = false;
        boolean inAuthor = false;
        String currentTag = null;
        String title = "";
        String subreddit = "";
        String author = "";
        String link = "";
        String entryId = "";

        int eventType = parser.getEventType();
        while (eventType != XmlPullParser.END_DOCUMENT) {
            if (eventType == XmlPullParser.START_TAG) {
                String tag = parser.getName();
                currentTag = tag;
                if ("entry".equals(tag)) {
                    inEntry = true;
                    inAuthor = false;
                    title = "";
                    subreddit = "";
                    author = "";
                    link = "";
                    entryId = "";
                } else if (inEntry) {
                    if ("author".equals(tag)) {
                        inAuthor = true;
                    } else if ("link".equals(tag)) {
                        String href = parser.getAttributeValue(null, "href");
                        if (href != null && !href.isEmpty()) {
                            link = href;
                        }
                    } else if ("category".equals(tag)) {
                        String term = parser.getAttributeValue(null, "term");
                        if (term != null && !term.isEmpty()) {
                            subreddit = term;
                        }
                    }
                }
            } else if (eventType == XmlPullParser.TEXT && inEntry && currentTag != null) {
                String text = parser.getText();
                if (text != null) {
                    if ("title".equals(currentTag)) {
                        title += text;
                    } else if ("id".equals(currentTag)) {
                        entryId += text;
                    } else if ("name".equals(currentTag) && inAuthor) {
                        author += text;
                    }
                }
            } else if (eventType == XmlPullParser.END_TAG) {
                String tag = parser.getName();
                if ("author".equals(tag)) {
                    inAuthor = false;
                } else if ("entry".equals(tag) && inEntry) {
                    inEntry = false;
                    String cleanId = entryId.trim();
                    if (cleanId.startsWith("t3_")) {
                        lastId = cleanId;
                    }
                    String cleanTitle = title.trim();
                    String cleanSub = subreddit.trim();
                    String cleanAuthor = author.trim();
                    if (!cleanTitle.isEmpty() && !link.isEmpty()) {
                        items.add(new PostItem(cleanTitle, cleanSub, cleanAuthor, link, -1, -1, false));
                    }
                }
                currentTag = null;
            }
            eventType = parser.next();
        }
        return new PageResult(items, lastId);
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

    private static String fetchText(String urlStr, String acceptHeader, String label, StringBuilder errors) {
        HttpURLConnection conn = null;
        try {
            URL url = new URL(urlStr);
            conn = (HttpURLConnection) url.openConnection();
            conn.setRequestMethod("GET");
            conn.setConnectTimeout(10000);
            conn.setReadTimeout(10000);
            conn.setRequestProperty("User-Agent", USER_AGENT);
            conn.setRequestProperty("Accept", acceptHeader);
            int code = conn.getResponseCode();
            if (code < 200 || code >= 300) {
                if (errors.length() > 0) errors.append("; ");
                errors.append(label).append("=").append(code);
                return null;
            }
            try (BufferedReader reader = new BufferedReader(
                new InputStreamReader(conn.getInputStream(), StandardCharsets.UTF_8)
            )) {
                StringBuilder sb = new StringBuilder();
                String line;
                while ((line = reader.readLine()) != null) {
                    sb.append(line).append('\n');
                }
                return sb.toString();
            }
        } catch (Throwable t) {
            if (errors.length() > 0) errors.append("; ");
            errors.append(label).append("=").append(t.getClass().getSimpleName());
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
            scoreView.setText(item.score < 0 ? "▲" : formatScore(item.score));
            titleView.setText(item.over18 ? "[NSFW] " + item.title : item.title);
            if (item.numComments < 0) {
                String meta = "r/" + item.subreddit;
                if (!TextUtils.isEmpty(item.domain)) {
                    meta += " • " + item.domain;
                }
                metaView.setText(meta);
            } else {
                metaView.setText("r/" + item.subreddit + " • " + item.numComments + " comments • " + item.domain);
            }
            return row;
        }
    }
}
