/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit

import app.morphe.patcher.patch.AppTarget
import app.morphe.patcher.patch.Compatibility

object AppCompatibility {
    internal const val REDDIT_VERSION = "2026.49.0"

    /*
     * Reddit shipped 2026.49.0 as more than one build, obfuscated differently: 2649050 (APKMirror's "3arch, 6dpi"
     * bundle) and 2649001 (arm64 only, the one Morphe Manager's "Help me find it" leads to). The patches find their
     * targets by shape, so both work and no build code is pinned: pinning one would also stop "Help me find it"
     * from finding a download, because Morphe's download lookup does not know these build codes.
     */
    internal val Reddit = Compatibility(
        name = "Reddit",
        packageName = "com.reddit.frontpage",
        targets = listOf(
            AppTarget(
                version = REDDIT_VERSION,
                minSdk = 32,
                description = "Tested with builds 2649050 and 2649001.",
            ),
        ),
    )
}
