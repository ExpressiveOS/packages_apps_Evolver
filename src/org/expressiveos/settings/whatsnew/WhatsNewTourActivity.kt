/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.whatsnew

import android.content.Intent
import android.os.Build
import android.os.Bundle
import android.os.SystemProperties
import android.os.UserHandle
import android.provider.Settings
import android.view.Window
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.activity.OnBackPressedCallback
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import org.expressiveos.settings.fragments.about.ChangelogActivity
import org.expressiveos.settings.fragments.miscellaneous.ExpressiveTheme

/**
 * Permission-gated (`android.permission.WRITE_SECURE_SETTINGS`) host activity for ExpressiveOS's
 * post-update and clean-install What's New SetupWizard tour, also replayable from Expressive Studio.
 */
class WhatsNewTourActivity : ComponentActivity() {

    companion object {
        private const val KEY_SAVED_STAGE = "whats_new_saved_stage"
        private const val KEY_SAVED_STEP_INDEX = "whats_new_saved_step_index"
    }

    private lateinit var stateController: WhatsNewStateController

    private var tourModeState by mutableStateOf(WhatsNewCatalog.MODE_UPDATE)
    private var fromRevState by mutableIntStateOf(0)
    private var buildVersionState by mutableStateOf("")
    private var stageState by mutableIntStateOf(TOUR_STAGE_INTRO)
    private var stepIndexState by mutableIntStateOf(0)

    override fun onCreate(savedInstanceState: Bundle?) {
        requestWindowFeature(Window.FEATURE_NO_TITLE)
        super.onCreate(savedInstanceState)
        enableEdgeToEdge()
        WindowCompat.setDecorFitsSystemWindows(window, false)
        actionBar?.hide()

        clampLegacyRimWidthIfNeeded()
        stateController = WhatsNewStateController.fromContentResolver(contentResolver)
        applyIntentParams(intent)

        if (savedInstanceState != null) {
            stageState = savedInstanceState
                .getInt(KEY_SAVED_STAGE, TOUR_STAGE_INTRO)
                .coerceIn(TOUR_STAGE_INTRO, TOUR_STAGE_READY)
            stepIndexState = savedInstanceState
                .getInt(KEY_SAVED_STEP_INDEX, 0)
                .coerceAtLeast(0)
        }

        onBackPressedDispatcher.addCallback(
            this,
            object : OnBackPressedCallback(true) {
                override fun handleOnBackPressed() {
                    val steps = WhatsNewCatalog.stepsForTour(tourModeState, fromRevState)
                    when (stageState) {
                        TOUR_STAGE_READY -> {
                            if (steps.isEmpty()) {
                                stageState = TOUR_STAGE_INTRO
                                stepIndexState = 0
                            } else {
                                stageState = TOUR_STAGE_CARDS
                                stepIndexState = steps.lastIndex
                            }
                        }
                        TOUR_STAGE_CARDS -> {
                            val clampedIdx =
                                stepIndexState.coerceIn(0, (steps.size - 1).coerceAtLeast(0))
                            if (clampedIdx > 0) {
                                stepIndexState = clampedIdx - 1
                            } else {
                                stageState = TOUR_STAGE_INTRO
                                stepIndexState = 0
                            }
                        }
                        else -> finish()
                    }
                }
            },
        )

        val composeView = ComposeView(this).apply {
            setContent {
                val steps = WhatsNewCatalog.stepsForTour(tourModeState, fromRevState)
                ExpressiveTheme {
                    WhatsNewTourScreen(
                        mode = tourModeState,
                        buildVersion = buildVersionState,
                        steps = steps,
                        stage = stageState,
                        stepIndex = stepIndexState,
                        controller = stateController,
                        onStageChange = { nextStage, nextIndex ->
                            stageState = nextStage.coerceIn(TOUR_STAGE_INTRO, TOUR_STAGE_READY)
                            stepIndexState = nextIndex.coerceAtLeast(0)
                        },
                        onOpenChangelog = {
                            runCatching {
                                startActivity(
                                    Intent(
                                        this@WhatsNewTourActivity,
                                        ChangelogActivity::class.java,
                                    )
                                )
                            }
                        },
                        onCompleteAndFinish = {
                            finish()
                        },
                    )
                }
            }
        }
        setContentView(composeView)
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntentParams(intent)
        stageState = TOUR_STAGE_INTRO
        stepIndexState = 0
        if (::stateController.isInitialized) {
            stateController.reload()
        }
    }

    override fun onResume() {
        super.onResume()
        if (::stateController.isInitialized) {
            stateController.reload()
        }
    }

    override fun onSaveInstanceState(outState: Bundle) {
        super.onSaveInstanceState(outState)
        outState.putInt(KEY_SAVED_STAGE, stageState)
        outState.putInt(KEY_SAVED_STEP_INDEX, stepIndexState)
    }

    private fun applyIntentParams(source: Intent?) {
        val rawMode = source?.getStringExtra(WhatsNewCatalog.EXTRA_TOUR_MODE)
        tourModeState = when (rawMode) {
            WhatsNewCatalog.MODE_CLEAN_INSTALL,
            WhatsNewCatalog.MODE_REPLAY,
            WhatsNewCatalog.MODE_UPDATE -> rawMode
            else -> {
                val persisted = runCatching {
                    Settings.Secure.getStringForUser(
                        contentResolver,
                        Settings.Secure.EOS_WHATS_NEW_INSTALL_MODE,
                        UserHandle.USER_CURRENT,
                    )
                }.getOrNull()
                if (persisted == WhatsNewCatalog.MODE_CLEAN_INSTALL) {
                    WhatsNewCatalog.MODE_CLEAN_INSTALL
                } else {
                    WhatsNewCatalog.MODE_UPDATE
                }
            }
        }
        fromRevState = (source?.getIntExtra(WhatsNewCatalog.EXTRA_FROM_REV, 0) ?: 0)
            .coerceAtLeast(0)
        val fallbackBuild = SystemProperties.get(
            WhatsNewCatalog.PROP_EOS_BUILD_VERSION,
            Build.DISPLAY.orEmpty(),
        ).ifBlank { Build.DISPLAY.orEmpty() }
        buildVersionState = source?.getStringExtra(WhatsNewCatalog.EXTRA_BUILD_VERSION)
            ?.takeIf { it.isNotBlank() }
            ?: fallbackBuild
    }

    private fun clampLegacyRimWidthIfNeeded() {
        runCatching {
            val stored = Settings.System.getIntForUser(
                contentResolver,
                Settings.System.EOS_GLASS_RIM_WIDTH,
                WhatsNewStateController.DEFAULT_GLASS_RIM_WIDTH_DP,
                UserHandle.USER_CURRENT,
            )
            if (stored > WhatsNewStateController.MAX_GLASS_RIM_WIDTH_DP) {
                Settings.System.putIntForUser(
                    contentResolver,
                    Settings.System.EOS_GLASS_RIM_WIDTH,
                    WhatsNewStateController.MAX_GLASS_RIM_WIDTH_DP,
                    UserHandle.USER_CURRENT,
                )
            } else if (stored < WhatsNewStateController.MIN_GLASS_RIM_WIDTH_DP) {
                Settings.System.putIntForUser(
                    contentResolver,
                    Settings.System.EOS_GLASS_RIM_WIDTH,
                    WhatsNewStateController.MIN_GLASS_RIM_WIDTH_DP,
                    UserHandle.USER_CURRENT,
                )
            }
        }
    }
}
