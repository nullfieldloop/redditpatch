/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.ad

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.AppCompatibility

private const val FEED_AD_CONVERTER_A = "Lcom/reddit/ads/impl/feeds/converters/a;"
private const val FEED_AD_CONVERTER_B = "Lcom/reddit/ads/impl/feeds/converters/b;"
private const val COMMENT_AD_VIEW_MODEL = "Lcom/reddit/comments/elements/commentad/CommentAdViewModel;"

@Suppress("unused")
val hideAdsPatch = patch(
    name = "Hide ads",
    description = "Hides promoted feed posts and in-thread comment ads.",
    default = true,
) {
    compatibleWith(AppCompatibility.Reddit)

    execute {
        // Short-circuit feed ad converters so promoted posts are never converted into feed items.
        for (converterType in listOf(FEED_AD_CONVERTER_A, FEED_AD_CONVERTER_B)) {
            val converterClass = mutableClassDefBy(converterType)
            val convertMethod = converterClass.methods.firstOrNull {
                it.name == "a" && it.parameterTypes.size == 2 && it.returnType != "V"
            } ?: throw PatchException("Could not find feed ad converter method in $converterType")

            convertMethod.addInstructions(
                0,
                """
                    const/4 v0, 0x0
                    return-object v0
                """.trimIndent(),
            )
        }

        // Short-circuit comment ad ViewModel loading so comment ads are never fetched or shown.
        val commentAdVm = mutableClassDefBy(COMMENT_AD_VIEW_MODEL)
        val loadMethod = commentAdVm.methods.firstOrNull {
            it.parameterTypes.size == 1 && it.returnType == "Ljava/lang/Object;"
        } ?: throw PatchException("Could not find comment ad load method in $COMMENT_AD_VIEW_MODEL")

        loadMethod.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return-object v0
            """.trimIndent(),
        )
    }
}
