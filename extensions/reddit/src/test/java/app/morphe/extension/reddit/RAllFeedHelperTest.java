/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.extension.reddit;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class RAllFeedHelperTest {
    @Test
    public void preservesNonPopularTabTitles() {
        assertEquals("Home", RAllFeedHelper.resolveTabTitle("Home", new Object()));
        assertEquals("Latest", RAllFeedHelper.resolveTabTitle("Latest", null));
    }
}
