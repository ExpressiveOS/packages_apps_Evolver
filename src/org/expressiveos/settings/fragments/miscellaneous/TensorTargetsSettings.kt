/*
 * SPDX-FileCopyrightText: Evolution X
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.fragments.miscellaneous

import androidx.compose.foundation.gestures.Orientation
import androidx.compose.foundation.layout.navigationBars
import androidx.compose.foundation.layout.WindowInsets
import android.app.ActivityManager
import android.content.pm.PackageManager
import android.graphics.drawable.Drawable
import android.os.Bundle
import android.provider.Settings
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.lazy.LazyColumn
import androidx.compose.foundation.lazy.itemsIndexed
import androidx.compose.foundation.lazy.rememberLazyListState
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.filled.Check
import androidx.compose.material.icons.filled.Memory
import androidx.compose.material3.ExperimentalMaterial3Api
import androidx.compose.material3.ExperimentalMaterial3ExpressiveApi
import androidx.compose.material3.Icon
import androidx.compose.material3.ListItemDefaults
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Text
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateListOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.dp
import com.android.internal.logging.nano.MetricsProto
import com.android.settings.R
import com.android.settings.widget.scrollbar
import com.android.settingslib.spa.framework.theme.SettingsSpace
import com.android.settings.SettingsPreferenceFragment
import com.android.settings.search.BaseSearchIndexProvider
import com.android.settingslib.search.SearchIndexable
import com.android.settingslib.search.SearchIndexableRaw
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.launch
import kotlinx.coroutines.withContext

private const val TENSOR_TARGETS_KEY = "tensor_targets"

// TensorTargetEntry kept for any external references (e.g. tests), but the
// internal list now uses AppListEntry (isSelected = targeted).
data class TensorTargetEntry(
    val packageName: String,
    val label: String,
    val icon: android.graphics.drawable.Drawable?,
    val isSystem: Boolean,
    var targeted: Boolean = false,
)

@SearchIndexable
class TensorTargetsSettings : SettingsPreferenceFragment() {

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        requireActivity().title = getString(R.string.tensor_spoof_title)
    }

    override fun getMetricsCategory() = MetricsProto.MetricsEvent.EXPRESSIVE_STUDIO

    override fun onCreatePreferences(savedInstanceState: Bundle?, rootKey: String?) {}

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?,
    ): View = ComposeView(requireContext()).apply {
        setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
        setContent {
            ExpressiveTheme {
                TensorTargetsContent(context = requireContext())
            }
        }
    }

    companion object {
        @JvmField
        val SEARCH_INDEX_DATA_PROVIDER = object : BaseSearchIndexProvider() {
            override fun getRawDataToIndex(
                context: android.content.Context,
                enabled: Boolean
            ): List<SearchIndexableRaw> {
                val res = context.resources
                val raw = SearchIndexableRaw(context).apply {
                    key = "tensor_targets_settings"
                    title = res.getString(R.string.tensor_spoof_title)
                    screenTitle = res.getString(R.string.spoofing_title)
                }
                return listOf(raw)
            }
        }
    }
}

@OptIn(ExperimentalMaterial3Api::class, ExperimentalMaterial3ExpressiveApi::class)
@Composable
private fun TensorTargetsContent(context: android.content.Context) {
    val pm = context.packageManager
    val activityManager = context.getSystemService(ActivityManager::class.java)
    val scope = rememberCoroutineScope()

    var globalEnabled by remember {
        mutableStateOf(
            Settings.Secure.getInt(
                context.contentResolver, Settings.Secure.PI_TENSOR_SPOOF, 0) == 1,
        )
    }
    var searchQuery by remember { mutableStateOf("") }
    var showSystemApps by remember { mutableStateOf(false) }
    var isLoading by remember { mutableStateOf(true) }
    val allApps = remember { mutableStateListOf<AppListEntry>() }
    var preservedTargets by remember { mutableStateOf<Set<String>>(emptySet()) }

    val hiddenApps = remember {
        context.resources.getStringArray(R.array.tensor_targets_hidden_apps).toSet()
    }
    val defaultApps = remember {
        context.resources.getStringArray(R.array.tensor_targets_default_apps).toSet()
    }

    // -----------------------------------------------------------------------
    // Settings helpers
    // -----------------------------------------------------------------------

    fun readTargetsSet(): MutableSet<String> {
        val raw = Settings.Secure.getString(context.contentResolver, TENSOR_TARGETS_KEY)
        if (raw.isNullOrBlank()) return mutableSetOf()
        return raw.split(",").filter { it.isNotBlank() }.toMutableSet()
    }

    fun writeTargetsSet(set: Set<String>) {
        Settings.Secure.putString(
            context.contentResolver,
            TENSOR_TARGETS_KEY,
            set.joinToString(","),
        )
    }

    fun applyChange(targetsSnapshot: Set<String>, packageName: String) {
        writeTargetsSet(targetsSnapshot)
        stopPackage(activityManager, packageName)
    }

    // -----------------------------------------------------------------------
    // Load (re-runs when showSystemApps changes)
    // -----------------------------------------------------------------------

    LaunchedEffect(showSystemApps) {
        isLoading = true
        withContext(Dispatchers.IO) {
            var targetsSet = readTargetsSet()
            if (targetsSet.isEmpty()) {
                targetsSet = defaultApps.toMutableSet()
                writeTargetsSet(targetsSet)
            }

            val installed = filterInstalledApps(
                pm = pm,
                showSystem = showSystemApps,
                targeted = targetsSet,
                hidden = hiddenApps,
                extraFilter = { app ->
                    !app.packageName.contains("android.settings")
                },
            )
                .sortedWith(targetedFirstComparator(pm, targetsSet))
                .map { app ->
                    AppListEntry(
                        packageName = app.packageName,
                        label = pm.getApplicationLabel(app).toString(),
                        icon = runCatching { pm.getApplicationIcon(app) }.getOrNull(),
                        isSystem = app.flags and android.content.pm.ApplicationInfo.FLAG_SYSTEM != 0,
                        isSelected = app.packageName in targetsSet,
                    )
                }

            val shownPkgs = installed.map { it.packageName }.toSet()
            val hiddenPreserved = targetsSet - shownPkgs

            withContext(Dispatchers.Main) {
                allApps.clear()
                allApps.addAll(installed)
                preservedTargets = hiddenPreserved
                isLoading = false
            }
        }
    }

    val filteredApps = remember(searchQuery, allApps.toList()) {
        val q = searchQuery.lowercase()
        allApps.filter { app ->
            q.isEmpty() ||
                app.label.lowercase().contains(q) ||
                app.packageName.lowercase().contains(q)
        }
    }

    val activeCount = allApps.count { it.isSelected }

    // -----------------------------------------------------------------------
    // UI
    // -----------------------------------------------------------------------

    Scaffold(
        containerColor = Color.Transparent,
        contentWindowInsets = WindowInsets.navigationBars,
    ) { innerPadding ->
        Column(
            modifier = Modifier
                .fillMaxSize()
                .padding(innerPadding)
                .padding(horizontal = SettingsSpace.small1),
        ) {
            Spacer(modifier = Modifier.height(SettingsSpace.extraSmall4))

            ExpressiveHeaderCard(
                title = stringResource(R.string.tensor_spoof_enable),
                subtitle = when {
                    !globalEnabled -> stringResource(R.string.app_spoofing_disabled)
                    activeCount == 0 -> stringResource(R.string.tensor_targets_none_configured)
                    else -> stringResource(R.string.tensor_targets_count, activeCount)
                },
                checked = globalEnabled,
                onCheckedChange = { checked ->
                    globalEnabled = checked
                    Settings.Secure.putInt(
                        context.contentResolver,
                        Settings.Secure.PI_TENSOR_SPOOF,
                        if (checked) 1 else 0,
                    )
                    val toKill = allApps.filter { it.isSelected }.map { it.packageName }.toSet()
                    scope.launch(Dispatchers.IO) {
                        killPackages(activityManager, toKill)
                    }
                },
            ) {
                Icon(
                    Icons.Default.Memory,
                    contentDescription = null,
                    tint = if (globalEnabled) MaterialTheme.colorScheme.onPrimary
                           else MaterialTheme.colorScheme.onSurfaceVariant,
                    modifier = Modifier.size(26.dp),
                )
            }

            Spacer(modifier = Modifier.height(SettingsSpace.extraSmall6))

            ExpressiveAnimatedVisibility(visible = globalEnabled) {
                Column {
                    AppPickerSearchField(
                        query = searchQuery,
                        onQueryChange = { searchQuery = it },
                        enabled = globalEnabled,
                    )

                    Spacer(modifier = Modifier.height(SettingsSpace.extraSmall4))

                    AppPickerActions(
                        showSystemApps = showSystemApps,
                        onToggleSystemApps = { showSystemApps = !showSystemApps },
                        onSelectAll = {
                            val newlySelected = mutableSetOf<String>()
                            filteredApps.forEach { app ->
                                val i = allApps.indexOfFirst {
                                    it.packageName == app.packageName }
                                if (i >= 0 && !allApps[i].isSelected) {
                                    allApps[i] = allApps[i].copy(isSelected = true)
                                    newlySelected.add(app.packageName)
                                }
                            }
                            if (newlySelected.isNotEmpty()) {
                                val snapshot = allApps.filter { it.isSelected }
                                    .map { it.packageName }.toSet() + preservedTargets
                                scope.launch(Dispatchers.IO) {
                                    writeTargetsSet(snapshot)
                                    killPackages(activityManager, newlySelected)
                                }
                            }
                        },
                        onReset = {
                            allApps.indices.forEach { i ->
                                allApps[i] = allApps[i].copy(
                                    isSelected = defaultApps.contains(allApps[i].packageName),
                                )
                            }
                            val shownPkgs = allApps.map { it.packageName }.toSet()
                            preservedTargets = defaultApps - shownPkgs
                            scope.launch(Dispatchers.IO) {
                                writeTargetsSet(defaultApps)
                                killPackages(activityManager, defaultApps)
                            }
                        },
                        enabled = globalEnabled,
                    )

                    Spacer(modifier = Modifier.height(SettingsSpace.extraSmall4))

                    AppListAnimatedContent(
                        isLoading = isLoading,
                        isEmpty = filteredApps.isEmpty(),
                        hasSearchQuery = searchQuery.isNotEmpty(),
                        modifier = Modifier.weight(1f),
                        emptyContent = {
                            ExpressiveEmptyState(
                                icon = Icons.Default.Memory,
                                title = stringResource(R.string.tensor_targets_none_configured),
                                description = stringResource(
                                    R.string.tensor_targets_empty_description),
                                modifier = Modifier.fillMaxSize(),
                            )
                        },
                    ) {
                        val listState = rememberLazyListState()
                        LazyColumn(
                            state = listState,
                            modifier = Modifier
                                .fillMaxWidth()
                                .scrollbar(listState.scrollIndicatorState, Orientation.Vertical),
                            verticalArrangement = Arrangement.spacedBy(SettingsSpace.extraSmall1),
                        ) {
                            itemsIndexed(filteredApps, key = { _, app -> app.packageName }) { index, app ->
                                AppPickerItem(
                                    packageName = app.packageName,
                                    label = app.label,
                                    icon = app.icon,
                                    isSystem = app.isSystem,
                                    checked = app.isSelected,
                                    shapes = ListItemDefaults.segmentedShapes(index = index, count = filteredApps.size),
                                    enabled = globalEnabled,
                                    onToggle = { nowTargeted ->
                                        if (isLoading) return@AppPickerItem
                                        val index = allApps.indexOfFirst {
                                            it.packageName == app.packageName }
                                        if (index < 0) return@AppPickerItem
                                        allApps[index] = allApps[index].copy(isSelected = nowTargeted)
                                        val snapshot = allApps.filter { it.isSelected }
                                            .map { it.packageName }.toSet() + preservedTargets
                                        scope.launch(Dispatchers.IO) {
                                            applyChange(snapshot, app.packageName)
                                        }
                                    },
                                )
                            }
                            item { Spacer(modifier = Modifier.height(80.dp)) }
                        }
                    }
                }
            }
        }
    }
}
