/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.layout.media

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.extensions.InstructionExtensions.instructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.AppCompatibility
import app.morphe.patches.reddit.misc.extension.redditExtensionPatch
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.instruction.OneRegisterInstruction
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

internal const val AUTOPLAY_PREVIEWS_OPTION = "Lcom/reddit/accessibility/AutoplayVideoPreviewsOption;"
internal const val VIDEO_AUTOPLAY_FLAG = "Lcom/reddit/domain/media/model/VideoAutoPlaySettingsFlag;"
internal const val MEDIA_AUTOPLAY_USECASE = "Lcom/reddit/domain/media/usecase/f;"
internal const val PREVIEW_AUTOPLAY_GETTER = "Lyed0;"
internal const val DOMAIN_LINK = "Lcom/reddit/domain/model/Link;"
internal const val AUTOPLAY_SETTINGS = "Lapp/morphe/extension/reddit/RedditPatchSettings;"

// Returns the forced value only while the "Disable video & GIF autoplay" switch is on; otherwise falls through to
// Reddit's own code. v0 is a local in both target methods (3 and 4 registers, 1 for parameters).
private fun forcedReturn(type: String, value: String) = """
    invoke-static {}, $AUTOPLAY_SETTINGS->isDisableAutoplayEnabled()Z
    move-result v0
    if-eqz v0, :reddit_autoplay
    sget-object v0, $type->$value:$type
    return-object v0
    :reddit_autoplay
    nop
""".trimIndent()

internal data class DisableAutoplayTargets(
    val mediaAutoplayGetter: Method,
    val previewAutoplayGetter: Method,
    val linkPdpAutoplay: Method,
)

internal fun resolveDisableAutoplayTargets(classes: Collection<ClassDef>): DisableAutoplayTargets {
    val byType = classes.associateBy { it.type }

    val useCaseCls = byType[MEDIA_AUTOPLAY_USECASE]
        ?: throw PatchException("Missing media autoplay use-case: $MEDIA_AUTOPLAY_USECASE")
    val mediaAutoplayGetter = useCaseCls.methods.singleOrNull {
        it.name == "a" && it.parameterTypes.isEmpty() && it.returnType == VIDEO_AUTOPLAY_FLAG
    } ?: throw PatchException("Expected unique a()VideoAutoPlaySettingsFlag in $MEDIA_AUTOPLAY_USECASE")

    val previewCls = byType[PREVIEW_AUTOPLAY_GETTER]
        ?: throw PatchException("Missing preview autoplay getter: $PREVIEW_AUTOPLAY_GETTER")
    val previewAutoplayGetter = previewCls.methods.singleOrNull {
        it.name == "f" &&
            it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;") &&
            it.returnType == AUTOPLAY_PREVIEWS_OPTION
    } ?: throw PatchException("Expected unique f(String)AutoplayVideoPreviewsOption in $PREVIEW_AUTOPLAY_GETTER")

    val linkCls = byType[DOMAIN_LINK]
        ?: throw PatchException("Missing domain Link model: $DOMAIN_LINK")
    val linkPdpAutoplay = linkCls.methods.singleOrNull {
        it.name == "isPdpAutoplayAllowed" && it.parameterTypes.isEmpty() && it.returnType == "Z"
    } ?: throw PatchException("Expected unique isPdpAutoplayAllowed()Z in $DOMAIN_LINK")

    return DisableAutoplayTargets(mediaAutoplayGetter, previewAutoplayGetter, linkPdpAutoplay)
}

@Suppress("unused")
val disableAutoplayPatch = patch(
    name = "Disable video autoplay",
    description = "Stops videos and GIF previews playing by themselves in feeds and on post pages. Can be switched off " +
        "in redditpatch settings.",
    default = true,
) {
    compatibleWith(AppCompatibility.Reddit)
    dependsOn(redditExtensionPatch)

    execute {
        val useCaseClass = mutableClassDefBy(MEDIA_AUTOPLAY_USECASE)
        val useCaseMethod = useCaseClass.methods.firstOrNull {
            it.name == "a" && it.parameterTypes.isEmpty() && it.returnType == VIDEO_AUTOPLAY_FLAG
        } ?: throw PatchException("Could not find a()VideoAutoPlaySettingsFlag in $MEDIA_AUTOPLAY_USECASE")
        useCaseMethod.addInstructions(0, forcedReturn(VIDEO_AUTOPLAY_FLAG, "NEVER"))

        val previewClass = mutableClassDefBy(PREVIEW_AUTOPLAY_GETTER)
        val previewMethod = previewClass.methods.firstOrNull {
            it.name == "f" &&
                it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;") &&
                it.returnType == AUTOPLAY_PREVIEWS_OPTION
        } ?: throw PatchException("Could not find f(String)AutoplayVideoPreviewsOption in $PREVIEW_AUTOPLAY_GETTER")
        previewMethod.addInstructions(0, forcedReturn(AUTOPLAY_PREVIEWS_OPTION, "Never"))

        val linkClass = mutableClassDefBy(DOMAIN_LINK)
        val linkMethod = linkClass.methods.firstOrNull {
            it.name == "isPdpAutoplayAllowed" && it.parameterTypes.isEmpty() && it.returnType == "Z"
        } ?: throw PatchException("Could not find isPdpAutoplayAllowed()Z in $DOMAIN_LINK")
        // isPdpAutoplayAllowed() is just `iget-boolean v0, p0, ...; return v0` with v0 == p0 (one register), so
        // there is no spare register: filter the value right before it is returned instead.
        val linkInsns = linkMethod.instructions.toList()
        if (linkInsns.size != 2 || linkInsns[0].opcode != Opcode.IGET_BOOLEAN || linkInsns[1].opcode != Opcode.RETURN) {
            throw PatchException("Unexpected isPdpAutoplayAllowed()Z body in $DOMAIN_LINK")
        }
        val resultReg = (linkInsns[1] as OneRegisterInstruction).registerA
        linkMethod.addInstructions(
            1,
            """
                invoke-static { v$resultReg }, $AUTOPLAY_SETTINGS->filterPdpAutoplay(Z)Z
                move-result v$resultReg
            """.trimIndent(),
        )
    }
}
