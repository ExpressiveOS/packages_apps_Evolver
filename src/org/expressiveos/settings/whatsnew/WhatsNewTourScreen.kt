/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

@file:OptIn(
    androidx.compose.material3.ExperimentalMaterial3ExpressiveApi::class,
    androidx.compose.material3.ExperimentalMaterial3Api::class,
)

package org.expressiveos.settings.whatsnew

import android.view.HapticFeedbackConstants
import androidx.compose.animation.AnimatedContent
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.togetherWith
import androidx.compose.foundation.BorderStroke
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.isSystemInDarkTheme
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.PaddingValues
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxHeight
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.navigationBarsPadding
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.statusBarsPadding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.selection.toggleable
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.verticalScroll
import androidx.compose.material.icons.Icons
import androidx.compose.material.icons.automirrored.rounded.VolumeUp
import androidx.compose.material.icons.rounded.AutoAwesome
import androidx.compose.material.icons.rounded.Bluetooth
import androidx.compose.material.icons.rounded.Check
import androidx.compose.material.icons.rounded.DoNotDisturbOn
import androidx.compose.material.icons.rounded.FlashlightOn
import androidx.compose.material.icons.rounded.Info
import androidx.compose.material.icons.rounded.Tune
import androidx.compose.material.icons.rounded.Wifi
import androidx.compose.material3.Button
import androidx.compose.material3.ButtonDefaults
import androidx.compose.material3.ButtonGroupDefaults
import androidx.compose.material3.FilterChip
import androidx.compose.material3.HorizontalDivider
import androidx.compose.material3.Icon
import androidx.compose.material3.MaterialTheme
import androidx.compose.material3.OutlinedButton
import androidx.compose.material3.Scaffold
import androidx.compose.material3.Slider
import androidx.compose.material3.Surface
import androidx.compose.material3.Switch
import androidx.compose.material3.Text
import androidx.compose.material3.TextButton
import androidx.compose.material3.ToggleButton
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableFloatStateOf
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Brush
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Matrix
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Fill
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.vector.ImageVector
import androidx.compose.ui.graphics.vector.PathParser
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalView
import androidx.compose.ui.res.painterResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.em
import androidx.compose.ui.unit.sp
import androidx.compose.ui.viewinterop.AndroidView
import com.android.settings.R
import com.android.settingslib.spa.framework.theme.settingsCardBackground
import kotlin.math.PI
import kotlin.math.atan2
import kotlin.math.cos
import kotlin.math.hypot
import kotlin.math.min
import kotlin.math.roundToInt
import kotlin.math.sin
import org.expressiveos.settings.fragments.miscellaneous.expressiveButtonShapes
import org.expressiveos.settings.fragments.themes.LiquidGlassPreviewView
import org.expressiveos.settings.preferences.QSTileIconShapes
import org.expressiveos.settings.studio.BloomRounded
import org.expressiveos.settings.studio.FollowStudioPalette
import org.expressiveos.settings.studio.Petal
import org.expressiveos.settings.studio.PetalChip
import org.expressiveos.settings.whatsnew.WhatsNewCatalog.WhatsNewFeatureId
import org.expressiveos.settings.whatsnew.WhatsNewCatalog.WhatsNewStepSpec

internal const val TOUR_STAGE_INTRO = 0
internal const val TOUR_STAGE_CARDS = 1
internal const val TOUR_STAGE_READY = 2

/**
 * 3-stage SetupWizard-style interactive post-update & clean-install onboarding flow wrapped in
 * Material 3 Expressive + Bloom palette tokens.
 *
 * Boot/Compose safety invariant: Zero `IntrinsicSize.Min` / `IntrinsicSize.Max` subtrees are used
 * anywhere in this file.
 */
@Composable
fun WhatsNewTourScreen(
    mode: String,
    buildVersion: String,
    steps: List<WhatsNewStepSpec>,
    stage: Int,
    stepIndex: Int,
    controller: WhatsNewStateController,
    onStageChange: (newStage: Int, newStepIndex: Int) -> Unit,
    onOpenChangelog: () -> Unit,
    onCompleteAndFinish: () -> Unit,
) {
    FollowStudioPalette()
    val view = LocalView.current
    var uiState by remember(controller) { mutableStateOf(controller.snapshot) }

    DisposableEffect(controller) {
        val listener = WhatsNewStateController.Listener { updated ->
            uiState = updated
        }
        controller.addListener(listener)
        uiState = controller.snapshot
        onDispose {
            controller.removeListener(listener)
        }
    }

    val safeStepIndex = stepIndex.coerceIn(0, (steps.size - 1).coerceAtLeast(0))

    Scaffold(
        containerColor = MaterialTheme.colorScheme.surface,
        bottomBar = {
            SetupWizardBottomBar(
                stage = stage,
                onSkip = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    controller.markTourCompleted(buildVersion)
                    onCompleteAndFinish()
                },
                onContinueFromIntro = {
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    if (steps.isEmpty()) {
                        onStageChange(TOUR_STAGE_READY, 0)
                    } else {
                        onStageChange(TOUR_STAGE_CARDS, 0)
                    }
                },
                onBack = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    when (stage) {
                        TOUR_STAGE_READY -> {
                            if (steps.isEmpty()) {
                                onStageChange(TOUR_STAGE_INTRO, 0)
                            } else {
                                onStageChange(TOUR_STAGE_CARDS, steps.lastIndex)
                            }
                        }
                        TOUR_STAGE_CARDS -> {
                            if (safeStepIndex > 0) {
                                onStageChange(TOUR_STAGE_CARDS, safeStepIndex - 1)
                            } else {
                                onStageChange(TOUR_STAGE_INTRO, 0)
                            }
                        }
                    }
                },
                onNext = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    if (safeStepIndex < steps.lastIndex) {
                        onStageChange(TOUR_STAGE_CARDS, safeStepIndex + 1)
                    } else {
                        onStageChange(TOUR_STAGE_READY, safeStepIndex)
                    }
                },
                onStart = {
                    view.performHapticFeedback(HapticFeedbackConstants.CONFIRM)
                    controller.markTourCompleted(buildVersion)
                    onCompleteAndFinish()
                },
            )
        },
    ) { innerPadding ->
        Box(
            modifier = Modifier
                .fillMaxSize()
                .padding(bottom = innerPadding.calculateBottomPadding())
                .statusBarsPadding(),
            contentAlignment = Alignment.TopCenter,
        ) {
            val stageKey = stage * 100 + if (stage == TOUR_STAGE_CARDS) safeStepIndex else 0
            AnimatedContent(
                targetState = stageKey,
                transitionSpec = { fadeIn() togetherWith fadeOut() },
                label = "whatsNewWizardStage",
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxSize(),
            ) { encoded ->
                val activeStage = encoded / 100
                val activeStepIdx = (encoded % 100).coerceIn(0, (steps.size - 1).coerceAtLeast(0))
                when (activeStage) {
                    TOUR_STAGE_INTRO -> IntroHeroStage(
                        mode = mode,
                        buildVersion = buildVersion,
                        steps = steps,
                        onOpenChangelog = onOpenChangelog,
                    )
                    TOUR_STAGE_CARDS -> {
                        val currentSpec = steps.getOrNull(activeStepIdx)
                        if (currentSpec != null) {
                            InteractiveStepStage(
                                stepSpec = currentSpec,
                                stepNumber = activeStepIdx + 1,
                                totalSteps = steps.size,
                                uiState = uiState,
                                controller = controller,
                            )
                        }
                    }
                    else -> ReadyWelcomeStage(
                        mode = mode,
                        buildVersion = buildVersion,
                        uiState = uiState,
                        onOpenChangelog = onOpenChangelog,
                    )
                }
            }
        }
    }
}

@Composable
private fun SetupWizardBottomBar(
    stage: Int,
    onSkip: () -> Unit,
    onContinueFromIntro: () -> Unit,
    onBack: () -> Unit,
    onNext: () -> Unit,
    onStart: () -> Unit,
) {
    val shapes = expressiveButtonShapes()
    Surface(
        color = MaterialTheme.colorScheme.surface,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .navigationBarsPadding(),
        ) {
            HorizontalDivider(
                thickness = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.45f),
            )
            Row(
                modifier = Modifier
                    .widthIn(max = 640.dp)
                    .fillMaxWidth()
                    .align(Alignment.CenterHorizontally)
                    .padding(horizontal = 24.dp, vertical = 16.dp),
                horizontalArrangement = Arrangement.SpaceBetween,
                verticalAlignment = Alignment.CenterVertically,
            ) {
                when (stage) {
                    TOUR_STAGE_INTRO -> {
                        TextButton(
                            onClick = onSkip,
                            shapes = shapes,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.eos_whats_new_action_skip),
                                style = MaterialTheme.typography.labelLargeEmphasized,
                            )
                        }
                        Button(
                            onClick = onContinueFromIntro,
                            shapes = shapes,
                            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
                            modifier = Modifier.heightIn(min = 52.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.eos_whats_new_action_continue),
                                style = MaterialTheme.typography.labelLargeEmphasized,
                            )
                        }
                    }
                    TOUR_STAGE_CARDS -> {
                        OutlinedButton(
                            onClick = onBack,
                            shapes = shapes,
                            contentPadding = PaddingValues(horizontal = 22.dp, vertical = 12.dp),
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.eos_whats_new_action_back),
                                style = MaterialTheme.typography.labelLargeEmphasized,
                            )
                        }
                        Button(
                            onClick = onNext,
                            shapes = shapes,
                            contentPadding = PaddingValues(horizontal = 28.dp, vertical = 14.dp),
                            modifier = Modifier.heightIn(min = 52.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.eos_whats_new_action_next),
                                style = MaterialTheme.typography.labelLargeEmphasized,
                            )
                        }
                    }
                    else -> {
                        TextButton(
                            onClick = onBack,
                            shapes = shapes,
                            modifier = Modifier.heightIn(min = 48.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.eos_whats_new_action_back),
                                style = MaterialTheme.typography.labelLargeEmphasized,
                            )
                        }
                        Button(
                            onClick = onStart,
                            shapes = shapes,
                            contentPadding = PaddingValues(horizontal = 32.dp, vertical = 14.dp),
                            modifier = Modifier.heightIn(min = 52.dp),
                        ) {
                            Text(
                                text = stringResource(R.string.eos_whats_new_action_start),
                                style = MaterialTheme.typography.labelLargeEmphasized,
                            )
                        }
                    }
                }
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Stage 1: Intro Hero Screen
// ---------------------------------------------------------------------------

@Composable
private fun IntroHeroStage(
    mode: String,
    buildVersion: String,
    steps: List<WhatsNewStepSpec>,
    onOpenChangelog: () -> Unit,
) {
    val updateTpl = stringResource(R.string.eos_whats_new_intro_headline_update)
    val cleanTpl = stringResource(R.string.eos_whats_new_intro_headline_clean)
    val headline = remember(mode, buildVersion, updateTpl, cleanTpl) {
        WhatsNewCatalog.formatIntroHeadline(
            mode = mode,
            buildVersion = buildVersion,
            updateTemplate = updateTpl,
            cleanTemplate = cleanTpl,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 20.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // ExpressiveOS Bloom 4-petal emblem + build version pill
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            BloomEmblemBadge(size = 56.dp)
            if (buildVersion.isNotBlank()) {
                BuildVersionPill(buildVersion = buildVersion, petal = Petal.Green)
            }
        }

        Text(
            text = headline,
            fontFamily = BloomRounded,
            fontWeight = FontWeight.Bold,
            fontSize = 30.sp,
            lineHeight = 1.16.em,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Text(
            text = stringResource(R.string.eos_whats_new_intro_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Overview list of new capabilities
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            steps.forEach { spec ->
                val (petal, icon, titleRes, summaryRes) = when (spec.id) {
                    WhatsNewFeatureId.IOS_GLASS -> OverviewMeta(
                        petal = Petal.Violet,
                        icon = Icons.Rounded.AutoAwesome,
                        titleRes = R.string.eos_whats_new_glass_title,
                        summaryRes = R.string.eos_whats_new_glass_overview,
                    )
                    WhatsNewFeatureId.QS_LOOK_STUDIO -> OverviewMeta(
                        petal = Petal.Blue,
                        icon = Icons.Rounded.Wifi,
                        titleRes = R.string.eos_whats_new_qs_title,
                        summaryRes = R.string.eos_whats_new_qs_overview,
                    )
                    WhatsNewFeatureId.PIE_CONTROLS -> OverviewMeta(
                        petal = Petal.Coral,
                        icon = Icons.Rounded.Tune,
                        titleRes = R.string.eos_whats_new_pie_title,
                        summaryRes = R.string.eos_whats_new_pie_overview,
                    )
                }
                OverviewFeatureRow(
                    petal = petal,
                    icon = icon,
                    title = stringResource(titleRes),
                    summary = stringResource(summaryRes),
                )
            }
        }

        OutlinedButton(
            onClick = onOpenChangelog,
            shapes = expressiveButtonShapes(),
            modifier = Modifier
                .fillMaxWidth()
                .heightIn(min = 48.dp),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_changelog),
                contentDescription = null,
                modifier = Modifier.size(20.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.eos_whats_new_view_changelog),
                style = MaterialTheme.typography.labelLargeEmphasized,
            )
        }
    }
}

private data class OverviewMeta(
    val petal: Petal,
    val icon: ImageVector,
    val titleRes: Int,
    val summaryRes: Int,
)

@Composable
private fun BloomEmblemBadge(size: androidx.compose.ui.unit.Dp) {
    val sweep = Petal.harmonizedSweep()
    Box(
        modifier = Modifier
            .size(size)
            .border(width = 2.dp, brush = sweep, shape = RoundedCornerShape(18.dp))
            .padding(2.dp)
            .clip(RoundedCornerShape(16.dp))
            .background(Petal.groundColor()),
        contentAlignment = Alignment.Center,
    ) {
        Icon(
            painter = painterResource(R.drawable.studio_bloom_mark),
            contentDescription = null,
            tint = Color.Unspecified,
            modifier = Modifier.size(size * 0.56f),
        )
    }
}

@Composable
private fun BuildVersionPill(buildVersion: String, petal: Petal) {
    Surface(
        shape = CircleShape,
        color = petal.tile,
        contentColor = petal.ink,
    ) {
        Text(
            text = buildVersion,
            style = MaterialTheme.typography.labelMediumEmphasized,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
        )
    }
}

@Composable
private fun OverviewFeatureRow(
    petal: Petal,
    icon: ImageVector,
    title: String,
    summary: String,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.settingsCardBackground,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            horizontalArrangement = Arrangement.spacedBy(14.dp),
            verticalAlignment = Alignment.Top,
        ) {
            PetalChip(petal = petal, size = 44.dp) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
            }
            Column(
                verticalArrangement = Arrangement.spacedBy(4.dp),
                modifier = Modifier.weight(1f),
            ) {
                Text(
                    text = title,
                    fontFamily = BloomRounded,
                    fontWeight = FontWeight.Bold,
                    fontSize = 16.sp,
                    color = petal.ink,
                )
                Text(
                    text = summary,
                    style = MaterialTheme.typography.bodyMedium,
                    color = MaterialTheme.colorScheme.onSurfaceVariant,
                )
            }
        }
    }
}

// ---------------------------------------------------------------------------
// Stage 2: Interactive Step-by-Step Setup Cards
// ---------------------------------------------------------------------------

@Composable
private fun InteractiveStepStage(
    stepSpec: WhatsNewStepSpec,
    stepNumber: Int,
    totalSteps: Int,
    uiState: WhatsNewStateController.Snapshot,
    controller: WhatsNewStateController,
) {
    val petal = when (stepSpec.id) {
        WhatsNewFeatureId.IOS_GLASS -> Petal.Violet
        WhatsNewFeatureId.QS_LOOK_STUDIO -> Petal.Blue
        WhatsNewFeatureId.PIE_CONTROLS -> Petal.Coral
    }
    val (icon, titleRes, descRes) = when (stepSpec.id) {
        WhatsNewFeatureId.IOS_GLASS -> Triple(
            Icons.Rounded.AutoAwesome,
            R.string.eos_whats_new_glass_title,
            R.string.eos_whats_new_glass_description,
        )
        WhatsNewFeatureId.QS_LOOK_STUDIO -> Triple(
            Icons.Rounded.Wifi,
            R.string.eos_whats_new_qs_title,
            R.string.eos_whats_new_qs_description,
        )
        WhatsNewFeatureId.PIE_CONTROLS -> Triple(
            Icons.Rounded.Tune,
            R.string.eos_whats_new_pie_title,
            R.string.eos_whats_new_pie_description,
        )
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 18.dp),
        verticalArrangement = Arrangement.spacedBy(16.dp),
    ) {
        // Segmented progress bar + step counter
        Column(verticalArrangement = Arrangement.spacedBy(10.dp)) {
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(6.dp),
            ) {
                for (i in 1..totalSteps) {
                    val active = i <= stepNumber
                    Box(
                        modifier = Modifier
                            .weight(1f)
                            .height(6.dp)
                            .clip(CircleShape)
                            .background(
                                if (active) petal.harmonizedMid
                                else MaterialTheme.colorScheme.surfaceContainerHighest
                            ),
                    )
                }
            }
            Row(
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(10.dp),
            ) {
                PetalChip(petal = petal, size = 36.dp) {
                    Icon(
                        imageVector = icon,
                        contentDescription = null,
                        modifier = Modifier.size(18.dp),
                    )
                }
                Surface(
                    shape = CircleShape,
                    color = petal.tile,
                    contentColor = petal.ink,
                ) {
                    Text(
                        text = stringResource(
                            R.string.eos_whats_new_step_counter,
                            stepNumber,
                            totalSteps,
                        ),
                        style = MaterialTheme.typography.labelMediumEmphasized,
                        modifier = Modifier.padding(horizontal = 12.dp, vertical = 5.dp),
                    )
                }
            }
        }

        Text(
            text = stringResource(titleRes),
            fontFamily = BloomRounded,
            fontWeight = FontWeight.Bold,
            fontSize = 26.sp,
            lineHeight = 1.18.em,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Text(
            text = stringResource(descRes),
            style = MaterialTheme.typography.bodyMedium,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        when (stepSpec.id) {
            WhatsNewFeatureId.IOS_GLASS -> GlassSetupCardContent(
                uiState = uiState,
                controller = controller,
            )
            WhatsNewFeatureId.QS_LOOK_STUDIO -> QsLookSetupCardContent(
                uiState = uiState,
                controller = controller,
            )
            WhatsNewFeatureId.PIE_CONTROLS -> PieControlsSetupCardContent(
                uiState = uiState,
                controller = controller,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Card 1: iOS 27 Glass (Live AndroidView + Segmented Material + Sliders)
// ---------------------------------------------------------------------------

@Composable
private fun GlassSetupCardContent(
    uiState: WhatsNewStateController.Snapshot,
    controller: WhatsNewStateController,
) {
    val view = LocalView.current
    var previewViewRef by remember { mutableStateOf<LiquidGlassPreviewView?>(null) }
    var isDraggingBlur by remember { mutableStateOf(false) }
    var isDraggingRim by remember { mutableStateOf(false) }
    var localBlur by remember { mutableFloatStateOf(uiState.glassBlurStrength.toFloat()) }
    var localRimLight by remember { mutableFloatStateOf(uiState.glassRimLight.toFloat()) }

    LaunchedEffect(uiState.glassBlurStrength, isDraggingBlur) {
        if (!isDraggingBlur) {
            localBlur = uiState.glassBlurStrength.toFloat()
        }
    }
    LaunchedEffect(uiState.glassRimLight, isDraggingRim) {
        if (!isDraggingRim) {
            localRimLight = uiState.glassRimLight.toFloat()
        }
    }

    val blurInt = localBlur.roundToInt().coerceIn(0, 100)
    val rimInt = localRimLight.roundToInt().coerceIn(0, 100)

    Surface(
        shape = RoundedCornerShape(28.dp),
        border = BorderStroke(1.dp, MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f)),
        modifier = Modifier
            .fillMaxWidth()
            .height(196.dp),
    ) {
        AndroidView(
            factory = { ctx ->
                LiquidGlassPreviewView(ctx).also { previewViewRef = it }
            },
            update = { preview ->
                previewViewRef = preview
                preview.applyPreviewOverrides(
                    overrideMaterial = uiState.glassMaterial,
                    overrideBlurStrength = blurInt,
                    overrideRimLight = rimInt,
                    overridePureBlackActive = uiState.pureBlackActive,
                )
            },
            modifier = Modifier.fillMaxSize(),
        )
    }

    // 3-way M3 Expressive connected segmented selector: Solid / Frosted / Liquid Glass
    val materialOptions = listOf(
        WhatsNewStateController.GLASS_SOLID to stringResource(R.string.liquid_glass_material_solid),
        WhatsNewStateController.GLASS_FROSTED to stringResource(
            R.string.eos_whats_new_glass_frosted_short
        ),
        WhatsNewStateController.GLASS_LIQUID to stringResource(
            R.string.liquid_glass_material_liquid
        ),
    )

    Row(
        modifier = Modifier.fillMaxWidth(),
        horizontalArrangement = Arrangement.spacedBy(ButtonGroupDefaults.ConnectedSpaceBetween),
    ) {
        materialOptions.forEachIndexed { index, (materialId, label) ->
            val shapes = when (index) {
                0 -> ButtonGroupDefaults.connectedLeadingButtonShapes()
                materialOptions.lastIndex -> ButtonGroupDefaults.connectedTrailingButtonShapes()
                else -> ButtonGroupDefaults.connectedMiddleButtonShapes()
            }
            val selected = uiState.glassMaterial == materialId
            ToggleButton(
                checked = selected,
                onCheckedChange = {
                    view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                    controller.selectGlassMaterial(materialId)
                },
                shapes = shapes,
                modifier = Modifier
                    .weight(1f)
                    .heightIn(min = 48.dp),
            ) {
                Text(
                    text = label,
                    style = MaterialTheme.typography.labelLargeEmphasized,
                    maxLines = 1,
                    overflow = TextOverflow.Ellipsis,
                )
            }
        }
    }

    // Inline Pure Black notice banner when Pure Black was active or auto-cleared
    AnimatedVisibility(visible = uiState.pureBlackActive || uiState.autoClearedPureBlack) {
        val noticeRes = if (uiState.autoClearedPureBlack) {
            R.string.eos_whats_new_glass_pure_black_cleared_notice
        } else {
            R.string.eos_whats_new_glass_pure_black_active_notice
        }
        Surface(
            shape = RoundedCornerShape(20.dp),
            color = Petal.Violet.tile,
            contentColor = Petal.Violet.ink,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Row(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(14.dp),
                horizontalArrangement = Arrangement.spacedBy(12.dp),
                verticalAlignment = Alignment.CenterVertically,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Info,
                    contentDescription = null,
                    modifier = Modifier.size(20.dp),
                )
                Text(
                    text = stringResource(noticeRes),
                    style = MaterialTheme.typography.bodySmall,
                    color = Petal.Violet.ink,
                    modifier = Modifier.weight(1f),
                )
            }
        }
    }

    // Live Frost depth + Specular rim sliders when Frosted or Liquid is selected
    AnimatedVisibility(visible = uiState.glassMaterial != WhatsNewStateController.GLASS_SOLID) {
        Surface(
            shape = RoundedCornerShape(24.dp),
            color = MaterialTheme.colorScheme.settingsCardBackground,
            modifier = Modifier.fillMaxWidth(),
        ) {
            Column(
                modifier = Modifier
                    .fillMaxWidth()
                    .padding(horizontal = 18.dp, vertical = 14.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                LabeledPercentageSlider(
                    label = stringResource(R.string.eos_whats_new_glass_frost_depth),
                    valueFloat = localBlur,
                    displayPercent = blurInt,
                    petal = Petal.Violet,
                    onValueChange = { nextFloat ->
                        val clamped = nextFloat.coerceIn(0f, 100f)
                        isDraggingBlur = true
                        localBlur = clamped
                        previewViewRef?.applyPreviewOverrides(
                            overrideMaterial = uiState.glassMaterial,
                            overrideBlurStrength = clamped.roundToInt(),
                            overrideRimLight = rimInt,
                            overridePureBlackActive = uiState.pureBlackActive,
                        )
                    },
                    onValueChangeFinished = {
                        val finalVal = localBlur.roundToInt().coerceIn(0, 100)
                        isDraggingBlur = false
                        controller.setGlassBlurStrength(finalVal)
                    },
                )
                LabeledPercentageSlider(
                    label = stringResource(R.string.eos_whats_new_glass_specular_rim),
                    valueFloat = localRimLight,
                    displayPercent = rimInt,
                    petal = Petal.Violet,
                    onValueChange = { nextFloat ->
                        val clamped = nextFloat.coerceIn(0f, 100f)
                        isDraggingRim = true
                        localRimLight = clamped
                        previewViewRef?.applyPreviewOverrides(
                            overrideMaterial = uiState.glassMaterial,
                            overrideBlurStrength = blurInt,
                            overrideRimLight = clamped.roundToInt(),
                            overridePureBlackActive = uiState.pureBlackActive,
                        )
                    },
                    onValueChangeFinished = {
                        val finalVal = localRimLight.roundToInt().coerceIn(0, 100)
                        isDraggingRim = false
                        controller.setGlassRimLight(finalVal)
                    },
                )
            }
        }
    }
}

@Composable
private fun LabeledPercentageSlider(
    label: String,
    valueFloat: Float,
    displayPercent: Int,
    petal: Petal,
    onValueChange: (Float) -> Unit,
    onValueChangeFinished: () -> Unit,
) {
    Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
        Row(
            modifier = Modifier.fillMaxWidth(),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = label,
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            Surface(
                shape = CircleShape,
                color = petal.tile,
                contentColor = petal.ink,
            ) {
                Text(
                    text = "$displayPercent%",
                    style = MaterialTheme.typography.labelMediumEmphasized,
                    modifier = Modifier.padding(horizontal = 10.dp, vertical = 3.dp),
                )
            }
        }
        Slider(
            value = valueFloat,
            onValueChange = onValueChange,
            onValueChangeFinished = onValueChangeFinished,
            valueRange = 0f..100f,
            modifier = Modifier.fillMaxWidth(),
        )
    }
}

// ---------------------------------------------------------------------------
// Card 2: Quick Settings Look Studio (Live Mini-QS Preview + 6 Presets + Volume)
// ---------------------------------------------------------------------------

private data class QsPresetOption(
    val id: Int,
    val labelRes: Int,
    val activeCornerPercent: Int,
    val inactiveCornerPercent: Int,
    val fillStyle: String,
    val iconShapeKey: String,
    val labelBelow: Boolean,
)

private val QS_PRESET_OPTIONS = listOf(
    QsPresetOption(
        id = 0,
        labelRes = R.string.eos_qs_preset_expressive,
        activeCornerPercent = 33,
        inactiveCornerPercent = 50,
        fillStyle = "solid_accent",
        iconShapeKey = "circle",
        labelBelow = false,
    ),
    QsPresetOption(
        id = 2,
        labelRes = R.string.eos_qs_preset_liquid_glass,
        activeCornerPercent = 36,
        inactiveCornerPercent = 36,
        fillStyle = "glass",
        iconShapeKey = "squircle",
        labelBelow = false,
    ),
    QsPresetOption(
        id = 3,
        labelRes = R.string.eos_qs_preset_bento,
        activeCornerPercent = 24,
        inactiveCornerPercent = 24,
        fillStyle = "tonal_container",
        iconShapeKey = "four_sided_cookie",
        labelBelow = false,
    ),
    QsPresetOption(
        id = 4,
        labelRes = R.string.eos_qs_preset_blueprint,
        activeCornerPercent = 22,
        inactiveCornerPercent = 22,
        fillStyle = "outline",
        iconShapeKey = "square",
        labelBelow = false,
    ),
    QsPresetOption(
        id = 5,
        labelRes = R.string.eos_qs_preset_soft_tonal,
        activeCornerPercent = 36,
        inactiveCornerPercent = 36,
        fillStyle = "tonal_container",
        iconShapeKey = "seven_sided_cookie",
        labelBelow = false,
    ),
    QsPresetOption(
        id = 1,
        labelRes = R.string.eos_qs_preset_classic,
        activeCornerPercent = 50,
        inactiveCornerPercent = 50,
        fillStyle = "solid_accent",
        iconShapeKey = "circle",
        labelBelow = true,
    ),
)

@Composable
private fun QsLookSetupCardContent(
    uiState: WhatsNewStateController.Snapshot,
    controller: WhatsNewStateController,
) {
    val view = LocalView.current
    val selectedOption = remember(uiState.qsPreset) {
        QS_PRESET_OPTIONS.firstOrNull { it.id == uiState.qsPreset } ?: QS_PRESET_OPTIONS.first()
    }

    MiniQsLivePreview(
        preset = selectedOption,
        showVolumeSlider = uiState.qsVolumeSliderEnabled,
    )

    // 1-tap preset FilterChip grid (2 rows x 3 columns — zero Lazy* / SubcomposeLayout)
    Column(
        verticalArrangement = Arrangement.spacedBy(8.dp),
        modifier = Modifier.fillMaxWidth(),
    ) {
        QS_PRESET_OPTIONS.chunked(3).forEach { rowPresets ->
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                rowPresets.forEach { option ->
                    val selected = option.id == uiState.qsPreset
                    FilterChip(
                        selected = selected,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            controller.selectQsPreset(option.id)
                        },
                        label = {
                            Text(
                                text = stringResource(option.labelRes),
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        leadingIcon = if (selected) {
                            {
                                Icon(
                                    imageVector = Icons.Rounded.Check,
                                    contentDescription = null,
                                    modifier = Modifier.size(16.dp),
                                )
                            }
                        } else {
                            null
                        },
                        shape = CircleShape,
                        modifier = Modifier
                            .weight(1f)
                            .heightIn(min = 42.dp),
                    )
                }
            }
        }
    }

    // Volume slider in Quick Settings switch card
    ToggleSwitchCard(
        title = stringResource(R.string.eos_whats_new_qs_volume_toggle),
        checked = uiState.qsVolumeSliderEnabled,
        onCheckedChange = { enabled ->
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            controller.setQsVolumeSliderEnabled(enabled)
        },
    )
}

@Composable
private fun MiniQsLivePreview(
    preset: QsPresetOption,
    showVolumeSlider: Boolean,
) {
    val isDark = isSystemInDarkTheme()
    val isGlass = preset.fillStyle == "glass"
    val containerModifier = if (isGlass) {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(
                Brush.linearGradient(
                    colors = listOf(
                        Color(0xFF1F2B6C),
                        Color(0xFF4C338B),
                        Color(0xFFB13E7C),
                    )
                )
            )
            .border(
                width = 1.dp,
                color = Color.White.copy(alpha = 0.32f),
                shape = RoundedCornerShape(28.dp),
            )
    } else {
        Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(28.dp))
            .background(
                if (isDark) MaterialTheme.colorScheme.surfaceContainerLow
                else MaterialTheme.colorScheme.surfaceContainer
            )
            .border(
                width = 1.dp,
                color = MaterialTheme.colorScheme.outlineVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(28.dp),
            )
    }

    Box(modifier = containerModifier.padding(16.dp)) {
        Column(
            verticalArrangement = Arrangement.spacedBy(12.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            if (preset.labelBelow) {
                // Classic circular 4-tile row
                Row(
                    modifier = Modifier.fillMaxWidth(),
                    horizontalArrangement = Arrangement.SpaceEvenly,
                    verticalAlignment = Alignment.Top,
                ) {
                    ClassicCircleTilePreview(
                        icon = Icons.Rounded.Wifi,
                        label = stringResource(R.string.eos_whats_new_qs_preview_wifi),
                        active = true,
                    )
                    ClassicCircleTilePreview(
                        icon = Icons.Rounded.Bluetooth,
                        label = stringResource(R.string.eos_whats_new_qs_preview_bt),
                        active = true,
                    )
                    ClassicCircleTilePreview(
                        icon = Icons.Rounded.FlashlightOn,
                        label = stringResource(R.string.eos_whats_new_qs_preview_torch),
                        active = false,
                    )
                    ClassicCircleTilePreview(
                        icon = Icons.Rounded.DoNotDisturbOn,
                        label = stringResource(R.string.eos_whats_new_qs_preview_dnd),
                        active = false,
                    )
                }
            } else {
                // Bento / Expressive / Liquid Glass / Blueprint / Soft Tonal grid:
                // Left: 2x2 Wi-Fi hero tile; Right: 2x1 Bluetooth + two 1x1 tiles
                Row(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(140.dp),
                    horizontalArrangement = Arrangement.spacedBy(10.dp),
                ) {
                    // 2x2 Wi-Fi tile
                    MiniQsTileSurface(
                        preset = preset,
                        active = true,
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                    ) { contentInk, badgeBg, badgeInk ->
                        Column(
                            modifier = Modifier
                                .fillMaxSize()
                                .padding(horizontal = 16.dp, vertical = 14.dp),
                            verticalArrangement = Arrangement.SpaceBetween,
                        ) {
                            QsShapeIconBadge(
                                shapeKey = preset.iconShapeKey,
                                backgroundColor = badgeBg,
                                contentColor = badgeInk,
                                icon = Icons.Rounded.Wifi,
                            )
                            Column(verticalArrangement = Arrangement.spacedBy(2.dp)) {
                                Text(
                                    text = stringResource(R.string.eos_whats_new_qs_preview_wifi),
                                    style = MaterialTheme.typography.titleSmallEmphasized,
                                    color = contentInk,
                                    maxLines = 1,
                                    overflow = TextOverflow.Ellipsis,
                                )
                                Text(
                                    text = stringResource(
                                        R.string.eos_whats_new_qs_preview_connected
                                    ),
                                    style = MaterialTheme.typography.labelSmall,
                                    color = contentInk.copy(alpha = 0.82f),
                                    maxLines = 1,
                                )
                            }
                        }
                    }

                    // Right column: 2x1 Bluetooth + two 1x1 inactive tiles
                    Column(
                        modifier = Modifier
                            .weight(1f)
                            .fillMaxHeight(),
                        verticalArrangement = Arrangement.spacedBy(10.dp),
                    ) {
                        MiniQsTileSurface(
                            preset = preset,
                            active = true,
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                        ) { contentInk, badgeBg, badgeInk ->
                            Row(
                                modifier = Modifier
                                    .fillMaxSize()
                                    .padding(horizontal = 12.dp),
                                verticalAlignment = Alignment.CenterVertically,
                                horizontalArrangement = Arrangement.spacedBy(10.dp),
                            ) {
                                QsShapeIconBadge(
                                    shapeKey = preset.iconShapeKey,
                                    backgroundColor = badgeBg,
                                    contentColor = badgeInk,
                                    icon = Icons.Rounded.Bluetooth,
                                    size = 34.dp,
                                )
                                Column(modifier = Modifier.weight(1f)) {
                                    Text(
                                        text = stringResource(R.string.eos_whats_new_qs_preview_bt),
                                        style = MaterialTheme.typography.labelLargeEmphasized,
                                        color = contentInk,
                                        maxLines = 1,
                                        overflow = TextOverflow.Ellipsis,
                                    )
                                    Text(
                                        text = stringResource(
                                            R.string.eos_whats_new_qs_preview_connected
                                        ),
                                        style = MaterialTheme.typography.labelSmall,
                                        color = contentInk.copy(alpha = 0.80f),
                                        maxLines = 1,
                                    )
                                }
                            }
                        }

                        Row(
                            modifier = Modifier
                                .fillMaxWidth()
                                .weight(1f),
                            horizontalArrangement = Arrangement.spacedBy(10.dp),
                        ) {
                            MiniQsTileSurface(
                                preset = preset,
                                active = false,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            ) { _, badgeBg, badgeInk ->
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    QsShapeIconBadge(
                                        shapeKey = preset.iconShapeKey,
                                        backgroundColor = badgeBg,
                                        contentColor = badgeInk,
                                        icon = Icons.Rounded.FlashlightOn,
                                        size = 34.dp,
                                    )
                                }
                            }
                            MiniQsTileSurface(
                                preset = preset,
                                active = false,
                                modifier = Modifier
                                    .weight(1f)
                                    .fillMaxHeight(),
                            ) { _, badgeBg, badgeInk ->
                                Box(
                                    modifier = Modifier.fillMaxSize(),
                                    contentAlignment = Alignment.Center,
                                ) {
                                    QsShapeIconBadge(
                                        shapeKey = preset.iconShapeKey,
                                        backgroundColor = badgeBg,
                                        contentColor = badgeInk,
                                        icon = Icons.Rounded.DoNotDisturbOn,
                                        size = 34.dp,
                                    )
                                }
                            }
                        }
                    }
                }
            }

            // Optional horizontal volume slider bar
            AnimatedVisibility(visible = showVolumeSlider) {
                val trackBg = if (isGlass) {
                    Color.White.copy(alpha = 0.18f)
                } else {
                    MaterialTheme.colorScheme.surfaceContainerHighest
                }
                val fillBg = if (isGlass) {
                    Color.White.copy(alpha = 0.88f)
                } else {
                    MaterialTheme.colorScheme.primary
                }
                val iconInk = if (isGlass) {
                    Color(0xFF1A1F36)
                } else {
                    MaterialTheme.colorScheme.onPrimary
                }
                Box(
                    modifier = Modifier
                        .fillMaxWidth()
                        .height(40.dp)
                        .clip(CircleShape)
                        .background(trackBg)
                        .then(
                            if (isGlass) {
                                Modifier.border(
                                    1.dp,
                                    Color.White.copy(alpha = 0.45f),
                                    CircleShape,
                                )
                            } else {
                                Modifier
                            }
                        ),
                ) {
                    Row(
                        modifier = Modifier
                            .fillMaxWidth(0.68f)
                            .fillMaxHeight()
                            .clip(CircleShape)
                            .background(fillBg)
                            .padding(horizontal = 14.dp),
                        verticalAlignment = Alignment.CenterVertically,
                    ) {
                        Icon(
                            imageVector = Icons.AutoMirrored.Rounded.VolumeUp,
                            contentDescription = null,
                            tint = iconInk,
                            modifier = Modifier.size(18.dp),
                        )
                    }
                }
            }
        }
    }
}

@Composable
private fun ClassicCircleTilePreview(
    icon: ImageVector,
    label: String,
    active: Boolean,
) {
    val scheme = MaterialTheme.colorScheme
    val circleBg = if (active) scheme.primary else scheme.surfaceContainerHighest
    val iconInk = if (active) scheme.onPrimary else scheme.onSurfaceVariant
    Column(
        horizontalAlignment = Alignment.CenterHorizontally,
        verticalArrangement = Arrangement.spacedBy(6.dp),
        modifier = Modifier.width(68.dp),
    ) {
        Surface(
            shape = CircleShape,
            color = circleBg,
            contentColor = iconInk,
            modifier = Modifier.size(54.dp),
        ) {
            Box(contentAlignment = Alignment.Center) {
                Icon(
                    imageVector = icon,
                    contentDescription = null,
                    modifier = Modifier.size(22.dp),
                )
            }
        }
        Text(
            text = label,
            style = MaterialTheme.typography.labelSmall,
            color = scheme.onSurface,
            maxLines = 1,
            overflow = TextOverflow.Ellipsis,
            textAlign = TextAlign.Center,
        )
    }
}

@Composable
private fun MiniQsTileSurface(
    preset: QsPresetOption,
    active: Boolean,
    modifier: Modifier = Modifier,
    content: @Composable (contentInk: Color, badgeBg: Color, badgeInk: Color) -> Unit,
) {
    val scheme = MaterialTheme.colorScheme
    val basePreviewTileHeight = 65.dp
    val cornerPct = (if (active) preset.activeCornerPercent else preset.inactiveCornerPercent)
        .coerceIn(0, 50)
    val cornerDp = (basePreviewTileHeight * (cornerPct / 100f))
        .coerceIn(0.dp, basePreviewTileHeight / 2f)
    val shape = RoundedCornerShape(cornerDp)

    val (tileBg, borderStroke, contentInk, badgeBg, badgeInk) = when (preset.fillStyle) {
        "glass" -> {
            if (active) {
                TileVisuals(
                    tileBg = Color.White.copy(alpha = 0.24f),
                    border = BorderStroke(1.25.dp, Color.White.copy(alpha = 0.62f)),
                    contentInk = Color.White,
                    badgeBg = Color.White.copy(alpha = 0.28f),
                    badgeInk = Color.White,
                )
            } else {
                TileVisuals(
                    tileBg = Color.White.copy(alpha = 0.11f),
                    border = BorderStroke(1.dp, Color.White.copy(alpha = 0.30f)),
                    contentInk = Color.White.copy(alpha = 0.85f),
                    badgeBg = Color.White.copy(alpha = 0.14f),
                    badgeInk = Color.White.copy(alpha = 0.90f),
                )
            }
        }
        "tonal_container" -> {
            if (active) {
                TileVisuals(
                    tileBg = scheme.primaryContainer,
                    border = null,
                    contentInk = scheme.onPrimaryContainer,
                    badgeBg = scheme.primary,
                    badgeInk = scheme.onPrimary,
                )
            } else {
                TileVisuals(
                    tileBg = scheme.surfaceContainerHighest,
                    border = null,
                    contentInk = scheme.onSurfaceVariant,
                    badgeBg = scheme.surfaceContainerHigh,
                    badgeInk = scheme.onSurfaceVariant,
                )
            }
        }
        "outline" -> {
            if (active) {
                TileVisuals(
                    tileBg = scheme.primary.copy(alpha = 0.10f),
                    border = BorderStroke(1.5.dp, scheme.primary),
                    contentInk = scheme.primary,
                    badgeBg = scheme.primary,
                    badgeInk = scheme.onPrimary,
                )
            } else {
                TileVisuals(
                    tileBg = Color.Transparent,
                    border = BorderStroke(1.25.dp, scheme.outlineVariant),
                    contentInk = scheme.onSurfaceVariant,
                    badgeBg = scheme.surfaceContainerHighest,
                    badgeInk = scheme.onSurfaceVariant,
                )
            }
        }
        else -> {
            if (active) {
                TileVisuals(
                    tileBg = scheme.primary,
                    border = null,
                    contentInk = scheme.onPrimary,
                    badgeBg = scheme.onPrimary.copy(alpha = 0.18f),
                    badgeInk = scheme.onPrimary,
                )
            } else {
                TileVisuals(
                    tileBg = scheme.surfaceContainerHighest,
                    border = null,
                    contentInk = scheme.onSurfaceVariant,
                    badgeBg = Color.Transparent,
                    badgeInk = scheme.onSurfaceVariant,
                )
            }
        }
    }

    Surface(
        shape = shape,
        color = tileBg,
        border = borderStroke,
        modifier = modifier,
    ) {
        content(contentInk, badgeBg, badgeInk)
    }
}

private data class TileVisuals(
    val tileBg: Color,
    val border: BorderStroke?,
    val contentInk: Color,
    val badgeBg: Color,
    val badgeInk: Color,
)

@Composable
private fun QsShapeIconBadge(
    shapeKey: String,
    backgroundColor: Color,
    contentColor: Color,
    icon: ImageVector,
    size: androidx.compose.ui.unit.Dp = 38.dp,
) {
    val rawPath = remember(shapeKey) { QSTileIconShapes.pathForKey(shapeKey) }
    val parsedPath = remember(rawPath) {
        runCatching { PathParser().parsePathString(rawPath).toPath() }.getOrNull()
    }
    Box(
        modifier = Modifier.size(size),
        contentAlignment = Alignment.Center,
    ) {
        if (backgroundColor.alpha > 0.01f) {
            Canvas(modifier = Modifier.fillMaxSize()) {
                val base = parsedPath
                if (base != null) {
                    val scaled = Path().apply {
                        addPath(base)
                        transform(
                            Matrix().apply {
                                scale(
                                    x = this@Canvas.size.width / 100f,
                                    y = this@Canvas.size.height / 100f,
                                )
                            }
                        )
                    }
                    drawPath(path = scaled, color = backgroundColor)
                } else {
                    drawCircle(color = backgroundColor)
                }
            }
        }
        Icon(
            imageVector = icon,
            contentDescription = null,
            tint = contentColor,
            modifier = Modifier.size(size * 0.52f),
        )
    }
}

// ---------------------------------------------------------------------------
// Card 3: Radial Pie Controls (Interactive Semicircle Canvas + Switch + Chips)
// ---------------------------------------------------------------------------

@Composable
private fun PieControlsSetupCardContent(
    uiState: WhatsNewStateController.Snapshot,
    controller: WhatsNewStateController,
) {
    val view = LocalView.current
    val sliceLabels = listOf(
        stringResource(R.string.pie_action_back),
        stringResource(R.string.pie_action_home),
        stringResource(R.string.pie_action_recents),
        stringResource(R.string.pie_action_notifications),
        stringResource(R.string.pie_action_flashlight),
    )

    InteractivePiePreviewCanvas(
        pieStyle = uiState.pieStyle,
        pieEdges = uiState.pieEdges,
        sliceLabels = sliceLabels,
    )

    ToggleSwitchCard(
        title = stringResource(R.string.eos_whats_new_pie_enable_toggle),
        checked = uiState.pieEnabled,
        onCheckedChange = { enabled ->
            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
            controller.setPieEnabled(enabled)
        },
    )

    // Visual style chips: Classic / Frosted Glass / Neon
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.settingsCardBackground,
        modifier = Modifier.fillMaxWidth(),
    ) {
        Column(
            modifier = Modifier
                .fillMaxWidth()
                .padding(16.dp),
            verticalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Text(
                text = stringResource(R.string.pie_style_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val styleOptions = listOf(
                WhatsNewStateController.PIE_STYLE_CLASSIC to
                    stringResource(R.string.pie_style_classic),
                WhatsNewStateController.PIE_STYLE_FROSTED_GLASS to
                    stringResource(R.string.pie_style_frosted_glass),
                WhatsNewStateController.PIE_STYLE_NEON to
                    stringResource(R.string.pie_style_neon),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                styleOptions.forEach { (styleId, label) ->
                    val selected = uiState.pieStyle == styleId
                    FilterChip(
                        selected = selected,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            controller.selectPieStyle(styleId)
                        },
                        label = {
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        shape = CircleShape,
                        modifier = Modifier.weight(1f),
                    )
                }
            }

            Text(
                text = stringResource(R.string.pie_edges_title),
                style = MaterialTheme.typography.titleSmall,
                color = MaterialTheme.colorScheme.onSurface,
            )
            val edgeOptions = listOf(
                WhatsNewStateController.PIE_EDGES_LEFT to
                    stringResource(R.string.eos_whats_new_pie_edges_left_short),
                WhatsNewStateController.PIE_EDGES_RIGHT to
                    stringResource(R.string.eos_whats_new_pie_edges_right_short),
                WhatsNewStateController.PIE_EDGES_BOTH to
                    stringResource(R.string.eos_whats_new_pie_edges_both_short),
            )
            Row(
                modifier = Modifier.fillMaxWidth(),
                horizontalArrangement = Arrangement.spacedBy(8.dp),
            ) {
                edgeOptions.forEach { (edgesId, label) ->
                    val selected = uiState.pieEdges == edgesId
                    FilterChip(
                        selected = selected,
                        onClick = {
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                            controller.selectPieEdges(edgesId)
                        },
                        label = {
                            Text(
                                text = label,
                                maxLines = 1,
                                overflow = TextOverflow.Ellipsis,
                            )
                        },
                        shape = CircleShape,
                        modifier = Modifier.weight(1f),
                    )
                }
            }
        }
    }
}

@Composable
private fun InteractivePiePreviewCanvas(
    pieStyle: Int,
    pieEdges: Int,
    sliceLabels: List<String>,
) {
    val view = LocalView.current
    val density = LocalDensity.current
    val scheme = MaterialTheme.colorScheme
    var selectedSlice by remember { mutableIntStateOf(1) }
    val pathCache = remember { PiePreviewPathCache() }

    val sidePivotInsetPx = with(density) { 24.dp.toPx() }
    val bottomPivotInsetPx = with(density) { 18.dp.toPx() }
    val targetFilletPx = with(density) { 9.dp.toPx() }

    val isFrosted = pieStyle == WhatsNewStateController.PIE_STYLE_FROSTED_GLASS
    val isNeon = pieStyle == WhatsNewStateController.PIE_STYLE_NEON
    val pieTitle = stringResource(R.string.eos_whats_new_pie_title)
    val touchHint = stringResource(R.string.eos_whats_new_pie_touch_hint)
    val activeLabel = sliceLabels.getOrElse(selectedSlice) { "" }

    val backdropBrush = when {
        isFrosted -> Brush.linearGradient(
            listOf(Color(0xFF23297A), Color(0xFF6B3A9E), Color(0xFFD44E88))
        )
        isNeon -> Brush.linearGradient(
            listOf(Color(0xFF090B14), Color(0xFF11162B), Color(0xFF0A0D18))
        )
        else -> Brush.linearGradient(
            listOf(scheme.surfaceContainerLow, scheme.surfaceContainer)
        )
    }

    val sliceFillInactive = when {
        isFrosted -> Color.White.copy(alpha = 0.18f)
        isNeon -> Color(0xFF141E38).copy(alpha = 0.85f)
        else -> scheme.secondaryContainer
    }
    val sliceFillActive = when {
        isFrosted -> Color.White.copy(alpha = 0.42f)
        isNeon -> Color(0xFF00E5FF).copy(alpha = 0.30f)
        else -> scheme.primary
    }
    val sliceStrokeColor = when {
        isFrosted -> Color.White.copy(alpha = 0.58f)
        isNeon -> Color(0xFF00E5FF)
        else -> scheme.surface
    }
    val dotActiveColor = when {
        isFrosted -> Color.White
        isNeon -> Color(0xFFFF6E9C)
        else -> scheme.onPrimary
    }
    val dotInactiveColor = when {
        isFrosted -> Color.White.copy(alpha = 0.80f)
        isNeon -> Color(0xFF7CEEFF)
        else -> scheme.onSecondaryContainer
    }
    val edgeIndicatorColor = when {
        isFrosted -> Color.White.copy(alpha = 0.72f)
        isNeon -> Color(0xFF00E5FF)
        else -> Petal.Coral.harmonizedMid
    }

    Box(
        modifier = Modifier
            .fillMaxWidth()
            .height(210.dp)
            .semantics {
                contentDescription = "$pieTitle. $touchHint"
                stateDescription = activeLabel
            }
            .clip(RoundedCornerShape(28.dp))
            .background(backdropBrush)
            .border(
                width = 1.dp,
                color = if (isFrosted || isNeon) Color.White.copy(alpha = 0.24f)
                else scheme.outlineVariant.copy(alpha = 0.5f),
                shape = RoundedCornerShape(28.dp),
            ),
    ) {
        val sliceCount = sliceLabels.size.coerceAtLeast(1)
        val startAngleDeg = when (pieEdges) {
            WhatsNewStateController.PIE_EDGES_LEFT -> -82f
            WhatsNewStateController.PIE_EDGES_RIGHT -> 98f
            else -> 188f
        }
        val totalSweepDeg = 164f

        fun resolveSliceAt(touchOffset: Offset, canvasW: Float, canvasH: Float): Int? {
            val center = resolvePiePreviewPivot(
                pieEdges = pieEdges,
                canvasW = canvasW,
                canvasH = canvasH,
                sidePivotInsetPx = sidePivotInsetPx,
                bottomPivotInsetPx = bottomPivotInsetPx,
            )
            val dx = touchOffset.x - center.x
            val dy = touchOffset.y - center.y
            val dist = hypot(dx, dy)
            val outerR = min(canvasW * 0.42f, canvasH * 0.70f)
            val innerR = outerR * 0.40f
            if (dist < innerR || dist > outerR) return null
            var deg = (atan2(dy, dx) * 180f / PI.toFloat())
            while (deg < startAngleDeg - 18f) deg += 360f
            while (deg > startAngleDeg + 342f) deg -= 360f
            val rel = deg - startAngleDeg
            if (rel < -15f || rel > totalSweepDeg + 15f) return null
            return ((rel / totalSweepDeg) * sliceCount).toInt().coerceIn(0, sliceCount - 1)
        }

        Canvas(
            modifier = Modifier
                .fillMaxSize()
                .pointerInput(pieEdges, sliceCount, sidePivotInsetPx, bottomPivotInsetPx) {
                    detectTapGestures { offset ->
                        val hit = resolveSliceAt(
                            offset,
                            size.width.toFloat(),
                            size.height.toFloat(),
                        )
                        if (hit != null && hit != selectedSlice) {
                            selectedSlice = hit
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    }
                }
                .pointerInput(pieEdges, sliceCount, sidePivotInsetPx, bottomPivotInsetPx) {
                    detectDragGestures { change, _ ->
                        change.consume()
                        val hit = resolveSliceAt(
                            change.position,
                            size.width.toFloat(),
                            size.height.toFloat(),
                        )
                        if (hit != null && hit != selectedSlice) {
                            selectedSlice = hit
                            view.performHapticFeedback(HapticFeedbackConstants.CLOCK_TICK)
                        }
                    }
                },
        ) {
            val w = size.width
            val h = size.height

            val showLeftBar = pieEdges == WhatsNewStateController.PIE_EDGES_LEFT ||
                pieEdges == WhatsNewStateController.PIE_EDGES_BOTH
            val showRightBar = pieEdges == WhatsNewStateController.PIE_EDGES_RIGHT ||
                pieEdges == WhatsNewStateController.PIE_EDGES_BOTH
            val barWidth = 5.dp.toPx()
            val barTop = h * 0.24f
            val barBottom = h * 0.84f
            if (showLeftBar) {
                drawLine(
                    color = edgeIndicatorColor,
                    start = Offset(barWidth, barTop),
                    end = Offset(barWidth, barBottom),
                    strokeWidth = barWidth,
                    cap = StrokeCap.Round,
                )
            }
            if (showRightBar) {
                drawLine(
                    color = edgeIndicatorColor,
                    start = Offset(w - barWidth, barTop),
                    end = Offset(w - barWidth, barBottom),
                    strokeWidth = barWidth,
                    cap = StrokeCap.Round,
                )
            }

            pathCache.ensureBuilt(
                width = w,
                height = h,
                pieEdges = pieEdges,
                sliceCount = sliceCount,
                startAngleDeg = startAngleDeg,
                totalSweepDeg = totalSweepDeg,
                sidePivotInsetPx = sidePivotInsetPx,
                bottomPivotInsetPx = bottomPivotInsetPx,
                targetFilletPx = targetFilletPx,
            )

            val strokeWidthPx = if (isNeon) 2.dp.toPx() else 1.25.dp.toPx()
            val activeDotRadius = 5.5.dp.toPx()
            val inactiveDotRadius = 4.dp.toPx()

            for (i in 0 until sliceCount) {
                val isSelected = i == selectedSlice
                val slicePath = if (isSelected) {
                    pathCache.selectedPaths[i]
                } else {
                    pathCache.unselectedPaths[i]
                }
                val iconPos = if (isSelected) {
                    pathCache.selectedIconCenters[i]
                } else {
                    pathCache.unselectedIconCenters[i]
                }

                drawPath(
                    path = slicePath,
                    color = if (isSelected) sliceFillActive else sliceFillInactive,
                    style = Fill,
                )
                drawPath(
                    path = slicePath,
                    color = if (isNeon && isSelected) Color(0xFFFF6E9C) else sliceStrokeColor,
                    style = Stroke(
                        width = strokeWidthPx,
                        join = StrokeJoin.Round,
                    ),
                )
                drawCircle(
                    color = if (isSelected) dotActiveColor else dotInactiveColor,
                    radius = if (isSelected) activeDotRadius else inactiveDotRadius,
                    center = iconPos,
                )
            }

            drawCircle(
                color = sliceFillActive.copy(alpha = 0.35f),
                radius = pathCache.innerR * 0.62f,
                center = pathCache.center,
            )
        }

        // Top floating status pill showing active slice label + hint
        Surface(
            shape = CircleShape,
            color = if (isFrosted || isNeon) {
                Color(0xCC111626)
            } else {
                scheme.surfaceContainerHighest.copy(alpha = 0.94f)
            },
            contentColor = if (isFrosted || isNeon) Color.White else scheme.onSurface,
            modifier = Modifier
                .align(Alignment.TopCenter)
                .padding(top = 12.dp),
        ) {
            Text(
                text = "$activeLabel · $touchHint",
                style = MaterialTheme.typography.labelMediumEmphasized,
                modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp),
            )
        }
    }
}

private fun resolvePiePreviewPivot(
    pieEdges: Int,
    canvasW: Float,
    canvasH: Float,
    sidePivotInsetPx: Float,
    bottomPivotInsetPx: Float,
): Offset = when (pieEdges) {
    WhatsNewStateController.PIE_EDGES_LEFT -> Offset(sidePivotInsetPx, canvasH * 0.54f)
    WhatsNewStateController.PIE_EDGES_RIGHT -> Offset(canvasW - sidePivotInsetPx, canvasH * 0.54f)
    else -> Offset(canvasW * 0.5f, canvasH - bottomPivotInsetPx)
}

/**
 * Pre-allocated filleted slice path cache for [InteractivePiePreviewCanvas] so steady-state draws
 * and slice-selection drags perform zero per-frame [Path] or [Rect] allocations.
 */
private class PiePreviewPathCache {
    private var cachedWidth: Float = -1f
    private var cachedHeight: Float = -1f
    private var cachedPieEdges: Int = -1
    private var cachedSliceCount: Int = -1
    private var cachedSideInsetPx: Float = -1f
    private var cachedBottomInsetPx: Float = -1f
    private var cachedTargetFilletPx: Float = -1f

    var center: Offset = Offset.Zero
        private set
    var innerR: Float = 0f
        private set
    var outerR: Float = 0f
        private set

    val unselectedPaths = ArrayList<Path>()
    val selectedPaths = ArrayList<Path>()
    val unselectedIconCenters = ArrayList<Offset>()
    val selectedIconCenters = ArrayList<Offset>()

    fun ensureBuilt(
        width: Float,
        height: Float,
        pieEdges: Int,
        sliceCount: Int,
        startAngleDeg: Float,
        totalSweepDeg: Float,
        sidePivotInsetPx: Float,
        bottomPivotInsetPx: Float,
        targetFilletPx: Float,
    ) {
        if (
            width == cachedWidth &&
            height == cachedHeight &&
            pieEdges == cachedPieEdges &&
            sliceCount == cachedSliceCount &&
            sidePivotInsetPx == cachedSideInsetPx &&
            bottomPivotInsetPx == cachedBottomInsetPx &&
            targetFilletPx == cachedTargetFilletPx
        ) {
            return
        }
        cachedWidth = width
        cachedHeight = height
        cachedPieEdges = pieEdges
        cachedSliceCount = sliceCount
        cachedSideInsetPx = sidePivotInsetPx
        cachedBottomInsetPx = bottomPivotInsetPx
        cachedTargetFilletPx = targetFilletPx

        center = resolvePiePreviewPivot(
            pieEdges = pieEdges,
            canvasW = width,
            canvasH = height,
            sidePivotInsetPx = sidePivotInsetPx,
            bottomPivotInsetPx = bottomPivotInsetPx,
        )
        outerR = min(width * 0.42f, height * 0.70f)
        innerR = outerR * 0.40f

        while (unselectedPaths.size < sliceCount) {
            unselectedPaths.add(Path())
            selectedPaths.add(Path())
        }
        unselectedIconCenters.clear()
        selectedIconCenters.clear()

        val gapDeg = 3.2f
        val stepDeg = totalSweepDeg / sliceCount
        for (i in 0 until sliceCount) {
            val segStart = startAngleDeg + i * stepDeg + gapDeg * 0.5f
            val segSweep = (stepDeg - gapDeg).coerceAtLeast(4f)
            val selOuter = outerR * 1.07f

            populateFilletedAnnularSectorPath(
                out = unselectedPaths[i],
                center = center,
                innerRadius = innerR,
                outerRadius = outerR,
                startAngleDeg = segStart,
                sweepAngleDeg = segSweep,
                cornerRadiusPx = min(targetFilletPx, 0.36f * (outerR - innerR)),
            )
            populateFilletedAnnularSectorPath(
                out = selectedPaths[i],
                center = center,
                innerRadius = innerR,
                outerRadius = selOuter,
                startAngleDeg = segStart,
                sweepAngleDeg = segSweep,
                cornerRadiusPx = min(targetFilletPx, 0.36f * (selOuter - innerR)),
            )

            val midRad = ((segStart + segSweep * 0.5f) * PI / 180.0)
            val cosMid = cos(midRad).toFloat()
            val sinMid = sin(midRad).toFloat()
            val unselMidR = (innerR + outerR) * 0.5f
            val selMidR = (innerR + selOuter) * 0.5f
            unselectedIconCenters.add(
                Offset(center.x + cosMid * unselMidR, center.y + sinMid * unselMidR)
            )
            selectedIconCenters.add(
                Offset(center.x + cosMid * selMidR, center.y + sinMid * selMidR)
            )
        }
    }
}

/**
 * Populates [out] with a 4-corner C¹-tangent circular-filleted annular sector using
 * [WhatsNewCatalog.computeAnnularFilletParams], matching SystemUI's `ExpressivePieView`.
 */
private fun populateFilletedAnnularSectorPath(
    out: Path,
    center: Offset,
    innerRadius: Float,
    outerRadius: Float,
    startAngleDeg: Float,
    sweepAngleDeg: Float,
    cornerRadiusPx: Float,
) {
    out.reset()
    val radialDepth = outerRadius - innerRadius
    if (radialDepth <= 1e-3f || outerRadius <= 1e-3f || sweepAngleDeg <= 1e-3f) {
        return
    }
    val cx = center.x
    val cy = center.y
    val endDeg = startAngleDeg + sweepAngleDeg
    val startRad = Math.toRadians(startAngleDeg.toDouble())
    val endRad = Math.toRadians(endDeg.toDouble())

    val params = WhatsNewCatalog.computeAnnularFilletParams(
        innerR = innerRadius,
        outerR = outerRadius,
        sweepDeg = sweepAngleDeg,
        targetCornerPx = cornerRadiusPx,
    )
    val safeInnerR = params.safeInnerR

    if (!params.useFillet) {
        out.moveTo(
            cx + (safeInnerR * cos(startRad)).toFloat(),
            cy + (safeInnerR * sin(startRad)).toFloat(),
        )
        out.lineTo(
            cx + (outerRadius * cos(startRad)).toFloat(),
            cy + (outerRadius * sin(startRad)).toFloat(),
        )
        out.arcTo(
            rect = Rect(cx - outerRadius, cy - outerRadius, cx + outerRadius, cy + outerRadius),
            startAngleDegrees = startAngleDeg,
            sweepAngleDegrees = sweepAngleDeg,
            forceMoveTo = false,
        )
        out.lineTo(
            cx + (safeInnerR * cos(endRad)).toFloat(),
            cy + (safeInnerR * sin(endRad)).toFloat(),
        )
        if (safeInnerR > 1e-3f) {
            out.arcTo(
                rect = Rect(cx - safeInnerR, cy - safeInnerR, cx + safeInnerR, cy + safeInnerR),
                startAngleDegrees = endDeg,
                sweepAngleDegrees = -sweepAngleDeg,
                forceMoveTo = false,
            )
        }
        out.close()
        return
    }

    val rOut = params.rOut
    val dOut = params.dOut
    val alphaOutRad = params.alphaOutRad
    val alphaOutDeg = params.alphaOutDeg
    val tOut = params.tOut
    val rIn = params.rIn
    val dIn = params.dIn
    val alphaInRad = params.alphaInRad
    val alphaInDeg = params.alphaInDeg
    val tIn = params.tIn

    out.moveTo(
        cx + (tOut * cos(startRad)).toFloat(),
        cy + (tOut * sin(startRad)).toFloat(),
    )

    if (rOut > 1e-4f) {
        val cOsAngle = startRad + alphaOutRad
        val cOsX = cx + (dOut * cos(cOsAngle)).toFloat()
        val cOsY = cy + (dOut * sin(cOsAngle)).toFloat()
        out.arcTo(
            rect = Rect(cOsX - rOut, cOsY - rOut, cOsX + rOut, cOsY + rOut),
            startAngleDegrees = startAngleDeg - 90f,
            sweepAngleDegrees = 90f + alphaOutDeg,
            forceMoveTo = false,
        )
    }

    val outerSweep = (sweepAngleDeg - 2f * alphaOutDeg).coerceAtLeast(0f)
    if (outerSweep > 1e-4f) {
        out.arcTo(
            rect = Rect(cx - outerRadius, cy - outerRadius, cx + outerRadius, cy + outerRadius),
            startAngleDegrees = startAngleDeg + alphaOutDeg,
            sweepAngleDegrees = outerSweep,
            forceMoveTo = false,
        )
    }

    if (rOut > 1e-4f) {
        val cOeAngle = endRad - alphaOutRad
        val cOeX = cx + (dOut * cos(cOeAngle)).toFloat()
        val cOeY = cy + (dOut * sin(cOeAngle)).toFloat()
        out.arcTo(
            rect = Rect(cOeX - rOut, cOeY - rOut, cOeX + rOut, cOeY + rOut),
            startAngleDegrees = endDeg - alphaOutDeg,
            sweepAngleDegrees = 90f + alphaOutDeg,
            forceMoveTo = false,
        )
    }

    out.lineTo(
        cx + (tIn * cos(endRad)).toFloat(),
        cy + (tIn * sin(endRad)).toFloat(),
    )

    if (rIn > 1e-4f) {
        val cIeAngle = endRad - alphaInRad
        val cIeX = cx + (dIn * cos(cIeAngle)).toFloat()
        val cIeY = cy + (dIn * sin(cIeAngle)).toFloat()
        out.arcTo(
            rect = Rect(cIeX - rIn, cIeY - rIn, cIeX + rIn, cIeY + rIn),
            startAngleDegrees = endDeg + 90f,
            sweepAngleDegrees = 90f - alphaInDeg,
            forceMoveTo = false,
        )
    }

    val innerSweep = (sweepAngleDeg - 2f * alphaInDeg).coerceAtLeast(0f)
    if (innerSweep > 1e-4f) {
        out.arcTo(
            rect = Rect(cx - safeInnerR, cy - safeInnerR, cx + safeInnerR, cy + safeInnerR),
            startAngleDegrees = endDeg - alphaInDeg,
            sweepAngleDegrees = -innerSweep,
            forceMoveTo = false,
        )
    }

    if (rIn > 1e-4f) {
        val cIsAngle = startRad + alphaInRad
        val cIsX = cx + (dIn * cos(cIsAngle)).toFloat()
        val cIsY = cy + (dIn * sin(cIsAngle)).toFloat()
        out.arcTo(
            rect = Rect(cIsX - rIn, cIsY - rIn, cIsX + rIn, cIsY + rIn),
            startAngleDegrees = startAngleDeg + alphaInDeg - 180f,
            sweepAngleDegrees = 90f - alphaInDeg,
            forceMoveTo = false,
        )
    }

    out.close()
}

@Composable
private fun ToggleSwitchCard(
    title: String,
    checked: Boolean,
    onCheckedChange: (Boolean) -> Unit,
) {
    Surface(
        shape = RoundedCornerShape(24.dp),
        color = MaterialTheme.colorScheme.settingsCardBackground,
        modifier = Modifier
            .fillMaxWidth()
            .clip(RoundedCornerShape(24.dp))
            .toggleable(
                value = checked,
                role = Role.Switch,
                onValueChange = onCheckedChange,
            ),
    ) {
        Row(
            modifier = Modifier
                .fillMaxWidth()
                .padding(horizontal = 18.dp, vertical = 14.dp),
            horizontalArrangement = Arrangement.SpaceBetween,
            verticalAlignment = Alignment.CenterVertically,
        ) {
            Text(
                text = title,
                style = MaterialTheme.typography.titleMedium,
                color = MaterialTheme.colorScheme.onSurface,
                modifier = Modifier
                    .weight(1f)
                    .padding(end = 12.dp),
            )
            Switch(
                checked = checked,
                onCheckedChange = null,
            )
        }
    }
}

// ---------------------------------------------------------------------------
// Stage 3: Final Welcome / Ready Screen
// ---------------------------------------------------------------------------

@Composable
private fun ReadyWelcomeStage(
    mode: String,
    buildVersion: String,
    uiState: WhatsNewStateController.Snapshot,
    onOpenChangelog: () -> Unit,
) {
    val isCleanInstall = mode == WhatsNewCatalog.MODE_CLEAN_INSTALL
    val headline = if (isCleanInstall) {
        stringResource(R.string.eos_whats_new_ready_headline_clean)
    } else {
        stringResource(R.string.eos_whats_new_ready_headline_update)
    }

    val glassSummary = when (uiState.glassMaterial) {
        WhatsNewStateController.GLASS_FROSTED -> stringResource(
            R.string.eos_whats_new_summary_glass_active,
            stringResource(R.string.liquid_glass_material_frosted),
            uiState.glassBlurStrength,
            uiState.glassRimLight,
        )
        WhatsNewStateController.GLASS_LIQUID -> stringResource(
            R.string.eos_whats_new_summary_glass_active,
            stringResource(R.string.liquid_glass_material_liquid),
            uiState.glassBlurStrength,
            uiState.glassRimLight,
        )
        else -> stringResource(R.string.liquid_glass_material_solid)
    }

    val presetLabelRes = QS_PRESET_OPTIONS.firstOrNull { it.id == uiState.qsPreset }?.labelRes
        ?: R.string.eos_qs_preset_expressive
    val volumeText = if (uiState.qsVolumeSliderEnabled) {
        stringResource(R.string.eos_whats_new_summary_qs_vol_on)
    } else {
        stringResource(R.string.eos_whats_new_summary_qs_vol_off)
    }
    val qsSummary = stringResource(
        R.string.eos_whats_new_summary_qs,
        stringResource(presetLabelRes),
        volumeText,
    )

    val pieStyleLabel = when (uiState.pieStyle) {
        WhatsNewStateController.PIE_STYLE_FROSTED_GLASS ->
            stringResource(R.string.pie_style_frosted_glass)
        WhatsNewStateController.PIE_STYLE_NEON ->
            stringResource(R.string.pie_style_neon)
        else -> stringResource(R.string.pie_style_classic)
    }
    val pieEdgesLabel = when (uiState.pieEdges) {
        WhatsNewStateController.PIE_EDGES_LEFT ->
            stringResource(R.string.pie_edges_left)
        WhatsNewStateController.PIE_EDGES_RIGHT ->
            stringResource(R.string.pie_edges_right)
        else -> stringResource(R.string.pie_edges_both)
    }
    val pieSummary = if (uiState.pieEnabled) {
        stringResource(R.string.eos_whats_new_summary_pie_on, pieStyleLabel, pieEdgesLabel)
    } else {
        stringResource(R.string.eos_whats_new_summary_pie_off)
    }

    Column(
        modifier = Modifier
            .fillMaxSize()
            .verticalScroll(rememberScrollState())
            .padding(horizontal = 24.dp, vertical = 22.dp),
        verticalArrangement = Arrangement.spacedBy(18.dp),
    ) {
        // Celebratory Bloom checkmark emblem + build badge
        Row(
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(12.dp),
        ) {
            Box(
                modifier = Modifier
                    .size(64.dp)
                    .border(
                        width = 2.5.dp,
                        brush = Petal.harmonizedSweep(),
                        shape = RoundedCornerShape(22.dp),
                    )
                    .padding(3.dp)
                    .clip(RoundedCornerShape(19.dp))
                    .background(Petal.Green.tile),
                contentAlignment = Alignment.Center,
            ) {
                Icon(
                    imageVector = Icons.Rounded.Check,
                    contentDescription = null,
                    tint = Petal.Green.ink,
                    modifier = Modifier.size(32.dp),
                )
            }
            if (buildVersion.isNotBlank()) {
                BuildVersionPill(buildVersion = buildVersion, petal = Petal.Green)
            }
        }

        if (!isCleanInstall) {
            Text(
                text = stringResource(R.string.eos_whats_new_ready_eyebrow),
                style = MaterialTheme.typography.labelLargeEmphasized,
                color = Petal.Green.ink,
            )
        }

        Text(
            text = headline,
            fontFamily = BloomRounded,
            fontWeight = FontWeight.Bold,
            fontSize = 30.sp,
            lineHeight = 1.16.em,
            color = MaterialTheme.colorScheme.onSurface,
        )

        Text(
            text = stringResource(R.string.eos_whats_new_ready_subtitle),
            style = MaterialTheme.typography.bodyLarge,
            color = MaterialTheme.colorScheme.onSurfaceVariant,
        )

        // Summary cards of user's active choices
        Column(
            verticalArrangement = Arrangement.spacedBy(10.dp),
            modifier = Modifier.fillMaxWidth(),
        ) {
            OverviewFeatureRow(
                petal = Petal.Violet,
                icon = Icons.Rounded.AutoAwesome,
                title = stringResource(R.string.eos_whats_new_glass_title),
                summary = glassSummary,
            )
            OverviewFeatureRow(
                petal = Petal.Blue,
                icon = Icons.Rounded.Wifi,
                title = stringResource(R.string.eos_whats_new_qs_title),
                summary = qsSummary,
            )
            OverviewFeatureRow(
                petal = Petal.Coral,
                icon = Icons.Rounded.Tune,
                title = stringResource(R.string.eos_whats_new_pie_title),
                summary = pieSummary,
            )
        }

        TextButton(
            onClick = onOpenChangelog,
            shapes = expressiveButtonShapes(),
            modifier = Modifier.align(Alignment.Start),
        ) {
            Icon(
                painter = painterResource(R.drawable.ic_changelog),
                contentDescription = null,
                modifier = Modifier.size(18.dp),
            )
            Spacer(modifier = Modifier.width(8.dp))
            Text(
                text = stringResource(R.string.eos_whats_new_view_changelog),
                style = MaterialTheme.typography.labelLargeEmphasized,
            )
        }
    }
}
