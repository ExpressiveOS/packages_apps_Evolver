/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.quicksettings;

import android.content.ClipData;
import android.content.ClipboardManager;
import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Resources;
import android.database.ContentObserver;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.Settings;
import android.widget.Toast;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.Preference.OnPreferenceChangeListener;
import androidx.preference.PreferenceCategory;
import androidx.preference.PreferenceDataStore;
import androidx.preference.SwitchPreferenceCompat;
import androidx.preference.TwoStatePreference;

import com.android.internal.logging.nano.MetricsProto.MetricsEvent;

import com.android.settings.R;
import com.android.settings.search.BaseSearchIndexProvider;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settingslib.search.SearchIndexable;

import java.util.List;

import org.expressiveos.settings.preferences.ExpressiveDialogs;
import org.expressiveos.settings.preferences.QSTileIconShapePreference;
import org.expressiveos.settings.preferences.SecureSettingListPreference;
import org.expressiveos.settings.preferences.SystemSettingSwitchPreference;
import org.expressiveos.settings.utils.DeviceUtils;
import org.expressiveos.settings.utils.PreferenceUtils;
import org.expressiveos.settings.utils.SystemUtils;

@SearchIndexable
public class QuickSettings extends SettingsPreferenceFragment implements
        Preference.OnPreferenceChangeListener {

    private static final String TAG = "QuickSettings";

    private static final String QS_BRIGHTNESS_CATEGORY = "qs_brightness_slider_category";
    private static final String QS_LAYOUT_CATEGORY = "qs_layout_category";

    private static final String KEY_BRIGHTNESS_SLIDER_HAPTIC = "qs_brightness_slider_haptic";
    private static final String KEY_BRIGHTNESS_SLIDER_POSITION = "qs_brightness_slider_position";
    private static final String KEY_COMPACT_MEDIA_PLAYER_ENABLED = "qs_compact_media_player_mode";
    private static final String KEY_MEDIA_WAVEFORM_SEEKBAR = "media_waveform_seekbar";
    private static final String KEY_EOS_QS_PRESET = "eos_qs_preset";
    private static final String KEY_EOS_QS_COPY_SHARE_CODE = "eos_qs_copy_share_code";
    private static final String KEY_EOS_QS_IMPORT_SHARE_CODE = "eos_qs_import_share_code";
    private static final String KEY_EOS_QS_VOLUME_SLIDER_SWITCH = "eos_qs_volume_slider_switch";
    private static final String KEY_QS_PANEL_STYLE = "qs_panel_style";
//    private static final String KEY_QS_SHOW_MEDIA_PLAYER = "qs_show_media_player";
//    private static final String KEY_QS_TILE_ALTERNATE_COLOR = "qs_tile_alternate_color";
    private static final String KEY_QS_TILE_HAPTIC = "qs_tile_haptic";
    private static final String KEY_QS_TILE_ICON_SHAPE = "qs_tile_icon_shape";
    private static final String KEY_QS_TILE_LABEL_HIDE = "qs_tile_label_hide";
    private static final String KEY_QS_TILE_SHAPE = "qs_tile_shape";
//    private static final String KEY_QS_WIDGET_IOS_MUSIC = "qs_widget_ios_music";
//    private static final String KEY_QS_WIDGET_PANEL = "qs_widget_panel";
//    private static final String KEY_QS_WIDGET_SLIDER_CORNER = "qs_widget_slider_corner";
    private static final String KEY_SHOW_AUTO_BRIGHTNESS = "qs_show_auto_brightness";
    private static final String KEY_SHOW_VOLUME_SLIDER = "qs_show_volume_slider";
    private static final String KEY_SHOW_RINGER_MODE = "qs_show_ringer_mode";
    private static final String KEY_SHOW_BRIGHTNESS_SLIDER = "qs_show_brightness_slider";
//    private static final String KEY_SINGLE_QS_TONE_ENABLED = "single_qs_tone_enabled";

    private ListPreference mBrightnessSliderPosition;
    private ListPreference mQsPreset;
    private ListPreference mQsPanelStyle;
    private Preference mCopyShareCodePref;
    private Preference mImportShareCodePref;
    private SwitchPreferenceCompat mQsVolumeSliderSwitch;
    private boolean mSyncingUi;

    private final ContentObserver mQsThemeObserver =
            new ContentObserver(new Handler(Looper.getMainLooper())) {
                @Override
                public void onChange(boolean selfChange, Uri uri) {
                    refreshReactivePreferences();
                }
            };
    private ListPreference mShowBrightnessSlider;
    private ListPreference mVolumeSliderMode;
    private Preference mQsTileIconShape;
    private Preference mQsTileShape;
//    private SecureSettingListPreference mQsShowMediaPlayer;
    private SwitchPreferenceCompat mBrightnessSliderHaptic;
//    private SwitchPreferenceCompat mQsTileAlternateColor;
    private SwitchPreferenceCompat mQsTileHaptic;
    private SwitchPreferenceCompat mQsTileLabelHide;
    private SwitchPreferenceCompat mShowAutoBrightness;
    private SwitchPreferenceCompat mShowRingerMode;
    private SystemSettingSwitchPreference mCompactMediaPlayer;
    private SystemSettingSwitchPreference mMediaWaveformSeekBar;
//    private SystemSettingSwitchPreference mQsWidgetIosMusic;
//    private SystemSettingSwitchPreference mQsWidgetPanel;
//    private SystemSettingSwitchPreference mQsWidgetSliderCorner;
//    private SystemSettingSwitchPreference mSingleQsToneEnabled;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        addPreferencesFromResource(R.xml.studio_settings_quick_settings);

        final Context context = getContext();
        if (context == null) return;
        final ContentResolver resolver = context.getContentResolver();

        final PreferenceCategory brightnessCategory = findPreference(QS_BRIGHTNESS_CATEGORY);
        final PreferenceCategory tileCategory = findPreference(QS_LAYOUT_CATEGORY);

        mMediaWaveformSeekBar = (SystemSettingSwitchPreference) findPreference(KEY_MEDIA_WAVEFORM_SEEKBAR);
        if (mMediaWaveformSeekBar != null) {
            mMediaWaveformSeekBar.setOnPreferenceChangeListener(this);
        }

        mShowBrightnessSlider = findPreference(KEY_SHOW_BRIGHTNESS_SLIDER);
        if (mShowBrightnessSlider != null) {
            mShowBrightnessSlider.setOnPreferenceChangeListener(this);
        }
        boolean showSlider = Settings.Secure.getIntForUser(resolver,
                KEY_SHOW_BRIGHTNESS_SLIDER, 1, UserHandle.USER_CURRENT) > 0;

        mVolumeSliderMode = findPreference(KEY_SHOW_VOLUME_SLIDER);
        if (mVolumeSliderMode != null) {
            mVolumeSliderMode.setOnPreferenceChangeListener(this);
        }

        mQsVolumeSliderSwitch = findPreference(KEY_EOS_QS_VOLUME_SLIDER_SWITCH);
        if (mQsVolumeSliderSwitch != null) {
            mQsVolumeSliderSwitch.setChecked(EosQsStudioSync.isVolumeSliderEnabled(resolver));
            mQsVolumeSliderSwitch.setOnPreferenceChangeListener(this);
        }

        mBrightnessSliderPosition = findPreference(KEY_BRIGHTNESS_SLIDER_POSITION);
        if (mBrightnessSliderPosition != null) {
            mBrightnessSliderPosition.setEnabled(showSlider);
        }

        mBrightnessSliderHaptic = findPreference(KEY_BRIGHTNESS_SLIDER_HAPTIC);
        mQsTileHaptic = findPreference(KEY_QS_TILE_HAPTIC);
        boolean hapticAvailable = DeviceUtils.hasVibrator(context);

        if (hapticAvailable) {
            if (mBrightnessSliderHaptic != null) {
                mBrightnessSliderHaptic.setEnabled(showSlider);
                mBrightnessSliderHaptic.setOnPreferenceChangeListener(this);
            }
        } else {
            if (brightnessCategory != null && mBrightnessSliderHaptic != null) {
                brightnessCategory.removePreference(mBrightnessSliderHaptic);
            }
            if (tileCategory != null && mQsTileHaptic != null) {
                tileCategory.removePreference(mQsTileHaptic);
            }
        }

        mShowAutoBrightness = findPreference(KEY_SHOW_AUTO_BRIGHTNESS);
        boolean automaticAvailable = context.getResources().getBoolean(
                com.android.internal.R.bool.config_automatic_brightness_available);

        if (automaticAvailable) {
            if (mShowAutoBrightness != null) {
                mShowAutoBrightness.setEnabled(showSlider);
            }
        } else if (brightnessCategory != null && mShowAutoBrightness != null) {
            brightnessCategory.removePreference(mShowAutoBrightness);
        }

        mShowRingerMode = findPreference(KEY_SHOW_RINGER_MODE);
        if (mShowRingerMode != null) {
            mShowRingerMode.setEnabled(showSlider);
        }

        mCompactMediaPlayer = findPreference(KEY_COMPACT_MEDIA_PLAYER_ENABLED);
        if (mCompactMediaPlayer != null) {
            mCompactMediaPlayer.setOnPreferenceChangeListener(this);
        }

        mQsPreset = findPreference(KEY_EOS_QS_PRESET);
        if (mQsPreset != null) {
            mQsPreset.setOnPreferenceChangeListener(this);
        }

        mCopyShareCodePref = findPreference(KEY_EOS_QS_COPY_SHARE_CODE);
        if (mCopyShareCodePref != null) {
            mCopyShareCodePref.setOnPreferenceClickListener(pref -> {
                copyQsShareCode();
                return true;
            });
        }

        mImportShareCodePref = findPreference(KEY_EOS_QS_IMPORT_SHARE_CODE);
        if (mImportShareCodePref != null) {
            mImportShareCodePref.setOnPreferenceClickListener(pref -> {
                promptImportQsShareCode();
                return true;
            });
        }

        mQsPanelStyle = findPreference(KEY_QS_PANEL_STYLE);
        if (mQsPanelStyle != null) {
            mQsPanelStyle.setOnPreferenceChangeListener(this);
        }
        mQsTileShape = findPreference(KEY_QS_TILE_SHAPE);
        mQsTileIconShape = findPreference(KEY_QS_TILE_ICON_SHAPE);
        mQsTileLabelHide = findPreference(KEY_QS_TILE_LABEL_HIDE);

        refreshReactivePreferences();
    }

    @Override
    public void onResume() {
        super.onResume();
        final Context context = getContext();
        if (context == null) return;
        final ContentResolver cr = context.getContentResolver();
        final String[] systemKeys = {
                Settings.System.EOS_QS_PRESET,
                Settings.System.EOS_QS_THEME_SPEC,
                Settings.System.QS_PANEL_STYLE,
                Settings.System.QS_SHOW_VOLUME_SLIDER,
                Settings.System.QS_TILES_COLUMNS,
                Settings.System.QS_TILE_ICON_SHAPE,
                Settings.System.QS_TILE_LABEL_HIDE,
        };
        for (String key : systemKeys) {
            cr.registerContentObserver(
                    Settings.System.getUriFor(key),
                    false,
                    mQsThemeObserver,
                    UserHandle.USER_ALL);
        }
        cr.registerContentObserver(
                Settings.Secure.getUriFor(Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION),
                false,
                mQsThemeObserver,
                UserHandle.USER_ALL);
        refreshReactivePreferences();
    }

    @Override
    public void onPause() {
        final Context context = getContext();
        if (context != null) {
            context.getContentResolver().unregisterContentObserver(mQsThemeObserver);
        }
        super.onPause();
    }

    private void setListValueWithoutPersist(ListPreference pref, String value) {
        if (pref == null) return;
        final PreferenceDataStore store = pref.getPreferenceDataStore();
        final boolean wasPersistent = pref.isPersistent();
        pref.setPersistent(false);
        if (store != null) {
            pref.setPreferenceDataStore(null);
        }
        try {
            pref.setValue(value);
        } finally {
            if (store != null) {
                pref.setPreferenceDataStore(store);
            }
            pref.setPersistent(wasPersistent);
        }
    }

    private void setCheckedWithoutPersist(TwoStatePreference pref, boolean checked) {
        if (pref == null) return;
        final PreferenceDataStore store = pref.getPreferenceDataStore();
        final boolean wasPersistent = pref.isPersistent();
        pref.setPersistent(false);
        if (store != null) {
            pref.setPreferenceDataStore(null);
        }
        try {
            pref.setChecked(checked);
        } finally {
            if (store != null) {
                pref.setPreferenceDataStore(store);
            }
            pref.setPersistent(wasPersistent);
        }
    }

    private void refreshReactivePreferences() {
        final Context context = getContext();
        if (context == null) return;
        final ContentResolver resolver = context.getContentResolver();
        mSyncingUi = true;
        try {
            int presetId = EosQsStudioSync.readCurrentPresetId(resolver);
            setListValueWithoutPersist(mQsPreset, String.valueOf(presetId));

            int panelStyle = Settings.System.getIntForUser(
                    resolver, Settings.System.QS_PANEL_STYLE, 0, UserHandle.USER_CURRENT);
            setListValueWithoutPersist(mQsPanelStyle, String.valueOf(panelStyle));
            updatePanelStylePrefs(panelStyle);

            boolean volEnabled = EosQsStudioSync.isVolumeSliderEnabled(resolver);
            setCheckedWithoutPersist(mQsVolumeSliderSwitch, volEnabled);

            int volMode = Settings.System.getIntForUser(
                    resolver,
                    Settings.System.QS_SHOW_VOLUME_SLIDER,
                    3,
                    UserHandle.USER_CURRENT);
            setListValueWithoutPersist(mVolumeSliderMode, String.valueOf(volMode));

            int pos = Settings.Secure.getIntForUser(
                    resolver,
                    Settings.Secure.QS_BRIGHTNESS_SLIDER_POSITION,
                    0,
                    UserHandle.USER_CURRENT);
            setListValueWithoutPersist(mBrightnessSliderPosition, String.valueOf(pos));

            if (mQsTileLabelHide != null) {
                boolean hidden = Settings.System.getIntForUser(
                        resolver,
                        Settings.System.QS_TILE_LABEL_HIDE,
                        0,
                        UserHandle.USER_CURRENT) != 0;
                if (mQsTileLabelHide instanceof TwoStatePreference) {
                    setCheckedWithoutPersist((TwoStatePreference) mQsTileLabelHide, hidden);
                } else {
                    mQsTileLabelHide.setChecked(hidden);
                }
            }
            if (mQsTileIconShape instanceof QSTileIconShapePreference) {
                ((QSTileIconShapePreference) mQsTileIconShape).updateSummary();
            }
        } finally {
            mSyncingUi = false;
        }
    }

    private void copyQsShareCode() {
        final Context context = getContext();
        if (context == null) return;
        final String code = EosQsStudioSync.exportCurrentShareCode(context.getContentResolver());
        final ClipboardManager cm = context.getSystemService(ClipboardManager.class);
        if (cm != null) {
            cm.setPrimaryClip(ClipData.newPlainText("EOS QS Look", code));
        }
        Toast.makeText(context, R.string.eos_qs_share_code_copied_toast, Toast.LENGTH_SHORT)
                .show();
    }

    private void promptImportQsShareCode() {
        final Context context = getContext();
        if (context == null) return;
        ExpressiveDialogs.showTextInputDialog(
                context,
                getString(R.string.eos_qs_import_share_code_title),
                getString(R.string.eos_qs_import_share_code_summary),
                "",
                getString(R.string.eos_qs_import_action),
                getString(android.R.string.cancel),
                false,
                true,
                1,
                3,
                getString(R.string.eos_qs_import_share_code_hint),
                text -> {
                    boolean ok = EosQsStudioSync.importShareCode(
                            context.getContentResolver(), text);
                    int toastRes = ok
                            ? R.string.eos_qs_share_code_applied_toast
                            : R.string.eos_qs_share_code_invalid_toast;
                    Toast.makeText(context, toastRes, Toast.LENGTH_SHORT).show();
                    if (ok) {
                        refreshReactivePreferences();
                    }
                });
    }

//    private void updateWidgetPanelDependencies() {
//        boolean enabled = Settings.System.getInt(
//                getContext().getContentResolver(), KEY_QS_WIDGET_PANEL, 0) == 1;

//        mQsWidgetIosMusic.setVisible(enabled);
//        mQsWidgetSliderCorner.setVisible(enabled);
//        mQsShowMediaPlayer.setVisible(!enabled);
//    }

    private void updatePanelStylePrefs(int panelStyle) {
        boolean isClassic = panelStyle == 1;

        if (mQsTileShape != null) {
            mQsTileShape.setVisible(!isClassic);
        }
        if (mQsTileIconShape != null) {
            mQsTileIconShape.setVisible(isClassic);
        }
        if (mQsTileLabelHide != null) {
            mQsTileLabelHide.setVisible(isClassic);
        }
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        if (mSyncingUi) return true;
        final Context context = getContext();
        final ContentResolver resolver = context != null ? context.getContentResolver() : null;
        if (preference == mQsPreset) {
            if (!(newValue instanceof String) || resolver == null) return false;
            final int presetId;
            try {
                presetId = Integer.parseInt((String) newValue);
            } catch (NumberFormatException e) {
                return false;
            }
            EosQsStudioSync.applyPreset(resolver, presetId);
            refreshReactivePreferences();
            return true;
        } else if (preference == mQsVolumeSliderSwitch) {
            if (!(newValue instanceof Boolean) || resolver == null) return false;
            EosQsStudioSync.setVolumeSliderEnabled(resolver, (Boolean) newValue);
            refreshReactivePreferences();
            return true;
        } else if (preference == mVolumeSliderMode) {
            if (!(newValue instanceof String)) return false;
            final int mode;
            try {
                mode = Integer.parseInt((String) newValue);
            } catch (NumberFormatException e) {
                return false;
            }
            if (mQsVolumeSliderSwitch != null) {
                mSyncingUi = true;
                setCheckedWithoutPersist(mQsVolumeSliderSwitch, mode != 0);
                mSyncingUi = false;
            }
            return true;
        } else if (preference == mShowBrightnessSlider) {
            if (!(newValue instanceof String)) return false;
            final int value;
            try {
                value = Integer.parseInt((String) newValue);
            } catch (NumberFormatException e) {
                return false;
            }
            if (mBrightnessSliderPosition != null)
                mBrightnessSliderPosition.setEnabled(value > 0);
            if (mBrightnessSliderHaptic != null)
                mBrightnessSliderHaptic.setEnabled(value > 0);
            if (mShowAutoBrightness != null)
                mShowAutoBrightness.setEnabled(value > 0);
            if (mShowRingerMode != null)
                mShowRingerMode.setEnabled(value > 0);
            return true;
        } else if (preference == mQsPanelStyle) {
            if (!(newValue instanceof String)) return false;
            final int value;
            try {
                value = Integer.parseInt((String) newValue);
            } catch (NumberFormatException e) {
                return false;
            }
            if (resolver != null) {
                boolean wantClassic = value == 1;
                boolean currentlyClassic =
                        EosQsStudioSync.readCurrentPresetId(resolver) == 1;
                if (wantClassic != currentlyClassic) {
                    EosQsStudioSync.applyPreset(resolver, wantClassic ? 1 : 0);
                }
            }
            updatePanelStylePrefs(value);
            refreshReactivePreferences();
            return true;
        } else if (preference == mCompactMediaPlayer
                || preference == mBrightnessSliderHaptic
                || preference == mMediaWaveformSeekBar) {
            if (getActivity() != null) {
                SystemUtils.showSystemUiRestartDialog(getActivity());
            }
            return true;
        }
        return false;
    }

    @Override
    public int getMetricsCategory() {
        return MetricsEvent.EXPRESSIVE_STUDIO;
    }

    public static final BaseSearchIndexProvider SEARCH_INDEX_DATA_PROVIDER =
            new BaseSearchIndexProvider(R.xml.studio_settings_quick_settings) {

                @Override
                public List<String> getNonIndexableKeys(Context context) {
                    List<String> keys = super.getNonIndexableKeys(context);
                    final Resources res = context.getResources();

                    boolean automaticAvailable = res.getBoolean(
                            com.android.internal.R.bool.config_automatic_brightness_available);
                    if (!automaticAvailable) {
                        keys.add(KEY_SHOW_AUTO_BRIGHTNESS);
                    }

                    boolean hapticAvailable = DeviceUtils.hasVibrator(context);
                    if (!hapticAvailable) {
                        keys.add(KEY_BRIGHTNESS_SLIDER_HAPTIC);
                        keys.add(KEY_QS_TILE_HAPTIC);
                    }

//                    if (Settings.System.getInt(resolver, KEY_QS_WIDGET_PANEL, 0) == 1) {
//                        keys.add(KEY_QS_SHOW_MEDIA_PLAYER);
//                    } else {
//                        keys.add(KEY_QS_WIDGET_IOS_MUSIC);
//                        keys.add(KEY_QS_WIDGET_SLIDER_CORNER);
//                    }

                    return keys;
                }
            };
}
