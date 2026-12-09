/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import android.content.Context;
import android.content.SharedPreferences;

/**
 * Runtime preferences for redditpatch features, persisted in app-private SharedPreferences.
 */
public final class RedditPatchSettings {
    public static final String PREFS_NAME = "redditpatch_morphe_prefs";
    public static final String KEY_PERSISTENT_INCOGNITO = "persistent_incognito";
    public static final String KEY_SANITIZE_SHARE_LINKS = "sanitize_share_links";

    private static volatile SharedPreferences prefs;

    private RedditPatchSettings() {}

    public static void init(Context context) {
        if (context == null) return;
        RAllFeedHelper.init(context);
        IncognitoQuickToggleHelper.init(context);
        RifBottomToolbarHelper.init(context);
        SharedPreferences sp = context.getApplicationContext()
            .getSharedPreferences(PREFS_NAME, Context.MODE_PRIVATE);
        prefs = sp;
        IncognitoPersistenceHelper.setPersistenceEnabled(sp.getBoolean(KEY_PERSISTENT_INCOGNITO, true));
    }

    public static boolean isPersistentIncognitoEnabled() {
        SharedPreferences sp = prefs;
        return sp == null || sp.getBoolean(KEY_PERSISTENT_INCOGNITO, true);
    }

    public static void setPersistentIncognitoEnabled(boolean enabled) {
        IncognitoPersistenceHelper.setPersistenceEnabled(enabled);
        SharedPreferences sp = prefs;
        if (sp != null) {
            sp.edit().putBoolean(KEY_PERSISTENT_INCOGNITO, enabled).apply();
        }
    }

    public static boolean isSanitizeShareLinksEnabled() {
        SharedPreferences sp = prefs;
        return sp == null || sp.getBoolean(KEY_SANITIZE_SHARE_LINKS, true);
    }

    public static void setSanitizeShareLinksEnabled(boolean enabled) {
        SharedPreferences sp = prefs;
        if (sp != null) {
            sp.edit().putBoolean(KEY_SANITIZE_SHARE_LINKS, enabled).apply();
        }
    }
}
