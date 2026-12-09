/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.layout.navigation

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.document
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.AppCompatibility
import app.morphe.patches.reddit.misc.extension.redditExtensionPatch
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method
import org.w3c.dom.Element

internal const val POPULAR_HOME_TAB_VARIANT = "Lcom/reddit/feeds/features/delegates/PopularHomeTabVariant;"
internal const val HOME_PAGER_TAB_UI_MODEL = "Lcom/reddit/feedslegacy/switcher/homepager/model/HomePagerScreenTabUiModel;"
internal const val R_ALL_HELPER = "Lapp/morphe/extension/reddit/RAllFeedHelper;"
internal const val R_ALL_ACTIVITY_NAME = "app.morphe.extension.reddit.RAllActivity"

internal data class RestoreRAllTargets(
    val isTabShown: Method,
    val canBeLandingTab: Method,
    val tabUiModelInit: Method,
)

internal fun resolveRestoreRAllTargets(classes: Collection<ClassDef>): RestoreRAllTargets {
    val byType = classes.associateBy { it.type }

    val variantCls = byType[POPULAR_HOME_TAB_VARIANT]
        ?: throw PatchException("Missing PopularHomeTabVariant: $POPULAR_HOME_TAB_VARIANT")
    val isTabShown = variantCls.methods.singleOrNull {
        it.name == "isTabShown" && it.parameterTypes.isEmpty() && it.returnType == "Z"
    } ?: throw PatchException("Expected unique isTabShown()Z in $POPULAR_HOME_TAB_VARIANT")
    val canBeLandingTab = variantCls.methods.singleOrNull {
        it.name == "canBeLandingTab" && it.parameterTypes.isEmpty() && it.returnType == "Z"
    } ?: throw PatchException("Expected unique canBeLandingTab()Z in $POPULAR_HOME_TAB_VARIANT")

    val uiModelCls = byType[HOME_PAGER_TAB_UI_MODEL]
        ?: throw PatchException("Missing HomePagerScreenTabUiModel: $HOME_PAGER_TAB_UI_MODEL")
    val tabUiModelInit = uiModelCls.methods.singleOrNull {
        it.name == "<init>" &&
            it.parameterTypes.size == 5 &&
            it.parameterTypes[1].toString() == "Ljava/lang/String;" &&
            it.parameterTypes[3].toString() == "Lcom/reddit/feedslegacy/switcher/homepager/model/HomePagerScreenTab;"
    } ?: throw PatchException("Expected unique 5-arg constructor in $HOME_PAGER_TAB_UI_MODEL")

    return RestoreRAllTargets(isTabShown, canBeLandingTab, tabUiModelInit)
}

@Suppress("unused")
val restoreRAllPatch = patch(
    name = "Restore r/all feed",
    description = "Forces the Popular/All home pager tab to always be shown, allows it as a landing tab, and surfaces it as r/all.",
    default = true,
) {
    compatibleWith(AppCompatibility.Reddit)
    dependsOn(redditExtensionPatch)

    execute {
        val variantClass = mutableClassDefBy(POPULAR_HOME_TAB_VARIANT)
        for (methodName in listOf("isTabShown", "canBeLandingTab")) {
            val method = variantClass.methods.firstOrNull {
                it.name == methodName && it.parameterTypes.isEmpty() && it.returnType == "Z"
            } ?: throw PatchException("Could not find $methodName()Z in $POPULAR_HOME_TAB_VARIANT")
            method.addInstructions(
                0,
                """
                    const/4 v0, 0x1
                    return v0
                """.trimIndent(),
            )
        }

        val uiModelClass = mutableClassDefBy(HOME_PAGER_TAB_UI_MODEL)
        val initMethod = uiModelClass.methods.firstOrNull {
            it.name == "<init>" &&
                it.parameterTypes.size == 5 &&
                it.parameterTypes[1].toString() == "Ljava/lang/String;" &&
                it.parameterTypes[3].toString() == "Lcom/reddit/feedslegacy/switcher/homepager/model/HomePagerScreenTab;"
        } ?: throw PatchException("Could not find 5-arg constructor in $HOME_PAGER_TAB_UI_MODEL")

        initMethod.addInstructions(
            0,
            """
                invoke-static { p2, p4 }, $R_ALL_HELPER->resolveTabTitle(Ljava/lang/String;Ljava/lang/Object;)Ljava/lang/String;
                move-result-object p2
            """.trimIndent(),
        )

        // Route selection of the r/all tab to Reddit's internal deep-link handler for https://www.reddit.com/r/all.
        val pagerPresenter = mutableClassDefBy(HOME_PAGER_PRESENTER)
        val onTabSelected = pagerPresenter.methods.firstOrNull {
            it.name == "k" &&
                it.parameterTypes.size == 4 &&
                it.parameterTypes[0].toString() == HOME_PAGER_TAB_UI_MODEL &&
                it.returnType == "V"
        } ?: throw PatchException("Could not find tab selection method k(...) in $HOME_PAGER_PRESENTER")

        // p1 is the previous tab (nullable); p2 is the newly selected tab.
        onTabSelected.addInstructions(
            0,
            """
                invoke-static { p2 }, $R_ALL_HELPER->maybeOpenTrueRAll(Ljava/lang/Object;)Z
                move-result v0
                if-eqz v0, :continue_tab_select
                return-void
                :continue_tab_select
                nop
            """.trimIndent(),
        )

        document("AndroidManifest.xml").use { manifest ->
            val application = manifest.getElementsByTagName("application").item(0) as? Element
                ?: throw PatchException("AndroidManifest.xml has no <application> element.")

            val activities = manifest.getElementsByTagName("activity")
            var alreadyRegistered = false
            for (i in 0 until activities.length) {
                val el = activities.item(i) as? Element ?: continue
                if (el.getAttribute("android:name") == R_ALL_ACTIVITY_NAME) {
                    alreadyRegistered = true
                    break
                }
            }
            if (!alreadyRegistered) {
                val activity = manifest.createElement("activity")
                activity.setAttribute("android:name", R_ALL_ACTIVITY_NAME)
                activity.setAttribute("android:label", "r/all")
                activity.setAttribute("android:exported", "true")
                activity.setAttribute("android:launchMode", "singleTask")
                activity.setAttribute("android:theme", "@android:style/Theme.DeviceDefault.NoActionBar")

                val intentFilter = manifest.createElement("intent-filter")
                val action = manifest.createElement("action")
                action.setAttribute("android:name", "android.intent.action.VIEW")
                intentFilter.appendChild(action)

                val catDefault = manifest.createElement("category")
                catDefault.setAttribute("android:name", "android.intent.category.DEFAULT")
                intentFilter.appendChild(catDefault)

                val catBrowsable = manifest.createElement("category")
                catBrowsable.setAttribute("android:name", "android.intent.category.BROWSABLE")
                intentFilter.appendChild(catBrowsable)

                val data = manifest.createElement("data")
                data.setAttribute("android:scheme", "redditpatch")
                data.setAttribute("android:host", "oauth")
                intentFilter.appendChild(data)

                activity.appendChild(intentFilter)
                application.appendChild(activity)
            }
        }
    }
}
