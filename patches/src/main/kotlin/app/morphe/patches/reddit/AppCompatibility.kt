/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit

import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object AppCompatibility {
    internal val Reddit = Compatibility(
        name = "Reddit",
        packageName = "com.reddit.frontpage",
        targets = listOf(AppTarget(version = "2026.49.0", minSdk = 32)),
    )
}
