/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.layout.media

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.AppCompatibility
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

internal const val AUTOPLAY_PREVIEWS_OPTION = "Lcom/reddit/accessibility/AutoplayVideoPreviewsOption;"
internal const val VIDEO_AUTOPLAY_FLAG = "Lcom/reddit/domain/media/model/VideoAutoPlaySettingsFlag;"

internal data class DisableAutoplayTargets(
    val previewValueOf: Method,
    val flagValueOf: Method,
)

internal fun resolveDisableAutoplayTargets(classes: Collection<ClassDef>): DisableAutoplayTargets {
    val byType = classes.associateBy { it.type }

    val previewCls = byType[AUTOPLAY_PREVIEWS_OPTION]
        ?: throw PatchException("Missing AutoplayVideoPreviewsOption: $AUTOPLAY_PREVIEWS_OPTION")
    val previewValueOf = previewCls.methods.singleOrNull {
        it.name == "valueOf" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;")
    } ?: throw PatchException("Expected unique valueOf(String) in $AUTOPLAY_PREVIEWS_OPTION")

    val flagCls = byType[VIDEO_AUTOPLAY_FLAG]
        ?: throw PatchException("Missing VideoAutoPlaySettingsFlag: $VIDEO_AUTOPLAY_FLAG")
    val flagValueOf = flagCls.methods.singleOrNull {
        it.name == "valueOf" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;")
    } ?: throw PatchException("Expected unique valueOf(String) in $VIDEO_AUTOPLAY_FLAG")

    return DisableAutoplayTargets(previewValueOf, flagValueOf)
}

@Suppress("unused")
val disableAutoplayPatch = patch(
    name = "Disable video autoplay",
    description = "Disables video and GIF autoplay by default (forces Never).",
    default = true,
) {
    compatibleWith(AppCompatibility.Reddit)

    execute {
        val previewClass = mutableClassDefBy(AUTOPLAY_PREVIEWS_OPTION)
        val previewMethod = previewClass.methods.firstOrNull {
            it.name == "valueOf" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;")
        } ?: throw PatchException("Could not find valueOf(String) in $AUTOPLAY_PREVIEWS_OPTION")
        previewMethod.addInstructions(
            0,
            """
                sget-object v0, $AUTOPLAY_PREVIEWS_OPTION->Never:$AUTOPLAY_PREVIEWS_OPTION
                return-object v0
            """.trimIndent(),
        )

        val flagClass = mutableClassDefBy(VIDEO_AUTOPLAY_FLAG)
        val flagMethod = flagClass.methods.firstOrNull {
            it.name == "valueOf" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;")
        } ?: throw PatchException("Could not find valueOf(String) in $VIDEO_AUTOPLAY_FLAG")
        flagMethod.addInstructions(
            0,
            """
                sget-object v0, $VIDEO_AUTOPLAY_FLAG->NEVER:$VIDEO_AUTOPLAY_FLAG
                return-object v0
            """.trimIndent(),
        )
    }
}
