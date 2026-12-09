/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.misc.incognito

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.AppCompatibility
import app.morphe.patches.reddit.misc.extension.redditExtensionPatch
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

internal const val INCOGNITO_NUX_CONTROLLER = "Lcom/reddit/incognito/nux/f;"
internal const val QUICK_TOGGLE_HELPER = "Lapp/morphe/extension/reddit/IncognitoQuickToggleHelper;"

internal data class QuickIncognitoToggleTargets(
    val nuxEligible: Method,
    val nuxShow: Method,
)

internal fun resolveQuickIncognitoToggleTargets(classes: Collection<ClassDef>): QuickIncognitoToggleTargets {
    val nuxCls = classes.firstOrNull { it.type == INCOGNITO_NUX_CONTROLLER }
        ?: throw PatchException("Missing incognito NUX controller: $INCOGNITO_NUX_CONTROLLER")

    val nuxEligible = nuxCls.methods.singleOrNull {
        it.name == "e" && it.parameterTypes.isEmpty() && it.returnType == "Z"
    } ?: throw PatchException("Expected unique incognito NUX eligibility method in $INCOGNITO_NUX_CONTROLLER")

    val nuxShow = nuxCls.methods.singleOrNull {
        it.name == "i" && it.parameterTypes.isEmpty() && it.returnType == "V"
    } ?: throw PatchException("Expected unique incognito NUX show method in $INCOGNITO_NUX_CONTROLLER")

    return QuickIncognitoToggleTargets(nuxEligible, nuxShow)
}

@Suppress("unused")
val quickIncognitoTogglePatch = patch(
    name = "Quick anonymous toggle",
    description = "Removes Anonymous (Incognito) NUX confirmation friction and wires a one-tap quick toggle bridge.",
    default = true,
) {
    compatibleWith(AppCompatibility.Reddit)
    dependsOn(redditExtensionPatch)

    execute {
        val nuxClass = mutableClassDefBy(INCOGNITO_NUX_CONTROLLER)

        val eligibleMethod = nuxClass.methods.firstOrNull {
            it.name == "e" && it.parameterTypes.isEmpty() && it.returnType == "Z"
        } ?: throw PatchException("Could not find incognito NUX eligibility method in $INCOGNITO_NUX_CONTROLLER")
        eligibleMethod.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return v0
            """.trimIndent(),
        )

        val showMethod = nuxClass.methods.firstOrNull {
            it.name == "i" && it.parameterTypes.isEmpty() && it.returnType == "V"
        } ?: throw PatchException("Could not find incognito NUX show method in $INCOGNITO_NUX_CONTROLLER")
        showMethod.addInstructions(0, "return-void")
    }
}
