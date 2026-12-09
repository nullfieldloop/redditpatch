/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import android.content.Context;
import android.content.Intent;
import android.net.Uri;

/**
 * Helper for surfacing and routing to true r/all in Reddit's Home feed pager tab bar.
 */
public final class RAllFeedHelper {
    public static final String R_ALL_LABEL = "r/all";
    private static final String R_ALL_URL = "https://www.reddit.com/r/all";
    private static final String POPULAR_TAB_CLASS =
        "com.reddit.feedslegacy.switcher.homepager.model.HomePagerScreenTab$PopularTab";

    private static volatile Context appContext;
    private static volatile long lastLaunchMs = 0L;

    private RAllFeedHelper() {}

    public static void init(Context context) {
        if (context != null) {
            appContext = context.getApplicationContext();
        }
    }

    /**
     * Replaces the Popular tab's display title with "r/all", leaving all other tabs unchanged.
     */
    public static String resolveTabTitle(String originalTitle, Object tab) {
        if (tab != null && POPULAR_TAB_CLASS.equals(tab.getClass().getName())) {
            return R_ALL_LABEL;
        }
        return originalTitle;
    }

    /**
     * When the user selects the r/all tab in HomePagerScreen, routes to Reddit's
     * internal deep-link handler for https://www.reddit.com/r/all (true r/all feed).
     */
    public static void maybeOpenTrueRAll(Object selectedTabUiModel) {
        if (selectedTabUiModel == null) return;
        String repr = selectedTabUiModel.toString();
        if (!repr.contains(R_ALL_LABEL) && !repr.contains("PopularTab")) {
            return;
        }
        Context ctx = appContext;
        if (ctx == null) return;
        long now = System.currentTimeMillis();
        if (now - lastLaunchMs < 800L) {
            return;
        }
        lastLaunchMs = now;
        try {
            Intent intent = new Intent(Intent.ACTION_VIEW, Uri.parse(R_ALL_URL));
            intent.setPackage(ctx.getPackageName());
            intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
            ctx.startActivity(intent);
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllFeedHelper", t);
        }
    }
}
