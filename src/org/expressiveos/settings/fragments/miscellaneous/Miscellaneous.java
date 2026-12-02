/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.miscellaneous;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Resources;
import android.os.Bundle;
import android.os.UserHandle;
import android.provider.Settings;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.Preference.OnPreferenceChangeListener;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;
import androidx.preference.SwitchPreferenceCompat;

import com.android.internal.logging.nano.MetricsProto.MetricsEvent;
import com.android.internal.util.expressiveos.Utils;
import com.android.settings.R;
import com.android.settings.search.BaseSearchIndexProvider;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settingslib.search.SearchIndexable;

import java.util.List;

import org.expressiveos.settings.preferences.CustomSeekBarPreference;
import org.expressiveos.settings.preferences.SystemSettingSwitchPreference;
import org.expressiveos.settings.utils.PreferenceUtils;

@SearchIndexable
public class Miscellaneous extends SettingsPreferenceFragment implements
        Preference.OnPreferenceChangeListener {

    private static final String TAG = "Miscellaneous";

    private static final String KEY_THREE_FINGERS_SWIPE = "three_fingers_swipe";
    private static final String KEY_THREE_FINGERS_SWIPE_ACTION = "key_three_fingers_swipe_action";
    private static final int ACTION_NOTHING = 0;
    private static final String FLASHLIGHT_CALL_PREF = "flashlight_on_call";
    private static final String FLASHLIGHT_DND_PREF = "flashlight_on_call_ignore_dnd";
    private static final String FLASHLIGHT_RATE_PREF = "flashlight_on_call_rate";

    private ListPreference mThreeFingersSwipeAction;
    private ListPreference mFlashOnCall;
    private SwitchPreferenceCompat mFlashOnCallIgnoreDND;
    private CustomSeekBarPreference mFlashOnCallRate;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        addPreferencesFromResource(R.xml.studio_settings_miscellaneous);

        Context hostContext = getContext();
        if (hostContext == null) return;
        Context mContext = hostContext.getApplicationContext();
        final ContentResolver resolver = mContext.getContentResolver();
        final PreferenceScreen prefScreen = getPreferenceScreen();

        int threeFingersSwipeAction = Settings.System.getIntForUser(resolver,
                KEY_THREE_FINGERS_SWIPE_ACTION,
                ACTION_NOTHING,
                UserHandle.USER_CURRENT);
        mThreeFingersSwipeAction = initList(KEY_THREE_FINGERS_SWIPE, threeFingersSwipeAction);

        if (!Utils.deviceHasFlashlight(mContext)) {
            prefScreen.removePreferenceRecursively(FLASHLIGHT_CALL_PREF);
            prefScreen.removePreferenceRecursively(FLASHLIGHT_DND_PREF);
            prefScreen.removePreferenceRecursively(FLASHLIGHT_RATE_PREF);
        } else {
            mFlashOnCall = (ListPreference)
                    prefScreen.findPreference(FLASHLIGHT_CALL_PREF);
            if (mFlashOnCall != null) {
                mFlashOnCall.setOnPreferenceChangeListener(this);
            }

            mFlashOnCallIgnoreDND = (SwitchPreferenceCompat)
                    prefScreen.findPreference(FLASHLIGHT_DND_PREF);
            int value = Settings.System.getIntForUser(resolver,
                    Settings.System.FLASHLIGHT_ON_CALL, 0, UserHandle.USER_CURRENT);

            mFlashOnCallRate = (CustomSeekBarPreference)
                    prefScreen.findPreference(FLASHLIGHT_RATE_PREF);

            if (mFlashOnCallIgnoreDND != null) {
                mFlashOnCallIgnoreDND.setEnabled(value > 1);
            }
            if (mFlashOnCallRate != null) {
                mFlashOnCallRate.setEnabled(value > 0);
            }
        }
    }

    private ListPreference initList(String key, int value) {
        ListPreference list = (ListPreference) getPreferenceScreen().findPreference(key);
        if (list == null) return null;
        list.setValue(Integer.toString(value));
        list.setSummary(list.getEntry());
        list.setOnPreferenceChangeListener(this);
        return list;
    }

    private boolean handleListChange(ListPreference pref, Object newValue, String setting) {
        if (!(newValue instanceof String)) {
            return false;
        }
        String value = (String) newValue;
        int index = pref.findIndexOfValue(value);
        if (index < 0) {
            return false;
        }
        final int intValue;
        try {
            intValue = Integer.parseInt(value);
        } catch (NumberFormatException e) {
            return false;
        }
        pref.setSummary(pref.getEntries()[index]);
        Settings.System.putIntForUser(
                getContentResolver(), setting, intValue, UserHandle.USER_CURRENT);
        return true;
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        if (getContext() == null) return false;
        if (preference == mThreeFingersSwipeAction) {
            return handleListChange((ListPreference) preference, newValue,
                    KEY_THREE_FINGERS_SWIPE_ACTION);
        } else if (preference == mFlashOnCall) {
            if (!(newValue instanceof String)) return false;
            final int value;
            try {
                value = Integer.parseInt((String) newValue);
            } catch (NumberFormatException e) {
                return false;
            }
            if (mFlashOnCallIgnoreDND != null) {
                mFlashOnCallIgnoreDND.setEnabled(value > 1);
            }
            if (mFlashOnCallRate != null) {
                mFlashOnCallRate.setEnabled(value > 0);
            }
            return true;
        }
        return false;
    }

    @Override
    public void onResume() {
        super.onResume();
        PreferenceUtils.reloadCustomPrimarySwitches(getPreferenceScreen());
    }

    @Override
    public int getMetricsCategory() {
        return MetricsEvent.EXPRESSIVE_STUDIO;
    }

    public static final BaseSearchIndexProvider SEARCH_INDEX_DATA_PROVIDER =
            new BaseSearchIndexProvider(R.xml.studio_settings_miscellaneous) {

                @Override
                public List<String> getNonIndexableKeys(Context context) {
                    List<String> keys = super.getNonIndexableKeys(context);
                    final Resources res = context.getResources();

                    if (!Utils.deviceHasFlashlight(context)) {
                        keys.add(FLASHLIGHT_CALL_PREF);
                        keys.add(FLASHLIGHT_DND_PREF);
                        keys.add(FLASHLIGHT_RATE_PREF);
                    }

                    return keys;
                }
            };
}
