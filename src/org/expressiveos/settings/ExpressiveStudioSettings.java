/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings;

import android.app.Activity;
import android.graphics.Color;
import android.graphics.drawable.Drawable;
import android.os.Bundle;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.RecyclerView;

import com.android.internal.logging.nano.MetricsProto.MetricsEvent;
import com.android.settings.R;
import com.android.settings.SettingsActivity;
import com.android.settings.dashboard.DashboardFragment;
import com.android.settings.search.BaseSearchIndexProvider;
import com.android.settingslib.search.SearchIndexable;
import com.google.android.material.appbar.AppBarLayout;
import com.google.android.material.appbar.CollapsingToolbarLayout;

import org.expressiveos.settings.studio.StudioActions;
import org.expressiveos.settings.studio.StudioHome;

@SearchIndexable
public class ExpressiveStudioSettings extends DashboardFragment {

    private static final String TAG = "ExpressiveStudioSettings";

    @Nullable
    private CollapsingToolbarLayout mCollapsingToolbar;
    @Nullable
    private AppBarLayout mAppBarLayout;
    @Nullable
    private Drawable mSavedContentScrim;
    @Nullable
    private Drawable mSavedAppBarBackground;
    @Nullable
    private AppBarLayout.OnOffsetChangedListener mOffsetListener;
    @Nullable
    private RecyclerView.OnScrollListener mScrollListener;
    private int mElevatedScrimColor;
    private int mAppBarVerticalOffset;

    @Override
    protected int getPreferenceScreenResId() {
        return R.xml.studio_settings;
    }

    @Override
    public void onCreatePreferences(Bundle savedInstanceState, String rootKey) {
        super.onCreatePreferences(savedInstanceState, rootKey);
        StudioHome.bind(this, findPreference(StudioHome.KEY));
        // A search result for one of the rows the home hides opens that row's page, once
        final Bundle args = getArguments();
        final String key = args == null ? null
                : args.getString(SettingsActivity.EXTRA_FRAGMENT_ARG_KEY);
        if (savedInstanceState == null && key != null && !StudioHome.KEY.equals(key)) {
            new StudioActions(this).open(key);
        }
    }

    @Override
    public void onStart() {
        super.onStart();
        attachScrolledAppBarElevation();
    }

    @Override
    public void onStop() {
        detachScrolledAppBarElevation();
        super.onStop();
    }

    private void attachScrolledAppBarElevation() {
        final Activity activity = getActivity();
        if (activity == null) {
            return;
        }
        mElevatedScrimColor = activity.getColor(
                com.android.settingslib.widget.theme.R.color
                        .settingslib_materialColorSurfaceContainerHigh);
        mCollapsingToolbar = activity.findViewById(
                com.android.settingslib.collapsingtoolbar.R.id.collapsing_toolbar);
        if (mCollapsingToolbar != null) {
            mSavedContentScrim = mCollapsingToolbar.getContentScrim();
            mCollapsingToolbar.setContentScrimColor(mElevatedScrimColor);
        }
        mAppBarLayout = activity.findViewById(R.id.app_bar);
        if (mAppBarLayout != null) {
            mSavedAppBarBackground = mAppBarLayout.getBackground();
            mOffsetListener = (appBarLayout, verticalOffset) -> {
                mAppBarVerticalOffset = verticalOffset;
                updateAppBarElevation();
            };
            mAppBarLayout.addOnOffsetChangedListener(mOffsetListener);
        }
        final RecyclerView listView = getListView();
        if (listView != null) {
            mScrollListener = new RecyclerView.OnScrollListener() {
                @Override
                public void onScrolled(@NonNull RecyclerView recyclerView, int dx, int dy) {
                    updateAppBarElevation();
                }
            };
            listView.addOnScrollListener(mScrollListener);
        }
        updateAppBarElevation();
    }

    private void updateAppBarElevation() {
        if (mAppBarLayout == null) {
            return;
        }
        final RecyclerView listView = getListView();
        final boolean isScrolled = mAppBarVerticalOffset != 0
                || (listView != null && listView.canScrollVertically(-1));
        if (isScrolled) {
            mAppBarLayout.setBackgroundColor(mElevatedScrimColor);
        } else if (mSavedAppBarBackground != null) {
            mAppBarLayout.setBackground(mSavedAppBarBackground);
        } else {
            mAppBarLayout.setBackgroundColor(Color.TRANSPARENT);
        }
    }

    private void detachScrolledAppBarElevation() {
        final RecyclerView listView = getListView();
        if (listView != null && mScrollListener != null) {
            listView.removeOnScrollListener(mScrollListener);
        }
        mScrollListener = null;
        if (mAppBarLayout != null) {
            if (mOffsetListener != null) {
                mAppBarLayout.removeOnOffsetChangedListener(mOffsetListener);
            }
            mAppBarLayout.setBackground(mSavedAppBarBackground);
        }
        mOffsetListener = null;
        mSavedAppBarBackground = null;
        mAppBarLayout = null;
        if (mCollapsingToolbar != null) {
            mCollapsingToolbar.setContentScrim(mSavedContentScrim);
        }
        mSavedContentScrim = null;
        mCollapsingToolbar = null;
        mAppBarVerticalOffset = 0;
    }

    @Override
    public int getMetricsCategory() {
        return MetricsEvent.EXPRESSIVE_STUDIO;
    }

    @Override
    protected String getLogTag() {
        return TAG;
    }

    public static final BaseSearchIndexProvider SEARCH_INDEX_DATA_PROVIDER =
            new BaseSearchIndexProvider(R.xml.studio_settings);
}
