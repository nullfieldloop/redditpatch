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
            out.add(fromData(d, depth, permalink));
            Object replies = d.opt("replies");
            if (replies instanceof JSONObject) {
                JSONObject rd = ((JSONObject) replies).optJSONObject("data");
                JSONArray rc = rd == null ? null : rd.optJSONArray("children");
                if (rc != null) flatten(rc, depth + 1, out, permalink);
            }
        }
    }

    static CommentItem fromData(JSONObject d, int depth, String permalink) {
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
        return c;
    }

    /**
     * Parses the /api/comment (api_type=json) response into the new comment, or throws with Reddit's
     * error message (e.g. rate limit) so it can be shown to the user.
     */
    public static CommentItem parsePosted(String json, int depth) throws Exception {
        JSONObject root = new JSONObject(json).optJSONObject("json");
        if (root == null) throw new IllegalStateException("Unexpected response from Reddit");
        JSONArray errors = root.optJSONArray("errors");
        if (errors != null && errors.length() > 0) {
            JSONArray first = errors.optJSONArray(0);
            String msg = first == null ? errors.toString() : first.optString(1, first.optString(0, "Error"));
            throw new IllegalStateException(msg);
        }
        JSONObject data = root.optJSONObject("data");
        JSONArray things = data == null ? null : data.optJSONArray("things");
        JSONObject thing = things == null ? null : things.optJSONObject(0);
        JSONObject d = thing == null ? null : thing.optJSONObject("data");
        if (d == null) throw new IllegalStateException("Reddit didn't return the new comment");
        CommentItem c = fromData(d, depth, "");
        c.likes = 1;
        return c;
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
