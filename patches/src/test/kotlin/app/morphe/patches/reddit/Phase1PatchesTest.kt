/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit

import app.morphe.patches.reddit.ad.hideAdsPatch
import app.morphe.patches.reddit.misc.incognito.persistentIncognitoPatch
import app.morphe.patches.reddit.misc.incognito.quickIncognitoTogglePatch
import app.morphe.patches.reddit.misc.tracking.disableTelemetryPatch
import app.morphe.patches.reddit.misc.tracking.sanitizeShareLinksPatch
import kotlin.test.Test
import kotlin.test.assertEquals
import kotlin.test.assertTrue

class Phase1PatchesTest {
    @Test
    fun `phase 1 core patches are enabled by default`() {
        assertEquals("Hide ads", hideAdsPatch.name)
        assertTrue(hideAdsPatch.default)

        assertEquals("Sanitize share links", sanitizeShareLinksPatch.name)
        assertTrue(sanitizeShareLinksPatch.default)

        assertEquals("Disable ad telemetry", disableTelemetryPatch.name)
        assertTrue(disableTelemetryPatch.default)

        assertEquals("Persistent anonymous browsing", persistentIncognitoPatch.name)
        assertTrue(persistentIncognitoPatch.default)

        assertEquals("Quick anonymous toggle", quickIncognitoTogglePatch.name)
        assertTrue(quickIncognitoTogglePatch.default)
    }
}
