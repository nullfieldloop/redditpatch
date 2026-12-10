/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import android.app.Activity;
import android.app.Application;
import android.app.Fragment;
import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.preference.Preference;
import android.preference.PreferenceCategory;
import android.preference.PreferenceFragment;
import android.preference.PreferenceGroup;
import android.preference.PreferenceScreen;
import android.preference.SwitchPreference;
import android.view.View;
import android.widget.ListAdapter;
import android.widget.ListView;

import java.lang.reflect.Method;

/**
 * Puts every redditpatch toggle on a "redditpatch" page inside the Morphe settings screen
 * (Reddit Settings → Morphe), so all patch settings live in one place.
 *
 * Morphe's screen is Reddit's WebBrowserActivity opened with initial_url "Morphe"; it hosts a
 * PreferenceFragment that Morphe builds itself. This adds the page at runtime once that fragment
 * is ready, so it works whichever patch bundle is applied first. Without the Morphe bundle,
 * {@link #openSettings} falls back to redditpatch's standalone {@link MorpheSettingsActivity}.
 */
public final class MorpheSettingsBridge {
    static final String PAGE_KEY = "redditpatch_settings_page";
    static final String EXTRA_OPEN_PAGE = "redditpatch_open_settings_page";
    private static final String WEB_BROWSER_ACTIVITY = "com.reddit.webembed.browser.WebBrowserActivity";
    private static final String EXTRA_INITIAL_URL = "com.reddit.extra.initial_url";
    private static final String MORPHE_SETTINGS_URL = "Morphe";
    private static final String MORPHE_HOOK_CLASS = "app.morphe.extension.reddit.settings.RedditActivityHook";
    private static final String MORPHE_STYLE_CLASS =
        "app.morphe.extension.reddit.settings.preference.RedditSettingsStyle";

    private static volatile boolean registered;
    private static Handler handler;

    private MorpheSettingsBridge() {}

    private static Handler main() {
        if (handler == null) handler = new Handler(Looper.getMainLooper());
        return handler;
    }

    public static void init(Context context) {
        if (registered || context == null) return;
        Context app = context.getApplicationContext();
        if (!(app instanceof Application)) return;
        registered = true;
        ((Application) app).registerActivityLifecycleCallbacks(new Application.ActivityLifecycleCallbacks() {
            @Override
            public void onActivityResumed(Activity activity) {
                if (isMorpheSettingsActivity(activity)) inject(activity, 0);
            }

            @Override public void onActivityCreated(Activity a, Bundle b) {}
            @Override public void onActivityStarted(Activity a) {}
            @Override public void onActivityPaused(Activity a) {}
            @Override public void onActivityStopped(Activity a) {}
            @Override public void onActivitySaveInstanceState(Activity a, Bundle b) {}
            @Override public void onActivityDestroyed(Activity a) {}
        });
    }

    static boolean isMorpheBundlePresent(Context context) {
        try {
            Class.forName(MORPHE_HOOK_CLASS, false, context.getClassLoader());
            return true;
        } catch (Throwable t) {
            return false;
        }
    }

    /** Opens the redditpatch settings page: inside Morphe settings when available, else the standalone screen. */
    public static void openSettings(Activity from) {
        try {
            if (isMorpheBundlePresent(from)) {
                Intent intent = new Intent();
                intent.setClassName(from, WEB_BROWSER_ACTIVITY);
                intent.putExtra(EXTRA_INITIAL_URL, MORPHE_SETTINGS_URL);
                intent.putExtra(EXTRA_OPEN_PAGE, true);
                from.startActivity(intent);
                return;
            }
        } catch (Throwable t) {
            CrashLogHelper.logException("MorpheSettingsBridge", t);
        }
        from.startActivity(new Intent(from, MorpheSettingsActivity.class));
    }

    private static boolean isMorpheSettingsActivity(Activity activity) {
        try {
            Intent intent = activity.getIntent();
            return WEB_BROWSER_ACTIVITY.equals(activity.getClass().getName()) && intent != null
                && MORPHE_SETTINGS_URL.equals(intent.getStringExtra(EXTRA_INITIAL_URL));
        } catch (Throwable t) {
            return false;
        }
    }

    private static void inject(Activity activity, int attempt) {
        if (activity.isFinishing() || activity.isDestroyed()) return;
        try {
            PreferenceFragment fragment = null;
            for (Fragment f : activity.getFragmentManager().getFragments()) {
                if (f instanceof PreferenceFragment) {
                    fragment = (PreferenceFragment) f;
                    break;
                }
            }
            PreferenceScreen root = fragment == null ? null : fragment.getPreferenceScreen();
            if (root == null) {
                if (attempt < 10) main().postDelayed(() -> inject(activity, attempt + 1), 100L);
                return;
            }
            PreferenceScreen page = (PreferenceScreen) root.findPreference(PAGE_KEY);
            if (page == null) {
                page = buildPage(activity, fragment, root);
            } else {
                refreshPage(page);
            }
            Intent intent = activity.getIntent();
            if (intent.getBooleanExtra(EXTRA_OPEN_PAGE, false)) {
                intent.removeExtra(EXTRA_OPEN_PAGE);
                final PreferenceScreen target = page;
                final PreferenceScreen r = root;
                main().postDelayed(() -> openPage(activity, r, target), 150L);
            }
        } catch (Throwable t) {
            CrashLogHelper.logException("MorpheSettingsBridge", t);
        }
    }

    private static PreferenceScreen buildPage(Activity ctx, PreferenceFragment fragment, PreferenceScreen root) {
        PreferenceScreen page = fragment.getPreferenceManager().createPreferenceScreen(ctx);
        page.setKey(PAGE_KEY);
        page.setTitle("redditpatch");
        page.setSummary("r/all, Incognito, RIF toolbar, feed & crash logs");
        root.addPreference(page);

        PreferenceCategory rall = category(ctx, page, "r/all");
        sw(ctx, rall, "rall_separate_tab", "Bring back Popular",
            "Keep the Popular tab and add r/all as its own tab (experimental). Restart Reddit to apply.",
            RAllFeedHelper.isSeparateTabEnabled(), RAllFeedHelper::setSeparateTabEnabled);
        sw(ctx, rall, "rall_open_inside", "Open posts inside r/all",
            "Comments, videos, images and voting without leaving r/all",
            RAllFeedHelper.isOpenPostsInsideEnabled(), RAllFeedHelper::setOpenPostsInsideEnabled);
        sw(ctx, rall, "rall_return", "Return to r/all after posts",
            "After closing a post opened in Reddit, go back to r/all",
            RAllFeedHelper.isReturnToRAllEnabled(), RAllFeedHelper::setReturnToRAllEnabled);

        PreferenceCategory privacy = category(ctx, page, "Privacy");
        sw(ctx, privacy, "persistent_incognito", "Persistent Anonymous (Incognito) browsing",
            "Stay in Incognito until you turn it off yourself",
            RedditPatchSettings.isPersistentIncognitoEnabled(), RedditPatchSettings::setPersistentIncognitoEnabled);
        sw(ctx, privacy, "sanitize_share_links", "Sanitize share links",
            "Strip tracking parameters from shared links",
            RedditPatchSettings.isSanitizeShareLinksEnabled(), RedditPatchSettings::setSanitizeShareLinksEnabled);

        PreferenceCategory layout = category(ctx, page, "Layout");
        sw(ctx, layout, "rif_bottom_toolbar", "RIF bottom toolbar",
            "Refresh & Incognito tabs in the bottom bar",
            RedditPatchSettings.isRifBottomToolbarEnabled(), RedditPatchSettings::setRifBottomToolbarEnabled);
        sw(ctx, layout, "hide_drawer_clutter", "Hide drawer clutter",
            "Hide Games and Recently Visited in the side drawer",
            RedditPatchSettings.isHideDrawerClutterEnabled(), RedditPatchSettings::setHideDrawerClutterEnabled);
        sw(ctx, layout, "compact_feed", "Classic/Compact feed density", null,
            RedditPatchSettings.isCompactFeedEnabled(), RedditPatchSettings::setCompactFeedEnabled);
        sw(ctx, layout, "disable_autoplay", "Disable video & GIF autoplay", null,
            RedditPatchSettings.isDisableAutoplayEnabled(), RedditPatchSettings::setDisableAutoplayEnabled);

        PreferenceCategory diag = category(ctx, page, "Diagnostics");
        Preference logs = new Preference(ctx);
        logs.setKey("redditpatch_crash_logs");
        logs.setTitle("Crash & exception logs");
        logs.setSummary("View, copy or clear redditpatch logs");
        logs.setOnPreferenceClickListener(p -> {
            ctx.startActivity(new Intent(ctx, MorpheSettingsActivity.class));
            return true;
        });
        diag.addPreference(logs);

        decorate(fragment, root);
        return page;
    }

    private interface Setter {
        void set(boolean value);
    }

    private static PreferenceCategory category(Context ctx, PreferenceGroup parent, String title) {
        PreferenceCategory c = new PreferenceCategory(ctx);
        c.setTitle(title);
        parent.addPreference(c);
        return c;
    }

    private static void sw(Context ctx, PreferenceGroup parent, String key, String title, String summary,
                           boolean checked, Setter setter) {
        SwitchPreference s = new SwitchPreference(ctx);
        s.setKey("redditpatch_" + key);
        s.setPersistent(false);
        s.setTitle(title);
        if (summary != null) s.setSummary(summary);
        parent.addPreference(s);
        s.setChecked(checked);
        s.setOnPreferenceChangeListener((p, value) -> {
            setter.set(Boolean.TRUE.equals(value));
            return true;
        });
    }

    /** Re-reads values that may have been changed elsewhere (e.g. from the r/all ⋮ menu). */
    private static void refreshPage(PreferenceScreen page) {
        setChecked(page, "rall_separate_tab", RAllFeedHelper.isSeparateTabEnabled());
        setChecked(page, "rall_open_inside", RAllFeedHelper.isOpenPostsInsideEnabled());
        setChecked(page, "rall_return", RAllFeedHelper.isReturnToRAllEnabled());
        setChecked(page, "persistent_incognito", RedditPatchSettings.isPersistentIncognitoEnabled());
    }

    private static void setChecked(PreferenceScreen page, String key, boolean value) {
        Preference p = page.findPreference("redditpatch_" + key);
        if (p instanceof SwitchPreference) ((SwitchPreference) p).setChecked(value);
    }

    /** Gives the new sub-page Morphe's toolbar/styling, the same way Morphe decorates its own pages. */
    private static void decorate(PreferenceFragment fragment, PreferenceScreen root) {
        try {
            Class<?> style = Class.forName(MORPHE_STYLE_CLASS, true, fragment.getClass().getClassLoader());
            Object modern = style.getMethod("isModernStyle").invoke(null);
            if (!Boolean.TRUE.equals(modern)) return;
            for (Class<?> c = fragment.getClass(); c != null; c = c.getSuperclass()) {
                try {
                    Method m = c.getDeclaredMethod("addSubPageToolbars", PreferenceGroup.class);
                    m.setAccessible(true);
                    m.invoke(fragment, root);
                    return;
                } catch (NoSuchMethodException ignored) {
                }
            }
        } catch (Throwable t) {
            CrashLogHelper.logException("MorpheSettingsBridge", t);
        }
    }

    private static void openPage(Activity activity, PreferenceScreen root, PreferenceScreen page) {
        try {
            ListView list = activity.findViewById(android.R.id.list);
            if (list == null) return;
            ListAdapter adapter = list.getAdapter();
            if (adapter == null) return;
            for (int i = 0; i < adapter.getCount(); i++) {
                if (adapter.getItem(i) == page) {
                    View child = list.getChildAt(i - list.getFirstVisiblePosition());
                    list.performItemClick(child, i, adapter.getItemId(i));
                    return;
                }
            }
        } catch (Throwable t) {
            CrashLogHelper.logException("MorpheSettingsBridge", t);
        }
    }
}
