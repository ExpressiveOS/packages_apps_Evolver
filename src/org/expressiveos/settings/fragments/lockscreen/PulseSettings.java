/*
 * Copyright (C) 2016-2026 crDroid Android Project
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
package org.expressiveos.settings.fragments.lockscreen;

import android.content.Context;
import android.content.ContentResolver;
import android.os.Bundle;
import android.os.UserHandle;
import android.provider.Settings;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;
import androidx.preference.Preference.OnPreferenceChangeListener;
import androidx.preference.SwitchPreferenceCompat;

import com.android.internal.logging.nano.MetricsProto;
import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settings.search.BaseSearchIndexProvider;
import com.android.settingslib.search.SearchIndexable;

import org.expressiveos.settings.preferences.SecureSettingListPreference;
import org.expressiveos.settings.preferences.SecureSettingSeekBarPreference;
import org.expressiveos.settings.preferences.SecureSettingSwitchPreference;
import org.expressiveos.settings.preferences.colorpicker.SecureSettingColorPickerPreference;
import org.expressiveos.settings.utils.DeviceUtils;

@SearchIndexable
public class PulseSettings extends SettingsPreferenceFragment implements
        Preference.OnPreferenceChangeListener {

    private static final String KEY_PULSE_SHOW_ON_MEDIA_PLAYER = Settings.Secure.PULSE_SHOW_ON_MEDIA_PLAYER;
    private static final String KEY_PULSE_SHOW_ON_AMBIENT = Settings.Secure.PULSE_SHOW_ON_AMBIENT;
    private static final String KEY_PULSE_BASS_HAPTICS = Settings.Secure.PULSE_BASS_HAPTICS;
    private static final String KEY_PULSE_RENDERER = Settings.Secure.PULSE_RENDERER;
    private static final String KEY_PULSE_COLOR = Settings.Secure.PULSE_COLOR;
    private static final String KEY_PULSE_CUSTOM_COLOR = Settings.Secure.PULSE_CUSTOM_COLOR;
    private static final String KEY_PULSE_CAPTURE_MODE = Settings.Secure.PULSE_CAPTURE_MODE;
    private static final String KEY_PULSE_ROUND_OUTPUT = Settings.Secure.PULSE_ROUNDED_BARS;
    private static final String KEY_PULSE_HEIGHT = Settings.Secure.PULSE_HEIGHT_MULTIPLIER;
    private static final String KEY_PULSE_BAR_COUNT = Settings.Secure.PULSE_BAR_COUNT;

    private SecureSettingSwitchPreference mPulseShowOnMediaPlayer;
    private SecureSettingSwitchPreference mPulseShowOnAmbient;
    private SecureSettingListPreference mPulseRenderer;
    private SecureSettingListPreference mPulseColor;
    private SecureSettingListPreference mPulseBassHaptics;
    private SecureSettingListPreference mPulseCaptureMode;
    private SecureSettingColorPickerPreference mPulseCustomColor;
    private SwitchPreferenceCompat mPulseRoundOutput;
    private SecureSettingSeekBarPreference mPulseHeight;
    private SecureSettingSeekBarPreference mPulseBarCount;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);

        addPreferencesFromResource(R.xml.pulse_settings);

        mPulseShowOnMediaPlayer = findPreference(KEY_PULSE_SHOW_ON_MEDIA_PLAYER);
        mPulseShowOnAmbient = findPreference(KEY_PULSE_SHOW_ON_AMBIENT);
        mPulseRenderer = findPreference(KEY_PULSE_RENDERER);
        mPulseColor = findPreference(KEY_PULSE_COLOR);
        mPulseCustomColor =  findPreference(KEY_PULSE_CUSTOM_COLOR);
        mPulseCaptureMode = findPreference(KEY_PULSE_CAPTURE_MODE);
        mPulseBassHaptics = findPreference(KEY_PULSE_BASS_HAPTICS);
        mPulseRoundOutput = findPreference(KEY_PULSE_ROUND_OUTPUT);
        mPulseHeight = findPreference(KEY_PULSE_HEIGHT);
        mPulseBarCount = findPreference(KEY_PULSE_BAR_COUNT);

        if (mPulseRenderer != null) {
            mPulseRenderer.setOnPreferenceChangeListener(this);
        }

        if (mPulseColor != null) {
            mPulseColor.setOnPreferenceChangeListener(this);
        }

        updatePreferenceVisibility();

        Context context = getContext();
        boolean hapticAvailable = context != null && DeviceUtils.hasVibrator(context);
        if (!hapticAvailable && mPulseBassHaptics != null) {
            mPulseBassHaptics.setVisible(false);
        }

        if (mPulseCaptureMode != null) {
            mPulseCaptureMode.setOnPreferenceChangeListener(this);
        }

        if (mPulseShowOnMediaPlayer != null) mPulseShowOnMediaPlayer.setOnPreferenceChangeListener(this);
        if (mPulseShowOnAmbient != null) {
            updateAmbientPreference(!willShowOnMediaPlayer());
        }
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        if (preference == mPulseRenderer) {
            String value = (String) newValue;
            updatePreferenceVisibility(
                value, 
                getCurrentColorMode(), 
                getCurrentCaptureMode(), 
                willShowOnMediaPlayer()
            );
            return true;
        } else if (preference == mPulseColor) {
            String value = (String) newValue;
            updatePreferenceVisibility(
                getCurrentRenderer(), 
                value, 
                getCurrentCaptureMode(),
                willShowOnMediaPlayer()
            );
            return true;
        } else if (preference == mPulseCaptureMode) {
            String value = (String) newValue; 
            updatePreferenceVisibility(
                getCurrentRenderer(), 
                getCurrentColorMode(), 
                value, 
                willShowOnMediaPlayer()
            );
            return true;
        } else if (preference == mPulseShowOnMediaPlayer) {
            boolean mediaPlayerState = (Boolean) newValue;
            updateAmbientPreference(!mediaPlayerState);
            updatePreferenceVisibility(
                getCurrentRenderer(), 
                getCurrentColorMode(), 
                getCurrentCaptureMode(), 
                mediaPlayerState
            );
            return true;
        }
        return false;
    }

    private void updateAmbientPreference(boolean state) {
        if (mPulseShowOnAmbient == null) return;
        mPulseShowOnAmbient.setEnabled(state);
        mPulseShowOnAmbient.setSummary(state
                ? R.string.pulse_show_on_ambient_summary
                : R.string.pulse_show_on_ambient_disabled_player);
    }

    private void updatePreferenceVisibility(String rendererValue, String colorValue,
                                            String captureModeValue, boolean showOnMediaPlayerEnabled) {
        if (captureModeValue != null) {
            setBassHapticPreference(!captureModeValue.equals("1"));
        }

        String effectiveRenderer = rendererValue;
        if (effectiveRenderer == null && mPulseRenderer != null) {
            effectiveRenderer = mPulseRenderer.getValue();
        }
        if (effectiveRenderer == null) {
            effectiveRenderer = "solid";
        }

        boolean supportsColoring = false;
        boolean supportsRounding = false;
        boolean heightFixed = false;
        boolean samplesFixed = false;
        switch (effectiveRenderer) {
            case "minimal", "solid" -> {
                supportsRounding = true;
                supportsColoring = true;
            }
            case "fading", "matrix", "neon",
            "sparkle", "waveform", "dotwave" -> {
                supportsColoring = true;
            }
            case "particle" -> {
                heightFixed = true;
                samplesFixed = true;
                supportsColoring = true;
            }
        }
        if (mPulseHeight != null) {
            mPulseHeight.setVisible(!showOnMediaPlayerEnabled && !heightFixed);
        }
        if (mPulseBarCount != null) {
            mPulseBarCount.setVisible(!samplesFixed);
        }
        if (mPulseRoundOutput != null) {
            mPulseRoundOutput.setVisible(supportsRounding);
        }
        if (mPulseColor != null) {
            mPulseColor.setVisible(supportsColoring);
        }
        if (mPulseCustomColor != null) {
            mPulseCustomColor.setVisible(supportsColoring && "custom".equals(colorValue));
        }
    }

    private void updatePreferenceVisibility() {
        updatePreferenceVisibility(
            getCurrentRenderer(),
            getCurrentColorMode(),
            getCurrentCaptureMode(),
            willShowOnMediaPlayer()
        );
    }

    private String getCurrentRenderer() {
        return Settings.Secure.getStringForUser(
                getContentResolver(),
                KEY_PULSE_RENDERER,
                UserHandle.USER_CURRENT);
    }

    private String getCurrentColorMode() {
        return Settings.Secure.getStringForUser(
                getContentResolver(),
                KEY_PULSE_COLOR,
                UserHandle.USER_CURRENT);
    }

    private String getCurrentCaptureMode() {
        return Settings.Secure.getStringForUser(
                getContentResolver(),
                KEY_PULSE_CAPTURE_MODE,
                UserHandle.USER_CURRENT);
    }

    private boolean willShowOnMediaPlayer() {
        return Settings.Secure.getIntForUser(
                getContentResolver(),
                KEY_PULSE_SHOW_ON_MEDIA_PLAYER,
                0,
                UserHandle.USER_CURRENT) == 1;
    }

    private void setBassHapticPreference(boolean enabled) {
        if (mPulseBassHaptics == null) return;
        mPulseBassHaptics.setEnabled(enabled);
        if (enabled) {
            mPulseBassHaptics.setSummaryProvider(ListPreference.SimpleSummaryProvider.getInstance());
        } else {
            mPulseBassHaptics.setSummaryProvider(null);
            mPulseBassHaptics.setSummary(R.string.pulse_bass_haptics_disabled_amplitude);
        }
    }

    @Override
    public int getMetricsCategory() {
        return MetricsProto.MetricsEvent.EXPRESSIVE_STUDIO;
    }

    public static final BaseSearchIndexProvider SEARCH_INDEX_DATA_PROVIDER =
            new BaseSearchIndexProvider(R.xml.pulse_settings);
}
