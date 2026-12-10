/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import org.json.JSONArray;
import org.json.JSONObject;

import java.util.ArrayList;
import java.util.List;

/** Parses Reddit's {@code /comments/{id}.json} response into a flat, depth-annotated comment list. */
public final class RAllComments {
    private RAllComments() {}

    public static final class CommentItem {
        public String id = "";         // fullname, e.g. t1_abc
        public String author = "";
        public String bodyHtml = "";
        public String body = "";
        public int score;
        public int likes;              // 1 up, -1 down, 0 none
        public int depth;
        public long createdUtc;
        public boolean submitter;
        public boolean stickied;
        public boolean scoreHidden;
        public boolean archived;
        public boolean collapsed;      // UI state: children hidden
        public boolean isMore;         // "load more" placeholder
        public int moreCount;
        public String parentPermalink = "";
    }

    public static final class Result {
        public JSONObject post;
        public final List<CommentItem> comments = new ArrayList<>();
    }

    public static Result parse(String json, String postPermalink) throws Exception {
        JSONArray root = new JSONArray(json);
        Result r = new Result();
        JSONObject postListing = root.optJSONObject(0);
        JSONArray postChildren = postListing == null ? null
            : postListing.optJSONObject("data") == null ? null
            : postListing.optJSONObject("data").optJSONArray("children");
        if (postChildren != null && postChildren.length() > 0) {
            JSONObject c = postChildren.optJSONObject(0);
            r.post = c == null ? null : c.optJSONObject("data");
        }
        JSONObject commentListing = root.optJSONObject(1);
        JSONObject data = commentListing == null ? null : commentListing.optJSONObject("data");
        JSONArray children = data == null ? null : data.optJSONArray("children");
        if (children != null) flatten(children, 0, r.comments, postPermalink);
        return r;
    }

    private static void flatten(JSONArray children, int depth, List<CommentItem> out, String permalink) {
        for (int i = 0; i < children.length(); i++) {
            JSONObject child = children.optJSONObject(i);
            if (child == null) continue;
            String kind = child.optString("kind", "");
            JSONObject d = child.optJSONObject("data");
            if (d == null) continue;
            if ("more".equals(kind)) {
                CommentItem more = new CommentItem();
                more.isMore = true;
                more.depth = depth;
                more.moreCount = d.optInt("count", 0);
                more.id = d.optString("name", "");
                more.parentPermalink = permalink;
                if (more.moreCount > 0 || d.optJSONArray("children") != null) out.add(more);
                continue;
            }
            if (!"t1".equals(kind)) continue;
            CommentItem c = new CommentItem();
            c.id = d.optString("name", "");
            c.author = d.optString("author", "[deleted]");
            c.body = d.optString("body", "");
            c.bodyHtml = d.optString("body_html", "");
            c.score = d.optInt("score", 0);
            c.likes = d.isNull("likes") ? 0 : (d.optBoolean("likes") ? 1 : -1);
            c.depth = depth;
            c.createdUtc = (long) d.optDouble("created_utc", 0);
            c.submitter = d.optBoolean("is_submitter", false);
            c.stickied = d.optBoolean("stickied", false);
            c.scoreHidden = d.optBoolean("score_hidden", false);
            c.archived = d.optBoolean("archived", false);
            c.parentPermalink = d.optString("permalink", permalink);
            out.add(c);
            Object replies = d.opt("replies");
            if (replies instanceof JSONObject) {
                JSONObject rd = ((JSONObject) replies).optJSONObject("data");
                JSONArray rc = rd == null ? null : rd.optJSONArray("children");
                if (rc != null) flatten(rc, depth + 1, out, permalink);
            }
        }
    }

    /** Indices of comments hidden because an ancestor is collapsed. */
    public static boolean isHidden(List<CommentItem> list, int index) {
        CommentItem c = list.get(index);
        int depth = c.depth;
        for (int i = index - 1; i >= 0 && depth > 0; i--) {
            CommentItem p = list.get(i);
            if (p.depth < depth) {
                if (p.collapsed) return true;
                depth = p.depth;
            }
        }
        return false;
    }
}
