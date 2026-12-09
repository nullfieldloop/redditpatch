/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit.layout.navigation

import app.morphe.patcher.extensions.InstructionExtensions.addInstructions
import app.morphe.patcher.patch.PatchException
import app.morphe.patcher.patch.mutableClassDefBy
import app.morphe.patcher.patch.patch
import app.morphe.patches.reddit.AppCompatibility
import com.android.tools.smali.dexlib2.iface.ClassDef
import com.android.tools.smali.dexlib2.iface.Method

internal const val GAMES_ELIGIBILITY_REPO = "Lcom/reddit/devplatform/data/repository/d;"
internal const val DEVVIT_GAMES_REPO = "Lcom/reddit/devplatform/data/repository/g;"
internal const val ANSWERS_PREFS = "Lcom/reddit/answers/data/preferences/a;"

internal data class HideNavigationTargets(
    val gamesTabEligible: Method,
    val gamesDrawerEligible: Method,
    val answersPrefWrite: Method,
)

internal fun resolveHideNavigationTargets(classes: Collection<ClassDef>): HideNavigationTargets {
    val byType = classes.associateBy { it.type }

    val gamesRepo = byType[GAMES_ELIGIBILITY_REPO]
        ?: throw PatchException("Missing games eligibility repo: $GAMES_ELIGIBILITY_REPO")
    val gamesTabEligible = gamesRepo.methods.singleOrNull {
        it.name == "c" && it.parameterTypes.map(CharSequence::toString) == listOf("J") && it.returnType == "Z"
    } ?: throw PatchException("Expected unique games eligibility method in $GAMES_ELIGIBILITY_REPO")

    val devvitRepo = byType[DEVVIT_GAMES_REPO]
        ?: throw PatchException("Missing Devvit games repo: $DEVVIT_GAMES_REPO")
    val gamesDrawerEligible = devvitRepo.methods.singleOrNull {
        it.name == "f" && it.parameterTypes.isEmpty() && it.returnType == "Z"
    } ?: throw PatchException("Expected unique Devvit games flag method in $DEVVIT_GAMES_REPO")

    val answersPrefs = byType[ANSWERS_PREFS]
        ?: throw PatchException("Missing Reddit Answers prefs: $ANSWERS_PREFS")
    val answersPrefWrite = answersPrefs.methods.singleOrNull {
        it.name == "a" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;") && it.returnType == "V"
    } ?: throw PatchException("Expected unique Reddit Answers prefs method in $ANSWERS_PREFS")

    return HideNavigationTargets(gamesTabEligible, gamesDrawerEligible, answersPrefWrite)
}

@Suppress("unused")
val hideNavigationButtonsPatch = patch(
    name = "Hide navigation clutter",
    description = "Hides Games tab eligibility and Reddit Answers navigation clutter for a cleaner RIF-style bar.",
    default = true,
) {
    compatibleWith(AppCompatibility.Reddit)

    execute {
        val gamesRepo = mutableClassDefBy(GAMES_ELIGIBILITY_REPO)
        val gamesMethod = gamesRepo.methods.firstOrNull {
            it.name == "c" && it.parameterTypes.map(CharSequence::toString) == listOf("J") && it.returnType == "Z"
        } ?: throw PatchException("Could not find games eligibility method in $GAMES_ELIGIBILITY_REPO")
        gamesMethod.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return v0
            """.trimIndent(),
        )

        val devvitRepo = mutableClassDefBy(DEVVIT_GAMES_REPO)
        val devvitMethod = devvitRepo.methods.firstOrNull {
            it.name == "f" && it.parameterTypes.isEmpty() && it.returnType == "Z"
        } ?: throw PatchException("Could not find Devvit games flag method in $DEVVIT_GAMES_REPO")
        devvitMethod.addInstructions(
            0,
            """
                const/4 v0, 0x0
                return v0
            """.trimIndent(),
        )

        val answersPrefs = mutableClassDefBy(ANSWERS_PREFS)
        val answersMethod = answersPrefs.methods.firstOrNull {
            it.name == "a" && it.parameterTypes.map(CharSequence::toString) == listOf("Ljava/lang/String;") && it.returnType == "V"
        } ?: throw PatchException("Could not find Reddit Answers prefs method in $ANSWERS_PREFS")
        answersMethod.addInstructions(0, "return-void")
    }
}
