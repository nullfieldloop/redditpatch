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
import android.content.SharedPreferences;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;

/**
 * Helper for surfacing and routing to true r/all in Reddit's Home feed pager tab bar.
 *
 * <p>Navigation model:
 * <ul>
 *   <li>Selecting the r/all tab opens {@link RAllActivity}; the tab you came from is remembered.</li>
 *   <li>Opening a post from r/all marks a pending return. When Reddit's Home pager re-attaches after the post
 *       is closed, r/all is reopened (if "Return to r/all after posts" is enabled, the default).</li>
 *   <li>Leaving r/all explicitly switches the Home pager back to the remembered tab, so Popular is never left
 *       showing under an "r/all" label.</li>
 * </ul>
 */
public final class RAllFeedHelper {
    public static final String R_ALL_LABEL = "r/all";
    private static final String POPULAR_TAB_CLASS =
        "com.reddit.feedslegacy.switcher.homepager.model.HomePagerScreenTab$PopularTab";
    private static final String POPULAR_TAB_ID = "popular";
    private static final String DEFAULT_TAB_ID = "home";

    static final String PREFS_NAME = "redditpatch_rall_nav";
    static final String KEY_RETURN_TO_RALL = "return_to_rall_after_posts";
    private static final long RETURN_WINDOW_MS = 60L * 60L * 1000L;

    /** HomePagerScreen.Z5(String): selects a Home pager tab by id (Reddit 2026.49.0). */
    private static final String SELECT_TAB_METHOD = "Z5";
    /** HomePagerScreenPresenter field holding its view (the HomePagerScreen). */
    private static final String PRESENTER_VIEW_FIELD = "b";
    /** HomePagerScreenTabUiModel field holding the tab id ("home", "popular", ...). */
    private static final String TAB_ID_FIELD = "a";

    private static volatile Context appContext;
    private static volatile WeakReference<Activity> currentActivityRef = new WeakReference<>(null);
    private static volatile WeakReference<Object> homePagerScreenRef = new WeakReference<>(null);
    private static volatile boolean callbacksRegistered = false;
    private static volatile long lastLaunchMs = 0L;
    private static volatile String lastNonRAllTabId = DEFAULT_TAB_ID;
    private static volatile long pendingReturnSinceMs = 0L;
    private static volatile Handler mainHandler;

    private static Handler main() {
        Handler h = mainHandler;
        if (h == null) {
            h = new Handler(Looper.getMainLooper());
            mainHandler = h;
        }
        return h;
    }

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

    // region Settings

    private static SharedPreferences navPrefs() {
        Context ctx = appContext;
        return ctx == null ? null : ctx.getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
    }

    public static boolean isReturnToRAllEnabled() {
        SharedPreferences sp = navPrefs();
        return sp == null || sp.getBoolean(KEY_RETURN_TO_RALL, true);
    }

    public static void setReturnToRAllEnabled(boolean enabled) {
        SharedPreferences sp = navPrefs();
        if (sp != null) sp.edit().putBoolean(KEY_RETURN_TO_RALL, enabled).apply();
        if (!enabled) pendingReturnSinceMs = 0L;
    }

    // endregion

    // region Hooks

    /** Backwards-compatible entry point (older patch builds pass only the selected tab). */
    public static boolean maybeOpenTrueRAll(Object selectedTabUiModel) {
        return maybeOpenTrueRAll(null, null, selectedTabUiModel);
    }

    /**
     * Hooked at the start of HomePagerScreenPresenter's tab-selected callback. When the user selects the
     * r/all tab, launches {@link RAllActivity} from the live foreground Activity and swallows the selection.
     *
     * @return true if the selected tab was r/all and handled.
     */
    public static boolean maybeOpenTrueRAll(Object presenter, Object previousTab, Object selectedTabUiModel) {
        captureHomePager(presenter);
        if (selectedTabUiModel == null) return false;
        if (!isRAllTab(selectedTabUiModel)) {
            String id = tabId(selectedTabUiModel);
            if (id != null) lastNonRAllTabId = id;
            return false;
        }
        String prev = tabId(previousTab);
        if (prev != null && !POPULAR_TAB_ID.equals(prev)) lastNonRAllTabId = prev;
        launchRAll(false);
        return true;
    }

    /**
     * Hooked at the start of HomePagerScreen.onAttach. Fires whenever Reddit's Home pager becomes visible again,
     * e.g. after closing a post that was opened from r/all.
     */
    public static void onHomePagerAttached(Object homePagerScreen) {
        if (homePagerScreen != null) homePagerScreenRef = new WeakReference<>(homePagerScreen);
        long since = pendingReturnSinceMs;
        if (since == 0L) return;
        pendingReturnSinceMs = 0L;
        if (!isReturnToRAllEnabled() || System.currentTimeMillis() - since > RETURN_WINDOW_MS) return;
        // Let the pop transition finish before covering Home with r/all again.
        main().postDelayed(() -> launchRAll(true), 150L);
    }

    // endregion

    // region Called from RAllActivity

    /** Called right before RAllActivity opens a post/subreddit in Reddit. */
    static void markOpeningFromRAll() {
        pendingReturnSinceMs = isReturnToRAllEnabled() ? System.currentTimeMillis() : 0L;
    }

    /** Called when the user leaves r/all on purpose (back / ←): return Home's pager to the previous tab. */
    static void onExplicitExit() {
        pendingReturnSinceMs = 0L;
        final String target = lastNonRAllTabId == null ? DEFAULT_TAB_ID : lastNonRAllTabId;
        main().post(() -> selectHomeTab(target));
        // Retry once after Home has resumed, in case the pager wasn't attached yet.
        main().postDelayed(() -> selectHomeTab(target), 400L);
    }

    // endregion

    private static void launchRAll(boolean returning) {
        long now = System.currentTimeMillis();
        if (now - lastLaunchMs < 600L) return;
        lastLaunchMs = now;
        // Make sure opening r/all (which stops Reddit's own screens) can't auto-exit an Incognito session.
        IncognitoQuickToggleHelper.syncPersistenceWithLiveSession();
        try {
            Activity activity = currentActivityRef.get();
            Intent intent;
            if (activity != null && !activity.isFinishing() && !activity.isDestroyed()) {
                intent = new Intent(activity, RAllActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                intent.putExtra(RAllActivity.EXTRA_RETURNING, returning);
                activity.startActivity(intent);
                activity.overridePendingTransition(0, 0);
                return;
            }
            Context ctx = appContext;
            if (ctx != null) {
                intent = new Intent(ctx, RAllActivity.class);
                intent.addFlags(Intent.FLAG_ACTIVITY_NEW_TASK | Intent.FLAG_ACTIVITY_REORDER_TO_FRONT);
                intent.putExtra(RAllActivity.EXTRA_RETURNING, returning);
                ctx.startActivity(intent);
            }
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllFeedHelper", t);
        }
    }

    private static void captureHomePager(Object presenter) {
        if (presenter == null) return;
        try {
            Field f = presenter.getClass().getDeclaredField(PRESENTER_VIEW_FIELD);
            f.setAccessible(true);
            Object view = f.get(presenter);
            if (view != null) homePagerScreenRef = new WeakReference<>(view);
        } catch (Throwable ignored) {
        }
    }

    private static void selectHomeTab(String tabId) {
        Object screen = homePagerScreenRef.get();
        if (screen == null || tabId == null) return;
        try {
            Method m = findMethod(screen.getClass(), SELECT_TAB_METHOD, String.class);
            if (m != null) m.invoke(screen, tabId);
        } catch (Throwable t) {
            CrashLogHelper.logException("RAllFeedHelper", t);
        }
    }

    private static Method findMethod(Class<?> cls, String name, Class<?>... params) {
        for (Class<?> c = cls; c != null; c = c.getSuperclass()) {
            try {
                Method m = c.getDeclaredMethod(name, params);
                m.setAccessible(true);
                return m;
            } catch (NoSuchMethodException ignored) {
            }
        }
        return null;
    }

    static boolean isRAllTab(Object tabUiModel) {
        if (tabUiModel == null) return false;
        String id = tabId(tabUiModel);
        if (POPULAR_TAB_ID.equals(id)) return true;
        String repr = String.valueOf(tabUiModel);
        return repr.contains(R_ALL_LABEL) || repr.contains("PopularTab");
    }

    static String tabId(Object tabUiModel) {
        if (tabUiModel == null) return null;
        try {
            Field f = tabUiModel.getClass().getDeclaredField(TAB_ID_FIELD);
            f.setAccessible(true);
            Object v = f.get(tabUiModel);
            return v instanceof String ? (String) v : null;
        } catch (Throwable ignored) {
            return null;
        }
    }
}
