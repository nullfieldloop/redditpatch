/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.layout.filter

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.AppCompatibility
import app.morphe.patches.reddit.misc.extension.redditExtensionPatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.MethodReference

internal const val LISTING_CLASS = "Lcom/reddit/domain/model/listing/Listing;"
internal const val FEED_SUBREDDIT_FILTER = "Lapp/morphe/extension/reddit/FeedSubredditFilter;"
internal val LISTING_CTOR_PARAMS = listOf(
    "Ljava/util/List;", "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/String;", "Ljava/lang/String;",
    "Z", "Ljava/util/List;",
)

/** The full Listing(children, after, before, adDistance, geoFilter, hasRecommendations, uxExperiences) constructor. */
internal fun resolveListingConstructor(classes: Collection<ClassDef>): Method {
    val cls = classes.firstOrNull { it.type == LISTING_CLASS } ?: throw PatchException("Missing $LISTING_CLASS")
    val ctor = cls.methods.singleOrNull {
        it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == LISTING_CTOR_PARAMS
    } ?: throw PatchException("Expected unique Listing(List, String x4, Z, List) constructor")
    val first = ctor.instructions.firstOrNull()
    val superCall = (first as? ReferenceInstruction)?.reference as? MethodReference
    if (first?.opcode != Opcode.INVOKE_DIRECT || superCall?.name != "<init>") {
        throw PatchException("Listing constructor does not start with the super() call")
    }
    return ctor
}

@Suppress("unused")
val mainFeedSubredditFilterPatch = patch(
    name = "Subreddit filter in Home and Popular",
    description = "Hides posts from the subreddits on your r/all filter list in Reddit's own feeds too. " +
        "Can be switched off under redditpatch settings. Subreddit pages themselves are never filtered.",
    default = true,
) {
    compatibleWith(AppCompatibility.Reddit)
    dependsOn(redditExtensionPatch)

    execute {
        val listing = mutableClassDefBy(LISTING_CLASS)
        resolveListingConstructor(listOf(listing))
        val ctor = listing.methods.single {
            it.name == "<init>" && it.parameterTypes.map(CharSequence::toString) == LISTING_CTOR_PARAMS
        }
        ctor.addInstructions(
            1,
            """
                invoke-static { p1 }, $FEED_SUBREDDIT_FILTER->filterLinks(Ljava/util/List;)Ljava/util/List;
                move-result-object p1
            """.trimIndent(),
        )
    }
}
