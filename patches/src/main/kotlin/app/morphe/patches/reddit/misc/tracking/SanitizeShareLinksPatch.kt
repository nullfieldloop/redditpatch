/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.misc.tracking

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.AppCompatibility
import app.morphe.patches.reddit.misc.extension.redditExtensionPatch

private const val SHARE_LINK_FACTORY = "Lcom/reddit/sharing/custom/url/a;"
private const val SANITIZER_HELPER = "Lapp/morphe/extension/reddit/ShareLinkSanitizer;"

@Suppress("unused")
val sanitizeShareLinksPatch = patch(
    name = "Sanitize share links",
    description = "Strips tracking parameters and bypasses /s/ share redirect wrappers to output clean canonical Reddit URLs.",
    default = true,
) {
    compatibleWith(AppCompatibility.Reddit)
    dependsOn(redditExtensionPatch)

    execute {
        val factoryClass = mutableClassDefBy(SHARE_LINK_FACTORY)
        // ShareLinkFactory.getShortUrl(url: String, ..., continuation: ContinuationImpl): Object
        val getShortUrlMethod = factoryClass.methods.firstOrNull {
            it.name == "c" &&
                it.parameterTypes.size == 3 &&
                it.parameterTypes[0].toString() == "Ljava/lang/String;" &&
                it.returnType == "Ljava/lang/Object;"
        } ?: throw PatchException("Could not find ShareLinkFactory.getShortUrl in $SHARE_LINK_FACTORY")

        getShortUrlMethod.addInstructions(
            0,
            """
                invoke-static { p1 }, $SANITIZER_HELPER->sanitizeUrl(Ljava/lang/String;)Ljava/lang/String;
                move-result-object v0
                return-object v0
            """.trimIndent(),
        )
    }
}
