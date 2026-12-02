/*
 * Copyright (C) 2024-2026 crDroid Android Project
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
package org.expressiveos.settings.fragments.quicksettings;

import android.app.Activity;
import android.content.ContentResolver;
import android.content.ContentUris;
import android.content.ContentValues;
import android.content.Context;
import android.content.Intent;
import android.content.pm.PackageManager;
import android.content.pm.ResolveInfo;
import android.net.Uri;
import android.os.Bundle;
import android.os.Handler;
import android.os.Looper;
import android.os.UserHandle;
import android.provider.MediaStore;
import android.provider.Settings;
import android.util.Log;
import android.widget.Toast;

import androidx.preference.ListPreference;
import androidx.preference.Preference;
import androidx.preference.Preference.OnPreferenceChangeListener;

import com.android.internal.logging.nano.MetricsProto;
import com.android.settings.R;
import com.android.settings.search.BaseSearchIndexProvider;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settingslib.search.SearchIndexable;

import java.io.IOException;
import java.io.InputStream;
import java.io.OutputStream;
import java.util.ArrayList;
import java.util.List;
import java.util.Collections;
import java.util.HashMap;
import java.util.Map;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@SearchIndexable
public class QsHeaderImageSettings extends SettingsPreferenceFragment implements
        OnPreferenceChangeListener {

    private static final String CUSTOM_HEADER_BROWSE = "custom_header_browse";
    private static final String DAYLIGHT_HEADER_PACK = "daylight_header_pack";
    private static final String CUSTOM_HEADER_PROVIDER = "qs_header_provider";
    private static final String STATUS_BAR_CUSTOM_HEADER = "status_bar_custom_header";
    private static final String FILE_HEADER_SELECT = "file_header_select";
    private static final int REQUEST_PICK_IMAGE = 10001;

    private static final String TAG = "QsHeaderImageSettings";
    private static final String QSHEADER_RELATIVE_PATH = "Pictures/QSHeader";
    private static final String QSHEADER_DISPLAY_NAME = "qs_header_image";
    private static final long MAX_HEADER_IMAGE_BYTES = 20L * 1024L * 1024L; // 20 MiB

    private Preference mHeaderBrowse;
    private ListPreference mDaylightHeaderPack;
    private ListPreference mHeaderProvider;
    private String mDaylightHeaderProvider;
    private Preference mFileHeader;
    private String mFileHeaderProvider;
    private final Handler mMainHandler = new Handler(Looper.getMainLooper());
    private ExecutorService mIoExecutor;

    @Override
    public void onCreate(Bundle icicle) {
        super.onCreate(icicle);

        addPreferencesFromResource(R.xml.qs_header_image_settings);

        ContentResolver resolver = getContext().getContentResolver();

        mHeaderBrowse = findPreference(CUSTOM_HEADER_BROWSE);
        mHeaderBrowse.setEnabled(isBrowseHeaderAvailable());

        mDaylightHeaderPack = (ListPreference) findPreference(DAYLIGHT_HEADER_PACK);

        List<String> entries = new ArrayList<String>();
        List<String> values = new ArrayList<String>();
        getAvailableHeaderPacks(entries, values);
        mDaylightHeaderPack.setEntries(entries.toArray(new String[entries.size()]));
        mDaylightHeaderPack.setEntryValues(values.toArray(new String[values.size()]));
        updateHeaderProviderSummary();
        mDaylightHeaderPack.setOnPreferenceChangeListener(this);

        mDaylightHeaderProvider = "daylight";
        mFileHeaderProvider = "file";
        String providerName = Settings.System.getStringForUser(resolver,
                Settings.System.STATUS_BAR_CUSTOM_HEADER_PROVIDER, UserHandle.USER_CURRENT);
        if (providerName == null) {
            providerName = mDaylightHeaderProvider;
        }
        mHeaderBrowse.setEnabled(isBrowseHeaderAvailable() && !providerName.equals(mFileHeaderProvider));

        mHeaderProvider = (ListPreference) findPreference(CUSTOM_HEADER_PROVIDER);
        int valueIndex = mHeaderProvider.findIndexOfValue(providerName);
        mHeaderProvider.setValueIndex(valueIndex >= 0 ? valueIndex : 0);
        mHeaderProvider.setSummary(mHeaderProvider.getEntry());
        mHeaderProvider.setOnPreferenceChangeListener(this);
        mDaylightHeaderPack.setEnabled(providerName.equals(mDaylightHeaderProvider));

        mFileHeader = findPreference(FILE_HEADER_SELECT);
        mFileHeader.setEnabled(providerName.equals(mFileHeaderProvider));
    }

    private void updateHeaderProviderSummary() {
        Context context = getContext();
        if (context == null || mDaylightHeaderPack == null) return;
        String settingHeaderPackage = Settings.System.getStringForUser(context.getContentResolver(),
                Settings.System.STATUS_BAR_DAYLIGHT_HEADER_PACK, UserHandle.USER_CURRENT);
        int valueIndex = mDaylightHeaderPack.findIndexOfValue(settingHeaderPackage);
        if (valueIndex >= 0) {
            mDaylightHeaderPack.setValueIndex(valueIndex);
            mDaylightHeaderPack.setSummary(mDaylightHeaderPack.getEntry());
        }
    }

    @Override
    public void onDestroy() {
        mMainHandler.removeCallbacksAndMessages(null);
        if (mIoExecutor != null) {
            mIoExecutor.shutdownNow();
            mIoExecutor = null;
        }
        super.onDestroy();
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        ContentResolver resolver = getContext().getContentResolver();
        switch (preference.getKey()) {
            case DAYLIGHT_HEADER_PACK:
                String dhvalue = (String) newValue;
                int dhvalueIndex = mDaylightHeaderPack.findIndexOfValue(dhvalue);
                if (dhvalueIndex < 0) {
                    return false;
                }
                Settings.System.putStringForUser(resolver,
                        Settings.System.STATUS_BAR_DAYLIGHT_HEADER_PACK, dhvalue,
                        UserHandle.USER_CURRENT);
                mDaylightHeaderPack.setSummary(mDaylightHeaderPack.getEntries()[dhvalueIndex]);
                return true;

            case CUSTOM_HEADER_PROVIDER:
                String value = (String) newValue;
                int valueIndex = mHeaderProvider.findIndexOfValue(value);
                if (valueIndex < 0) {
                    return false;
                }
                Settings.System.putStringForUser(resolver,
                        Settings.System.STATUS_BAR_CUSTOM_HEADER_PROVIDER, value,
                        UserHandle.USER_CURRENT);
                mHeaderProvider.setSummary(mHeaderProvider.getEntries()[valueIndex]);
                mDaylightHeaderPack.setEnabled(value.equals(mDaylightHeaderProvider));
                mHeaderBrowse.setEnabled(
                        isBrowseHeaderAvailable() && !value.equals(mFileHeaderProvider));
                mHeaderBrowse.setTitle(valueIndex == 0 ? R.string.quick_settings_header_browse_title : R.string.quick_settings_header_pick_title);
                mHeaderBrowse.setSummary(valueIndex == 0 ? R.string.quick_settings_header_browse_summary : R.string.quick_settings_header_pick_summary);
                mFileHeader.setEnabled(value.equals(mFileHeaderProvider));
                return true;

            default:
                return false;
        }
    }

    @Override
    public boolean onPreferenceTreeClick(Preference preference) {
        if (preference == mFileHeader) {
            try {
                Intent intent = new Intent(Intent.ACTION_GET_CONTENT);
                intent.addCategory(Intent.CATEGORY_OPENABLE);
                intent.setType("image/*");
                intent.putExtra(Intent.EXTRA_MIME_TYPES,
                        new String[]{"image/jpeg","image/png","image/gif","image/webp"});
                intent.addFlags(Intent.FLAG_GRANT_READ_URI_PERMISSION);
                startActivityForResult(intent, REQUEST_PICK_IMAGE);
                return true;
            } catch (Exception e) {
                Toast.makeText(getContext(),
                        R.string.quick_settings_header_needs_gallery,
                        Toast.LENGTH_LONG).show();
            }
        }
        return super.onPreferenceTreeClick(preference);
    }

    private boolean isBrowseHeaderAvailable() {
        PackageManager pm = getContext().getPackageManager();
        Intent browse = new Intent();
        browse.setClassName("org.omnirom.omnistyle", "org.omnirom.omnistyle.PickHeaderActivity");
        return pm.resolveActivity(browse, 0) != null;
    }

    private void getAvailableHeaderPacks(List<String> entries, List<String> values) {
        Map<String, String> headerMap = new HashMap<>();
        Intent intent = new Intent();
        PackageManager packageManager = getContext().getPackageManager();
        intent.setAction("org.omnirom.DaylightHeaderPack");
        for (ResolveInfo r : packageManager.queryIntentActivities(intent, 0)) {
            String packageName = r.activityInfo.packageName;
            String label = r.activityInfo.loadLabel(packageManager).toString();
            if (label == null) {
                label = packageName;
            }
            headerMap.put(label, packageName);
        }
        intent.setAction("org.omnirom.DaylightHeaderPack1");
        for (ResolveInfo r : packageManager.queryIntentActivities(intent, 0)) {
            String packageName = r.activityInfo.packageName;
            String label = r.activityInfo.loadLabel(packageManager).toString();
            if (r.activityInfo.name.endsWith(".theme")) {
                continue;
            }
            if (label == null) {
                label = packageName;
            }
            headerMap.put(label, packageName + "/" + r.activityInfo.name);
        }
        List<String> labelList = new ArrayList<>(headerMap.keySet());
        Collections.sort(labelList);
        for (String label : labelList) {
            entries.add(label);
            values.add(headerMap.get(label));
        }
    }

    public static void reset(Context mContext) {
        ContentResolver resolver = mContext.getContentResolver();
        Settings.System.putIntForUser(resolver,
                Settings.System.STATUS_BAR_CUSTOM_HEADER, 0, UserHandle.USER_CURRENT);
        Settings.System.putIntForUser(resolver,
                Settings.System.STATUS_BAR_CUSTOM_HEADER_SHADOW, 0, UserHandle.USER_CURRENT);
        Settings.System.putIntForUser(resolver,
                Settings.System.STATUS_BAR_CUSTOM_HEADER_HEIGHT, 142, UserHandle.USER_CURRENT);
    }

    @Override
    public int getMetricsCategory() {
        return MetricsProto.MetricsEvent.EXPRESSIVE_STUDIO;
    }

    @Override
    public void onActivityResult(int requestCode, int resultCode, Intent data) {
        super.onActivityResult(requestCode, resultCode, data);

        if (requestCode != REQUEST_PICK_IMAGE || resultCode != Activity.RESULT_OK
                || data == null) return;

        Uri inUri = data.getData();
        if (inUri == null) return;

        Context context = getContext();
        if (context == null) return;
        final Context appContext = context.getApplicationContext();
        if (mIoExecutor == null || mIoExecutor.isShutdown()) {
            mIoExecutor = Executors.newSingleThreadExecutor();
        }
        mIoExecutor.execute(() -> {
            ContentResolver cr = appContext.getContentResolver();
            Uri outUri = createHeaderImage(cr, inUri);
            if (outUri != null) {
                Settings.System.putStringForUser(cr,
                        Settings.System.STATUS_BAR_FILE_HEADER_IMAGE,
                        outUri.toString(), UserHandle.USER_CURRENT);
                long keepId = -1L;
                try {
                    keepId = ContentUris.parseId(outUri);
                } catch (Exception ignored) {}
                deleteOldHeaderImages(cr, keepId);
            } else {
                mMainHandler.post(() -> {
                    Context ctx = getContext();
                    if (isAdded() && ctx != null) {
                        Toast.makeText(ctx, R.string.quick_settings_header_image_error,
                                Toast.LENGTH_SHORT).show();
                    }
                });
            }
        });
    }

    private void deleteOldHeaderImages(ContentResolver cr, long keepId) {
        final Uri collection = MediaStore.Images.Media.EXTERNAL_CONTENT_URI;

        final String selection;
        final String[] args;
        if (keepId >= 0L) {
            selection =
                    MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " +
                    MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ? AND " +
                    MediaStore.MediaColumns._ID + "!=?";
            args = new String[] {
                    QSHEADER_RELATIVE_PATH + "/",
                    QSHEADER_DISPLAY_NAME + "%",
                    String.valueOf(keepId)
            };
        } else {
            selection =
                    MediaStore.MediaColumns.RELATIVE_PATH + "=? AND " +
                    MediaStore.MediaColumns.DISPLAY_NAME + " LIKE ?";
            args = new String[] {
                    QSHEADER_RELATIVE_PATH + "/",
                    QSHEADER_DISPLAY_NAME + "%"
            };
        }

        try {
            cr.delete(collection, selection, args);
        } catch (Exception ignored) {}
    }

    private Uri createHeaderImage(ContentResolver cr, Uri inUri) {
        String mime = cr.getType(inUri);
        if (mime == null) mime = "image/*";

        ContentValues values = new ContentValues();
        values.put(MediaStore.MediaColumns.DISPLAY_NAME, QSHEADER_DISPLAY_NAME);
        values.put(MediaStore.MediaColumns.MIME_TYPE, mime);
        values.put(MediaStore.MediaColumns.RELATIVE_PATH, QSHEADER_RELATIVE_PATH);
        values.put(MediaStore.MediaColumns.IS_PENDING, 1);

        Uri outUri = null;
        try {
            outUri = cr.insert(MediaStore.Images.Media.EXTERNAL_CONTENT_URI, values);
            if (outUri == null) return null;

            try (InputStream in = cr.openInputStream(inUri);
                 OutputStream out = cr.openOutputStream(outUri, "wt")) {

                if (in == null || out == null) {
                    try { cr.delete(outUri, null, null); } catch (Exception ignored) {}
                    return null;
                }

                byte[] buf = new byte[8192];
                int len;
                long total = 0L;
                while ((len = in.read(buf)) > 0) {
                    total += len;
                    if (total > MAX_HEADER_IMAGE_BYTES) {
                        throw new IOException("Header image exceeds size limit");
                    }
                    out.write(buf, 0, len);
                }
                out.flush();
            }

            ContentValues done = new ContentValues();
            done.put(MediaStore.MediaColumns.IS_PENDING, 0);
            cr.update(outUri, done, null, null);

            return outUri;
        } catch (Exception e) {
            Log.w(TAG, "Failed to copy QS header image", e);
            if (outUri != null) {
                try { cr.delete(outUri, null, null); } catch (Exception ignored) {}
            }
            return null;
        }
    }

    /**
     * For search
     */
    public static final BaseSearchIndexProvider SEARCH_INDEX_DATA_PROVIDER =
            new BaseSearchIndexProvider(R.xml.qs_header_image_settings);
}
