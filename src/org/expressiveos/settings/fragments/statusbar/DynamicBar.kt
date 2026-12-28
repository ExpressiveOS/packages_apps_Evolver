/*
 * SPDX-FileCopyrightText: crDroid Android Project
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.statusbar

import android.content.ContentResolver
import android.content.Context
import android.content.pm.PackageManager
import android.database.ContentObserver
import android.net.Uri
import android.os.Bundle
import android.os.Handler
import android.os.Looper
import android.os.UserHandle
import android.provider.Settings
import androidx.preference.Preference
import androidx.preference.SwitchPreferenceCompat
import com.android.internal.logging.nano.MetricsProto
import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment
import com.android.settings.search.BaseSearchIndexProvider
import com.android.settingslib.search.SearchIndexable
import org.json.JSONArray

@SearchIndexable
class DynamicBar : SettingsPreferenceFragment() {

    private val resolver: ContentResolver
        get() = requireContext().contentResolver

    private val handler = Handler(Looper.getMainLooper())
    private var settingsObserver: ContentObserver? = null

    private val eventTypeIds = listOf(
        "screen_recording",
        "privacy",
        "audio_recording",
        "media",
        "now_playing",
        "call",
        "notification",
        "timer",
        "stopwatch",
        "alarm",
        "charging",
        "bluetooth",
        "hotspot",
        "ringer",
        "vpn",
        "clipboard",
        "torch",
        "casting",
        "promoted_ongoing",
        "sports",
        "app_switch",
        "biometric_unlock",
    )

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addPreferencesFromResource(R.xml.dynamic_bar)

        setupKeyguardSubPrefs()
        setupEventToggles()
        updateCompactNotificationVisibility()
        registerObserver()
    }

    override fun onDestroy() {
        settingsObserver?.let { observer ->
            context?.contentResolver?.unregisterContentObserver(observer)
        }
        settingsObserver = null
        handler.removeCallbacksAndMessages(null)
        super.onDestroy()
    }

    private fun setupKeyguardSubPrefs() {
        val keyguardPref = findPreference<SwitchPreferenceCompat>(SETTINGS_KEY_KEYGUARD_ENABLED)
        keyguardPref?.setOnPreferenceChangeListener { _, newValue ->
            updateKeyguardSubPrefsVisibility(newValue as Boolean)
            true
        }
        // Set initial visibility from current setting value
        val keyguardEnabled = Settings.Secure.getIntForUser(
            resolver, SETTINGS_KEY_KEYGUARD_ENABLED, 1, UserHandle.USER_CURRENT
        ) == 1
        updateKeyguardSubPrefsVisibility(keyguardEnabled)
    }

    private fun updateKeyguardSubPrefsVisibility(keyguardEnabled: Boolean) {
        findPreference<Preference>(SETTINGS_KEY_BATTERY_CHIP_MODE)?.isVisible = keyguardEnabled
    }

    private fun setupEventToggles() {
        val disabledEvents = getDisabledEvents()
        val nowPlayingAvailable = isNowPlayingSupported(requireContext())

        for (typeId in eventTypeIds) {
            val pref = findPreference<SwitchPreferenceCompat>("event_$typeId") ?: continue
            if (typeId == "now_playing" && !nowPlayingAvailable) {
                pref.isVisible = false
                continue
            }
            pref.isChecked = typeId !in disabledEvents
            pref.setOnPreferenceChangeListener { _, newValue ->
                val enabled = newValue as Boolean
                toggleEvent(typeId, enabled)
                if (typeId == "notification") {
                    updateCompactNotificationVisibility(enabled)
                }
                true
            }
        }
    }

    private fun getDisabledEvents(): Set<String> {
        val json = Settings.Secure.getStringForUser(
            resolver, SETTINGS_KEY_EVENTS, UserHandle.USER_CURRENT
        ) ?: return emptySet()

        if (json.isBlank()) return emptySet()

        return try {
            val arr = JSONArray(json)
            (0 until arr.length()).mapTo(mutableSetOf()) { arr.getString(it) }
        } catch (_: Exception) {
            emptySet()
        }
    }

    private fun toggleEvent(typeId: String, enabled: Boolean) {
        val current = getDisabledEvents()
        val updated = if (enabled) current - typeId else current + typeId
        val json = if (updated.isEmpty()) "" else JSONArray(updated.toList()).toString()
        Settings.Secure.putStringForUser(
            resolver, SETTINGS_KEY_EVENTS, json, UserHandle.USER_CURRENT
        )
    }

    private fun updateCompactNotificationVisibility(notifEnabled: Boolean? = null) {
        val compactPref = findPreference<Preference>(SETTINGS_KEY_COMPACT_NOTIFICATIONS)
        val visible = notifEnabled
            ?: (findPreference<SwitchPreferenceCompat>("event_notification")?.isChecked == true)
        compactPref?.isVisible = visible
    }

    private fun registerObserver() {
        settingsObserver = object : ContentObserver(handler) {
            override fun onChange(selfChange: Boolean, uri: Uri?) {
                if (!isAdded || context == null) return
                when (uri?.lastPathSegment) {
                    SETTINGS_KEY_EVENTS -> {
                        val disabledEvents = getDisabledEvents()
                        for (typeId in eventTypeIds) {
                            val pref = findPreference<SwitchPreferenceCompat>("event_$typeId")
                            pref?.isChecked = typeId !in disabledEvents
                        }
                        updateCompactNotificationVisibility()
                    }
                    SETTINGS_KEY_KEYGUARD_ENABLED -> {
                        val enabled = Settings.Secure.getIntForUser(
                            resolver, SETTINGS_KEY_KEYGUARD_ENABLED, 1, UserHandle.USER_CURRENT
                        ) == 1
                        updateKeyguardSubPrefsVisibility(enabled)
                    }
                }
            }
        }

        resolver.registerContentObserver(
            Settings.Secure.getUriFor(SETTINGS_KEY_EVENTS),
            false, settingsObserver!!
        )
        resolver.registerContentObserver(
            Settings.Secure.getUriFor(SETTINGS_KEY_KEYGUARD_ENABLED),
            false, settingsObserver!!
        )
    }

    override fun getMetricsCategory(): Int {
        return MetricsProto.MetricsEvent.EXPRESSIVE_STUDIO
    }

    companion object {
        private const val SETTINGS_KEY_ENABLED = "ax_dynamic_bar_enabled"
        private const val SETTINGS_KEY_KEYGUARD_ENABLED = "ax_dynamic_bar_keyguard_enabled"
        private const val SETTINGS_KEY_EVENTS = "ax_dynamic_bar_events"
        private const val SETTINGS_KEY_COMPACT_NOTIFICATIONS = "ax_dynamic_bar_compact_notifications"
        private const val SETTINGS_KEY_BATTERY_CHIP_MODE = "ax_dynamic_bar_keyguard_battery_chip_mode"

        @JvmStatic
        fun reset(context: Context) {
            val resolver = context.contentResolver
            Settings.Secure.putIntForUser(
                resolver, SETTINGS_KEY_ENABLED, 0,
                UserHandle.USER_CURRENT
            )
            Settings.Secure.putIntForUser(
                resolver, SETTINGS_KEY_KEYGUARD_ENABLED, 1,
                UserHandle.USER_CURRENT
            )
            Settings.Secure.putIntForUser(
                resolver, SETTINGS_KEY_COMPACT_NOTIFICATIONS, 1,
                UserHandle.USER_CURRENT
            )
            Settings.Secure.putIntForUser(
                resolver, SETTINGS_KEY_BATTERY_CHIP_MODE, 1,
                UserHandle.USER_CURRENT
            )
            Settings.Secure.putStringForUser(
                resolver, SETTINGS_KEY_EVENTS, "",
                UserHandle.USER_CURRENT
            )
        }

        private const val NOW_PLAYING_AS_PACKAGE = "com.google.android.as"
        private const val NOW_PLAYING_APP_PACKAGE = "com.google.android.apps.pixel.nowplaying"

        private fun isPackageEnabled(pm: PackageManager, packageName: String): Boolean {
            return try {
                pm.getApplicationInfo(packageName, 0).enabled
            } catch (_: PackageManager.NameNotFoundException) {
                false
            }
        }

        private fun isNowPlayingSupported(context: Context): Boolean {
            val pm = context.packageManager
            return isPackageEnabled(pm, NOW_PLAYING_AS_PACKAGE) ||
                isPackageEnabled(pm, NOW_PLAYING_APP_PACKAGE)
        }

        @JvmField
        val SEARCH_INDEX_DATA_PROVIDER = object : BaseSearchIndexProvider(R.xml.dynamic_bar) {
            override fun getNonIndexableKeys(context: Context): MutableList<String> {
                val keys = super.getNonIndexableKeys(context)
                if (!isNowPlayingSupported(context)) {
                    keys.add("event_now_playing")
                }
                return keys
            }
        }
    }
}
