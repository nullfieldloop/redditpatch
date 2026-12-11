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

    @Test
    public void navigationBarShowsRefreshAndAnonWithinMorpheLimit() {
        int shown = 0;
        boolean inbox = false;
        for (String tab : MorpheDefaults.RECOMMENDED_NAVIGATION_BAR.split(",")) {
            if (tab.startsWith("-")) continue;
            // Reddit has one of UnifiedInbox / Inbox, never both.
            if (tab.endsWith("Inbox")) { if (inbox) continue; inbox = true; }
            shown++;
        }
        assertTrue("Morphe shows at most 5 tabs", shown <= 5);
        assertTrue(MorpheDefaults.RECOMMENDED_NAVIGATION_BAR.startsWith("Home,Answers,Games,Profile,-"));
    }
}
