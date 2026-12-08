/*
 * Copyright (C) 2022-2025 crDroid Android Project
 * SPDX-FileCopyrightText: 2026 The ExpressiveOS Project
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

package org.expressiveos.settings.fragments.themes;

import static android.view.WindowManagerPolicyConstants.NAV_BAR_MODE_3BUTTON;
import static android.view.WindowManagerPolicyConstants.NAV_BAR_MODE_3BUTTON_OVERLAY;
import static android.view.WindowManagerPolicyConstants.NAV_BAR_MODE_GESTURAL;
import static android.view.WindowManagerPolicyConstants.NAV_BAR_MODE_GESTURAL_OVERLAY;

import android.content.Context;
import android.content.om.IOverlayManager;
import android.content.pm.PackageManager;
import android.content.res.Resources;
import android.graphics.drawable.Drawable;
import android.os.Bundle;
import android.os.ServiceManager;
import android.os.SystemClock;
import android.os.UserHandle;
import android.provider.Settings;
import android.util.Log;
import android.view.LayoutInflater;
import android.view.View;
import android.view.ViewGroup;
import android.widget.ImageView;
import android.widget.TextView;

import androidx.annotation.NonNull;
import androidx.annotation.Nullable;
import androidx.recyclerview.widget.GridLayoutManager;
import androidx.recyclerview.widget.RecyclerView;

import com.android.internal.logging.nano.MetricsProto.MetricsEvent;
import com.android.internal.util.expressiveos.ThemeUtils;
import com.android.internal.util.expressiveos.Utils;
import com.android.settings.R;
import com.android.settings.SettingsPreferenceFragment;
import com.android.settings.search.BaseSearchIndexProvider;
import com.android.settingslib.search.SearchIndexable;
import com.android.settingslib.search.SearchIndexableRaw;

import java.util.Collections;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;

@SearchIndexable
public class NavigationBarIcons extends SettingsPreferenceFragment {

    private static final String TAG = "NavigationBarIcons";
    private static final ExecutorService OVERLAY_EXECUTOR = Executors.newSingleThreadExecutor();
    private static final String SYSTEMUI_PACKAGE = "com.android.systemui";
    private static final String EXPRESSIVE_LAUNCHER_PACKAGE = "dev.launcher.expressive.l3";
    private static final String PIXEL_LAUNCHER_PACKAGE = "com.google.android.apps.nexuslauncher";

    private RecyclerView mRecyclerView;
    private ThemeUtils mThemeUtils;
    private final String mCategory = "android.theme.customization.navbar";

    private List<String> mPkgs;

    @Override
    public void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        requireActivity().setTitle(R.string.themes_navigation_bar_icons_title);

        mThemeUtils = ThemeUtils.getInstance(requireActivity());
        mPkgs = mThemeUtils.getOverlayPackagesForCategory(mCategory, SYSTEMUI_PACKAGE);
    }

    @Override
    public View onCreateView(@NonNull LayoutInflater inflater, @Nullable ViewGroup container,
            @Nullable Bundle savedInstanceState) {
        View view = inflater.inflate(R.layout.item_view, container, false);

        mRecyclerView = view.findViewById(R.id.recycler_view);
        mRecyclerView.setLayoutManager(new GridLayoutManager(requireActivity(), 2));
        mRecyclerView.setAdapter(new Adapter(requireActivity()));

        return view;
    }

    @Override
    public void setDivider(@Nullable final Drawable divider) {
        RecyclerView list = getListView();
        if (list == null) {
            View root = getView();
            if (root != null) {
                root.post(() -> setDivider(divider));
            }
            return;
        }
        super.setDivider(divider);
    }

    @Override
    public void onDestroyView() {
        super.onDestroyView();
        if (mRecyclerView != null) {
            mRecyclerView.setAdapter(null);
            mRecyclerView = null;
        }
    }

    @Override
    public int getMetricsCategory() {
        return MetricsEvent.EXPRESSIVE_STUDIO;
    }

    public static final BaseSearchIndexProvider SEARCH_INDEX_DATA_PROVIDER =
            new BaseSearchIndexProvider() {
                @Override
                public List<SearchIndexableRaw> getRawDataToIndex(Context context, boolean enabled) {
                    SearchIndexableRaw raw = new SearchIndexableRaw(context);
                    raw.key = "android.theme.customization.navbar";
                    raw.title = context.getString(R.string.themes_navigation_bar_icons_title);
                    raw.summaryOn = context.getString(R.string.themes_navigation_bar_icons_summary);
                    raw.screenTitle = context.getString(R.string.themes_navigation_bar_icons_title);
                    return Collections.singletonList(raw);
                }
            };

    public class Adapter extends RecyclerView.Adapter<Adapter.CustomViewHolder> {
        final Context context;
        String mSelectedPkg;
        String mAppliedPkg;

        public Adapter(Context context) {
            this.context = context;
            mAppliedPkg = mThemeUtils.getOverlayInfos(mCategory, SYSTEMUI_PACKAGE).stream()
                    .filter(info -> info.isEnabled())
                    .map(info -> info.packageName)
                    .findFirst()
                    .orElse(SYSTEMUI_PACKAGE);
            mSelectedPkg = mAppliedPkg;
        }

        @NonNull
        @Override
        public CustomViewHolder onCreateViewHolder(@NonNull ViewGroup parent, int viewType) {
            View v = LayoutInflater.from(parent.getContext()).inflate(R.layout.navbar_option, parent, false);
            return new CustomViewHolder(v);
        }

        @Override
        public void onBindViewHolder(@NonNull CustomViewHolder holder, final int position) {
            String navPkg = mPkgs.get(position);

            holder.image1.setBackground(getDrawable(holder.image1.getContext(), navPkg, "ic_sysbar_back"));
            holder.image2.setBackground(getDrawable(holder.image2.getContext(), navPkg, "ic_sysbar_home"));
            holder.image3.setBackground(getDrawable(holder.image3.getContext(), navPkg, "ic_sysbar_recent"));

            String label = Objects.equals(SYSTEMUI_PACKAGE, navPkg)
                    ? holder.name.getContext().getString(R.string.themes_default_label)
                    : getLabel(holder.name.getContext(), navPkg);
            holder.name.setText(label);

            holder.itemView.setActivated(Objects.equals(navPkg, mSelectedPkg));
            holder.itemView.setOnClickListener(v -> {
                if (!Objects.equals(navPkg, mSelectedPkg)) {
                    String prevSelected = mSelectedPkg;
                    mSelectedPkg = navPkg;
                    mAppliedPkg = navPkg;
                    updateActivatedStatus(prevSelected, false);
                    updateActivatedStatus(navPkg, true);
                    enableOverlays(navPkg);
                }
            });
        }

        @Override
        public int getItemCount() {
            return mPkgs.size();
        }

        public class CustomViewHolder extends RecyclerView.ViewHolder {
            TextView name;
            ImageView image1;
            ImageView image2;
            ImageView image3;
            public CustomViewHolder(View itemView) {
                super(itemView);
                name = itemView.findViewById(R.id.option_label);
                image1 = itemView.findViewById(R.id.image1);
                image2 = itemView.findViewById(R.id.image2);
                image3 = itemView.findViewById(R.id.image3);
            }
        }

        private void updateActivatedStatus(String pkg, boolean isActivated) {
            if (pkg == null || mRecyclerView == null) return;
            int index = mPkgs.indexOf(pkg);
            if (index < 0) return;
            RecyclerView.ViewHolder holder = mRecyclerView.findViewHolderForAdapterPosition(index);
            if (holder != null && holder.itemView != null) {
                holder.itemView.setActivated(isActivated);
            }
        }
    }

    @Nullable
    public Drawable getDrawable(Context context, String pkg, String drawableName) {
        final boolean isDefault = Objects.equals(pkg, SYSTEMUI_PACKAGE);
        Drawable drawable;
        if (isDefault) {
            // SystemUI's own ic_sysbar_* vectors reference the SystemUI-private theme attribute
            // ?attr/singleToneColor, which resolves to transparent (0x00000000) under Settings'
            // theme (and would also reflect any currently enabled SystemUI navbar overlay rather
            // than stock default). Resolve the bundled opaque Settings/Evolver vectors instead.
            int resId = getDefaultDrawableResId(drawableName);
            drawable = resId != 0
                    ? context.getDrawable(resId)
                    : loadPackageDrawable(context, context.getPackageName(), drawableName);
        } else {
            drawable = loadPackageDrawable(context, pkg, drawableName);
        }
        return drawable != null ? drawable.mutate() : null;
    }

    private static int getDefaultDrawableResId(String drawableName) {
        switch (drawableName) {
            case "ic_sysbar_back":
                return R.drawable.ic_sysbar_back;
            case "ic_sysbar_home":
                return R.drawable.ic_sysbar_home;
            case "ic_sysbar_recent":
                return R.drawable.ic_sysbar_recent;
            default:
                return 0;
        }
    }

    @Nullable
    private Drawable loadPackageDrawable(Context context, String targetPkg, String drawableName) {
        try {
            PackageManager pm = context.getPackageManager();
            Resources res = pm.getResourcesForApplication(targetPkg);
            int resId = res.getIdentifier(drawableName, "drawable", targetPkg);
            if (resId == 0) {
                return null;
            }
            return res.getDrawable(resId, context.getTheme());
        } catch (PackageManager.NameNotFoundException | Resources.NotFoundException e) {
            return null;
        }
    }

    public String getLabel(Context context, String pkg) {
        PackageManager pm = context.getPackageManager();
        try {
            return pm.getApplicationInfo(pkg, 0).loadLabel(pm).toString();
        } catch (PackageManager.NameNotFoundException e) {
            return pkg;
        }
    }

    public void enableOverlays(String pkg) {
        final Context appContext = requireContext().getApplicationContext();
        final boolean isDefault = Objects.equals(pkg, SYSTEMUI_PACKAGE);
        OVERLAY_EXECUTOR.execute(() -> {
            final IOverlayManager overlayManager = IOverlayManager.Stub.asInterface(
                    ServiceManager.getService(Context.OVERLAY_SERVICE));
            final boolean wasThreeButtonMode = isThreeButtonNavigationActive(appContext);

            mThemeUtils.setOverlayEnabled(mCategory, pkg, SYSTEMUI_PACKAGE);
            if (Utils.isPackageInstalled(appContext, EXPRESSIVE_LAUNCHER_PACKAGE, false)) {
                String launcherOverlay = isDefault
                        ? EXPRESSIVE_LAUNCHER_PACKAGE
                        : (pkg + ".expressivelauncher");
                mThemeUtils.setOverlayEnabled(mCategory, launcherOverlay, EXPRESSIVE_LAUNCHER_PACKAGE);
            }
            if (Utils.isPackageInstalled(appContext, PIXEL_LAUNCHER_PACKAGE, false)) {
                String pixelOverlay = isDefault
                        ? PIXEL_LAUNCHER_PACKAGE
                        : (pkg + ".nexuslauncher");
                mThemeUtils.setOverlayEnabled(mCategory, pixelOverlay, PIXEL_LAUNCHER_PACKAGE);
            }

            // On Android 17 (ENABLE_TASKBAR_NAVBAR_UNIFICATION=true), the 3-button bar is rendered
            // by Quickstep's Window{Taskbar}, whose Configuration.diff() ignores @hide
            // CONFIG_ASSETS_PATHS (0x80000000). Bounce gestural -> threebutton directly via
            // IOverlayManager (without touching THEME_CUSTOMIZATION_OVERLAY_PACKAGES) so both
            // ExpressiveLauncher and prebuilt NexusLauncher recreate Taskbar with the new or
            // restored Default icons immediately.
            if (wasThreeButtonMode && overlayManager != null) {
                bounceThreeButtonNavigationForTaskbarRefresh(appContext, overlayManager);
            }
        });
    }

    private static boolean isThreeButtonNavigationActive(Context context) {
        final int navMode = Settings.Secure.getIntForUser(
                context.getContentResolver(),
                Settings.Secure.NAVIGATION_MODE,
                -1,
                UserHandle.USER_CURRENT);
        if (navMode >= 0) {
            return navMode == NAV_BAR_MODE_3BUTTON;
        }
        return context.getResources().getInteger(
                com.android.internal.R.integer.config_navBarInteractionMode) == NAV_BAR_MODE_3BUTTON;
    }

    private static void bounceThreeButtonNavigationForTaskbarRefresh(
            Context context, IOverlayManager overlayManager) {
        SystemClock.sleep(80L);
        try {
            setNavigationModeOverlay(overlayManager, NAV_BAR_MODE_GESTURAL_OVERLAY);
            waitForNavigationMode(context, NAV_BAR_MODE_GESTURAL, 350L);
            SystemClock.sleep(80L);
        } finally {
            setNavigationModeOverlay(overlayManager, NAV_BAR_MODE_3BUTTON_OVERLAY);
            waitForNavigationMode(context, NAV_BAR_MODE_3BUTTON, 350L);
        }
    }

    private static void setNavigationModeOverlay(
            IOverlayManager overlayManager, String overlayPkg) {
        final int myUserId = UserHandle.myUserId();
        try {
            overlayManager.setEnabledExclusiveInCategory(overlayPkg, UserHandle.USER_CURRENT);
        } catch (Exception e) {
            Log.w(TAG, "Failed setEnabledExclusiveInCategory(USER_CURRENT) for " + overlayPkg, e);
        }
        try {
            overlayManager.setEnabledExclusiveInCategory(overlayPkg, UserHandle.USER_SYSTEM);
        } catch (Exception e) {
            Log.w(TAG, "Failed setEnabledExclusiveInCategory(USER_SYSTEM) for " + overlayPkg, e);
        }
        if (myUserId != UserHandle.USER_SYSTEM) {
            try {
                overlayManager.setEnabledExclusiveInCategory(overlayPkg, myUserId);
            } catch (Exception ignored) {
            }
        }
    }

    private static void waitForNavigationMode(
            Context context, int expectedMode, long timeoutMs) {
        final long deadline = SystemClock.uptimeMillis() + timeoutMs;
        while (SystemClock.uptimeMillis() < deadline) {
            final int current = Settings.Secure.getIntForUser(
                    context.getContentResolver(),
                    Settings.Secure.NAVIGATION_MODE,
                    -1,
                    UserHandle.USER_CURRENT);
            if (current == expectedMode) {
                return;
            }
            SystemClock.sleep(25L);
        }
    }
}
