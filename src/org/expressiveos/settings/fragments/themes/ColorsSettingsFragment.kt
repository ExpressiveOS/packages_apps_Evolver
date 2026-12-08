/*
 * Copyright (C) 2024-2025 Lunaris AOSP
 * SPDX-FileCopyrightText: 2026 The ExpressiveOS Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 *      http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */

package org.expressiveos.settings.fragments.themes

import android.graphics.Color
import android.os.Bundle
import android.os.UserHandle
import android.provider.Settings
import androidx.preference.ListPreference
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import com.android.internal.logging.nano.MetricsProto.MetricsEvent
import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment
import com.android.settings.search.BaseSearchIndexProvider
import com.android.settingslib.search.SearchIndexable
import org.expressiveos.settings.preferences.CustomSeekBarPreference
import org.expressiveos.settings.preferences.colorpicker.ColorPickerPreference
import org.expressiveos.settings.utils.toArgb
import org.json.JSONObject

@SearchIndexable
class ColorsSettingsFragment : SettingsPreferenceFragment(),
    Preference.OnPreferenceChangeListener {

    companion object {
        private const val KEY_USE_WALLPAPER = "use_wallpaper_colors"
        private const val KEY_SEED_COLOR = "custom_seed_color"
        private const val KEY_WALLPAPER_SEED_COLOR = "wallpaper_seed_color"
        private const val KEY_THEME_STYLE = "theme_style"
        private const val KEY_FIDELITY = "fidelity_enabled"
        private const val KEY_CONTRAST = "contrast_level"
        private const val KEY_CHROMA = "chroma_boost"
        private const val KEY_CHROMA_ACCENT1 = "chroma_boost_accent1"
        private const val KEY_CHROMA_ACCENT2 = "chroma_boost_accent2"
        private const val KEY_CHROMA_ACCENT3 = "chroma_boost_accent3"
        private const val KEY_CHROMA_NEUTRAL1 = "chroma_boost_neutral1"
        private const val KEY_CHROMA_NEUTRAL2 = "chroma_boost_neutral2"
        private const val KEY_HUE_SHIFT = "hue_shift"
        private const val KEY_TONE_SHIFT_LIGHT = "tone_shift_light"
        private const val KEY_TONE_SHIFT_DARK = "tone_shift_dark"
        private const val KEY_USE_SECONDARY_SEED = "use_secondary_seed"
        private const val KEY_SECONDARY_SEED_COLOR = "secondary_seed_color"

        private const val DEFAULT_THEME_STYLE = "EXPRESSIVE"
        private const val DEFAULT_SEED_COLOR = "6750A4"
        private const val DEFAULT_SECONDARY_SEED_COLOR = "FF5500"

        private val WALLPAPER_COLOR_SOURCES = setOf(
            "home", "lock", "home_wallpaper", "lock_wallpaper"
        )

        private val DOUBLE_SLIDER_JSON_KEYS = mapOf(
            KEY_CHROMA to "_chroma_boost",
            KEY_CHROMA_ACCENT1 to "_chroma_accent1",
            KEY_CHROMA_ACCENT2 to "_chroma_accent2",
            KEY_CHROMA_ACCENT3 to "_chroma_accent3",
            KEY_CHROMA_NEUTRAL1 to "_chroma_neutral1",
            KEY_CHROMA_NEUTRAL2 to "_chroma_neutral2",
            KEY_HUE_SHIFT to "_hue_shift",
            KEY_TONE_SHIFT_LIGHT to "_tone_shift_light",
            KEY_TONE_SHIFT_DARK to "_tone_shift_dark",
        )

        @JvmField
        val SEARCH_INDEX_DATA_PROVIDER = BaseSearchIndexProvider(R.xml.monet_settings)
    }

    private lateinit var useWallpaperColors: SwitchPreferenceCompat
    private lateinit var seedColorPref: ColorPickerPreference
    private lateinit var wallpaperSeedColorPref: Preference
    private lateinit var themeStyle: ListPreference
    private lateinit var fidelity: SwitchPreferenceCompat
    private var contrast: CustomSeekBarPreference? = null
    private val doubleSliders = mutableMapOf<String, CustomSeekBarPreference>()
    private lateinit var useSecondarySeed: SwitchPreferenceCompat
    private lateinit var secondarySeedColorPref: ColorPickerPreference

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        parentFragmentManager.setFragmentResultListener(
            WallpaperColorPickerDialogFragment.REQUEST_KEY,
            this
        ) { _, bundle ->
            if (bundle.containsKey(WallpaperColorPickerDialogFragment.RESULT_COLOR_ARGB)) {
                val argb = bundle.getInt(WallpaperColorPickerDialogFragment.RESULT_COLOR_ARGB)
                applySeedColor(argb)
                updateSeedColor()
            }
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        addPreferencesFromResource(R.xml.monet_settings)

        useWallpaperColors = findPreference(KEY_USE_WALLPAPER)!!
        seedColorPref = findPreference(KEY_SEED_COLOR)!!
        wallpaperSeedColorPref = findPreference(KEY_WALLPAPER_SEED_COLOR)!!
        themeStyle = findPreference(KEY_THEME_STYLE)!!
        fidelity = findPreference(KEY_FIDELITY)!!
        contrast = findPreference(KEY_CONTRAST)

        useWallpaperColors.onPreferenceChangeListener = this
        seedColorPref.onPreferenceChangeListener = this

        wallpaperSeedColorPref.setOnPreferenceClickListener {
            showWallpaperColorPickerDialog()
            true
        }

        themeStyle.onPreferenceChangeListener = this
        fidelity.onPreferenceChangeListener = this
        contrast?.onPreferenceChangeListener = this

        doubleSliders.clear()
        DOUBLE_SLIDER_JSON_KEYS.keys.forEach { prefKey ->
            findPreference<CustomSeekBarPreference>(prefKey)?.let { slider ->
                slider.onPreferenceChangeListener = this
                doubleSliders[prefKey] = slider
            }
        }

        useSecondarySeed = findPreference(KEY_USE_SECONDARY_SEED)!!
        secondarySeedColorPref = findPreference(KEY_SECONDARY_SEED_COLOR)!!

        useSecondarySeed.onPreferenceChangeListener = this
        secondarySeedColorPref.onPreferenceChangeListener = this

        loadCurrentSettings()
        updateSeedColor()
        updateSeedColorVisibility(useWallpaperColors.isChecked)
        updateSecondarySeedColor()
        updateSecondarySeedVisibility(useSecondarySeed.isChecked)
    }

    private fun loadCurrentSettings() {
        try {
            val json = getCurrentSettings()

            val colorSource = json.optString("android.theme.customization.color_source", "home_wallpaper")
            val useWallpaper = colorSource in WALLPAPER_COLOR_SOURCES
            useWallpaperColors.isChecked = useWallpaper

            val style = json.optString("android.theme.customization.theme_style", DEFAULT_THEME_STYLE)
                .ifEmpty { DEFAULT_THEME_STYLE }
            themeStyle.value = style

            val fidelityValue = json.optBoolean("_fidelity_enabled", false)
            fidelity.isChecked = fidelityValue

            contrast?.let {
                val contrastValue = (json.optDouble("_contrast_level", 0.0) * 100).toInt()
                it.value = contrastValue
            }

            doubleSliders.forEach { (prefKey, slider) ->
                val jsonKey = DOUBLE_SLIDER_JSON_KEYS[prefKey] ?: return@forEach
                slider.value = json.optDouble(jsonKey, 0.0).toInt()
            }

            val secondarySeedHex = json.optString("_secondary_seed_color", "")
            useSecondarySeed.isChecked = secondarySeedHex.isNotEmpty()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun onPreferenceChange(preference: Preference, newValue: Any): Boolean {
        val key = preference.key
        DOUBLE_SLIDER_JSON_KEYS[key]?.let { jsonKey ->
            applyDoubleSlider(jsonKey, newValue as Int)
            return true
        }
        when (key) {
            KEY_USE_WALLPAPER -> {
                val useWallpaper = newValue as Boolean
                applyWallpaperColorsSetting(useWallpaper)
                updateSeedColor()
                updateSeedColorVisibility(useWallpaper)
                return true
            }
            KEY_THEME_STYLE -> {
                applyThemeStyle(newValue as String)
                return true
            }
            KEY_FIDELITY -> {
                applyFidelitySetting(newValue as Boolean)
                return true
            }
            KEY_CONTRAST -> {
                applyContrastLevel(newValue as Int)
                return true
            }
            KEY_USE_SECONDARY_SEED -> {
                val useSecondary = newValue as Boolean
                applyUseSecondarySeedSetting(useSecondary)
                updateSecondarySeedVisibility(useSecondary)
                return true
            }
            KEY_SEED_COLOR -> {
                applySeedColor(newValue as Int)
                return true
            }
            KEY_SECONDARY_SEED_COLOR -> {
                applySecondarySeedColor(newValue as Int)
                return true
            }
        }
        return false
    }

    private fun showWallpaperColorPickerDialog() {
        try {
            val dialog = WallpaperColorPickerDialogFragment.newInstance()
            dialog.show(parentFragmentManager, WallpaperColorPickerDialogFragment.TAG)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    // Seed colors live in a JSON blob, so the prefs are non-persistent and are
    // synced from it here without triggering the change listener.
    private fun updateSeedColor() {
        // system_palette is what SystemUI actually themes from and can be written
        // without _base_seed_color (hardware defaults, Wallpaper & style), so it wins.
        seedColorPref.setColor(
            parseSeed(
                currentSystemAccentHex(),
                "android.theme.customization.system_palette",
                "_base_seed_color"
            )
        )
    }

    private fun currentSystemAccentHex(): String = try {
        String.format(
            "%06X",
            0xFFFFFF and requireContext().getColor(android.R.color.system_accent1_500)
        )
    } catch (_: Exception) {
        DEFAULT_SEED_COLOR
    }

    private fun updateSecondarySeedColor() {
        secondarySeedColorPref.setColor(
            parseSeed(DEFAULT_SECONDARY_SEED_COLOR, "_secondary_seed_color")
        )
    }

    private fun parseSeed(default: String, vararg jsonKeys: String): Int {
        val stored = try {
            val json = getCurrentSettings()
            jsonKeys.firstNotNullOfOrNull { key -> json.optString(key, "").ifEmpty { null } } ?: ""
        } catch (e: Exception) {
            ""
        }
        val hex = stored.ifEmpty { default }.removePrefix("#")
        return try {
            Color.parseColor("#$hex") or 0xFF000000.toInt()
        } catch (e: Exception) {
            Color.parseColor("#$default") or 0xFF000000.toInt()
        }
    }

    // Hide the custom seed color rows unless custom colors are in use.
    private fun updateSeedColorVisibility(useWallpaper: Boolean) {
        seedColorPref.isVisible = !useWallpaper
        wallpaperSeedColorPref.isVisible = !useWallpaper
    }

    private fun updateSecondarySeedVisibility(useSecondary: Boolean) {
        secondarySeedColorPref.isVisible = useSecondary
    }

    private fun getCurrentSettings(): JSONObject {
        return try {
            val resolver = context?.contentResolver ?: return JSONObject("{}")
            val currentJson = Settings.Secure.getStringForUser(
                resolver,
                Settings.Secure.THEME_CUSTOMIZATION_OVERLAY_PACKAGES,
                UserHandle.USER_CURRENT
            )
            JSONObject(currentJson ?: "{}")
        } catch (e: Exception) {
            JSONObject("{}")
        }
    }

    private fun applySettings(json: JSONObject) {
        try {
            val resolver = context?.contentResolver ?: return
            json.put("_applied_timestamp", System.currentTimeMillis())
            Settings.Secure.putStringForUser(
                resolver,
                Settings.Secure.THEME_CUSTOMIZATION_OVERLAY_PACKAGES,
                json.toString(),
                UserHandle.USER_CURRENT
            )
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun applyWallpaperColorsSetting(useWallpaper: Boolean) {
        try {
            val json = getCurrentSettings()
            json.remove("android.theme.customization.seed_color_list")
            if (useWallpaper) {
                json.remove("android.theme.customization.system_palette")
                json.remove("android.theme.customization.accent_color")
                json.remove("android.theme.customization.dynamic_color")
                json.remove("android.theme.customization.color_index")
                json.remove("_base_seed_color")
                json.put("android.theme.customization.color_source", "home_wallpaper")
            } else {
                json.put("android.theme.customization.color_source", "preset")
                val existingHex = json.optString("_base_seed_color", "")
                val hex = existingHex.ifEmpty { currentSystemAccentHex() }
                json.put("_base_seed_color", hex)
                json.put("android.theme.customization.system_palette", hex)
                json.put("android.theme.customization.accent_color", hex)
            }
            applySettings(json)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun applySeedColor(argb: Int) {
        try {
            val json = getCurrentSettings()
            val hexColor = String.format("%06X", 0xFFFFFF and argb)
            json.remove("android.theme.customization.seed_color_list")
            json.put("_base_seed_color", hexColor)
            json.put("android.theme.customization.system_palette", hexColor)
            json.put("android.theme.customization.accent_color", hexColor)
            json.put("android.theme.customization.color_source", "preset")
            applySettings(json)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun applyThemeStyle(style: String) {
        try {
            val json = getCurrentSettings()
            json.put("android.theme.customization.theme_style", style)
            applySettings(json)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun applyFidelitySetting(enabled: Boolean) {
        try {
            val json = getCurrentSettings()
            json.put("_fidelity_enabled", enabled)
            applySettings(json)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun applyContrastLevel(value: Int) {
        try {
            val json = getCurrentSettings()
            json.put("_contrast_level", value / 100.0)
            applySettings(json)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun applyDoubleSlider(jsonKey: String, value: Int) {
        try {
            val json = getCurrentSettings()
            json.put(jsonKey, value.toDouble())
            applySettings(json)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun applySecondarySeedColor(argb: Int) {
        try {
            val json = getCurrentSettings()
            val hexColor = String.format("%06X", 0xFFFFFF and argb)
            json.put("_secondary_seed_color", hexColor)
            applySettings(json)
            useSecondarySeed.isChecked = true
            updateSecondarySeedVisibility(true)
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    private fun applyUseSecondarySeedSetting(enabled: Boolean) {
        try {
            val json = getCurrentSettings()
            if (enabled) {
                if (json.optString("_secondary_seed_color", "").isEmpty()) {
                    json.put("_secondary_seed_color", DEFAULT_SECONDARY_SEED_COLOR)
                }
            } else {
                json.put("_secondary_seed_color", "")
            }
            applySettings(json)
            updateSecondarySeedColor()
        } catch (e: Exception) {
            e.printStackTrace()
        }
    }

    override fun getMetricsCategory(): Int {
        return MetricsEvent.EXPRESSIVE_STUDIO
    }
}
