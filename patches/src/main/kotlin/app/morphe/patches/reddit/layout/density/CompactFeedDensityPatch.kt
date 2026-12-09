/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.layout.density

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.stringOption
import app.morphe.patches.reddit.AppCompatibility
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

internal const val LISTING_VIEW_MODE = "Lcom/reddit/listing/common/ListingViewMode;"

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
        val cls = mutableClassDefBy(LISTING_VIEW_MODE)
        val toEnum = cls.methods.firstOrNull {
            it.name == "toEnum" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;")
        } ?: throw PatchException("Could not find toEnum(String) in $LISTING_VIEW_MODE")

        toEnum.addInstructions(
            0,
            """
                sget-object v0, $LISTING_VIEW_MODE->$enumField:$LISTING_VIEW_MODE
                return-object v0
            """.trimIndent(),
        )
    }
}
