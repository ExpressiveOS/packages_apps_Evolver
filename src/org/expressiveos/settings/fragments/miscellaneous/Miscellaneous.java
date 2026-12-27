/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.miscellaneous;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.Context;
import android.content.res.Resources;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.Settings;
import android.widget.Toast;

import androidx.activity.result.ActivityResultLauncher;
import androidx.activity.result.contract.ActivityResultContracts;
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
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.expressiveos.settings.preferences.CustomSeekBarPreference;
import org.expressiveos.settings.preferences.SystemSettingSwitchPreference;
import org.expressiveos.settings.utils.PreferenceUtils;
import org.expressiveos.settings.utils.StudioBackupManager;
import org.expressiveos.settings.utils.SystemUtils;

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
    private static final String KEY_STUDIO_BACKUP_EXPORT = "studio_backup_export";
    private static final String KEY_STUDIO_BACKUP_IMPORT = "studio_backup_import";

    private ListPreference mThreeFingersSwipeAction;
    private ListPreference mFlashOnCall;
    private SwitchPreferenceCompat mFlashOnCallIgnoreDND;
    private CustomSeekBarPreference mFlashOnCallRate;

    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private final ExecutorService mBackupExecutor = Executors.newSingleThreadExecutor(r -> {
        Thread t = new Thread(r, "EosStudioBackup");
        t.setDaemon(true);
        return t;
    });

    private final ActivityResultLauncher<String> mExportBackupLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.CreateDocument("application/json"),
                    this::handleExportBackupUri);

    private final ActivityResultLauncher<String[]> mImportBackupLauncher =
            registerForActivityResult(
                    new ActivityResultContracts.OpenDocument(),
                    this::handleImportBackupUri);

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
    public boolean onPreferenceTreeClick(Preference preference) {
        final String key = preference.getKey();
        if (KEY_STUDIO_BACKUP_EXPORT.equals(key)) {
            mExportBackupLauncher.launch(StudioBackupManager.suggestedBackupFileName());
            return true;
        } else if (KEY_STUDIO_BACKUP_IMPORT.equals(key)) {
            mImportBackupLauncher.launch(new String[] {
                    "application/json",
                    "text/plain",
                    "application/octet-stream"
            });
            return true;
        }
        return super.onPreferenceTreeClick(preference);
    }

    private void handleExportBackupUri(Uri uri) {
        if (uri == null) return;
        Context host = getContext();
        if (host == null) return;
        final Context appContext = host.getApplicationContext();
        mBackupExecutor.execute(() -> {
            final StudioBackupManager.ExportResult result =
                    StudioBackupManager.exportBackup(appContext, uri);
            mMainHandler.post(() -> {
                if (result.getSuccess()) {
                    Toast.makeText(
                            appContext,
                            appContext.getString(
                                    R.string.studio_backup_export_success,
                                    result.getExportedCount()),
                            Toast.LENGTH_SHORT).show();
                } else {
                    Toast.makeText(
                            appContext,
                            R.string.studio_backup_export_failed,
                            Toast.LENGTH_LONG).show();
                }
            });
        });
    }

    private void handleImportBackupUri(Uri uri) {
        if (uri == null) return;
        Context host = getContext();
        if (host == null) return;
        final Context appContext = host.getApplicationContext();
        mBackupExecutor.execute(() -> {
            final StudioBackupManager.ImportResult result =
                    StudioBackupManager.importBackup(appContext, uri);
            mMainHandler.post(() -> {
                if (!result.getSuccess()) {
                    Toast.makeText(
                            appContext,
                            R.string.studio_backup_import_failed,
                            Toast.LENGTH_LONG).show();
                    return;
                }
                if (result.getSkippedCount() > 0) {
                    Toast.makeText(
                            appContext,
                            appContext.getString(
                                    R.string.studio_backup_import_success_with_skipped,
                                    result.getRestoredCount(),
                                    result.getSkippedCount()),
                            Toast.LENGTH_LONG).show();
                } else {
                    Toast.makeText(
                            appContext,
                            appContext.getString(
                                    R.string.studio_backup_import_success,
                                    result.getRestoredCount()),
                            Toast.LENGTH_SHORT).show();
                }
                final Context currentContext = getContext();
                if (isAdded() && currentContext != null) {
                    PreferenceUtils.reloadCustomPrimarySwitches(getPreferenceScreen());
                    if (result.getRestoredCount() > 0) {
                        SystemUtils.showSystemUiRestartDialog(currentContext);
                    }
                }
            });
        });
    }

    @Override
    public void onResume() {
        super.onResume();
        PreferenceUtils.reloadCustomPrimarySwitches(getPreferenceScreen());
    }

    @Override
    public void onDestroy() {
        mBackupExecutor.shutdownNow();
        mMainHandler.removeCallbacksAndMessages(null);
        super.onDestroy();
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
