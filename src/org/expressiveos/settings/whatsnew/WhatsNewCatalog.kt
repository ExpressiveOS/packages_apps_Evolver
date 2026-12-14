/*
 * SPDX-FileCopyrightText: ExpressiveOS
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.whatsnew

import java.util.Locale

/**
 * Versioned catalog of post-update and clean-install ExpressiveOS onboarding capabilities.
 * Kept aligned with SystemUI's `WhatsNewTourContract.LATEST_CATALOG_REV`.
 */
object WhatsNewCatalog {

    const val LATEST_CATALOG_REV: Int = 1

    const val SETTINGS_PACKAGE: String = "com.android.settings"
    const val TOUR_ACTIVITY_CLASS: String =
        "org.expressiveos.settings.whatsnew.WhatsNewTourActivity"

    const val EXTRA_TOUR_MODE: String =
        "org.expressiveos.settings.whatsnew.EXTRA_TOUR_MODE"
    const val EXTRA_FROM_REV: String =
        "org.expressiveos.settings.whatsnew.EXTRA_FROM_REV"
    const val EXTRA_BUILD_VERSION: String =
        "org.expressiveos.settings.whatsnew.EXTRA_BUILD_VERSION"

    const val MODE_UPDATE: String = "update"
    const val MODE_CLEAN_INSTALL: String = "clean_install"
    const val MODE_REPLAY: String = "replay"

    const val PROP_EOS_BUILD_VERSION: String = "ro.expressiveos.build.version"

    enum class WhatsNewFeatureId {
        IOS_GLASS,
        QS_LOOK_STUDIO,
        PIE_CONTROLS,
    }

    data class WhatsNewStepSpec(
        val id: WhatsNewFeatureId,
        val introducedInRev: Int,
        val includeInCleanInstall: Boolean,
    )

    val ALL_STEPS: List<WhatsNewStepSpec> = listOf(
        WhatsNewStepSpec(
            id = WhatsNewFeatureId.IOS_GLASS,
            introducedInRev = 1,
            includeInCleanInstall = true,
        ),
        WhatsNewStepSpec(
            id = WhatsNewFeatureId.QS_LOOK_STUDIO,
            introducedInRev = 1,
            includeInCleanInstall = true,
        ),
        WhatsNewStepSpec(
            id = WhatsNewFeatureId.PIE_CONTROLS,
            introducedInRev = 1,
            includeInCleanInstall = true,
        ),
    )

    @JvmOverloads
    fun stepsForTour(
        mode: String,
        fromRev: Int,
        catalogSteps: List<WhatsNewStepSpec> = ALL_STEPS,
        latestRev: Int = LATEST_CATALOG_REV,
    ): List<WhatsNewStepSpec> {
        return when (mode) {
            MODE_CLEAN_INSTALL, MODE_REPLAY -> {
                catalogSteps.filter { it.includeInCleanInstall }
                    .ifEmpty { catalogSteps }
            }
            else -> {
                val safeFromRev = fromRev.coerceAtLeast(0)
                val delta = catalogSteps.filter { it.introducedInRev > safeFromRev }
                if (delta.isNotEmpty()) {
                    delta
                } else {
                    catalogSteps.filter { it.introducedInRev == latestRev }
                        .ifEmpty { catalogSteps }
                }
            }
        }
    }

    fun formatIntroHeadline(
        mode: String,
        buildVersion: String,
        updateTemplate: String,
        cleanTemplate: String,
    ): String {
        val template = if (mode == MODE_CLEAN_INSTALL) cleanTemplate else updateTemplate
        val trimmedBuild = buildVersion.trim()
        val cleanBuild = if (
            mode == MODE_CLEAN_INSTALL &&
            template.contains("ExpressiveOS", ignoreCase = true)
        ) {
            trimmedBuild.replaceFirst(LEADING_EOS_PREFIX_REGEX, "").trim()
        } else {
            trimmedBuild
        }
        val formatted = when {
            template.contains("%1\$s") || template.contains("%s") ->
                runCatching { String.format(Locale.getDefault(), template, cleanBuild) }
                    .getOrElse { template.replace("%1\$s", cleanBuild).replace("%s", cleanBuild) }
            template.contains("{build number}") ->
                template.replace("{build number}", cleanBuild)
            cleanBuild.isNotEmpty() ->
                "$template $cleanBuild"
            else ->
                template
        }
        return formatted.replace(MULTI_SPACE_REGEX, " ").trim()
    }

    /**
     * Preserves active wizard stage & step when a singleTop `onNewIntent` arrives with the same
     * non-replay mode (e.g., SystemUI process restart mid-tour), while resetting to `INTRO` / `0`
     * for explicit Studio `replay` launches or mode changes.
     */
    fun shouldResetNavigationOnNewIntent(
        currentTourMode: String,
        incomingTourMode: String,
    ): Boolean {
        if (incomingTourMode == MODE_REPLAY) return true
        return incomingTourMode != currentTourMode
    }

    private val LEADING_EOS_PREFIX_REGEX = Regex("^(?i)expressiveos(?:[-_\\s]+|$)")
    private val MULTI_SPACE_REGEX = Regex(" {2,}")
}
