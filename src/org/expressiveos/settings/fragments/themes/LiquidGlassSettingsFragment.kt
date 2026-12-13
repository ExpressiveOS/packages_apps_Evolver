/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.themes

import android.database.ContentObserver
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import com.android.internal.logging.nano.MetricsProto
import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment
import com.android.settings.search.BaseSearchIndexProvider
import com.android.settingslib.search.SearchIndexable
import com.android.settingslib.widget.BannerMessagePreference
import java.util.Locale

@SearchIndexable
class LiquidGlassSettingsFragment :
    SettingsPreferenceFragment(),
    Preference.OnPreferenceChangeListener {

    private var blurDisabledBanner: BannerMessagePreference? = null
    private var materialPref: Preference? = null
    private var blurStrengthPref: Preference? = null
    private var refractionPref: Preference? = null
    private var rimLightPref: Preference? = null
    private var rimWidthPref: Preference? = null
    private var dispersionPref: Preference? = null
    private var tintPref: Preference? = null
    private var tiltPref: Preference? = null
    private var touchGlowPref: Preference? = null
    private var surfacesPref: MultiSelectListPreference? = null

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refreshUiState()
        }
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addPreferencesFromResource(R.xml.studio_settings_liquid_glass)

        blurDisabledBanner = findPreference(KEY_BLUR_BANNER)
        blurDisabledBanner?.apply {
            setAttentionLevel(BannerMessagePreference.AttentionLevel.MEDIUM)
            setPositiveButtonText(R.string.liquid_glass_enable_blurs_action)
            setPositiveButtonVisible(true)
            setPositiveButtonOnClickListener {
                Settings.Global.putInt(
                    contentResolver,
                    Settings.Global.DISABLE_WINDOW_BLURS,
                    0,
                )
                refreshUiState()
            }
        }

        materialPref = findPreference(KEY_MATERIAL)
        materialPref?.onPreferenceChangeListener = this
        blurStrengthPref = findPreference(KEY_BLUR_STRENGTH)
        refractionPref = findPreference(KEY_REFRACTION)
        rimLightPref = findPreference(KEY_RIM_LIGHT)
        rimWidthPref = findPreference(KEY_RIM_WIDTH)
        dispersionPref = findPreference(KEY_DISPERSION)
        tintPref = findPreference(KEY_TINT)
        tiltPref = findPreference(KEY_TILT_ENABLED)
        touchGlowPref = findPreference(KEY_TOUCH_GLOW)

        surfacesPref = findPreference<MultiSelectListPreference>(KEY_SURFACES)?.apply {
            val raw = Settings.System.getStringForUser(
                contentResolver,
                Settings.System.EOS_GLASS_SURFACES,
                UserHandle.USER_CURRENT,
            )
            val initial = parseOrDefault(this, raw)
            values = initial.toSet()
            summary = formatSurfacesSummary(this, initial)
            onPreferenceChangeListener = this@LiquidGlassSettingsFragment
        }

        refreshUiState()
    }

    override fun onResume() {
        super.onResume()
        val cr = contentResolver
        cr.registerContentObserver(
            Settings.System.getUriFor(Settings.System.EOS_GLASS_MATERIAL),
            false,
            observer,
            UserHandle.USER_ALL,
        )
        cr.registerContentObserver(
            Settings.Global.getUriFor(Settings.Global.DISABLE_WINDOW_BLURS),
            false,
            observer,
        )
        refreshUiState()
    }

    override fun onPause() {
        contentResolver.unregisterContentObserver(observer)
        super.onPause()
    }

    override fun onPreferenceChange(preference: Preference, newValue: Any?): Boolean {
        when (preference.key) {
            KEY_MATERIAL -> {
                val id = (newValue as? String)?.toIntOrNull() ?: 0
                updateDependenciesForMaterial(id)
                return true
            }
            KEY_SURFACES -> {
                val pref = surfacesPref ?: return false
                val selectedSet = (newValue as? Set<*>)
                    ?.mapNotNull { it as? String }
                    ?.toSet()
                    ?: emptySet()
                val ordered = orderedSelection(pref, selectedSet)
                Settings.System.putStringForUser(
                    contentResolver,
                    Settings.System.EOS_GLASS_SURFACES,
                    ordered.joinToString(","),
                    UserHandle.USER_CURRENT,
                )
                pref.values = ordered.toSet()
                pref.summary = formatSurfacesSummary(pref, ordered)
                return true
            }
            else -> return false
        }
    }

    override fun getMetricsCategory(): Int = MetricsProto.MetricsEvent.EXPRESSIVE_STUDIO

    private fun refreshUiState() {
        val disableBlurs = Settings.Global.getInt(
            contentResolver,
            Settings.Global.DISABLE_WINDOW_BLURS,
            0,
        ) != 0
        blurDisabledBanner?.isVisible = disableBlurs

        val materialId = Settings.System.getIntForUser(
            contentResolver,
            Settings.System.EOS_GLASS_MATERIAL,
            0,
            UserHandle.USER_CURRENT,
        ).coerceIn(0, 2)
        updateDependenciesForMaterial(materialId)
    }

    private fun updateDependenciesForMaterial(materialId: Int) {
        val active = materialId != 0
        val isLiquid = materialId == 2
        blurStrengthPref?.isEnabled = active
        rimLightPref?.isEnabled = active
        rimWidthPref?.isEnabled = active
        tintPref?.isEnabled = active
        tiltPref?.isEnabled = active
        touchGlowPref?.isEnabled = active
        surfacesPref?.isEnabled = active
        refractionPref?.isEnabled = isLiquid
        dispersionPref?.isEnabled = isLiquid
    }

    private fun parseOrDefault(pref: MultiSelectListPreference, raw: String?): List<String> {
        val valid = pref.entryValues?.map { it.toString() }?.toSet() ?: emptySet()
        if (raw == null) {
            return DEFAULT_SURFACES.filter { it in valid }
        }
        if (raw.isBlank()) {
            return emptyList()
        }
        return raw.split(",")
            .map { it.trim().lowercase(Locale.ROOT) }
            .filter { it in valid }
            .distinct()
    }

    private fun orderedSelection(
        pref: MultiSelectListPreference,
        selected: Set<String>,
    ): List<String> {
        val allValues = pref.entryValues?.map { it.toString() }.orEmpty()
        return allValues.filter { it in selected }
    }

    private fun formatSurfacesSummary(
        pref: MultiSelectListPreference,
        selected: List<String>,
    ): String {
        if (selected.isEmpty()) {
            return getString(R.string.liquid_glass_surfaces_none)
        }
        val entries = pref.entries ?: return selected.joinToString(", ")
        val values = pref.entryValues ?: return selected.joinToString(", ")
        val labelByKey = HashMap<String, String>(values.size)
        for (i in 0 until minOf(entries.size, values.size)) {
            labelByKey[values[i].toString()] = entries[i].toString()
        }
        return selected.mapNotNull { labelByKey[it] }.joinToString(", ")
    }

    companion object {
        private const val KEY_BLUR_BANNER = "eos_glass_blur_disabled_banner"
        private const val KEY_MATERIAL = "eos_glass_material"
        private const val KEY_BLUR_STRENGTH = "eos_glass_blur_strength"
        private const val KEY_REFRACTION = "eos_glass_refraction"
        private const val KEY_RIM_LIGHT = "eos_glass_rim_light"
        private const val KEY_RIM_WIDTH = "eos_glass_rim_width"
        private const val KEY_DISPERSION = "eos_glass_dispersion"
        private const val KEY_TINT = "eos_glass_tint"
        private const val KEY_TILT_ENABLED = "eos_glass_tilt_enabled"
        private const val KEY_TOUCH_GLOW = "eos_glass_touch_glow"
        private const val KEY_SURFACES = "eos_glass_surfaces"

        private val DEFAULT_SURFACES = listOf(
            "qs_tiles",
            "shade_notifications",
            "volume_panel",
            "power_menu",
            "dialogs",
            "pie",
        )

        @JvmField
        val SEARCH_INDEX_DATA_PROVIDER = BaseSearchIndexProvider(R.xml.studio_settings_liquid_glass)
    }
}
