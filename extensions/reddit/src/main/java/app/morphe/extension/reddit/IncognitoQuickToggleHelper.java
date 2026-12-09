/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import java.lang.ref.WeakReference;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Holds a lightweight weak reference to the active incognito toggle handler and
 * tracks current incognito state so quick-toggle shortcuts can flip Anonymous mode
 * in one tap without navigating through Profile -> Account Switcher.
 */
public final class IncognitoQuickToggleHelper {
    private static final AtomicBoolean INCOGNITO_ACTIVE = new AtomicBoolean(false);
    private static volatile WeakReference<Runnable> toggleActionRef = new WeakReference<>(null);

    private IncognitoQuickToggleHelper() {}

    public static void registerToggleAction(Runnable action) {
        toggleActionRef = new WeakReference<>(action);
    }

    public static boolean isQuickToggleReady() {
        return toggleActionRef.get() != null;
    }

    public static void setIncognitoActive(boolean active) {
        INCOGNITO_ACTIVE.set(active);
    }

    public static boolean isIncognitoActive() {
        return INCOGNITO_ACTIVE.get();
    }

    /**
     * Triggers the registered one-tap toggle action if available.
     * When exiting incognito, marks an explicit exit so PersistentIncognitoPatch allows it.
     */
    public static boolean triggerQuickToggle() {
        Runnable action = toggleActionRef.get();
        if (action == null) {
            return false;
        }
        if (INCOGNITO_ACTIVE.get()) {
            IncognitoPersistenceHelper.markExplicitExit();
        }
        action.run();
        return true;
    }
}
