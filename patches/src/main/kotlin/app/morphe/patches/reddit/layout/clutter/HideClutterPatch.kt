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
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

internal const val STREAK_POPUPS_VM = "Lcom/reddit/achievements/navbar/StreakPopupsViewModel;"
internal const val RECENTLY_VISITED_PRESENTER = "Lcom/reddit/screens/drawer/community/recentlyvisited/a;"
internal const val COMMUNITY_DRAWER_RECENT_DELEGATE = "Lcom/reddit/screens/drawer/community/f;"

internal data class HideClutterTargets(
    val streakPopupLoad: Method,
    val recentlyVisitedLoad: Method,
    val drawerRecentRefresh: Method,
)

internal fun resolveHideClutterTargets(classes: Collection<ClassDef>): HideClutterTargets {
    val byType = classes.associateBy { it.type }

    val streakVm = byType[STREAK_POPUPS_VM]
        ?: throw PatchException("Missing StreakPopupsViewModel: $STREAK_POPUPS_VM")
    val streakPopupLoad = streakVm.methods.singleOrNull {
        it.name == "N" && it.parameterTypes.size == 1 && it.returnType == "Ljava/lang/Object;"
    } ?: throw PatchException("Expected unique streak popup method in $STREAK_POPUPS_VM")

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

    return HideClutterTargets(streakPopupLoad, recentlyVisitedLoad, drawerRecentRefresh)
}

@Suppress("unused")
val hideClutterPatch = patch(
    name = "Hide UI clutter",
    description = "Suppresses streak/achievement navbar popups and Recently Visited community drawer clutter.",
    default = true,
) {
    compatibleWith(AppCompatibility.Reddit)

    execute {
        val streakVm = mutableClassDefBy(STREAK_POPUPS_VM)
        val streakMethod = streakVm.methods.firstOrNull {
            it.name == "N" && it.parameterTypes.size == 1 && it.returnType == "Ljava/lang/Object;"
        } ?: throw PatchException("Could not find streak popup method in $STREAK_POPUPS_VM")
        streakMethod.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return-object v0
            """.trimIndent(),
        )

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
    }
}
