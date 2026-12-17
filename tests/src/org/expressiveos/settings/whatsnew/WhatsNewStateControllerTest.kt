/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.whatsnew

import android.app.Application
import android.content.ContentResolver
import android.content.Context
import android.os.UserHandle
import android.provider.Settings
import androidx.test.core.app.ApplicationProvider
import com.android.systemui.eos.EosSameThreadWatchdogRule
import com.android.systemui.qs.panels.shared.model.EosQsPreset
import com.android.systemui.qs.panels.shared.model.EosQsThemeCodec
import com.android.systemui.qs.panels.shared.model.EosQsThemeSpec
import com.google.common.truth.Truth.assertThat
import org.expressiveos.settings.whatsnew.WhatsNewCatalog.WhatsNewFeatureId
import org.expressiveos.settings.whatsnew.WhatsNewCatalog.WhatsNewStepSpec
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class WhatsNewStateControllerTest {

    @Rule(order = 1)
    @JvmField
    val perTestTimeout: TestRule = EosSameThreadWatchdogRule(timeoutMs = 15_000L)

    private lateinit var appContext: Application
    private lateinit var resolver: ContentResolver

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        resolver = appContext.contentResolver
    }

    private class FakeSettingsStore : WhatsNewStateController.SettingsStore {
        val systemInts = LinkedHashMap<String, Int>()
        val systemStrings = LinkedHashMap<String, String?>()
        val secureInts = LinkedHashMap<String, Int>()
        val secureStrings = LinkedHashMap<String, String?>()

        override fun getSystemInt(key: String, defaultValue: Int): Int =
            systemInts[key] ?: systemStrings[key]?.trim()?.toIntOrNull() ?: defaultValue

        override fun putSystemInt(key: String, value: Int) {
            systemInts[key] = value
            systemStrings[key] = value.toString()
        }

        override fun getSystemString(key: String): String? =
            if (systemStrings.containsKey(key)) systemStrings[key] else systemInts[key]?.toString()

        override fun putSystemString(key: String, value: String?) {
            systemStrings[key] = value
            val parsed = value?.trim()?.toIntOrNull()
            if (parsed != null) {
                systemInts[key] = parsed
            } else {
                systemInts.remove(key)
            }
        }

        override fun getSecureInt(key: String, defaultValue: Int): Int =
            secureInts[key] ?: secureStrings[key]?.trim()?.toIntOrNull() ?: defaultValue

        override fun putSecureInt(key: String, value: Int) {
            secureInts[key] = value
            secureStrings[key] = value.toString()
        }

        override fun getSecureString(key: String): String? =
            if (secureStrings.containsKey(key)) secureStrings[key] else secureInts[key]?.toString()

        override fun putSecureString(key: String, value: String?) {
            secureStrings[key] = value
            val parsed = value?.trim()?.toIntOrNull()
            if (parsed != null) {
                secureInts[key] = parsed
            } else {
                secureInts.remove(key)
            }
        }
    }

    @Test
    fun catalogStepsForTour_filtersUpdateCleanInstallAndReplayAndNeverReturnsEmpty() {
        assertThat(WhatsNewCatalog.LATEST_CATALOG_REV).isEqualTo(1)

        val expectedIds = listOf(
            WhatsNewFeatureId.IOS_GLASS,
            WhatsNewFeatureId.QS_LOOK_STUDIO,
            WhatsNewFeatureId.PIE_CONTROLS,
        )

        assertThat(WhatsNewCatalog.stepsForTour("update", fromRev = 0).map { it.id })
            .containsExactlyElementsIn(expectedIds)
            .inOrder()

        assertThat(WhatsNewCatalog.stepsForTour("update", fromRev = 1).map { it.id })
            .containsExactlyElementsIn(expectedIds)
            .inOrder()
        assertThat(WhatsNewCatalog.stepsForTour("update", fromRev = 4).map { it.id })
            .containsExactlyElementsIn(expectedIds)
            .inOrder()

        assertThat(WhatsNewCatalog.stepsForTour("clean_install", fromRev = 0).map { it.id })
            .containsExactlyElementsIn(expectedIds)
            .inOrder()
        assertThat(WhatsNewCatalog.stepsForTour("replay", fromRev = 1).map { it.id })
            .containsExactlyElementsIn(expectedIds)
            .inOrder()

        val multiRevCatalog = listOf(
            WhatsNewStepSpec(
                id = WhatsNewFeatureId.IOS_GLASS,
                introducedInRev = 1,
                includeInCleanInstall = true,
            ),
            WhatsNewStepSpec(
                id = WhatsNewFeatureId.QS_LOOK_STUDIO,
                introducedInRev = 2,
                includeInCleanInstall = false,
            ),
            WhatsNewStepSpec(
                id = WhatsNewFeatureId.PIE_CONTROLS,
                introducedInRev = 2,
                includeInCleanInstall = true,
            ),
        )
        assertThat(
            WhatsNewCatalog.stepsForTour(
                mode = "update",
                fromRev = 1,
                catalogSteps = multiRevCatalog,
                latestRev = 2,
            ).map { it.id }
        ).containsExactly(WhatsNewFeatureId.QS_LOOK_STUDIO, WhatsNewFeatureId.PIE_CONTROLS).inOrder()

        assertThat(
            WhatsNewCatalog.stepsForTour(
                mode = "clean_install",
                fromRev = 0,
                catalogSteps = multiRevCatalog,
                latestRev = 2,
            ).map { it.id }
        ).containsExactly(WhatsNewFeatureId.IOS_GLASS, WhatsNewFeatureId.PIE_CONTROLS).inOrder()

        assertThat(
            WhatsNewCatalog.stepsForTour(
                mode = "replay",
                fromRev = 2,
                catalogSteps = multiRevCatalog,
                latestRev = 2,
            ).map { it.id }
        ).containsExactly(WhatsNewFeatureId.IOS_GLASS, WhatsNewFeatureId.PIE_CONTROLS).inOrder()
    }

    @Test
    fun catalogFormatIntroHeadline_formatsUpdateReplayAndCleanInstallHeadlines() {
        val updateTpl = "Here's what's new in this update %1\$s"
        val cleanTpl = "Welcome to ExpressiveOS %1\$s"

        assertThat(
            WhatsNewCatalog.formatIntroHeadline("update", "2.0-20261213", updateTpl, cleanTpl)
        ).isEqualTo("Here's what's new in this update 2.0-20261213")

        assertThat(
            WhatsNewCatalog.formatIntroHeadline("replay", "2.0-20261213", updateTpl, cleanTpl)
        ).isEqualTo("Here's what's new in this update 2.0-20261213")

        assertThat(
            WhatsNewCatalog.formatIntroHeadline("clean_install", "2.0-20261213", updateTpl, cleanTpl)
        ).isEqualTo("Welcome to ExpressiveOS 2.0-20261213")
    }

    @Test
    fun catalogFormatIntroHeadline_stripsDuplicateExpressiveOsPrefixOnCleanInstall() {
        val updateTpl = "Here's what's new in this update %1\$s"
        val cleanTpl = "Welcome to ExpressiveOS %1\$s"
        val kodiakBuild = "ExpressiveOS-17.0-20261213-kodiak-2.0-Official"

        val cleanHeadline = WhatsNewCatalog.formatIntroHeadline(
            mode = "clean_install",
            buildVersion = kodiakBuild,
            updateTemplate = updateTpl,
            cleanTemplate = cleanTpl,
        )
        assertThat(cleanHeadline)
            .isEqualTo("Welcome to ExpressiveOS 17.0-20261213-kodiak-2.0-Official")
        assertThat(cleanHeadline).doesNotContain("ExpressiveOS ExpressiveOS")

        val cleanSpaceBuild = WhatsNewCatalog.formatIntroHeadline(
            mode = "clean_install",
            buildVersion = "expressiveos 17.0-20261213-kodiak",
            updateTemplate = updateTpl,
            cleanTemplate = cleanTpl,
        )
        assertThat(cleanSpaceBuild)
            .isEqualTo("Welcome to ExpressiveOS 17.0-20261213-kodiak")

        // Update headline retains full build identifier since updateTemplate lacks "ExpressiveOS".
        val updateHeadline = WhatsNewCatalog.formatIntroHeadline(
            mode = "update",
            buildVersion = kodiakBuild,
            updateTemplate = updateTpl,
            cleanTemplate = cleanTpl,
        )
        assertThat(updateHeadline)
            .isEqualTo("Here's what's new in this update ExpressiveOS-17.0-20261213-kodiak-2.0-Official")
    }

    @Test
    fun shouldResetNavigationOnNewIntent_preservesStageWhenNonReplayModeUnchanged() {
        assertThat(
            WhatsNewCatalog.shouldResetNavigationOnNewIntent(
                currentTourMode = WhatsNewCatalog.MODE_UPDATE,
                incomingTourMode = WhatsNewCatalog.MODE_UPDATE,
            )
        ).isFalse()

        assertThat(
            WhatsNewCatalog.shouldResetNavigationOnNewIntent(
                currentTourMode = WhatsNewCatalog.MODE_CLEAN_INSTALL,
                incomingTourMode = WhatsNewCatalog.MODE_CLEAN_INSTALL,
            )
        ).isFalse()

        // Explicit Studio replay always restarts from Intro / step 0.
        assertThat(
            WhatsNewCatalog.shouldResetNavigationOnNewIntent(
                currentTourMode = WhatsNewCatalog.MODE_REPLAY,
                incomingTourMode = WhatsNewCatalog.MODE_REPLAY,
            )
        ).isTrue()

        // Mode transitions reset navigation.
        assertThat(
            WhatsNewCatalog.shouldResetNavigationOnNewIntent(
                currentTourMode = WhatsNewCatalog.MODE_UPDATE,
                incomingTourMode = WhatsNewCatalog.MODE_REPLAY,
            )
        ).isTrue()
        assertThat(
            WhatsNewCatalog.shouldResetNavigationOnNewIntent(
                currentTourMode = WhatsNewCatalog.MODE_CLEAN_INSTALL,
                incomingTourMode = WhatsNewCatalog.MODE_UPDATE,
            )
        ).isTrue()
    }

    @Test
    fun glassMaterialSelection_autoClearsPureBlackAndRestoresOnSolidRevert() {
        val store = FakeSettingsStore().apply {
            putSecureInt(Settings.Secure.EOS_BLACK_THEME, 1)
            putSecureInt("berry_black_theme", 1)
            putSystemInt(Settings.System.EOS_GLASS_MATERIAL, 0)
        }
        val controller = WhatsNewStateController(store)
        assertThat(controller.initialEosBlack).isEqualTo(1)
        assertThat(controller.initialBerryBlack).isEqualTo(1)
        assertThat(controller.autoClearedPureBlack).isFalse()

        controller.selectGlassMaterial(1)
        assertThat(store.getSystemInt(Settings.System.EOS_GLASS_MATERIAL, -1)).isEqualTo(1)
        assertThat(store.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(0)
        assertThat(store.getSecureInt("berry_black_theme", -1)).isEqualTo(0)
        assertThat(controller.autoClearedPureBlack).isTrue()

        controller.selectGlassMaterial(2)
        assertThat(store.getSystemInt(Settings.System.EOS_GLASS_MATERIAL, -1)).isEqualTo(2)
        assertThat(store.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(0)
        assertThat(store.getSecureInt("berry_black_theme", -1)).isEqualTo(0)
        assertThat(controller.autoClearedPureBlack).isTrue()

        controller.selectGlassMaterial(0)
        assertThat(store.getSystemInt(Settings.System.EOS_GLASS_MATERIAL, -1)).isEqualTo(0)
        assertThat(store.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(1)
        assertThat(store.getSecureInt("berry_black_theme", -1)).isEqualTo(1)
        assertThat(controller.autoClearedPureBlack).isFalse()
    }

    @Test
    fun pureBlackRestore_survivesControllerRecreationAfterRroOverlayToggle() {
        val settingsStore = FakeSettingsStore().apply {
            putSecureInt(Settings.Secure.EOS_BLACK_THEME, 1)
            putSecureInt("berry_black_theme", 1)
            putSystemInt(Settings.System.EOS_GLASS_MATERIAL, WhatsNewStateController.GLASS_SOLID)
        }
        val prefs = appContext.getSharedPreferences(
            "whats_new_pure_black_session_test",
            Context.MODE_PRIVATE,
        )
        prefs.edit().clear().commit()
        val sessionStore = WhatsNewStateController.SharedPreferencesPureBlackSessionStore(
            prefs = prefs,
            userId = 0,
        )

        val controller1 = WhatsNewStateController(settingsStore, sessionStore)
        controller1.selectGlassMaterial(WhatsNewStateController.GLASS_FROSTED)

        assertThat(settingsStore.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(0)
        assertThat(settingsStore.getSecureInt("berry_black_theme", -1)).isEqualTo(0)
        assertThat(controller1.pureBlackAutoCleared).isTrue()

        // Simulate Activity destruction + recreation triggered by Pure Black RRO overlay toggle:
        // settingsStore now has eos_black_theme=0, berry_black_theme=0!
        val controller2 = WhatsNewStateController(settingsStore, sessionStore)
        assertThat(controller2.initialEosBlack).isEqualTo(1)
        assertThat(controller2.initialBerryBlack).isEqualTo(1)
        assertThat(controller2.pureBlackAutoCleared).isTrue()
        assertThat(controller2.snapshot.autoClearedPureBlack).isTrue()

        // User reverts to SOLID in recreated Activity -> Pure Black 1/1 is restored!
        controller2.selectGlassMaterial(WhatsNewStateController.GLASS_SOLID)
        assertThat(settingsStore.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(1)
        assertThat(settingsStore.getSecureInt("berry_black_theme", -1)).isEqualTo(1)
        assertThat(controller2.pureBlackAutoCleared).isFalse()
        assertThat(controller2.snapshot.autoClearedPureBlack).isFalse()
    }

    @Test
    fun completeTour_clearsPureBlackSessionStore() {
        val settingsStore = FakeSettingsStore().apply {
            putSecureInt(Settings.Secure.EOS_BLACK_THEME, 1)
            putSecureInt("berry_black_theme", 1)
        }
        val sessionStore = WhatsNewStateController.InMemoryPureBlackSessionStore()
        val controller1 = WhatsNewStateController(settingsStore, sessionStore)
        controller1.selectGlassMaterial(WhatsNewStateController.GLASS_LIQUID)
        assertThat(sessionStore.read()).isNotNull()
        assertThat(sessionStore.read()!!.autoClearedPureBlack).isTrue()

        controller1.markTourCompleted("ExpressiveOS-17.0-20261213-kodiak-2.0-Official")
        assertThat(sessionStore.read()).isNull()

        // Future replay starts cleanly from current settings (0/0, autoCleared=false).
        val replayController = WhatsNewStateController(settingsStore, sessionStore)
        assertThat(replayController.initialEosBlack).isEqualTo(0)
        assertThat(replayController.initialBerryBlack).isEqualTo(0)
        assertThat(replayController.pureBlackAutoCleared).isFalse()
    }

    @Test
    fun glassMaterialSelection_whenOnlyBerryBlackEnabled_restoresExactInitialFlags() {
        val store = FakeSettingsStore().apply {
            putSecureInt(Settings.Secure.EOS_BLACK_THEME, 0)
            putSecureInt("berry_black_theme", 1)
        }
        val controller = WhatsNewStateController(store)

        controller.selectGlassMaterial(2)
        assertThat(controller.autoClearedPureBlack).isTrue()
        assertThat(store.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(0)
        assertThat(store.getSecureInt("berry_black_theme", -1)).isEqualTo(0)

        controller.selectGlassMaterial(0)
        assertThat(controller.autoClearedPureBlack).isFalse()
        assertThat(store.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(0)
        assertThat(store.getSecureInt("berry_black_theme", -1)).isEqualTo(1)
    }

    @Test
    fun glassMaterialSelection_whenPureBlackInitiallyOff_doesNotWritePureBlackKeys() {
        val store = FakeSettingsStore()
        val controller = WhatsNewStateController(store)

        controller.selectGlassMaterial(1)
        assertThat(controller.autoClearedPureBlack).isFalse()
        assertThat(store.secureInts).doesNotContainKey(Settings.Secure.EOS_BLACK_THEME)
        assertThat(store.secureInts).doesNotContainKey("berry_black_theme")

        controller.selectGlassMaterial(0)
        assertThat(controller.autoClearedPureBlack).isFalse()
        assertThat(store.secureInts).doesNotContainKey(Settings.Secure.EOS_BLACK_THEME)
        assertThat(store.secureInts).doesNotContainKey("berry_black_theme")
    }

    @Test
    fun glassSlidersAndPieControls_clampAndPersistToSettingsStore() {
        val store = FakeSettingsStore()
        val controller = WhatsNewStateController(store)

        assertThat(controller.snapshot.glassBlurStrength).isEqualTo(65)
        assertThat(controller.snapshot.glassRimLight).isEqualTo(55)

        controller.setGlassBlurStrength(80)
        controller.setGlassRimLight(42)
        assertThat(store.getSystemInt(Settings.System.EOS_GLASS_BLUR_STRENGTH, -1)).isEqualTo(80)
        assertThat(store.getSystemInt(Settings.System.EOS_GLASS_RIM_LIGHT, -1)).isEqualTo(42)

        controller.setGlassBlurStrength(150)
        controller.setGlassRimLight(-12)
        assertThat(store.getSystemInt(Settings.System.EOS_GLASS_BLUR_STRENGTH, -1)).isEqualTo(100)
        assertThat(store.getSystemInt(Settings.System.EOS_GLASS_RIM_LIGHT, -1)).isEqualTo(0)

        controller.setPieEnabled(true)
        controller.selectPieStyle(2)
        controller.selectPieEdges(1)
        assertThat(store.getSystemInt(Settings.System.EOS_PIE_ENABLED, -1)).isEqualTo(1)
        assertThat(store.getSystemInt(Settings.System.EOS_PIE_STYLE, -1)).isEqualTo(2)
        assertThat(store.getSystemInt(Settings.System.EOS_PIE_EDGES, -1)).isEqualTo(1)

        controller.selectPieStyle(99)
        controller.selectPieEdges(-5)
        assertThat(store.getSystemInt(Settings.System.EOS_PIE_STYLE, -1)).isEqualTo(2)
        assertThat(store.getSystemInt(Settings.System.EOS_PIE_EDGES, -1)).isEqualTo(0)
    }

    @Test
    fun qsPresetAndVolumeSlider_syncAtomicallyThroughEosQsStudioSyncAndDecodeInSystemUi() {
        val controller = WhatsNewStateController.fromContentResolver(resolver)

        for (preset in EosQsPreset.entries) {
            controller.selectQsPreset(preset.id)
            val storedPreset = Settings.System.getIntForUser(
                resolver,
                Settings.System.EOS_QS_PRESET,
                -1,
                UserHandle.USER_CURRENT,
            )
            assertThat(storedPreset).isEqualTo(preset.id)

            val rawSpec = Settings.System.getStringForUser(
                resolver,
                Settings.System.EOS_QS_THEME_SPEC,
                UserHandle.USER_CURRENT,
            )
            assertThat(rawSpec).isNotNull()
            val decoded = EosQsThemeCodec.decode(rawSpec, fallbackPresetId = 0)
            assertThat(decoded).isEqualTo(EosQsThemeSpec.defaultForPreset(preset))
        }

        controller.setQsVolumeSliderEnabled(false)
        assertThat(
            Settings.System.getIntForUser(
                resolver,
                Settings.System.QS_SHOW_VOLUME_SLIDER,
                3,
                UserHandle.USER_CURRENT,
            )
        ).isEqualTo(0)
        val rawVolumeOff = Settings.System.getStringForUser(
            resolver,
            Settings.System.EOS_QS_THEME_SPEC,
            UserHandle.USER_CURRENT,
        )
        assertThat(EosQsThemeCodec.decode(rawVolumeOff).showVolumeSlider).isFalse()

        controller.setQsVolumeSliderEnabled(true)
        assertThat(
            Settings.System.getIntForUser(
                resolver,
                Settings.System.QS_SHOW_VOLUME_SLIDER,
                0,
                UserHandle.USER_CURRENT,
            )
        ).isNotEqualTo(0)
        val rawVolumeOn = Settings.System.getStringForUser(
            resolver,
            Settings.System.EOS_QS_THEME_SPEC,
            UserHandle.USER_CURRENT,
        )
        assertThat(EosQsThemeCodec.decode(rawVolumeOn).showVolumeSlider).isTrue()

        val fakeStore = FakeSettingsStore()
        val fakeController = WhatsNewStateController(fakeStore)
        fakeController.selectQsPreset(EosQsPreset.BENTO.id)
        fakeController.setQsVolumeSliderEnabled(false)
        assertThat(fakeStore.getSystemInt(Settings.System.EOS_QS_PRESET, -1))
            .isEqualTo(EosQsPreset.BENTO.id)
        assertThat(fakeStore.getSystemString(Settings.System.QS_TILE_ICON_SHAPE))
            .isEqualTo("four_sided_cookie")
        val fakeDecoded = EosQsThemeCodec.decode(
            fakeStore.getSystemString(Settings.System.EOS_QS_THEME_SPEC),
            fallbackPresetId = 0,
        )
        assertThat(fakeDecoded).isEqualTo(
            EosQsThemeSpec.defaultForPreset(EosQsPreset.BENTO).copy(showVolumeSlider = false)
        )
    }

    @Test
    fun markTourCompleted_persistsSeenRevSeenBuildAndClearsInstallMode() {
        val store = FakeSettingsStore().apply {
            putSecureInt(Settings.Secure.EOS_WHATS_NEW_SEEN_REV, 0)
            putSecureString(Settings.Secure.EOS_WHATS_NEW_INSTALL_MODE, "clean_install")
        }
        val controller = WhatsNewStateController(store)

        controller.markTourCompleted("2.0-20261213-official-kodiak")

        assertThat(store.getSecureInt(Settings.Secure.EOS_WHATS_NEW_SEEN_REV, 0))
            .isEqualTo(WhatsNewCatalog.LATEST_CATALOG_REV)
        assertThat(store.getSecureString(Settings.Secure.EOS_WHATS_NEW_SEEN_BUILD))
            .isEqualTo("2.0-20261213-official-kodiak")
        assertThat(store.getSecureString(Settings.Secure.EOS_WHATS_NEW_INSTALL_MODE))
            .isEqualTo("")
    }

    private class CountingSettingsStore(
        private val delegate: FakeSettingsStore = FakeSettingsStore(),
    ) : WhatsNewStateController.SettingsStore by delegate {
        var readCount: Int = 0
        var writeCount: Int = 0

        fun resetCounts() {
            readCount = 0
            writeCount = 0
        }

        override fun getSystemInt(key: String, defaultValue: Int): Int {
            readCount++
            return delegate.getSystemInt(key, defaultValue)
        }

        override fun putSystemInt(key: String, value: Int) {
            writeCount++
            delegate.putSystemInt(key, value)
        }

        override fun getSystemString(key: String): String? {
            readCount++
            return delegate.getSystemString(key)
        }

        override fun putSystemString(key: String, value: String?) {
            writeCount++
            delegate.putSystemString(key, value)
        }

        override fun getSecureInt(key: String, defaultValue: Int): Int {
            readCount++
            return delegate.getSecureInt(key, defaultValue)
        }

        override fun putSecureInt(key: String, value: Int) {
            writeCount++
            delegate.putSecureInt(key, value)
        }

        override fun getSecureString(key: String): String? {
            readCount++
            return delegate.getSecureString(key)
        }

        override fun putSecureString(key: String, value: String?) {
            writeCount++
            delegate.putSecureString(key, value)
        }
    }

    @Test
    fun freshLaunch_clearsAbandonedPureBlackSessionWhileRecreationPreservesIt() {
        val settingsStore = FakeSettingsStore().apply {
            putSecureInt(Settings.Secure.EOS_BLACK_THEME, 0)
            putSecureInt("berry_black_theme", 0)
            putSystemInt(Settings.System.EOS_GLASS_MATERIAL, WhatsNewStateController.GLASS_FROSTED)
        }
        val sessionStore = WhatsNewStateController.InMemoryPureBlackSessionStore(
            WhatsNewStateController.PureBlackSessionSnapshot(
                initialEosBlack = 1,
                initialBerryBlack = 1,
                autoClearedPureBlack = true,
            )
        )

        // Fresh launch (savedInstanceState == null -> isFreshLaunch = true) discards stale session!
        val freshController = WhatsNewStateController(
            store = settingsStore,
            sessionStore = sessionStore,
            restoredSnapshot = null,
            isFreshLaunch = true,
        )
        assertThat(freshController.pureBlackAutoCleared).isFalse()
        assertThat(freshController.initialEosBlack).isEqualTo(0)
        assertThat(freshController.initialBerryBlack).isEqualTo(0)
        assertThat(freshController.snapshot.autoClearedPureBlack).isFalse()

        freshController.selectGlassMaterial(WhatsNewStateController.GLASS_SOLID)
        assertThat(settingsStore.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(0)
        assertThat(settingsStore.getSecureInt("berry_black_theme", -1)).isEqualTo(0)

        // Now enable Pure Black, start a fresh tour, pick LIQUID, then recreate (isFreshLaunch = false).
        settingsStore.putSecureInt(Settings.Secure.EOS_BLACK_THEME, 1)
        val freshWithPureBlack = WhatsNewStateController(
            store = settingsStore,
            sessionStore = sessionStore,
            restoredSnapshot = null,
            isFreshLaunch = true,
        )
        freshWithPureBlack.selectGlassMaterial(WhatsNewStateController.GLASS_LIQUID)
        assertThat(freshWithPureBlack.pureBlackAutoCleared).isTrue()
        assertThat(settingsStore.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(0)

        val recreatedController = WhatsNewStateController(
            store = settingsStore,
            sessionStore = sessionStore,
            restoredSnapshot = null,
            isFreshLaunch = false,
        )
        assertThat(recreatedController.pureBlackAutoCleared).isTrue()
        recreatedController.selectGlassMaterial(WhatsNewStateController.GLASS_SOLID)
        assertThat(settingsStore.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(1)
    }

    @Test
    fun singleFieldSetters_performZeroSettingsReadsAfterInitialization() {
        val countingStore = CountingSettingsStore()
        val controller = WhatsNewStateController(countingStore)

        countingStore.resetCounts()
        controller.setGlassBlurStrength(78)
        assertThat(countingStore.readCount).isEqualTo(0)
        assertThat(countingStore.writeCount).isEqualTo(1)
        assertThat(controller.snapshot.glassBlurStrength).isEqualTo(78)

        countingStore.resetCounts()
        controller.setGlassRimLight(64)
        assertThat(countingStore.readCount).isEqualTo(0)
        assertThat(countingStore.writeCount).isEqualTo(1)
        assertThat(controller.snapshot.glassRimLight).isEqualTo(64)

        countingStore.resetCounts()
        controller.setPieEnabled(true)
        controller.selectPieStyle(WhatsNewStateController.PIE_STYLE_NEON)
        controller.selectPieEdges(WhatsNewStateController.PIE_EDGES_LEFT)
        assertThat(countingStore.readCount).isEqualTo(0)
        assertThat(countingStore.writeCount).isEqualTo(3)
        assertThat(controller.snapshot.pieEnabled).isTrue()
        assertThat(controller.snapshot.pieStyle).isEqualTo(WhatsNewStateController.PIE_STYLE_NEON)
        assertThat(controller.snapshot.pieEdges).isEqualTo(WhatsNewStateController.PIE_EDGES_LEFT)
    }

    @Test
    fun computeAnnularFilletParams_producesPositiveCornerRadiiAndClampsInnerTangentOrder() {
        val standard = WhatsNewCatalog.computeAnnularFilletParams(
            innerR = 56f,
            outerR = 140f,
            sweepDeg = 29.6f,
            targetCornerPx = 27f,
        )
        assertThat(standard.useFillet).isTrue()
        assertThat(standard.rOut).isGreaterThan(0f)
        assertThat(standard.rIn).isGreaterThan(0f)
        assertThat(standard.alphaOutDeg).isGreaterThan(0f)
        assertThat(standard.alphaInDeg).isGreaterThan(0f)
        assertThat(standard.tIn).isAtMost(standard.tOut)

        val tightBand = WhatsNewCatalog.computeAnnularFilletParams(
            innerR = 44f,
            outerR = 50f,
            sweepDeg = 14f,
            targetCornerPx = 80f,
        )
        assertThat(tightBand.useFillet).isTrue()
        assertThat(tightBand.rOut).isGreaterThan(0f)
        assertThat(tightBand.rIn).isAtLeast(0f)
        assertThat(tightBand.tIn).isAtMost(tightBand.tOut)

        val zeroCorner = WhatsNewCatalog.computeAnnularFilletParams(
            innerR = 56f,
            outerR = 140f,
            sweepDeg = 29.6f,
            targetCornerPx = 0f,
        )
        assertThat(zeroCorner.useFillet).isFalse()
    }
}
