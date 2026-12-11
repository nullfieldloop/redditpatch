/*
 * Copyright 2026 nullfieldloop.
 *
 * Licensed under the GNU General Public License v3.0 (see LICENSE).
 */

package app.morphe.patches.reddit

import app.morphe.patches.reddit.ad.resolveHideAdsTargets
import app.morphe.patches.reddit.layout.clutter.resolveHideClutterTargets
import app.morphe.patches.reddit.layout.density.resolveListingViewModeToEnum
import app.morphe.patches.reddit.layout.filter.resolveListingConstructor
import app.morphe.patches.reddit.layout.media.resolveDisableAutoplayTargets
import app.morphe.patches.reddit.layout.navigation.resolveBottomNavTargets
import app.morphe.patches.reddit.layout.navigation.resolveDisableAutoRefreshTargets
import app.morphe.patches.reddit.layout.navigation.resolveHideNavigationTargets
import app.morphe.patches.reddit.layout.navigation.resolveRestoreRAllTargets
import app.morphe.patches.reddit.misc.incognito.resolveIncognitoForegroundCheck
import app.morphe.patches.reddit.misc.incognito.resolvePersistentIncognitoTargets
import app.morphe.patches.reddit.misc.incognito.resolveQuickIncognitoToggleTargets
import app.morphe.patches.reddit.misc.incognito.resolveSessionEventFactory
import app.morphe.patches.reddit.misc.settings.resolveApplicationOnCreate
import app.morphe.patches.reddit.misc.tracking.resolveDisableTelemetryTargets
import app.morphe.patches.reddit.misc.tracking.resolveShareLinkTarget
import com.android.tools.smali.dexlib2.iface.ClassDef
import kotlin.test.Test
import kotlin.test.assertEquals

/**
 * Every resolver must find its target in both Reddit 2026.49.0 builds, which are obfuscated differently.
 * The expected names show what each lookup lands on, so a resolver that drifts to the wrong method fails here.
 */
class BuildCompatibilityTest {
    private data class Expected(
        val previewAutoplayClass: String,
        val autoRefresh: String,
        val incognitoState: String,
        val tabModel: String,
        val tabFactory: String,
        val onTabSelected: String,
        val buildTabs: String,
        val selectTabById: String,
        val sessionEventFactory: String,
    )

    @Test
    fun `resolvers match build 2649050`() = check(
        RedditApkmTestFixture.loadClasses(RedditApkmTestFixture.BUILD_2649050),
        Expected("Lyed0;", "i", "Lo6r;", "Lhl6;", "Lv7a0;", "k", "n", "Z5", "Ltko0;"),
    )

    @Test
    fun `resolvers match build 2649001`() = check(
        RedditApkmTestFixture.loadClasses(RedditApkmTestFixture.BUILD_2649001),
        Expected("Ljoo;", "j", "Lc6r;", "Ljl6;", "Lw7a0;", "l", "o", "Q5", "Lelo0;"),
    )

    private fun check(classes: List<ClassDef>, expected: Expected) {
        // Resolvers that look up stable names must still work.
        resolveHideAdsTargets(classes)
        resolveShareLinkTarget(classes)
        resolveDisableTelemetryTargets(classes)
        resolvePersistentIncognitoTargets(classes)
        resolveQuickIncognitoToggleTargets(classes)
        resolveHideNavigationTargets(classes)
        resolveHideClutterTargets(classes)
        resolveListingViewModeToEnum(classes)
        resolveApplicationOnCreate(classes)
        resolveListingConstructor(classes)

        assertEquals(expected.previewAutoplayClass, resolveDisableAutoplayTargets(classes).previewAutoplayGetter.definingClass)
        assertEquals(expected.autoRefresh, resolveDisableAutoRefreshTargets(classes).homePagerAutoRefresh.name)
        assertEquals(expected.incognitoState, resolveIncognitoForegroundCheck(classes).definingClass)

        val nav = resolveBottomNavTargets(classes)
        assertEquals(expected.tabModel, nav.tabModel)
        assertEquals(expected.tabFactory, nav.factoryClass.type)
        assertEquals(nav.buildTabs.returnType, nav.freezeCall.returnType)

        val rAll = resolveRestoreRAllTargets(classes)
        assertEquals(expected.onTabSelected, rAll.onTabSelected.name)
        assertEquals(expected.buildTabs, rAll.buildTabs.name)
        assertEquals(expected.selectTabById, rAll.selectTabById.name)

        assertEquals(expected.sessionEventFactory, resolveSessionEventFactory(classes).type)
    }
}
