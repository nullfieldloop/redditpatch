/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import java.util.concurrent.atomic.AtomicBoolean;
import org.junit.After;
import org.junit.Test;

public class IncognitoQuickToggleHelperTest {
    @After
    public void cleanup() {
        IncognitoQuickToggleHelper.registerToggleAction(null);
        IncognitoQuickToggleHelper.setIncognitoActive(false);
        IncognitoPersistenceHelper.setPersistenceEnabled(true);
        IncognitoPersistenceHelper.shouldBlockAutoExit();
    }

    @Test
    public void triggersRegisteredActionAndMarksExplicitExitWhenActive() {
        AtomicBoolean invoked = new AtomicBoolean(false);
        Runnable action = () -> invoked.set(true);

        assertFalse(IncognitoQuickToggleHelper.isQuickToggleReady());
        assertFalse(IncognitoQuickToggleHelper.triggerQuickToggle());

        IncognitoQuickToggleHelper.registerToggleAction(action);
        IncognitoQuickToggleHelper.setIncognitoActive(true);
        assertTrue(IncognitoQuickToggleHelper.isQuickToggleReady());
        assertTrue(IncognitoQuickToggleHelper.triggerQuickToggle());
        assertTrue(invoked.get());
        // Exiting via quick toggle must allow PersistentIncognitoPatch to exit cleanly.
        assertFalse(IncognitoPersistenceHelper.shouldBlockAutoExit());
    }
}
