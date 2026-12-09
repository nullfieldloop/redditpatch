/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Tracks whether the user explicitly requested exiting Anonymous (Incognito) browsing
 * so automatic backgrounding/inactivity timeouts do not exit Incognito unexpectedly.
 */
public final class IncognitoPersistenceHelper {
    private static final AtomicBoolean EXPLICIT_EXIT_REQUESTED = new AtomicBoolean(false);
    private static final AtomicBoolean PERSISTENCE_ENABLED = new AtomicBoolean(true);

    private IncognitoPersistenceHelper() {}

    public static void setPersistenceEnabled(boolean enabled) {
        PERSISTENCE_ENABLED.set(enabled);
    }

    public static boolean isPersistenceEnabled() {
        return PERSISTENCE_ENABLED.get();
    }

    /**
     * Called when the user explicitly toggles Anonymous/Incognito mode off.
     */
    public static void markExplicitExit() {
        EXPLICIT_EXIT_REQUESTED.set(true);
    }

    /**
     * Returns true if automatic incognito teardown should be suppressed.
     */
    public static boolean shouldBlockAutoExit() {
        if (!PERSISTENCE_ENABLED.get()) {
            return false;
        }
        return !EXPLICIT_EXIT_REQUESTED.getAndSet(false);
    }
}
