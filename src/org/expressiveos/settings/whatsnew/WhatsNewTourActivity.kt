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
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import org.expressiveos.settings.fragments.about.ChangelogActivity
import org.expressiveos.settings.fragments.miscellaneous.ExpressiveTheme
import org.expressiveos.settings.whatsnew.WhatsNewStateController.PureBlackSessionSnapshot
import org.expressiveos.settings.whatsnew.WhatsNewStateController.SharedPreferencesPureBlackSessionStore

/**
 * Permission-gated (`android.permission.WRITE_SECURE_SETTINGS`) host activity for ExpressiveOS's
 * post-update and clean-install What's New SetupWizard tour, also replayable from Expressive Studio.
 */
class WhatsNewTourActivity : ComponentActivity() {

    companion object {
        private const val PREFS_PURE_BLACK_SESSION = "whats_new_pure_black_session"
        private const val KEY_SAVED_STAGE = "whats_new_saved_stage"
        private const val KEY_SAVED_STEP_INDEX = "whats_new_saved_step_index"
        private const val KEY_SAVED_PB_PRESENT = "whats_new_saved_pb_present"
        private const val KEY_SAVED_PB_INIT_EOS = "whats_new_saved_pb_init_eos"
        private const val KEY_SAVED_PB_INIT_BERRY = "whats_new_saved_pb_init_berry"
        private const val KEY_SAVED_PB_AUTO_CLEARED = "whats_new_saved_pb_auto_cleared"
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

        val storageContext = runCatching { createDeviceProtectedStorageContext() }
            .getOrDefault(this)
        val prefs = storageContext.getSharedPreferences(PREFS_PURE_BLACK_SESSION, MODE_PRIVATE)
        val sessionStore = SharedPreferencesPureBlackSessionStore(
            prefs = prefs,
            userId = UserHandle.myUserId(),
        )
        val restoredBundleSnapshot = if (
            savedInstanceState?.getBoolean(KEY_SAVED_PB_PRESENT, false) == true
        ) {
            PureBlackSessionSnapshot(
                initialEosBlack = savedInstanceState.getInt(KEY_SAVED_PB_INIT_EOS, 0),
                initialBerryBlack = savedInstanceState.getInt(KEY_SAVED_PB_INIT_BERRY, 0),
                autoClearedPureBlack = savedInstanceState.getBoolean(
                    KEY_SAVED_PB_AUTO_CLEARED,
                    false,
                ),
            )
        } else {
            null
        }

        stateController = WhatsNewStateController.fromContentResolver(
            contentResolver = contentResolver,
            sessionStore = sessionStore,
            restoredSnapshot = restoredBundleSnapshot,
            isFreshLaunch = savedInstanceState == null,
        )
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
                        else -> {
                            stateController.clearSession()
                            finish()
                        }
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
        val previousMode = tourModeState
        applyIntentParams(intent)
        if (WhatsNewCatalog.shouldResetNavigationOnNewIntent(previousMode, tourModeState)) {
            stageState = TOUR_STAGE_INTRO
            stepIndexState = 0
        } else {
            val maxIdx = (WhatsNewCatalog.stepsForTour(tourModeState, fromRevState).size - 1)
                .coerceAtLeast(0)
            stepIndexState = stepIndexState.coerceIn(0, maxIdx)
        }
        if (::stateController.isInitialized) {
            if (tourModeState == WhatsNewCatalog.MODE_REPLAY) {
                stateController.resetForFreshReplay()
            } else {
                stateController.reload()
            }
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
        if (::stateController.isInitialized) {
            val pb = stateController.pureBlackSessionSnapshot
            outState.putBoolean(KEY_SAVED_PB_PRESENT, true)
            outState.putInt(KEY_SAVED_PB_INIT_EOS, pb.initialEosBlack)
            outState.putInt(KEY_SAVED_PB_INIT_BERRY, pb.initialBerryBlack)
            outState.putBoolean(KEY_SAVED_PB_AUTO_CLEARED, pb.autoClearedPureBlack)
        }
    }

    override fun onDestroy() {
        // Clear session ONLY on explicit Activity finish (never during RRO overlay relaunch,
        // configuration recreation, or background process kill where isFinishing == false).
        if (isFinishing && !isChangingConfigurations && ::stateController.isInitialized) {
            stateController.clearSession()
        }
        super.onDestroy()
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
