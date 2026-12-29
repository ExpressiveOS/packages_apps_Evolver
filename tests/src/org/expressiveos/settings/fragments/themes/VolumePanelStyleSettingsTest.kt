/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.themes

import android.app.Application
import android.content.ContentResolver
import android.content.res.ApkAssets
import android.content.res.AssetManager
import android.content.res.Resources
import android.graphics.Bitmap
import android.graphics.Canvas
import android.graphics.Paint
import android.graphics.RectF
import android.os.UserHandle
import android.provider.Settings
import android.view.ContextThemeWrapper
import android.view.LayoutInflater
import android.view.View
import android.widget.FrameLayout
import android.widget.TextView
import androidx.preference.ListPreference
import androidx.test.core.app.ApplicationProvider
import com.android.internal.logging.nano.MetricsProto.MetricsEvent
import com.android.systemui.eos.EosSameThreadWatchdogRule
import com.google.common.truth.Truth.assertThat
import com.google.common.truth.Truth.assertWithMessage
import org.junit.Before
import org.junit.Rule
import org.junit.Test
import org.junit.rules.TestRule
import org.junit.runner.RunWith
import org.robolectric.RobolectricTestRunner

@RunWith(RobolectricTestRunner::class)
class VolumePanelStyleSettingsTest {

    @Rule(order = 1)
    @JvmField
    val perTestTimeout: TestRule = EosSameThreadWatchdogRule(timeoutMs = 15_000L)

    private lateinit var appContext: Application
    private lateinit var resolver: ContentResolver

    @Before
    fun setUp() {
        appContext = ApplicationProvider.getApplicationContext()
        resolver = appContext.contentResolver
        Settings.Secure.putStringForUser(
            resolver,
            VolumePanelStyleSettings.KEY_VOLUME_PANEL_STYLE,
            null,
            UserHandle.USER_CURRENT,
        )
        Settings.Secure.putStringForUser(resolver, "cos_volume", null, UserHandle.USER_CURRENT)
        Settings.Secure.putStringForUser(resolver, "cos_experience", null, UserHandle.USER_CURRENT)
    }

    @Test
    fun currentStyle_readsZeroThroughFourAndClampsInvalidToStock() {
        assertThat(VolumePanelStyleSettings.currentStyle(resolver))
            .isEqualTo(VolumePanelPreviewView.STOCK)

        val validStyles = listOf(
            VolumePanelPreviewView.STOCK,
            VolumePanelPreviewView.EXPANDABLE,
            VolumePanelPreviewView.ONE_UI,
            VolumePanelPreviewView.MYUI,
            VolumePanelPreviewView.COLOR_OS,
        )
        for (expected in validStyles) {
            Settings.Secure.putIntForUser(
                resolver,
                VolumePanelStyleSettings.KEY_VOLUME_PANEL_STYLE,
                expected,
                UserHandle.USER_CURRENT,
            )
            assertThat(VolumePanelStyleSettings.currentStyle(resolver)).isEqualTo(expected)
        }

        for (invalid in listOf(-99, -1, 5, 99)) {
            Settings.Secure.putIntForUser(
                resolver,
                VolumePanelStyleSettings.KEY_VOLUME_PANEL_STYLE,
                invalid,
                UserHandle.USER_CURRENT,
            )
            assertThat(VolumePanelStyleSettings.currentStyle(resolver))
                .isEqualTo(VolumePanelPreviewView.STOCK)
        }

        // Legacy cos_volume / cos_experience keys must never override volume_panel_style.
        Settings.Secure.putIntForUser(
            resolver,
            VolumePanelStyleSettings.KEY_VOLUME_PANEL_STYLE,
            VolumePanelPreviewView.ONE_UI,
            UserHandle.USER_CURRENT,
        )
        Settings.Secure.putIntForUser(resolver, "cos_volume", 1, UserHandle.USER_CURRENT)
        Settings.Secure.putIntForUser(resolver, "cos_experience", 1, UserHandle.USER_CURRENT)
        assertThat(VolumePanelStyleSettings.currentStyle(resolver))
            .isEqualTo(VolumePanelPreviewView.ONE_UI)
    }

    @Test
    fun selectStyle_writesSecureSettingAndUpdatesPreviewAndThumbSelection() {
        // Seed an out-of-range persisted value to verify graceful startup clamping.
        Settings.Secure.putIntForUser(
            resolver,
            VolumePanelStyleSettings.KEY_VOLUME_PANEL_STYLE,
            99,
            UserHandle.USER_CURRENT,
        )

        val labels = arrayOf<CharSequence>("Stock", "Expandable", "One UI", "MyUI", "ColorOS")
        val values = arrayOf<CharSequence>("0", "1", "2", "3", "4")
        val stylePref = ListPreference(appContext).apply {
            key = VolumePanelStyleSettings.KEY_VOLUME_PANEL_STYLE
            entries = labels
            entryValues = values
        }
        val preview = VolumePanelPreviewView(appContext)
        val thumbs = Array(labels.size) { VolumePanelPreviewView(appContext) }

        val fragment = VolumePanelStyleSettings().apply {
            setContentResolverForTest(resolver)
        }
        val initialStyle = fragment.currentStyle()
        assertThat(initialStyle).isEqualTo(VolumePanelPreviewView.STOCK)

        fragment.bindStylePreference(stylePref, initialStyle)
        fragment.bindPreviewView(preview, initialStyle)
        fragment.bindThumbViews(thumbs, labels, initialStyle)

        assertThat(stylePref.value).isEqualTo("0")
        assertThat(preview.style).isEqualTo(VolumePanelPreviewView.STOCK)
        assertThat(thumbs[0].isSelected).isTrue()
        for (i in 1 until thumbs.size) {
            assertThat(thumbs[i].isSelected).isFalse()
            assertThat(thumbs[i].isMini).isTrue()
            assertThat(thumbs[i].contentDescription.toString()).isEqualTo(labels[i].toString())
        }

        // Clicking thumbnail 4 (ColorOS) must write volume_panel_style=4 (never cos_volume),
        // update ListPreference to "4", update preview to 4, and select only thumb 4.
        assertThat(thumbs[VolumePanelPreviewView.COLOR_OS].performClick()).isTrue()

        assertThat(
            Settings.Secure.getIntForUser(
                resolver,
                VolumePanelStyleSettings.KEY_VOLUME_PANEL_STYLE,
                -1,
                UserHandle.USER_CURRENT,
            )
        ).isEqualTo(VolumePanelPreviewView.COLOR_OS)
        assertThat(Settings.Secure.getStringForUser(resolver, "cos_volume", UserHandle.USER_CURRENT))
            .isNull()
        assertThat(
            Settings.Secure.getStringForUser(resolver, "cos_experience", UserHandle.USER_CURRENT)
        ).isNull()
        assertThat(stylePref.value).isEqualTo("4")
        assertThat(preview.style).isEqualTo(VolumePanelPreviewView.COLOR_OS)
        for (i in thumbs.indices) {
            assertThat(thumbs[i].isSelected).isEqualTo(i == VolumePanelPreviewView.COLOR_OS)
        }

        // Selecting "2" (One UI) from ListPreference must sync thumbs, preview, and Settings.Secure.
        assertThat(stylePref.callChangeListener("2")).isTrue()
        stylePref.value = "2"
        assertThat(
            Settings.Secure.getIntForUser(
                resolver,
                VolumePanelStyleSettings.KEY_VOLUME_PANEL_STYLE,
                -1,
                UserHandle.USER_CURRENT,
            )
        ).isEqualTo(VolumePanelPreviewView.ONE_UI)
        assertThat(preview.style).isEqualTo(VolumePanelPreviewView.ONE_UI)
        for (i in thumbs.indices) {
            assertThat(thumbs[i].isSelected).isEqualTo(i == VolumePanelPreviewView.ONE_UI)
        }

        // Out-of-range preference change clamps cleanly to STOCK (0) without throwing.
        assertThat(fragment.onPreferenceChange(stylePref, "99")).isTrue()
        assertThat(
            Settings.Secure.getIntForUser(
                resolver,
                VolumePanelStyleSettings.KEY_VOLUME_PANEL_STYLE,
                -1,
                UserHandle.USER_CURRENT,
            )
        ).isEqualTo(VolumePanelPreviewView.STOCK)
        assertThat(preview.style).isEqualTo(VolumePanelPreviewView.STOCK)
        assertThat(thumbs[VolumePanelPreviewView.STOCK].isSelected).isTrue()
        assertThat(fragment.metricsCategory).isEqualTo(MetricsEvent.EXPRESSIVE_STUDIO)
    }

    private class RecordingCanvas(bitmap: Bitmap) : Canvas(bitmap) {
        var rectDraws = 0
        var roundRectDraws = 0
        var circleDraws = 0

        override fun drawRect(left: Float, top: Float, right: Float, bottom: Float, paint: Paint) {
            rectDraws++
            super.drawRect(left, top, right, bottom, paint)
        }

        override fun drawRoundRect(rect: RectF, rx: Float, ry: Float, paint: Paint) {
            roundRectDraws++
            super.drawRoundRect(rect, rx, ry, paint)
        }

        override fun drawCircle(cx: Float, cy: Float, radius: Float, paint: Paint) {
            circleDraws++
            super.drawCircle(cx, cy, radius, paint)
        }
    }

    @Test
    fun volumePanelPreviewView_drawsAllFiveStylesWithoutThrowing() {
        val zeroView = VolumePanelPreviewView(appContext).apply {
            layout(0, 0, 0, 0)
        }
        val tinyBitmap = Bitmap.createBitmap(1, 1, Bitmap.Config.ARGB_8888)
        val zeroCanvas = RecordingCanvas(tinyBitmap)
        zeroView.draw(zeroCanvas)
        assertThat(zeroCanvas.rectDraws).isEqualTo(0)
        tinyBitmap.recycle()

        val styles = listOf(
            VolumePanelPreviewView.STOCK,
            VolumePanelPreviewView.EXPANDABLE,
            VolumePanelPreviewView.ONE_UI,
            VolumePanelPreviewView.MYUI,
            VolumePanelPreviewView.COLOR_OS,
            99,
        )
        for (mini in listOf(false, true)) {
            val width = if (mini) 120 else 400
            val height = if (mini) 160 else 480
            val view = VolumePanelPreviewView(appContext).apply {
                setMini(mini)
                measure(
                    View.MeasureSpec.makeMeasureSpec(width, View.MeasureSpec.EXACTLY),
                    View.MeasureSpec.makeMeasureSpec(height, View.MeasureSpec.EXACTLY),
                )
                layout(0, 0, width, height)
            }
            for (style in styles) {
                view.setStyle(style)
                view.isSelected = false
                val unselectedBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val unselectedCanvas = RecordingCanvas(unselectedBitmap)
                view.draw(unselectedCanvas)
                assertThat(unselectedCanvas.rectDraws).isEqualTo(3)
                assertThat(unselectedCanvas.roundRectDraws).isGreaterThan(0)
                assertThat(unselectedCanvas.circleDraws).isGreaterThan(0)

                view.isSelected = true
                val selectedBitmap = Bitmap.createBitmap(width, height, Bitmap.Config.ARGB_8888)
                val selectedCanvas = RecordingCanvas(selectedBitmap)
                view.draw(selectedCanvas)
                assertThat(selectedCanvas.rectDraws).isEqualTo(3)
                assertThat(selectedCanvas.roundRectDraws)
                    .isEqualTo(unselectedCanvas.roundRectDraws + 1)
                assertThat(selectedCanvas.circleDraws).isEqualTo(unselectedCanvas.circleDraws)

                unselectedBitmap.recycle()
                selectedBitmap.recycle()
            }
        }
    }

    @Test
    fun thumbTitles_useSingleLineUniformAutoSizeAcrossAllFiveStyles() {
        val resApkPath = checkNotNull(System.getProperty("eos.evolver.test.res.apk")) {
            "Missing -Deos.evolver.test.res.apk system property"
        }
        val builder = AssetManager.Builder()
        builder.addApkAssets(appContext.assets.apkAssets.first())
        builder.addApkAssets(ApkAssets.loadFromPath(resApkPath))
        val mergedAssets = builder.build()
        @Suppress("DEPRECATION")
        val mergedResources =
            Resources(
                mergedAssets,
                appContext.resources.displayMetrics,
                appContext.resources.configuration,
            )
        val themedContext =
            object :
                ContextThemeWrapper(appContext, android.R.style.Theme_DeviceDefault_DayNight) {
                override fun getAssets(): AssetManager = mergedAssets
                override fun getResources(): Resources = mergedResources
            }

        val layoutId =
            mergedResources.getIdentifier(
                "volume_panel_style_thumbs",
                "layout",
                "com.android.settings",
            )
        assertThat(layoutId).isNotEqualTo(0)

        val root =
            LayoutInflater.from(themedContext)
                .inflate(layoutId, FrameLayout(themedContext), false)
        val density = mergedResources.displayMetrics.density
        val rowWidthPx = (360f * density).toInt()
        root.measure(
            View.MeasureSpec.makeMeasureSpec(rowWidthPx, View.MeasureSpec.EXACTLY),
            View.MeasureSpec.makeMeasureSpec(0, View.MeasureSpec.UNSPECIFIED),
        )
        root.layout(0, 0, root.measuredWidth, root.measuredHeight)

        val titleNames =
            listOf(
                "volume_panel_thumb_stock_title",
                "volume_panel_thumb_expandable_title",
                "volume_panel_thumb_oneui_title",
                "volume_panel_thumb_myui_title",
                "volume_panel_thumb_coloros_title",
            )
        for (idName in titleNames) {
            val viewId = mergedResources.getIdentifier(idName, "id", "com.android.settings")
            assertWithMessage("Missing id $idName").that(viewId).isNotEqualTo(0)
            val titleView = root.findViewById<TextView>(viewId)
            assertWithMessage("Missing TextView for $idName").that(titleView).isNotNull()
            assertWithMessage("$idName maxLines").that(titleView.maxLines).isEqualTo(1)
            assertWithMessage("$idName autoSizeTextType")
                .that(titleView.autoSizeTextType)
                .isEqualTo(TextView.AUTO_SIZE_TEXT_TYPE_UNIFORM)
            assertWithMessage("$idName lineCount").that(titleView.lineCount).isEqualTo(1)
            assertWithMessage("$idName ellipsisCount")
                .that(titleView.layout.getEllipsisCount(0))
                .isEqualTo(0)
        }
    }
}
