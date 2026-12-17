/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.miscellaneous

import android.os.Bundle
import android.os.UserHandle
import android.provider.Settings
import android.widget.Toast
import androidx.preference.MultiSelectListPreference
import androidx.preference.Preference
import com.android.internal.logging.nano.MetricsProto
import com.android.settings.R
import com.android.settings.SettingsPreferenceFragment
import com.android.settings.search.BaseSearchIndexProvider
import com.android.settingslib.search.SearchIndexable
import java.util.Locale

@SearchIndexable
class PieSettingsFragment : SettingsPreferenceFragment(), Preference.OnPreferenceChangeListener {

    private var actionsPref: MultiSelectListPreference? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        addPreferencesFromResource(R.xml.studio_settings_pie)

        val pref = findPreference<MultiSelectListPreference>(KEY_ACTIONS) ?: return
        actionsPref = pref
        val raw = Settings.System.getStringForUser(
            contentResolver,
            Settings.System.EOS_PIE_ACTIONS,
            UserHandle.USER_CURRENT,
        )
        val initial = parseOrDefault(pref, raw)
        pref.values = initial.toSet()
        pref.summary = formatSummary(pref, initial)
        pref.onPreferenceChangeListener = this
    }

    override fun onPreferenceChange(preference: Preference, newValue: Any?): Boolean {
        if (preference.key != KEY_ACTIONS) return false
        val pref = actionsPref ?: return false
        val selectedSet = (newValue as? Set<*>)
            ?.mapNotNull { it as? String }
            ?.toSet()
            ?: emptySet()
        val ordered = orderedSelection(pref, selectedSet)
        if (ordered.isEmpty()) {
            context?.let {
                Toast.makeText(it, R.string.pie_actions_min_error, Toast.LENGTH_SHORT).show()
            }
            return false
        }
        if (ordered.size > MAX_ACTIONS) {
            context?.let {
                Toast.makeText(it, getString(R.string.pie_actions_max_error, MAX_ACTIONS), Toast.LENGTH_SHORT).show()
            }
            return false
        }

        Settings.System.putStringForUser(
            contentResolver,
            Settings.System.EOS_PIE_ACTIONS,
            ordered.joinToString(","),
            UserHandle.USER_CURRENT,
        )
        pref.values = ordered.toSet()
        pref.summary = formatSummary(pref, ordered)
        return true
    }

    override fun getMetricsCategory(): Int = MetricsProto.MetricsEvent.EXPRESSIVE_STUDIO

    private fun parseOrDefault(pref: MultiSelectListPreference, raw: String?): List<String> {
        val valid = pref.entryValues?.map { it.toString() }?.toSet() ?: emptySet()
        val parsed = raw
            ?.split(",")
            ?.map { it.trim().lowercase(Locale.ROOT) }
            ?.filter { it in valid }
            ?.distinct()
            ?.take(MAX_ACTIONS)
            .orEmpty()
        return parsed.ifEmpty { DEFAULT_ACTIONS.filter { it in valid } }
    }

    private fun orderedSelection(
        pref: MultiSelectListPreference,
        selected: Set<String>,
    ): List<String> {
        val allValues = pref.entryValues?.map { it.toString() }.orEmpty()
        return allValues.filter { it in selected }
    }

    private fun formatSummary(pref: MultiSelectListPreference, selected: List<String>): String {
        val entries = pref.entries ?: return selected.joinToString(", ")
        val values = pref.entryValues ?: return selected.joinToString(", ")
        val labelByKey = HashMap<String, String>(values.size)
        for (i in 0 until minOf(entries.size, values.size)) {
            labelByKey[values[i].toString()] = entries[i].toString()
        }
        return selected.mapNotNull { labelByKey[it] }.joinToString(", ")
    }

    companion object {
        private const val KEY_ACTIONS = "eos_pie_actions"
        private const val MAX_ACTIONS = 9
        private val DEFAULT_ACTIONS = listOf(
            "back",
            "home",
            "recents",
            "notifications",
            "flashlight",
            "screenshot",
            "power",
        )

        @JvmField
        val SEARCH_INDEX_DATA_PROVIDER = BaseSearchIndexProvider(R.xml.studio_settings_pie)
    }
}
