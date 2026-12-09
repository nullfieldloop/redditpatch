/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import android.app.Activity;
import android.app.Application;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;

import java.lang.ref.WeakReference;

/**
 * Helper for surfacing and routing to true r/all in Reddit's Home feed pager tab bar.
 */
public final class RAllFeedHelper {
    public static final String R_ALL_LABEL = "r/all";
    private static final String POPULAR_TAB_CLASS =
        "com.reddit.feedslegacy.switcher.homepager.model.HomePagerScreenTab$PopularTab";

    private static volatile Context appContext;
    private static volatile WeakReference<Activity> currentActivityRef = new WeakReference<>(null);
    private static volatile boolean callbacksRegistered = false;
    private static volatile long lastLaunchMs = 0L;

    private RAllFeedHelper() {}

    public static void init(Context context) {
        if (context == null) return;
        Context app = context.getApplicationContext();
        appContext = app;
        if (!callbacksRegistered && app instanceof Application) {
            callbacksRegistered = true;
            ((Application) app).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
                @Override
                public void onActivityResumed(Activity activity) {
                    if (!(activity instanceof RAllActivity)) {
                        currentActivityRef = new WeakReference<>(activity);
                    }
                }

                @Override public void onActivityCreated(Activity a, Bundle b) {}
                @Override public void onActivityStarted(Activity a) {}
                @Override public void onActivityPaused(Activity a) {}
                @Override public void onActivityStopped(Activity a) {}
                @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
                @Override public void onActivityDestroyed(Activity a) {}
            });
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

    public static boolean maybeOpenTrueRAll(Object selectedTabUiModel) {
        return maybeOpenTrueRAll(selectedTabUiModel, null);
    }

    /**
     * When the user selects the r/all tab in HomePagerScreen, launches our native RIF-style
     * RAllActivity from the live foreground Activity (avoiding Android 17 background launch
     * blocks and Reddit 2026.49.0's redirect back to Home/For You).
     *
     * @return true if the selected tab was r/all and handled.
     */
    public static boolean maybeOpenTrueRAll(Object selectedTabUiModel, String bearerToken) {
        if (selectedTabUiModel == null) return false;
        String repr = selectedTabUiModel.toString();
        if (!repr.contains(R_ALL_LABEL) && !repr.contains("PopularTab")) {
            return false;
        }
        long now = System.currentTimeMillis();
        if (now - lastLaunchMs < 600L) {
            return true;
        }
        lastLaunchMs = now;
        try {
            Activity activity = currentActivityRef.get();
            if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
                Intent intent = new Intent(activity, RAllActivity.class);
                if (bearerToken != null && !bearerToken.isEmpty()) {
                    intent.putExtra(RAllActivity.EXTRA_BEARER_TOKEN, bearerToken);
                }
                activity.startActivity(intent);
                return true;
            }
            Context ctx = appContext;
            if (ctx != null) {
                Intent intent = new Intent(ctx, RAllActivity.class);
                if (bearerToken != null && !bearerToken.isEmpty()) {
                    intent.putExtra(RAllActivity.EXTRA_BEARER_TOKEN, bearerToken);
                }
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
                ctx.startActivity(intent);
                return true;
            }
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllFeedHelper", t);
        }
        return false;
    }
}
