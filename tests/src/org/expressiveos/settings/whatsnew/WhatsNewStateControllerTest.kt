/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.whatsnew

import android.app.Application
import android.content.ContentResolver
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

    private lateinit var resolver: ContentResolver

    @Before
    fun setUp() {
        resolver = ApplicationProvider.getApplicationContext<Application>().contentResolver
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

        // Explicit launch when already at or above LATEST_CATALOG_REV falls back to latest rev steps.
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

        // Selecting Frosted (1) auto-clears both Pure Black flags.
        controller.selectGlassMaterial(1)
        assertThat(store.getSystemInt(Settings.System.EOS_GLASS_MATERIAL, -1)).isEqualTo(1)
        assertThat(store.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(0)
        assertThat(store.getSecureInt("berry_black_theme", -1)).isEqualTo(0)
        assertThat(controller.autoClearedPureBlack).isTrue()

        // Switching from Frosted (1) to Liquid (2) keeps autoClearedPureBlack=true.
        controller.selectGlassMaterial(2)
        assertThat(store.getSystemInt(Settings.System.EOS_GLASS_MATERIAL, -1)).isEqualTo(2)
        assertThat(store.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(0)
        assertThat(store.getSecureInt("berry_black_theme", -1)).isEqualTo(0)
        assertThat(controller.autoClearedPureBlack).isTrue()

        // Reverting back to Solid (0) restores initial Pure Black flags and resets autoClearedPureBlack.
        controller.selectGlassMaterial(0)
        assertThat(store.getSystemInt(Settings.System.EOS_GLASS_MATERIAL, -1)).isEqualTo(0)
        assertThat(store.getSecureInt(Settings.Secure.EOS_BLACK_THEME, -1)).isEqualTo(1)
        assertThat(store.getSecureInt("berry_black_theme", -1)).isEqualTo(1)
        assertThat(controller.autoClearedPureBlack).isFalse()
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

        // iOS 27 defaults when unset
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

        // In-memory store fallback also syncs canonical spec JSON + preset atomically.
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
}
