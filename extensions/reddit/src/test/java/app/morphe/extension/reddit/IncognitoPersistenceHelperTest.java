/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.After;
import org.junit.Test;

public class IncognitoPersistenceHelperTest {
    @After
    public void resetState() {
        IncognitoPersistenceHelper.setPersistenceEnabled(true);
        // Drain any pending explicit-exit flag.
        IncognitoPersistenceHelper.shouldBlockAutoExit();
    }

    @Test
    public void blocksAutoExitUnlessExplicitExitWasRequested() {
        IncognitoPersistenceHelper.setPersistenceEnabled(true);
        assertTrue(IncognitoPersistenceHelper.shouldBlockAutoExit());

        IncognitoPersistenceHelper.markExplicitExit();
        assertFalse(IncognitoPersistenceHelper.shouldBlockAutoExit());

        // Subsequent automatic exits are blocked again.
        assertTrue(IncognitoPersistenceHelper.shouldBlockAutoExit());
    }

    @Test
    public void allowsAutoExitWhenPersistenceIsDisabled() {
        IncognitoPersistenceHelper.setPersistenceEnabled(false);
        assertFalse(IncognitoPersistenceHelper.isPersistenceEnabled());
        assertFalse(IncognitoPersistenceHelper.shouldBlockAutoExit());
    }
}
