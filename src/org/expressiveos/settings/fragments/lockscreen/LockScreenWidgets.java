/*
 * Copyright (C) 2023-2024 the risingOS Android Project
 *
 * Licensed under the Apache License, Version 2.0 (the "License");
 * you may not use this file except in compliance with the License.
 * You may obtain a copy of the License at
 *
 * http://www.apache.org/licenses/LICENSE-2.0
 *
 * Unless required by applicable law or agreed to in writing, software
 * distributed under the License is distributed on an "AS IS" BASIS,
 * WITHOUT WARRANTIES OR CONDITIONS OF ANY KIND, either express or implied.
 * See the License for the specific language governing permissions and
 * limitations under the License.
 */
package org.expressiveos.settings.fragments.lockscreen;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.Intent;
import android.graphics.Bitmap;
import android.graphics.BitmapFactory;
import android.net.Uri;
import android.os.Bundle;
import android.os.UserHandle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.text.TextUtils;
import android.view.View;
import android.widget.Toast;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceScreen;
import androidx.preference.Preference.OnPreferenceChangeListener;
import androidx.preference.SwitchPreferenceCompat;

import com.android.internal.logging.nano.MetricsProto;
import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settings.search.BaseSearchIndexProvider;
import com.android.settingslib.search.SearchIndexable;

import org.expressiveos.settings.preferences.SystemSettingMainSwitchPreference;

import org.expressiveos.settings.preferences.colorpicker.SystemSettingColorPickerPreference;
import org.expressiveos.settings.preferences.SystemSettingSeekBarPreference;

import java.util.Arrays;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.stream.Collectors;

@SearchIndexable
public class LockScreenWidgets extends SettingsPreferenceFragment implements Preference.OnPreferenceChangeListener {

    public static final String TAG = "LockScreenWidgets";

    private static final String MAIN_WIDGET_1_KEY = "main_custom_widgets1";
    private static final String MAIN_WIDGET_2_KEY = "main_custom_widgets2";
    private static final String EXTRA_WIDGET_1_KEY = "custom_widgets1";
    private static final String EXTRA_WIDGET_2_KEY = "custom_widgets2";
    private static final String EXTRA_WIDGET_3_KEY = "custom_widgets3";
    private static final String EXTRA_WIDGET_4_KEY = "custom_widgets4";
    private static final String KEY_SLOTS_CATEGORY = "lockscreen_widgets_slots_category";

    private static final String LOCKSCREEN_WIDGETS_KEY = "lockscreen_widgets";
    private static final String LOCKSCREEN_WIDGETS_EXTRAS_KEY = "lockscreen_widgets_extras";
    private static final String LOCKSCREEN_WIDGETS_COLOR_MODE_KEY = "lockscreen_widgets_color_mode";
    private static final String LOCKSCREEN_WIDGETS_COLOR_KEY = "lockscreen_widgets_custom_color";
    private static final String LOCKSCREEN_WIDGETS_STYLE_KEY = "lockscreen_widgets_style";
    private static final String LOCKSCREEN_WIDGETS_TRANSPARENCY_KEY = "lockscreen_widgets_transparency";

    private Preference mMainWidget1;
    private Preference mMainWidget2;
    private Preference mExtraWidget1;
    private Preference mExtraWidget2;
    private Preference mExtraWidget3;
    private Preference mExtraWidget4;
    private PreferenceCategory mSlotsCategory;
    
    private ListPreference mLockScreenWidgetsColorModePref;
    private SystemSettingColorPickerPreference mLockScreenWidgetsColorPref;
    private SystemSettingMainSwitchPreference mLockScreenWidgetsEnabledPref;
    private ListPreference mLockScreenWidgetsStylePref;
    private SystemSettingSeekBarPreference mLockScreenWidgetsTransparencyPref;
    private List<Preference> mWidgetPreferences;
    
    private Map<Preference, String> widgetKeysMap = new HashMap<>();

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        addPreferencesFromResource(R.xml.studio_settings_lock_screen_widgets);

        initializePreferences();
        setupListeners();

        Context context = getContext();
        if (context == null) return;
        boolean isLsWidgetsEnabled = Settings.System.getIntForUser(
                context.getContentResolver(),
                "lockscreen_widgets_enabled",
                0,
                UserHandle.USER_CURRENT) != 0;

        if (mLockScreenWidgetsEnabledPref != null) {
            mLockScreenWidgetsEnabledPref.setChecked(isLsWidgetsEnabled);
        }
        showWidgetPreferences(isLsWidgetsEnabled);
        updateTransparencyPref(mLockScreenWidgetsStylePref != null
                ? mLockScreenWidgetsStylePref.getValue() : null);
        updateCustomColorPref(mLockScreenWidgetsColorModePref != null
                ? mLockScreenWidgetsColorModePref.getValue() : null);

        loadInitialPreferences();
    }

    private void initializePreferences() {
        mMainWidget1 = findPreference(MAIN_WIDGET_1_KEY);
        mMainWidget2 = findPreference(MAIN_WIDGET_2_KEY);
        mExtraWidget1 = findPreference(EXTRA_WIDGET_1_KEY);
        mExtraWidget2 = findPreference(EXTRA_WIDGET_2_KEY);
        mExtraWidget3 = findPreference(EXTRA_WIDGET_3_KEY);
        mExtraWidget4 = findPreference(EXTRA_WIDGET_4_KEY);

        mWidgetPreferences = Arrays.asList(
                mMainWidget1, 
                mMainWidget2, 
                mExtraWidget1, 
                mExtraWidget2, 
                mExtraWidget3, 
                mExtraWidget4);

        mLockScreenWidgetsEnabledPref = findPreference("lockscreen_widgets_enabled");

        mLockScreenWidgetsColorModePref = findPreference(LOCKSCREEN_WIDGETS_COLOR_MODE_KEY);
        mLockScreenWidgetsColorPref = findPreference(LOCKSCREEN_WIDGETS_COLOR_KEY);
        mLockScreenWidgetsStylePref = findPreference(LOCKSCREEN_WIDGETS_STYLE_KEY);
        mLockScreenWidgetsTransparencyPref = findPreference(LOCKSCREEN_WIDGETS_TRANSPARENCY_KEY);

        mSlotsCategory = findPreference(KEY_SLOTS_CATEGORY);
    }

    private void setupListeners() {
        for (Preference widgetPref : mWidgetPreferences) {
            if (widgetPref != null) {
                widgetPref.setOnPreferenceChangeListener(this);
                widgetKeysMap.put(widgetPref, "");
            }
        }
        if (mLockScreenWidgetsEnabledPref != null) {
            mLockScreenWidgetsEnabledPref.setOnPreferenceChangeListener(this);
        }
        if (mLockScreenWidgetsStylePref != null) {
            mLockScreenWidgetsStylePref.setOnPreferenceChangeListener(this);
        }
        if (mLockScreenWidgetsColorModePref != null) {
            mLockScreenWidgetsColorModePref.setOnPreferenceChangeListener(this);
        }
    }

    private void showWidgetPreferences(boolean isEnabled) {
        for (Preference widgetPref : mWidgetPreferences) {
            if (widgetPref != null) {
                widgetPref.setVisible(isEnabled);
            }
        }
        if (mSlotsCategory != null) {
            mSlotsCategory.setVisible(isEnabled);
        }
    }

    private void loadInitialPreferences() {
        Context context = getContext();
        if (context == null) return;
        ContentResolver resolver = context.getContentResolver();
        String mainWidgets = Settings.System.getStringForUser(
                resolver, LOCKSCREEN_WIDGETS_KEY, UserHandle.USER_CURRENT);
        setWidgetAndPreferenceValues(mainWidgets, mMainWidget1, mMainWidget2);
        String extraWidgets = Settings.System.getStringForUser(
                resolver, LOCKSCREEN_WIDGETS_EXTRAS_KEY, UserHandle.USER_CURRENT);
        setWidgetAndPreferenceValues(extraWidgets, mExtraWidget1, mExtraWidget2, mExtraWidget3, mExtraWidget4);
    }

    private void setWidgetAndPreferenceValues(String widgets, Preference... preferences) {
        if (widgets == null) {
            return;
        }
        List<String> widgetList = Arrays.asList(widgets.split(","));
        for (int i = 0; i < preferences.length && i < widgetList.size(); i++) {
            String value = widgetList.get(i).trim();
            Preference pref = preferences[i];
            widgetKeysMap.put(pref, value);
            if (pref instanceof ListPreference) {
                ((ListPreference) pref).setValue(value);
            }
        }
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        if (widgetKeysMap.containsKey(preference)) {
            widgetKeysMap.put(preference, String.valueOf(newValue));
            updateWidgetPreferences();
            return true;
        } else if (preference == mLockScreenWidgetsEnabledPref) {
            boolean isEnabled = (boolean) newValue;
            showWidgetPreferences(isEnabled);
            mLockScreenWidgetsEnabledPref.setChecked(isEnabled);
            return true;
        } else if (preference == mLockScreenWidgetsStylePref) {
            updateTransparencyPref((String) newValue);
            return true;
        } else if (preference == mLockScreenWidgetsColorModePref) {
            updateCustomColorPref((String) newValue);
            return true;
        }
        return false;
    }

    private void updateTransparencyPref(String prefValue) {
        if (mLockScreenWidgetsTransparencyPref == null) return;
        Integer intVal = null;
        if (prefValue != null) {
            try {
                intVal = Integer.parseInt(prefValue);
            } catch (NumberFormatException ignored) {
            }
        }
        boolean shouldShowSlider = (intVal != null && (intVal == 2 || intVal == 3));
        mLockScreenWidgetsTransparencyPref.setVisible(shouldShowSlider);
    }

    private void updateCustomColorPref(String value) {
        if (mLockScreenWidgetsColorPref == null) return;
        boolean shouldShow = "custom".equals(value);
        mLockScreenWidgetsColorPref.setVisible(shouldShow);
    }

    private void updateWidgetPreferences() {
        List<String> mainWidgetsList = Arrays.asList(widgetKeysMap.get(mMainWidget1), widgetKeysMap.get(mMainWidget2));
        List<String> extraWidgetsList = Arrays.asList(widgetKeysMap.get(mExtraWidget1), widgetKeysMap.get(mExtraWidget2), widgetKeysMap.get(mExtraWidget3), widgetKeysMap.get(mExtraWidget4));

        mainWidgetsList = replaceEmptyWithNone(mainWidgetsList);
        extraWidgetsList = replaceEmptyWithNone(extraWidgetsList);

        String mainWidgets = TextUtils.join(",", mainWidgetsList);
        String extraWidgets = TextUtils.join(",", extraWidgetsList);

        Context context = getContext();
        if (context == null) return;
        ContentResolver resolver = context.getContentResolver();
        Settings.System.putStringForUser(
                resolver, LOCKSCREEN_WIDGETS_KEY, mainWidgets, UserHandle.USER_CURRENT);
        Settings.System.putStringForUser(
                resolver, LOCKSCREEN_WIDGETS_EXTRAS_KEY, extraWidgets, UserHandle.USER_CURRENT);
    }

    private List<String> replaceEmptyWithNone(List<String> inputList) {
        return inputList.stream()
                .map(s -> TextUtils.isEmpty(s) ? "none" : s)
                .collect(Collectors.toList());
    }

    @Override
    public int getMetricsCategory() {
        return MetricsProto.MetricsEvent.EXPRESSIVE_STUDIO;
    }

    public static final BaseSearchIndexProvider SEARCH_INDEX_DATA_PROVIDER =
            new BaseSearchIndexProvider(R.xml.studio_settings_lock_screen_widgets);
}
