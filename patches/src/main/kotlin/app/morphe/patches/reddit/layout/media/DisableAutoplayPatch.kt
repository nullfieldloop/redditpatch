/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.layout.media

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.AppCompatibility
import app.morphe.patches.reddit.shared.allClasses
import app.morphe.patches.reddit.shared.mutable
import app.morphe.patches.reddit.shared.params
import app.morphe.patches.reddit.shared.singleMethod
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

internal const val AUTOPLAY_PREVIEWS_OPTION = "Lcom/reddit/accessibility/AutoplayVideoPreviewsOption;"
internal const val VIDEO_AUTOPLAY_FLAG = "Lcom/reddit/domain/media/model/VideoAutoPlaySettingsFlag;"
internal const val MEDIA_AUTOPLAY_USECASE = "Lcom/reddit/domain/media/usecase/f;"
internal const val DOMAIN_LINK = "Lcom/reddit/domain/model/Link;"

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

    // The getter lives in an obfuscated grab-bag class (yed0 in build 2649050, joo in 2649001), so find it by
    // signature: the only (String)AutoplayVideoPreviewsOption method besides the enum's own valueOf.
    val previewAutoplayGetter = classes.singleMethod("preview autoplay getter (String)AutoplayVideoPreviewsOption") { cls, m ->
        cls.type != AUTOPLAY_PREVIEWS_OPTION && m.params == listOf("Ljava/lang/String;") &&
            m.returnType == AUTOPLAY_PREVIEWS_OPTION
    }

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
    description = "Stops videos and GIF previews playing by themselves in feeds and on post pages.",
    default = true,
) {
    compatibleWith(AppCompatibility.Reddit)

    execute {
        val targets = resolveDisableAutoplayTargets(allClasses())
        val useCaseMethod = mutable(targets.mediaAutoplayGetter)
        useCaseMethod.addInstructions(
            0,
            """
                sget-object v0, $VIDEO_AUTOPLAY_FLAG->NEVER:$VIDEO_AUTOPLAY_FLAG
                return-object v0
            """.trimIndent(),
        )

        val previewMethod = mutable(targets.previewAutoplayGetter)
        previewMethod.addInstructions(
            0,
            """
                sget-object v0, $AUTOPLAY_PREVIEWS_OPTION->Never:$AUTOPLAY_PREVIEWS_OPTION
                return-object v0
            """.trimIndent(),
        )

        val linkMethod = mutable(targets.linkPdpAutoplay)
        linkMethod.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return v0
            """.trimIndent(),
        )
    }
}
