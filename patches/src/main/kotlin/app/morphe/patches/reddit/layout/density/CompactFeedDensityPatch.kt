/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.layout.density

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.addInstructionsWithLabels
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.stringOption
import app.morphe.patches.reddit.AppCompatibility
import app.morphe.patches.reddit.misc.extension.redditExtensionPatch
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

internal const val LISTING_VIEW_MODE = "Lcom/reddit/listing/common/ListingViewMode;"
internal const val SETTINGS_CLASS = "Lapp/morphe/extension/reddit/RedditPatchSettings;"

internal fun resolveListingViewModeToEnum(classes: Collection<ClassDef>): Method {
    val cls = classes.firstOrNull { it.type == LISTING_VIEW_MODE }
        ?: throw PatchException("Missing ListingViewMode: $LISTING_VIEW_MODE")
    return cls.methods.singleOrNull {
        it.name == "toEnum" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;")
    } ?: throw PatchException("Expected unique toEnum(String) in $LISTING_VIEW_MODE")
}

@Suppress("unused")
val compactFeedDensityPatch = patch(
    name = "Compact feed density",
    description = "Forces RIF-style Compact or Classic feed density instead of oversized Card view.",
    default = true,
) {
    dependsOn(redditExtensionPatch)
    compatibleWith(AppCompatibility.Reddit)

    val modeOption = stringOption(
        key = "feed-density",
        default = "CLASSIC",
        values = mapOf(
            "Classic (RIF-style, recommended)" to "CLASSIC",
            "Compact (experimental)" to "COMPACT",
        ),
        title = "Feed density",
        description = "Choose Classic (RIF-style, recommended for Compose UI) or Compact (experimental).",
        required = true,
    )

    execute {
        val enumField = when (modeOption.value?.trim()?.uppercase()) {
            "COMPACT" -> "COMPACT"
            else -> "CLASSIC"
        }
        val overrideCode = """
            invoke-static {}, $SETTINGS_CLASS->isCompactFeedEnabled()Z
            move-result v0
            if-eqz v0, :cond_default_density
            sget-object v0, $LISTING_VIEW_MODE->$enumField:$LISTING_VIEW_MODE
            return-object v0
            :cond_default_density
            nop
        """.trimIndent()

        val cls = mutableClassDefBy(LISTING_VIEW_MODE)
        val toEnum = cls.methods.firstOrNull {
            it.name == "toEnum" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;")
        } ?: throw PatchException("Could not find toEnum(String) in $LISTING_VIEW_MODE")
        toEnum.addInstructionsWithLabels(0, overrideCode)

        // Reddit 2026.49.0's RedditListingViewModeRepository calls ListingViewMode.Companion.b(String)
        // directly (bypassing the @JvmStatic bridge on ListingViewMode). Hook Companion's converter too.
        val companionType = cls.staticFields.firstOrNull { it.name == "Companion" }?.type
        if (companionType != null) {
            val companionCls = mutableClassDefBy(companionType)
            val companionToEnum = companionCls.methods.firstOrNull {
                it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;") &&
                    it.returnType == LISTING_VIEW_MODE
            }
            companionToEnum?.addInstructionsWithLabels(0, overrideCode)
        }
    }
}
