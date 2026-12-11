/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertTrue;

import org.junit.Test;

public class MorpheDefaultsTest {
    @Test
    public void writesOnlyOnFirstLaunchWithMorpheAndNoUserChoice() {
        assertTrue(MorpheDefaults.shouldWrite(false, true, false));
        assertFalse(MorpheDefaults.shouldWrite(true, true, false));
        assertFalse(MorpheDefaults.shouldWrite(false, false, false));
        assertFalse(MorpheDefaults.shouldWrite(false, true, true));
    }

    @Test
    public void recommendsHomeFeedTabs() {
        assertEquals("morphe_home_feed_tabs", MorpheDefaults.RECOMMENDED[0][0]);
        assertEquals("true", MorpheDefaults.RECOMMENDED[0][1]);
        assertEquals("HOME_FEED_TABS", MorpheDefaults.RECOMMENDED[0][2]);
    }
}
