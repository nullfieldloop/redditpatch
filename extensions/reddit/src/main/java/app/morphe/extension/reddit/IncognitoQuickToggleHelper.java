/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import java.lang.ref.WeakReference;
import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.concurrent.atomic.AtomicBoolean;

/**
 * Holds lightweight references to Reddit's live RedditSessionManager (com.reddit.session.h)
 * and Session so one-tap toolbar controls genuinely toggle Anonymous (Incognito) browsing
 * without navigating through Profile -> Account Switcher.
 */
public final class IncognitoQuickToggleHelper {
    private static final AtomicBoolean INCOGNITO_ACTIVE = new AtomicBoolean(false);
    private static volatile WeakReference<Runnable> toggleActionRef = new WeakReference<>(null);
    private static volatile WeakReference<Object> sessionManagerRef = new WeakReference<>(null);
    private static volatile WeakReference<Object> nuxControllerRef = new WeakReference<>(null);

    private IncognitoQuickToggleHelper() {}

    public static void registerToggleAction(Runnable action) {
        toggleActionRef = new WeakReference<>(action);
    }

    public static void registerSessionManager(Object sessionManager) {
        if (sessionManager != null) {
            sessionManagerRef = new WeakReference<>(sessionManager);
        }
    }

    public static void registerNuxController(Object nuxController) {
        if (nuxController != null) {
            nuxControllerRef = new WeakReference<>(nuxController);
        }
    }

    public static boolean isQuickToggleReady() {
        return toggleActionRef.get() != null || sessionManagerRef.get() != null;
    }

    public static void setIncognitoActive(boolean active) {
        INCOGNITO_ACTIVE.set(active);
    }

    /**
     * Reads live Session.isIncognito() if available, falling back to cached state.
     */
    public static boolean isIncognitoActive() {
        Object nux = nuxControllerRef.get();
        if (nux != null) {
            try {
                Field dField = nux.getClass().getField("d");
                Object session = dField.get(nux);
                if (session != null) {
                    Method isIncog = session.getClass().getMethod("isIncognito");
                    Object res = isIncog.invoke(session);
                    if (res instanceof Boolean) {
                        boolean live = (Boolean) res;
                        INCOGNITO_ACTIVE.set(live);
                        return live;
                    }
                }
            } catch (Throwable ignored) {
                // Fall through to cached state.
            }
        }
        return INCOGNITO_ACTIVE.get();
    }

    /**
     * Triggers a genuine one-tap Incognito enter/exit via Reddit's RedditSessionManager
     * (com.reddit.session.h.D(InternalSessionEvent)), or falls back to a registered Runnable.
     */
    public static boolean triggerQuickToggle() {
        Runnable action = toggleActionRef.get();
        if (action != null) {
            if (isIncognitoActive()) {
                IncognitoPersistenceHelper.markExplicitExit();
            }
            action.run();
            return true;
        }

        Object sessionManager = sessionManagerRef.get();
        if (sessionManager == null) {
            return false;
        }

        boolean currentlyIncognito = isIncognitoActive();
        try {
            ClassLoader cl = sessionManager.getClass().getClassLoader();
            Class<?> eventFactory = Class.forName("tko0", false, cl);
            Class<?> eventClass = Class.forName("com.reddit.session.mode.event.InternalSessionEvent", false, cl);
            Method dispatchEvent = sessionManager.getClass().getMethod("D", eventClass);

            Object event;
            if (!currentlyIncognito) {
                IncognitoPersistenceHelper.setUserIncognitoEnabled(true);
                Method enterBuilder = eventFactory.getMethod("d", String.class, boolean.class);
                event = enterBuilder.invoke(null, "quick_toggle", false);
                INCOGNITO_ACTIVE.set(true);
            } else {
                IncognitoPersistenceHelper.markExplicitExit();
                IncognitoPersistenceHelper.setUserIncognitoEnabled(false);
                Method exitBuilder = eventFactory.getMethod("g", int.class, String.class, boolean.class);
                event = exitBuilder.invoke(null, 1, null, false);
                INCOGNITO_ACTIVE.set(false);
            }

            dispatchEvent.invoke(sessionManager, event);
            return true;
        } catch (Throwable t) {
            CrashLogHelper.logException("IncognitoQuickToggleHelper", t);
            return false;
        }
    }
}
