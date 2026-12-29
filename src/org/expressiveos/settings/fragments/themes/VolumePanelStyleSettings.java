/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.themes;

import android.content.ContentResolver;
import android.content.Context;
import android.os.Bundle;
import android.os.UserHandle;
import android.provider.Settings;
import android.view.View;
import android.widget.TextView;

import androidx.preference.ListPreference;
import androidx.preference.Preference;

import com.android.internal.logging.nano.MetricsProto.MetricsEvent;
import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settings.search.BaseSearchIndexProvider;
import com.android.settingslib.search.SearchIndexable;
import com.android.settingslib.widget.LayoutPreference;

/**
 * Picks the style of the volume panel (`Settings.Secure` `"volume_panel_style"`, values `0..4`:
 * Stock, Expandable, One UI, MyUI, ColorOS) with a live pinned preview and clickable thumbnails.
 */
@SearchIndexable
public class VolumePanelStyleSettings extends SettingsPreferenceFragment implements
        Preference.OnPreferenceChangeListener {

    public static final String KEY_VOLUME_PANEL_STYLE = "volume_panel_style";
    private static final String KEY_VOLUME_PANEL_STYLE_THUMBS = "volume_panel_style_thumbs";

    private ListPreference mStylePref;
    private VolumePanelPreviewView mPreview;
    private final VolumePanelPreviewView[] mThumbs =
            new VolumePanelPreviewView[VolumePanelPreviewView.COLOR_OS + 1];
    private ContentResolver mTestResolver;

    public static int clampStyle(int style) {
        return style >= VolumePanelPreviewView.STOCK
                && style <= VolumePanelPreviewView.COLOR_OS
                ? style
                : VolumePanelPreviewView.STOCK;
    }

    public static int currentStyle(ContentResolver resolver) {
        if (resolver == null) {
            return VolumePanelPreviewView.STOCK;
        }
        final int style = Settings.Secure.getIntForUser(
                resolver, KEY_VOLUME_PANEL_STYLE, VolumePanelPreviewView.STOCK,
                UserHandle.USER_CURRENT);
        return clampStyle(style);
    }

    void setContentResolverForTest(ContentResolver resolver) {
        mTestResolver = resolver;
    }

    private ContentResolver resolveContentResolver() {
        if (mTestResolver != null) {
            return mTestResolver;
        }
        final Context context = getContext();
        return context != null ? context.getContentResolver() : getContentResolver();
    }

    int currentStyle() {
        return currentStyle(resolveContentResolver());
    }

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        addPreferencesFromResource(R.xml.studio_settings_volume_panel_style);

        final int style = currentStyle();
        bindStylePreference(findPreference(KEY_VOLUME_PANEL_STYLE), style);
        bindThumbsFromPreference(findPreference(KEY_VOLUME_PANEL_STYLE_THUMBS), style);
    }

    @Override
    public void onViewCreated(View view, Bundle savedInstanceState) {
        super.onViewCreated(view, savedInstanceState);
        // The pinned header sits above the list, so the preview stays in view while the options
        // below it scroll.
        final View header = setPinnedHeaderView(R.layout.volume_panel_style_preview_pinned);
        if (header != null) {
            bindPreviewView(header.findViewById(R.id.volume_panel_style_preview), currentStyle());
        }
    }

    @Override
    public void onResume() {
        super.onResume();
        final int style = currentStyle();
        if (mStylePref != null) {
            mStylePref.setValue(String.valueOf(style));
        }
        syncPreviewAndThumbs(style);
    }

    void bindStylePreference(ListPreference stylePref, int style) {
        mStylePref = stylePref;
        if (mStylePref != null) {
            mStylePref.setOnPreferenceChangeListener(this);
            mStylePref.setValue(String.valueOf(clampStyle(style)));
        }
    }

    void bindPreviewView(VolumePanelPreviewView preview, int style) {
        mPreview = preview;
        if (mPreview != null) {
            mPreview.setStyle(clampStyle(style));
        }
    }

    private void bindThumbsFromPreference(LayoutPreference thumbsPref, int style) {
        if (thumbsPref == null) {
            return;
        }
        final int[] thumbIds = {
            R.id.volume_panel_thumb_stock, R.id.volume_panel_thumb_expandable,
            R.id.volume_panel_thumb_oneui, R.id.volume_panel_thumb_myui,
            R.id.volume_panel_thumb_coloros,
        };
        final int[] titleIds = {
            R.id.volume_panel_thumb_stock_title, R.id.volume_panel_thumb_expandable_title,
            R.id.volume_panel_thumb_oneui_title, R.id.volume_panel_thumb_myui_title,
            R.id.volume_panel_thumb_coloros_title,
        };
        final VolumePanelPreviewView[] thumbs = new VolumePanelPreviewView[mThumbs.length];
        final CharSequence[] labels = new CharSequence[mThumbs.length];
        for (int i = 0; i < mThumbs.length; i++) {
            thumbs[i] = thumbsPref.findViewById(thumbIds[i]);
            final TextView title = thumbsPref.findViewById(titleIds[i]);
            labels[i] = title != null ? title.getText() : null;
        }
        bindThumbViews(thumbs, labels, style);
    }

    void bindThumbViews(
            VolumePanelPreviewView[] thumbs,
            CharSequence[] labels,
            int selectedStyle) {
        final int clamped = clampStyle(selectedStyle);
        for (int i = 0; i < mThumbs.length; i++) {
            final int thumbStyle = i;
            final VolumePanelPreviewView thumb =
                    (thumbs != null && i < thumbs.length) ? thumbs[i] : null;
            mThumbs[i] = thumb;
            if (thumb == null) {
                continue;
            }
            thumb.setMini(true);
            thumb.setStyle(thumbStyle);
            thumb.setSelected(thumbStyle == clamped);
            final CharSequence label =
                    (labels != null && i < labels.length) ? labels[i] : null;
            if (label != null) {
                thumb.setContentDescription(label);
            }
            thumb.setImportantForAccessibility(View.IMPORTANT_FOR_ACCESSIBILITY_YES);
            thumb.setOnClickListener(v -> selectStyle(thumbStyle));
        }
    }

    private void syncPreviewAndThumbs(int style) {
        final int clamped = clampStyle(style);
        if (mPreview != null) {
            mPreview.setStyle(clamped);
        }
        for (int i = 0; i < mThumbs.length; i++) {
            if (mThumbs[i] != null) {
                mThumbs[i].setSelected(i == clamped);
            }
        }
    }

    private void applyStyle(int style) {
        final int clamped = clampStyle(style);
        final ContentResolver resolver = resolveContentResolver();
        if (resolver != null) {
            Settings.Secure.putIntForUser(resolver, KEY_VOLUME_PANEL_STYLE, clamped,
                    UserHandle.USER_CURRENT);
        }
        syncPreviewAndThumbs(clamped);
    }

    /** Picks a style from a thumbnail, syncing the list preference and secure setting. */
    void selectStyle(int style) {
        final int clamped = clampStyle(style);
        if (mStylePref == null) {
            applyStyle(clamped);
            return;
        }
        final String value = String.valueOf(clamped);
        if (value.equals(mStylePref.getValue())) {
            return;
        }
        if (mStylePref.callChangeListener(value)) {
            mStylePref.setValue(value);
        }
    }

    @Override
    public boolean onPreferenceChange(Preference preference, Object newValue) {
        if (preference == mStylePref && newValue != null) {
            final int parsed;
            try {
                parsed = Integer.parseInt(newValue.toString());
            } catch (NumberFormatException e) {
                return false;
            }
            applyStyle(clampStyle(parsed));
            return true;
        }
        return false;
    }

    @Override
    public int getMetricsCategory() {
        return MetricsEvent.EXPRESSIVE_STUDIO;
    }

    public static final BaseSearchIndexProvider SEARCH_INDEX_DATA_PROVIDER =
            new BaseSearchIndexProvider(R.xml.studio_settings_volume_panel_style);
}
