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

internal const val ACCOUNT_PICKER_VM = "Lcom/reddit/screens/accountpicker/compose/AccountPickerViewModel;"
internal const val INCOGNITO_EXIT_USECASE = "Lcom/reddit/incognito/domain/e;"
internal const val INCOGNITO_HELPER = "Lapp/morphe/extension/reddit/IncognitoPersistenceHelper;"

internal data class PersistentIncognitoTargets(
    val toggleMethod: Method,
    val exitMethod: Method,
)

internal fun resolvePersistentIncognitoTargets(classes: Collection<ClassDef>): PersistentIncognitoTargets {
    val byType = classes.associateBy { it.type }
    val accountPickerVm = byType[ACCOUNT_PICKER_VM]
        ?: throw PatchException("Missing AccountPickerViewModel class: $ACCOUNT_PICKER_VM")
    val toggleMethod = accountPickerVm.methods.singleOrNull {
        it.name == "O" &&
            it.parameterTypes.size == 2 &&
            it.parameterTypes[1].toString() == "Z"
    } ?: throw PatchException("Expected unique AccountPickerViewModel incognito toggle method in $ACCOUNT_PICKER_VM")

    val exitUseCase = byType[INCOGNITO_EXIT_USECASE]
        ?: throw PatchException("Missing incognito exit use-case class: $INCOGNITO_EXIT_USECASE")
    val exitMethod = exitUseCase.methods.singleOrNull {
        it.name == "a" && it.parameterTypes.isEmpty() && it.returnType == "V"
    } ?: throw PatchException("Expected unique incognito exit method in $INCOGNITO_EXIT_USECASE")

    return PersistentIncognitoTargets(toggleMethod, exitMethod)
}

@Suppress("unused")
val persistentIncognitoPatch = patch(
    name = "Persistent anonymous browsing",
    description = "Keeps Anonymous (Incognito) browsing enabled across backgrounding and timeouts until explicitly turned off.",
    default = true,
) {
    compatibleWith(AppCompatibility.Reddit)
    dependsOn(redditExtensionPatch)

    execute {
        // Mark explicit user-initiated exit when the user toggles Incognito in AccountPickerViewModel.
        val accountPickerVm = mutableClassDefBy(ACCOUNT_PICKER_VM)
        val toggleMethod = accountPickerVm.methods.firstOrNull {
            it.name == "O" &&
                it.parameterTypes.size == 2 &&
                it.parameterTypes[1].toString() == "Z"
        } ?: throw PatchException("Could not find AccountPickerViewModel incognito toggle method in $ACCOUNT_PICKER_VM")

        toggleMethod.addInstructions(
            0,
            """
                if-nez p1, :skip_explicit_exit
                invoke-static {}, $INCOGNITO_HELPER->markExplicitExit()V
                :skip_explicit_exit
                nop
            """.trimIndent(),
        )

        // Guard automatic incognito exit use-case unless the user explicitly requested it.
        val exitUseCase = mutableClassDefBy(INCOGNITO_EXIT_USECASE)
        val exitMethod = exitUseCase.methods.firstOrNull {
            it.name == "a" && it.parameterTypes.isEmpty() && it.returnType == "V"
        } ?: throw PatchException("Could not find incognito exit method in $INCOGNITO_EXIT_USECASE")

        exitMethod.addInstructions(
            0,
            """
                invoke-static {}, $INCOGNITO_HELPER->shouldBlockAutoExit()Z
                move-result v0
                if-eqz v0, :allow_exit
                return-void
                :allow_exit
                nop
            """.trimIndent(),
        )
    }
}
