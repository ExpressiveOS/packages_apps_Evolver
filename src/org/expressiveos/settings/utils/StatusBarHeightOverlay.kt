/*
 * SPDX-FileCopyrightText: 2026 Matt Evangelisti
 * SPDX-License-Identifier: Apache-2.0
 */

package org.expressiveos.settings.utils

import android.content.Context
import android.content.om.FabricatedOverlay
import android.content.om.OverlayIdentifier
import android.content.om.OverlayManager
import android.content.om.OverlayManagerTransaction
import android.os.ServiceManager
import android.os.UserHandle
import android.provider.Settings
import android.util.Log
import android.util.TypedValue

import com.android.internal.statusbar.IStatusBarService
import com.android.settings.R

import org.expressiveos.settings.preferences.showChoiceDialog

/**
 * The status bar height chosen in Expressive Studio, as a percentage of the normal height: a
 * fabricated overlay on the framework's config_statusBarHeightPercent. Below 100% the bar can be
 * thinner than the camera cutout and the framework lowers the cutout's safe inset to match. At
 * 100% the overlay is removed, so nothing of it stays behind.
 */
object StatusBarHeightOverlay {
    private const val TAG = "StatusBarHeightOverlay"

    /** Settings.System key written by the Studio slider. */
    const val KEY_PERCENT = "status_bar_height_percent"
    const val DEFAULT_PERCENT = 100

    const val PROMPT_NONE = 0
    const val PROMPT_SYSTEMUI_RESTART = 1
    const val PROMPT_REBOOT = 2

    /** The prompt a height change is waiting to show; survives the activity being recreated. */
    @Volatile
    private var pendingPrompt = PROMPT_NONE

    fun setPendingPrompt(prompt: Int) {
        pendingPrompt = prompt
    }

    /** Returns the pending prompt and clears it, so it is shown only once. */
    @Synchronized
    fun takePendingPrompt(): Int = pendingPrompt.also { pendingPrompt = PROMPT_NONE }

    private const val NAME_PREFIX = "expressiveos_status_bar_height_u"
    private const val TARGET = "android"

    /** The percentage saved for the user this Settings process runs for. */
    fun savedPercent(context: Context): Int =
        Settings.System.getIntForUser(context.contentResolver, KEY_PERCENT, DEFAULT_PERCENT,
            UserHandle.myUserId())

    /** Applies [percent] for this user, or removes the overlay at 100%. */
    fun apply(context: Context, percent: Int): Boolean {
        if (percent == DEFAULT_PERCENT) return remove(context)
        return try {
            val overlay = FabricatedOverlay.Builder(context.packageName, name(), TARGET).build()
            overlay.setResourceValue("$TARGET:integer/config_statusBarHeightPercent",
                TypedValue.TYPE_INT_DEC, percent.coerceIn(1, 200), null)
            // Registering the same name again replaces the previous value
            overlayManager(context).commit(
                OverlayManagerTransaction.Builder()
                    .registerFabricatedOverlay(overlay)
                    .setEnabled(overlay.identifier, true, UserHandle.myUserId())
                    .build()
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to apply the status bar height", e)
            false
        }
    }

    /** Takes this user's overlay away. False when the overlay manager failed. */
    fun remove(context: Context): Boolean {
        return try {
            overlayManager(context).commit(
                OverlayManagerTransaction.Builder()
                    .unregisterFabricatedOverlay(OverlayIdentifier(context.packageName, name()))
                    .build()
            )
            true
        } catch (e: Exception) {
            Log.w(TAG, "Failed to remove the status bar height", e)
            false
        }
    }

    /** Asks for the reboot a height below 100% needs, or a change back from one. */
    fun showRebootDialog(context: Context) {
        context.showChoiceDialog(
            title = context.getString(R.string.reboot_required_title),
            message = context.getString(R.string.status_bar_height_reboot_message),
            confirmText = context.getString(R.string.action_reboot_now),
            laterText = context.getString(R.string.action_later),
            onConfirm = { reboot() },
            onLater = {},
        )
    }

    private fun reboot() {
        runCatching {
            IStatusBarService.Stub.asInterface(ServiceManager.getService("statusbar"))
                .reboot(false, "status_bar_height")
        }.onFailure { Log.e(TAG, "Failed to reboot", it) }
    }

    private fun name() = NAME_PREFIX + UserHandle.myUserId()

    private fun overlayManager(context: Context): OverlayManager =
        checkNotNull(context.getSystemService(OverlayManager::class.java)) { "No OverlayManager" }
}
