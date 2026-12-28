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
import androidx.preference.ListPreference
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import com.android.internal.logging.nano.MetricsProto
import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment
import com.android.settings.search.BaseSearchIndexProvider
import com.android.settingslib.search.SearchIndexable
import com.android.settingslib.widget.BannerMessagePreference
import java.util.Locale
import org.expressiveos.settings.preferences.SystemSettingSeekBarPreference
import org.expressiveos.settings.preferences.SystemSettingSwitchPreference

@SearchIndexable
class LiquidGlassSettingsFragment :
    SettingsPreferenceFragment(),
    Preference.OnPreferenceChangeListener {

    private var blurDisabledBanner: BannerMessagePreference? = null
    private var materialPref: ListPreference? = null
    private var blurStrengthPref: SystemSettingSeekBarPreference? = null
    private var refractionPref: SystemSettingSeekBarPreference? = null
    private var rimLightPref: SystemSettingSeekBarPreference? = null
    private var rimWidthPref: SystemSettingSeekBarPreference? = null
    private var dispersionPref: SystemSettingSeekBarPreference? = null
    private var tintPref: SystemSettingSeekBarPreference? = null
    private var readabilityPref: Preference? = null
    private var tiltPref: SystemSettingSwitchPreference? = null
    private var touchGlowPref: SystemSettingSwitchPreference? = null
    private var surfacesPref: MultiSelectListPreference? = null

    private val observer = object : ContentObserver(Handler(Looper.getMainLooper())) {
        override fun onChange(selfChange: Boolean) {
            refreshUiState()
        }
    }

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {
        clampStoredRimWidthIfNeeded()
        super.onCreatePreferences(savedInstanceState, rootKey)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        // Clamp legacy stored rim width (e.g. 14dp -> 6dp) before inflating SeekBar preferences
        // so Material Slider never sees a persisted value outside 1..6dp.
        clampStoredRimWidthIfNeeded()
        addPreferencesFromResource(R.xml.studio_settings_liquid_glass)

        blurDisabledBanner = findPreference(KEY_BLUR_BANNER)
        blurDisabledBanner?.setAttentionLevel(BannerMessagePreference.AttentionLevel.MEDIUM)

        materialPref = findPreference(KEY_MATERIAL)
        materialPref?.onPreferenceChangeListener = this
        blurStrengthPref = findPreference(KEY_BLUR_STRENGTH)
        refractionPref = findPreference(KEY_REFRACTION)
        rimLightPref = findPreference(KEY_RIM_LIGHT)
        rimWidthPref = findPreference(KEY_RIM_WIDTH)
        dispersionPref = findPreference(KEY_DISPERSION)
        tintPref = findPreference(KEY_TINT)
        readabilityPref = findPreference(KEY_READABILITY)
        tiltPref = findPreference(KEY_TILT_ENABLED)
        touchGlowPref = findPreference(KEY_TOUCH_GLOW)

        surfacesPref = findPreference<MultiSelectListPreference>(KEY_SURFACES)?.apply {
            onPreferenceChangeListener = this@LiquidGlassSettingsFragment
        }

        refreshUiState()
    }

    override fun onResume() {
        super.onResume()
        clampStoredRimWidthIfNeeded()
        val cr = contentResolver
        for (key in OBSERVED_SYSTEM_KEYS) {
            cr.registerContentObserver(
                Settings.System.getUriFor(key),
                false,
                observer,
                UserHandle.USER_ALL,
            )
        }
        cr.registerContentObserver(
            Settings.Secure.getUriFor(Settings.Secure.EOS_BLACK_THEME),
            false,
            observer,
            UserHandle.USER_ALL,
        )
        cr.registerContentObserver(
            Settings.Secure.getUriFor(KEY_BERRY_BLACK_THEME),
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
                val id = ((newValue as? String)?.toIntOrNull() ?: 0).coerceIn(0, 2)
                if (id == 1 || id == 2) {
                    clearPureBlackIfEnabled()
                }
                updateDependenciesForMaterial(id)
                updateWarningBanner(materialId = id)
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

    private fun clampStoredRimWidthIfNeeded() {
        val ctx = context ?: return
        val cr = ctx.contentResolver
        val stored = Settings.System.getIntForUser(
            cr,
            Settings.System.EOS_GLASS_RIM_WIDTH,
            DEFAULT_RIM_WIDTH_DP,
            UserHandle.USER_CURRENT,
        )
        if (stored > MAX_RIM_WIDTH_DP) {
            Settings.System.putIntForUser(
                cr,
                Settings.System.EOS_GLASS_RIM_WIDTH,
                MAX_RIM_WIDTH_DP,
                UserHandle.USER_CURRENT,
            )
        } else if (stored < MIN_RIM_WIDTH_DP) {
            Settings.System.putIntForUser(
                cr,
                Settings.System.EOS_GLASS_RIM_WIDTH,
                MIN_RIM_WIDTH_DP,
                UserHandle.USER_CURRENT,
            )
        }
    }

    private fun isPureBlackEnabled(): Boolean {
        val cr = contentResolver
        val eosBlack = Settings.Secure.getIntForUser(
            cr,
            Settings.Secure.EOS_BLACK_THEME,
            0,
            UserHandle.USER_CURRENT,
        ) == 1
        val berryBlack = Settings.Secure.getIntForUser(
            cr,
            KEY_BERRY_BLACK_THEME,
            0,
            UserHandle.USER_CURRENT,
        ) == 1
        return eosBlack || berryBlack
    }

    private fun clearPureBlackIfEnabled() {
        val cr = contentResolver
        val eosBlack = Settings.Secure.getIntForUser(
            cr,
            Settings.Secure.EOS_BLACK_THEME,
            0,
            UserHandle.USER_CURRENT,
        )
        val berryBlack = Settings.Secure.getIntForUser(
            cr,
            KEY_BERRY_BLACK_THEME,
            0,
            UserHandle.USER_CURRENT,
        )
        if (eosBlack == 1 || berryBlack == 1) {
            Settings.Secure.putIntForUser(
                cr,
                Settings.Secure.EOS_BLACK_THEME,
                0,
                UserHandle.USER_CURRENT,
            )
            Settings.Secure.putIntForUser(
                cr,
                KEY_BERRY_BLACK_THEME,
                0,
                UserHandle.USER_CURRENT,
            )
        }
    }

    private fun updateWarningBanner(materialId: Int) {
        val banner = blurDisabledBanner ?: return
        val disableBlurs = Settings.Global.getInt(
            contentResolver,
            Settings.Global.DISABLE_WINDOW_BLURS,
            0,
        ) != 0
        val pureBlackPaused = materialId != 0 && isPureBlackEnabled()

        when {
            disableBlurs -> {
                banner.setTitle(R.string.liquid_glass_blur_disabled_title)
                banner.setSummary(R.string.liquid_glass_blur_disabled_summary)
                banner.setPositiveButtonText(R.string.liquid_glass_enable_blurs_action)
                banner.setPositiveButtonVisible(true)
                banner.setPositiveButtonOnClickListener {
                    Settings.Global.putInt(
                        contentResolver,
                        Settings.Global.DISABLE_WINDOW_BLURS,
                        0,
                    )
                    refreshUiState()
                }
                banner.isVisible = true
            }
            pureBlackPaused -> {
                banner.setTitle(R.string.liquid_glass_pure_black_paused_title)
                banner.setSummary(R.string.liquid_glass_pure_black_paused_summary)
                banner.setPositiveButtonText(R.string.liquid_glass_disable_pure_black_action)
                banner.setPositiveButtonVisible(true)
                banner.setPositiveButtonOnClickListener {
                    clearPureBlackIfEnabled()
                    refreshUiState()
                }
                banner.isVisible = true
            }
            else -> {
                banner.isVisible = false
            }
        }
    }

    private fun refreshUiState() {
        clampStoredRimWidthIfNeeded()

        val materialId = Settings.System.getIntForUser(
            contentResolver,
            Settings.System.EOS_GLASS_MATERIAL,
            0,
            UserHandle.USER_CURRENT,
        ).coerceIn(0, 2)
        materialPref?.let { pref ->
            val targetValue = materialId.toString()
            if (pref.value != targetValue) {
                pref.value = targetValue
            }
        }
        updateDependenciesForMaterial(materialId)
        updateWarningBanner(materialId)

        syncSeekBar(
            blurStrengthPref,
            Settings.System.EOS_GLASS_BLUR_STRENGTH,
            DEFAULT_BLUR_STRENGTH,
            0,
            100,
        )
        syncSeekBar(
            refractionPref,
            Settings.System.EOS_GLASS_REFRACTION,
            DEFAULT_REFRACTION,
            0,
            100,
        )
        syncSeekBar(
            rimLightPref,
            Settings.System.EOS_GLASS_RIM_LIGHT,
            DEFAULT_RIM_LIGHT,
            0,
            100,
        )
        syncSeekBar(
            rimWidthPref,
            Settings.System.EOS_GLASS_RIM_WIDTH,
            DEFAULT_RIM_WIDTH_DP,
            MIN_RIM_WIDTH_DP,
            MAX_RIM_WIDTH_DP,
        )
        syncSeekBar(
            dispersionPref,
            Settings.System.EOS_GLASS_DISPERSION,
            DEFAULT_DISPERSION,
            0,
            100,
        )
        syncSeekBar(
            tintPref,
            Settings.System.EOS_GLASS_TINT,
            DEFAULT_TINT,
            0,
            100,
        )
        syncSwitch(tiltPref, Settings.System.EOS_GLASS_TILT_ENABLED, true)
        syncSwitch(touchGlowPref, Settings.System.EOS_GLASS_TOUCH_GLOW, true)

        surfacesPref?.let { pref ->
            val raw = Settings.System.getStringForUser(
                contentResolver,
                Settings.System.EOS_GLASS_SURFACES,
                UserHandle.USER_CURRENT,
            )
            val parsed = parseOrDefault(pref, raw)
            if (pref.values != parsed.toSet()) {
                pref.values = parsed.toSet()
            }
            pref.summary = formatSurfacesSummary(pref, parsed)
        }
    }

    private fun syncSeekBar(
        pref: SystemSettingSeekBarPreference?,
        key: String,
        defaultVal: Int,
        minVal: Int,
        maxVal: Int,
    ) {
        pref ?: return
        val value = Settings.System.getIntForUser(
            contentResolver,
            key,
            defaultVal,
            UserHandle.USER_CURRENT,
        ).coerceIn(minVal, maxVal)
        if (pref.value != value) {
            pref.value = value
        }
    }

    private fun syncSwitch(
        pref: SystemSettingSwitchPreference?,
        key: String,
        defaultVal: Boolean,
    ) {
        pref ?: return
        val enabled = Settings.System.getIntForUser(
            contentResolver,
            key,
            if (defaultVal) 1 else 0,
            UserHandle.USER_CURRENT,
        ) != 0
        if (pref.isChecked != enabled) {
            pref.isChecked = enabled
        }
    }

    private fun updateDependenciesForMaterial(materialId: Int) {
        val active = materialId != 0
        val isLiquid = materialId == 2
        blurStrengthPref?.isEnabled = active
        rimLightPref?.isEnabled = active
        rimWidthPref?.isEnabled = active
        tintPref?.isEnabled = active
        readabilityPref?.isEnabled = active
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
        private const val KEY_READABILITY = "eos_glass_readability"
        private const val KEY_TILT_ENABLED = "eos_glass_tilt_enabled"
        private const val KEY_TOUCH_GLOW = "eos_glass_touch_glow"
        private const val KEY_SURFACES = "eos_glass_surfaces"
        private const val KEY_BERRY_BLACK_THEME = "berry_black_theme"

        private const val DEFAULT_BLUR_STRENGTH = 65
        private const val DEFAULT_REFRACTION = 45
        private const val DEFAULT_RIM_LIGHT = 55
        private const val DEFAULT_RIM_WIDTH_DP = 2
        private const val MIN_RIM_WIDTH_DP = 1
        private const val MAX_RIM_WIDTH_DP = 6
        private const val DEFAULT_DISPERSION = 25
        private const val DEFAULT_TINT = 20

        private val OBSERVED_SYSTEM_KEYS = listOf(
            Settings.System.EOS_GLASS_MATERIAL,
            Settings.System.EOS_GLASS_BLUR_STRENGTH,
            Settings.System.EOS_GLASS_REFRACTION,
            Settings.System.EOS_GLASS_RIM_LIGHT,
            Settings.System.EOS_GLASS_RIM_WIDTH,
            Settings.System.EOS_GLASS_DISPERSION,
            Settings.System.EOS_GLASS_TINT,
            Settings.System.EOS_GLASS_TILT_ENABLED,
            Settings.System.EOS_GLASS_TOUCH_GLOW,
            Settings.System.EOS_GLASS_SURFACES,
        )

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
