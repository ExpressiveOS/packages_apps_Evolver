/*
 * Copyright (C) 2024-2025 Lunaris AOSP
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
package org.expressiveos.settings.fragments.themes;

import android.content.Context;
import android.content.Intent;
import android.os.Bundle;
import android.os.Environment;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.PreferenceCategory;

import com.android.internal.logging.nano.MetricsProto;
import com.android.internal.util.expressiveos.VibrationUtils;
import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settings.search.BaseSearchIndexProvider;
import com.android.settingslib.search.SearchIndexable;

import org.expressiveos.settings.preferences.SystemSettingMainSwitchPreference;

import java.io.File;
import java.util.Locale;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

import org.expressiveos.settings.preferences.ExpressiveDialogs;
import org.expressiveos.settings.preferences.SystemSettingListPreference;
import org.expressiveos.settings.preferences.SystemSettingSwitchPreference;
import org.expressiveos.settings.preferences.WallpaperPreviewPreference;
import org.expressiveos.settings.utils.SystemUtils;

@SearchIndexable
public class LockGlympsSettings extends SettingsPreferenceFragment
        implements Preference.OnPreferenceChangeListener {

    private static final String TAG = "LockGlympsSettings";

    private static final String KEY_PREVIEW = "lock_glymps_preview";
    private static final String KEY_ENABLE = "lock_glymps_enabled";
    private static final String KEY_SOURCE = "lock_glymps_source";
    private static final String KEY_WALLPAPER_TARGET = "lock_glymps_wallpaper_target";
    private static final String KEY_CHANGE_ON = "lock_glymps_change_on";
    private static final String KEY_TIMER_INTERVAL = "lock_glymps_timer_interval";
    private static final String KEY_WIFI_ONLY = "lock_glymps_wifi_only";
    private static final String KEY_CACHE_SIZE = "lock_glymps_cache_size";
    private static final String KEY_CUSTOM_URLS = "lock_glymps_custom_urls";
    private static final String KEY_CLEAR_CACHE = "lock_glymps_clear_cache";
    private static final String KEY_FOLDER_INFO = "lock_glymps_folder_info";

    private static final String STORAGE_FOLDER = "Glymps";

    private WallpaperPreviewPreference mPreviewPreference;
    private SystemSettingMainSwitchPreference mEnablePreference;
    private SystemSettingListPreference mSourcePreference;
    private SystemSettingListPreference mWallpaperTargetPreference;
    private SystemSettingListPreference mChangeOnPreference;
    private SystemSettingListPreference mTimerIntervalPreference;
    private SystemSettingSwitchPreference mWifiOnlyPreference;
    private SystemSettingListPreference mCacheSizePreference;
    private Preference mCustomUrlsPreference;
    private Preference mClearCachePreference;
    private Preference mFolderInfoPreference;

    private Handler mHandler;
    private ExecutorService mIoExecutor;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        mHandler = new Handler(Looper.getMainLooper());
        mIoExecutor = Executors.newSingleThreadExecutor(r -> new Thread(r, "LockGlympsIO"));
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        addPreferencesFromResource(R.xml.lock_glymps_settings);

        Context context = getActivity();
        if (context == null) return;

        mPreviewPreference = findPreference(KEY_PREVIEW);

        mEnablePreference = findPreference(KEY_ENABLE);
        if (mEnablePreference != null) {
            mEnablePreference.setOnPreferenceChangeListener(this);
        }

        mSourcePreference = findPreference(KEY_SOURCE);
        if (mSourcePreference != null) {
            mSourcePreference.setOnPreferenceChangeListener(this);
            String currentSource = mSourcePreference.getValue();
            if (currentSource != null) {
                updateSourceDependentPrefs(currentSource);
            }
        }

        mWallpaperTargetPreference = findPreference(KEY_WALLPAPER_TARGET);
        if (mWallpaperTargetPreference != null) {
            mWallpaperTargetPreference.setOnPreferenceChangeListener(this);
        }

        mChangeOnPreference = findPreference(KEY_CHANGE_ON);
        if (mChangeOnPreference != null) {
            mChangeOnPreference.setOnPreferenceChangeListener(this);
            String currentMode = mChangeOnPreference.getValue();
            if (currentMode != null) {
                updateTimerVisibility(currentMode);
            }
        }
        
        mTimerIntervalPreference = findPreference(KEY_TIMER_INTERVAL);
        if (mTimerIntervalPreference != null) {
            mTimerIntervalPreference.setOnPreferenceChangeListener(this);
        }

        mWifiOnlyPreference = findPreference(KEY_WIFI_ONLY);

        mCacheSizePreference = findPreference(KEY_CACHE_SIZE);

        mCustomUrlsPreference = findPreference(KEY_CUSTOM_URLS);
        if (mCustomUrlsPreference != null) {
            mCustomUrlsPreference.setOnPreferenceClickListener(pref -> {
                showCustomUrlsDialog();
                return true;
            });
        }

        mFolderInfoPreference = findPreference(KEY_FOLDER_INFO);
        if (mFolderInfoPreference != null) {
            updateFolderInfo();
            mFolderInfoPreference.setOnPreferenceClickListener(pref -> {
                showFolderInfo();
                return true;
            });
        }

        mClearCachePreference = findPreference(KEY_CLEAR_CACHE);
        if (mClearCachePreference != null) {
            mClearCachePreference.setOnPreferenceClickListener(pref -> {
                clearCache();
                return true;
            });
        }
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        Context context = getActivity();
        if (context == null) return false;

        String key = preference.getKey();

        if (KEY_ENABLE.equals(key)) {
            if (!(newValue instanceof Boolean)) return false;
            boolean enabled = (Boolean) newValue;
            Settings.System.putIntForUser(
                    context.getContentResolver(),
                    KEY_ENABLE,
                    enabled ? 1 : 0,
                    UserHandle.USER_CURRENT);

            Intent serviceIntent = new Intent();
            serviceIntent.setClassName("com.android.systemui",
                "com.android.systemui.lockglymps.LockGlympsService");

            try {
                if (enabled) {
                    context.startService(serviceIntent);
                } else {
                    context.stopService(serviceIntent);
                }
            } catch (Exception e) {
                Log.w(TAG, "Failed to update LockGlympsService state", e);
            }

            SystemUtils.showSystemUiRestartDialog(context);
            return true;

        } else if (KEY_SOURCE.equals(key)) {
            String value = String.valueOf(newValue);
            Settings.System.putStringForUser(
                    context.getContentResolver(), KEY_SOURCE, value, UserHandle.USER_CURRENT);
            updateSourceDependentPrefs(value);
            notifyServiceToRefresh(context);
            SystemUtils.showSystemUiRestartDialog(context);
            return true;

        } else if (KEY_WALLPAPER_TARGET.equals(key)) {
            Settings.System.putStringForUser(
                    context.getContentResolver(), KEY_WALLPAPER_TARGET,
                    String.valueOf(newValue), UserHandle.USER_CURRENT);
            notifyServiceToRefresh(context);
            schedulePreviewRefresh();
            SystemUtils.showSystemUiRestartDialog(context);
            return true;

        } else if (KEY_CHANGE_ON.equals(key)) {
            String value = String.valueOf(newValue);
            Settings.System.putStringForUser(
                    context.getContentResolver(), KEY_CHANGE_ON, value, UserHandle.USER_CURRENT);
            updateTimerVisibility(value);
            notifyServiceToRefresh(context);
            SystemUtils.showSystemUiRestartDialog(context);
            return true;

        } else if (KEY_TIMER_INTERVAL.equals(key)) {
            Settings.System.putStringForUser(
                    context.getContentResolver(), KEY_TIMER_INTERVAL,
                    String.valueOf(newValue), UserHandle.USER_CURRENT);
            notifyServiceToRefresh(context);
            return true;
        }

        if (key != null && newValue != null) {
            Settings.System.putStringForUser(
                    context.getContentResolver(), key, String.valueOf(newValue),
                    UserHandle.USER_CURRENT);
        }
        notifyServiceToRefresh(context);
        return true;
    }

    private void schedulePreviewRefresh() {
        if (mHandler != null && mPreviewPreference != null) {
            mHandler.postDelayed(() -> {
                if (mPreviewPreference != null) {
                    mPreviewPreference.refreshPreviews();
                }
            }, 1500);
        }
    }

    private void updateTimerVisibility(String changeOnValue) {
        if (mTimerIntervalPreference != null) {
            boolean showTimer = "2".equals(changeOnValue);
            mTimerIntervalPreference.setVisible(showTimer);
        }
    }

    private void updateSourceDependentPrefs(String sourceValue) {
        boolean isOnlineSource = "0".equals(sourceValue) || "1".equals(sourceValue);
        boolean isCustomUrls = "1".equals(sourceValue);
        boolean isLocalFolder = "2".equals(sourceValue);

        if (mWifiOnlyPreference != null) {
            mWifiOnlyPreference.setVisible(isOnlineSource);
        }

        if (mCacheSizePreference != null) {
            mCacheSizePreference.setVisible(isOnlineSource);
        }

        if (mCustomUrlsPreference != null) {
            mCustomUrlsPreference.setVisible(isCustomUrls);
        }

        if (mFolderInfoPreference != null) {
            mFolderInfoPreference.setVisible(isLocalFolder);
            if (isLocalFolder) {
                updateFolderInfo();
            }
        }

        if (mClearCachePreference != null) {
            mClearCachePreference.setVisible(isOnlineSource);
        }
    }

    private static int countWallpapersInDir(File storageDir) {
        File[] files = storageDir.listFiles((dir, name) -> {
            String lower = name.toLowerCase(Locale.ROOT);
            return lower.endsWith(".jpg") || lower.endsWith(".jpeg") ||
                   lower.endsWith(".png") || lower.endsWith(".webp");
        });
        return (files != null) ? files.length : 0;
    }

    private void updateFolderInfo() {
        if (mFolderInfoPreference == null || mIoExecutor == null || mIoExecutor.isShutdown()) return;

        mIoExecutor.execute(() -> {
            File storageDir = new File(Environment.getExternalStorageDirectory(), STORAGE_FOLDER);
            final boolean exists = storageDir.exists();
            final int count = exists ? countWallpapersInDir(storageDir) : 0;
            final String path = storageDir.getPath();
            Handler handler = mHandler;
            if (handler != null) {
                handler.post(() -> {
                    if (!isAdded() || mFolderInfoPreference == null) return;
                    if (!exists) {
                        mFolderInfoPreference.setSummary(R.string.lock_glymps_folder_not_found);
                    } else {
                        mFolderInfoPreference.setSummary(
                                getString(R.string.lock_glymps_wallpapers_found, count, path));
                    }
                });
            }
        });
    }

    private void showFolderInfo() {
        if (mIoExecutor == null || mIoExecutor.isShutdown()) return;
        final String title = getString(R.string.lock_glymps_folder_dialog_title);

        mIoExecutor.execute(() -> {
            File storageDir = new File(Environment.getExternalStorageDirectory(), STORAGE_FOLDER);
            final boolean exists = storageDir.exists();
            final int count = exists ? countWallpapersInDir(storageDir) : 0;
            final String path = storageDir.getPath();
            Handler handler = mHandler;
            if (handler == null) return;
            handler.post(() -> {
                Context context = getActivity();
                if (!isAdded() || context == null) return;
                if (!exists) {
                    ExpressiveDialogs.showConfirmDialog(
                        context,
                        title,
                        getString(R.string.lock_glymps_folder_missing_message, path),
                        getString(R.string.lock_glymps_folder_create),
                        getString(R.string.menu_cancel),
                        true,
                        () -> {
                            ExecutorService exec = mIoExecutor;
                            if (exec == null || exec.isShutdown()) return;
                            exec.execute(() -> {
                                final boolean created = storageDir.mkdirs();
                                Handler h = mHandler;
                                if (h == null) return;
                                h.post(() -> {
                                    Context ctx = getActivity();
                                    if (!isAdded() || ctx == null) return;
                                    if (created) {
                                        android.widget.Toast.makeText(ctx,
                                            getString(R.string.lock_glymps_folder_created, path),
                                            android.widget.Toast.LENGTH_LONG).show();
                                        updateFolderInfo();
                                    } else {
                                        android.widget.Toast.makeText(ctx,
                                            R.string.lock_glymps_folder_create_failed,
                                            android.widget.Toast.LENGTH_SHORT).show();
                                    }
                                });
                            });
                        });
                } else {
                    ExpressiveDialogs.showConfirmDialog(
                        context,
                        title,
                        getString(R.string.lock_glymps_folder_info_message, path, count),
                        getString(android.R.string.ok),
                        null,
                        true,
                        null);
                }
            });
        });
    }

    private void notifyServiceToRefresh(Context context) {
        Intent serviceIntent = new Intent();
        serviceIntent.setClassName("com.android.systemui",
            "com.android.systemui.lockglymps.LockGlympsService");
        serviceIntent.setAction("REFRESH_SETTINGS");
        try {
            context.startService(serviceIntent);
        } catch (Exception e) {
            Log.w(TAG, "Failed to notify LockGlympsService to refresh", e);
        }
    }

    private void showCustomUrlsDialog() {
        Context context = getActivity();
        if (context == null) return;

        String urls = Settings.System.getStringForUser(context.getContentResolver(),
            "lock_glymps_custom_urls", UserHandle.USER_CURRENT);

        ExpressiveDialogs.showTextInputDialog(
            context,
            getString(R.string.lock_glymps_custom_urls_dialog_title),
            getString(R.string.lock_glymps_custom_urls_dialog_message),
            urls != null ? urls.replace(",", "\n") : "",
            getString(R.string.menu_save),
            getString(R.string.menu_cancel),
            true,
            false,
            5,
            10,
            getString(R.string.lock_glymps_custom_urls_hint),
            inputText -> {
                StringBuilder sb = new StringBuilder();

                for (String line : inputText.split("\n")) {
                    String trimmed = line.trim();
                    if (!trimmed.isEmpty()) {
                        if (sb.length() > 0) sb.append(",");
                        sb.append(trimmed);
                    }
                }

                Settings.System.putStringForUser(context.getContentResolver(),
                    "lock_glymps_custom_urls", sb.toString(), UserHandle.USER_CURRENT);

                notifyServiceToRefresh(context);

                android.widget.Toast.makeText(context,
                    R.string.lock_glymps_custom_urls_saved,
                    android.widget.Toast.LENGTH_SHORT).show();
            });
    }

    private void clearCache() {
        Context context = getActivity();
        if (context == null) return;

        ExpressiveDialogs.showConfirmDialog(
            context,
            getString(R.string.lock_glymps_clear_cache_dialog_title),
            getString(R.string.lock_glymps_clear_cache_dialog_message),
            getString(R.string.lock_glymps_clear_cache_confirm),
            getString(R.string.menu_cancel),
            true,
            () -> {
                Intent intent = new Intent();
                intent.setClassName("com.android.systemui",
                    "com.android.systemui.lockglymps.LockGlympsService");
                intent.setAction("CLEAR_CACHE");
                try {
                    context.startService(intent);
                } catch (Exception e) {
                    Log.w(TAG, "Failed to request LockGlympsService cache clear", e);
                }

                android.widget.Toast.makeText(context,
                    R.string.lock_glymps_cache_cleared,
                    android.widget.Toast.LENGTH_SHORT).show();

                SystemUtils.showSystemUiRestartDialog(context);
            });
    }

    @Override
    public void onDestroy() {
        if (mIoExecutor != null) {
            mIoExecutor.shutdownNow();
            mIoExecutor = null;
        }
        if (mHandler != null) {
            mHandler.removeCallbacksAndMessages(null);
            mHandler = null;
        }
        super.onDestroy();
    }
    
    @Override
    public int getMetricsCategory() {
        return MetricsProto.MetricsEvent.EXPRESSIVE_STUDIO;
    }

    @Override
    public boolean onPreferenceTreeClick(Preference preference) {
        if (preference != null && preference.getKey() != null) {
            VibrationUtils.triggerVibration(getContext(), 3);
        }
        return super.onPreferenceTreeClick(preference);
    }

    public static final BaseSearchIndexProvider SEARCH_INDEX_DATA_PROVIDER =
            new BaseSearchIndexProvider(R.xml.lock_glymps_settings);
}
