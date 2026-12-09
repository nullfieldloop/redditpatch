/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.layout.density

import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.extensions.InstructionExtensions.replaceInstruction
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patcher.patch.stringOption
import app.morphe.patches.reddit.AppCompatibility
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.instruction.ReferenceInstruction
import com.android.tools.smali.dexlib2.iface.reference.FieldReference

internal const val LISTING_VIEW_MODE = "Lcom/reddit/listing/common/ListingViewMode;"
internal const val VIEW_MODE_REPOSITORY = "Lcom/reddit/listing/repository/a;"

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
    description = "Defaults new installs to Classic (compact) feed density while keeping Reddit's Default view switcher working.",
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

        // Only replace the default fallback (CARD -> CLASSIC) in RedditListingViewModeRepository.f()
        // so Reddit's built-in Settings -> Default view (Card / Classic) switcher continues to work freely.
        val repoCls = mutableClassDefBy(VIEW_MODE_REPOSITORY)
        val getDefaultMethod = repoCls.methods.firstOrNull {
            it.parameterTypes.isEmpty() && it.returnType == LISTING_VIEW_MODE
        } ?: throw PatchException("Could not find getDefaultViewMode() in $VIEW_MODE_REPOSITORY")

        val cardSgetIndex = getDefaultMethod.instructions.indexOfFirst { insn ->
            insn.opcode == Opcode.SGET_OBJECT &&
                (insn as? ReferenceInstruction)?.reference?.let { ref ->
                    ref is FieldReference && ref.definingClass == LISTING_VIEW_MODE && ref.name == "CARD"
                } == true
        }
        if (cardSgetIndex < 0) {
            throw PatchException("Could not find ListingViewMode.CARD fallback in $VIEW_MODE_REPOSITORY.${getDefaultMethod.name}")
        }
        val reg = (getDefaultMethod.instructions.elementAt(cardSgetIndex) as OneRegisterInstruction).registerA
        getDefaultMethod.replaceInstruction(
            cardSgetIndex,
            "sget-object v$reg, $LISTING_VIEW_MODE->$enumField:$LISTING_VIEW_MODE",
        )
    }
}
