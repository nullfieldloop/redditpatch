/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.layout.clutter

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.AppCompatibility
import app.morphe.patches.reddit.misc.extension.redditExtensionPatch
import com.android.tools.smali.dexlib2.AccessFlags
import com.android.tools.smali.dexlib2.Opcode
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

internal const val RECENTLY_VISITED_PRESENTER = "Lcom/reddit/screens/drawer/community/recentlyvisited/a;"
internal const val COMMUNITY_DRAWER_RECENT_DELEGATE = "Lcom/reddit/screens/drawer/community/f;"
internal const val COMMUNITY_DRAWER_PRESENTER = "Lcom/reddit/screens/drawer/community/c;"
internal const val DRAWER_CLUTTER_HELPER = "Lapp/morphe/extension/reddit/DrawerClutterHelper;"

internal data class HideClutterTargets(
    val recentlyVisitedLoad: Method,
    val drawerRecentRefresh: Method,
)

internal fun resolveHideClutterTargets(classes: Collection<ClassDef>): HideClutterTargets {
    val byType = classes.associateBy { it.type }

    val rvPresenter = byType[RECENTLY_VISITED_PRESENTER]
        ?: throw PatchException("Missing RecentlyVisited presenter: $RECENTLY_VISITED_PRESENTER")
    val recentlyVisitedLoad = rvPresenter.methods.singleOrNull {
        it.name == "O" && it.parameterTypes.isEmpty() && it.returnType == "V"
    } ?: throw PatchException("Expected unique RecentlyVisited load method in $RECENTLY_VISITED_PRESENTER")

    val drawerDelegate = byType[COMMUNITY_DRAWER_RECENT_DELEGATE]
        ?: throw PatchException("Missing community drawer recent delegate: $COMMUNITY_DRAWER_RECENT_DELEGATE")
    val drawerRecentRefresh = drawerDelegate.methods.singleOrNull {
        it.name == "a" && it.parameterTypes.isEmpty() && it.returnType == "V"
    } ?: throw PatchException("Expected unique drawer recent refresh method in $COMMUNITY_DRAWER_RECENT_DELEGATE")

    return HideClutterTargets(recentlyVisitedLoad, drawerRecentRefresh)
}

@Suppress("unused")
val hideClutterPatch = patch(
    name = "Hide UI clutter",
    description = "Suppresses Games on Reddit, Reddit Pro, and Recently Visited clutter from the community drawer.",
    default = true,
) {
    compatibleWith(AppCompatibility.Reddit)
    dependsOn(redditExtensionPatch)

    execute {
        val rvPresenter = mutableClassDefBy(RECENTLY_VISITED_PRESENTER)
        val rvMethod = rvPresenter.methods.firstOrNull {
            it.name == "O" && it.parameterTypes.isEmpty() && it.returnType == "V"
        } ?: throw PatchException("Could not find RecentlyVisited load method in $RECENTLY_VISITED_PRESENTER")
        rvMethod.addInstructions(0, "return-void")

        val drawerDelegate = mutableClassDefBy(COMMUNITY_DRAWER_RECENT_DELEGATE)
        val drawerMethod = drawerDelegate.methods.firstOrNull {
            it.name == "a" && it.parameterTypes.isEmpty() && it.returnType == "V"
        } ?: throw PatchException("Could not find drawer recent refresh method in $COMMUNITY_DRAWER_RECENT_DELEGATE")
        drawerMethod.addInstructions(0, "return-void")

        val drawerPresenter = mutableClassDefBy(COMMUNITY_DRAWER_PRESENTER)
        val buildDrawerList = drawerPresenter.methods.firstOrNull {
            it.name == "V" &&
                it.parameterTypes.size == 2 &&
                it.parameterTypes[0].toString() == "Lkotlin/collections/builders/ListBuilder;" &&
                it.returnType == "V"
        } ?: throw PatchException("Could not find drawer list builder V(ListBuilder, Z)V in $COMMUNITY_DRAWER_PRESENTER")

        val listParamReg = if (AccessFlags.STATIC.isSet(buildDrawerList.accessFlags)) "p0" else "p1"
        val instructions = buildDrawerList.implementation?.instructions?.toList().orEmpty()
        val returnIndices = instructions.mapIndexedNotNull { idx, insn ->
            if (insn.opcode == Opcode.RETURN_VOID) idx else null
        }
        for (retIdx in returnIndices.asReversed()) {
            buildDrawerList.addInstructions(
                retIdx,
                """
                    invoke-static { $listParamReg }, $DRAWER_CLUTTER_HELPER->filterDrawerItems(Ljava/util/List;)V
                """.trimIndent(),
            )
        }
    }
}
