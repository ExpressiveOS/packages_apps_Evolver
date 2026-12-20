/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.quicksettings

import android.app.Application
import android.content.ContentResolver
import android.os.UserHandle
import android.provider.Settings
import android.util.Base64
import androidx.test.core.app.ApplicationProvider
import com.android.systemui.eos.EosSameThreadWatchdogRule
import com.android.systemui.qs.panels.shared.model.EosQsIconShapeCatalog
import com.android.systemui.qs.panels.shared.model.EosQsPreset
import com.android.systemui.qs.panels.shared.model.EosQsThemeCodec
import com.android.systemui.qs.panels.shared.model.EosQsThemeSpec
import com.android.systemui.qs.panels.shared.model.TileSpan
import com.android.systemui.qs.panels.ui.compose.infinitegrid.QSTileIconShapes
import com.google.common.truth.Truth.assertThat
import java.nio.charset.StandardCharsets
import org.expressiveos.settings.preferences.QSTileIconShapes as EvolverIconShapes
import org.json.JSONObject
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class EosQsStudioSyncInteropTest {

    @Rule(order = 1)
    @JvmField
    val perTestTimeout: TestRule = EosSameThreadWatchdogRule(timeoutMs = 15_000L)

    private lateinit var resolver: ContentResolver

    @Before
    fun setUp() {
        resolver = ApplicationProvider.getApplicationContext<Application>().contentResolver
    }

    @Test
    fun iconShapeCatalog_parityAcrossEvolverSystemUiShapesAndSharedModel() {
        assertThat(EvolverIconShapes.ALL_KEYS)
            .containsExactlyElementsIn(EosQsIconShapeCatalog.ALL_KEYS)
            .inOrder()
        assertThat(EvolverIconShapes.ALL_KEYS)
            .containsExactlyElementsIn(QSTileIconShapes.PATH_BY_KEY.keys)
            .inOrder()
    }

    @Test
    fun applyPreset_allSixPresetsMatchSystemUiCodecAndPreserveColumnsAndSliders() {
        Settings.System.putIntForUser(
            resolver,
            Settings.System.QS_TILES_COLUMNS,
            5,
            UserHandle.USER_CURRENT,
        )
        Settings.System.putIntForUser(
            resolver,
            Settings.System.QS_SHOW_VOLUME_SLIDER,
            0,
            UserHandle.USER_CURRENT,
        )
        Settings.Secure.putIntForUser(
            resolver,
            Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION,
            1,
            UserHandle.USER_CURRENT,
        )

        for (preset in EosQsPreset.entries) {
            EosQsStudioSync.applyPreset(resolver, preset.id)
            val rawJson = Settings.System.getStringForUser(
                resolver,
                Settings.System.EOS_QS_THEME_SPEC,
                UserHandle.USER_CURRENT,
            )
            assertThat(rawJson).isNotNull()
            val decoded = EosQsThemeCodec.decode(rawJson, fallbackPresetId = 0)
            val expected = EosQsThemeSpec.defaultForPreset(preset).copy(
                columnsOverride = 5,
                showVolumeSlider = false,
                brightnessSliderAtTop = false,
            )
            assertThat(decoded).isEqualTo(expected)
        }
    }

    @Test
    fun setVolumeSliderEnabled_preservesStockExpressiveChromeAndDecodesInSystemUi() {
        EosQsStudioSync.setVolumeSliderEnabled(resolver, false)
        val rawOff = Settings.System.getStringForUser(
            resolver,
            Settings.System.EOS_QS_THEME_SPEC,
            UserHandle.USER_CURRENT,
        )
        val specOff = EosQsThemeCodec.decode(rawOff, fallbackPresetId = 0)
        assertThat(specOff.showVolumeSlider).isFalse()
        assertThat(specOff.isStockTileAppearance()).isTrue()
        assertThat(EosQsStudioSync.isVolumeSliderEnabled(resolver)).isFalse()

        EosQsStudioSync.setVolumeSliderEnabled(resolver, true)
        val rawOn = Settings.System.getStringForUser(
            resolver,
            Settings.System.EOS_QS_THEME_SPEC,
            UserHandle.USER_CURRENT,
        )
        val specOn = EosQsThemeCodec.decode(rawOn, fallbackPresetId = 0)
        assertThat(specOn.showVolumeSlider).isTrue()
        assertThat(specOn.isStockTileAppearance()).isTrue()
        assertThat(EosQsStudioSync.isVolumeSliderEnabled(resolver)).isTrue()
    }

    @Test
    fun shareCodeInterop_roundTripsBetweenSystemUiAndEvolverAndRejectsBareV1() {
        val sample = EosQsThemeSpec.defaultForPreset(EosQsPreset.BLUEPRINT).copy(
            columnsOverride = 3,
            showVolumeSlider = false,
            brightnessSliderAtTop = false,
        )
        val fromSystemUi = EosQsThemeCodec.exportShareCode(sample, name = "Studio Blueprint")
        assertThat(EosQsStudioSync.importShareCode(resolver, fromSystemUi)).isTrue()

        val storedJson = Settings.System.getStringForUser(
            resolver,
            Settings.System.EOS_QS_THEME_SPEC,
            UserHandle.USER_CURRENT,
        )
        val decodedInSystemUi = EosQsThemeCodec.decode(storedJson, fallbackPresetId = 0)
        assertThat(decodedInSystemUi).isEqualTo(sample)

        val reExportedFromEvolver = EosQsStudioSync.exportCurrentShareCode(resolver)
        val reImported = EosQsThemeCodec.importShareCodeWithName(reExportedFromEvolver)
        assertThat(reImported).isNotNull()
        assertThat(reImported!!.first).isEqualTo(sample)
        assertThat(reImported.second).isEqualTo("Studio Blueprint")

        assertThat(EosQsStudioSync.importShareCode(resolver, "{\"v\":1}")).isFalse()
        val bareCode = "eosqs1:" + Base64.encodeToString(
            "{\"v\":1}".toByteArray(StandardCharsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP,
        )
        assertThat(EosQsStudioSync.importShareCode(resolver, bareCode)).isFalse()
    }

    @Test
    fun boundedSpecCapAndSanitizeName_matchSystemUiCodec() {
        val hugeSpans = JSONObject()
        for (i in 1..64) {
            hugeSpans.put("custom.tile.long.spec.key.$i." + "x".repeat(40), JSONObject()
                .put("w", 2)
                .put("h", 2))
        }
        val hugeInput = JSONObject()
            .put("v", 1)
            .put("preset", 3)
            .put("tileSpans", hugeSpans)
            .toString()
        val code = "eosqs1:" + Base64.encodeToString(
            hugeInput.toByteArray(StandardCharsets.UTF_8),
            Base64.URL_SAFE or Base64.NO_WRAP,
        )
        assertThat(EosQsStudioSync.importShareCode(resolver, code)).isTrue()
        val stored = Settings.System.getStringForUser(
            resolver,
            Settings.System.EOS_QS_THEME_SPEC,
            UserHandle.USER_CURRENT,
        )
        assertThat(stored).isNotNull()
        assertThat(stored!!.length).isAtMost(EosQsStudioSync.MAX_SETTINGS_SPEC_CHARS)
        val expectedCols = EosQsThemeCodec.decode(stored).spanFor("wifi")?.width
        assertThat(expectedCols ?: TileSpan(1, 1).width).isAtLeast(1)

        val dirty = "  \u202EMy\u0007 Look\n\t\u2066RTL\u2069  "
        assertThat(EosQsStudioSync.sanitizeName(dirty))
            .isEqualTo(EosQsThemeCodec.sanitizeThemeName(dirty))
    }

    @Test
    fun applyPreset_preservesTileSpansAcrossPresetSwitches() {
        val withSpan = EosQsThemeSpec.defaultForPreset(EosQsPreset.BENTO).copy(
            tileSpans = mapOf("wifi" to TileSpan(2, 2)),
        )
        assertThat(
            EosQsStudioSync.importShareCode(resolver, EosQsThemeCodec.exportShareCode(withSpan))
        ).isTrue()

        EosQsStudioSync.applyPreset(resolver, EosQsPreset.LIQUID_GLASS.id)
        val raw = Settings.System.getStringForUser(
            resolver,
            Settings.System.EOS_QS_THEME_SPEC,
            UserHandle.USER_CURRENT,
        )
        val decoded = EosQsThemeCodec.decode(raw)
        assertThat(decoded.preset).isEqualTo(EosQsPreset.LIQUID_GLASS)
        assertThat(decoded.spanFor("wifi")).isEqualTo(TileSpan(2, 2))
    }
}
