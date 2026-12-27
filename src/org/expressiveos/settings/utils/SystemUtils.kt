/*
 * SPDX-FileCopyrightText: Evolution X
 * Copyright (C) 2025 crDroid Android Project
 * Copyright (C) 2023-2024 the risingOS Android Project
 * SPDX-FileCopyrightText: 2026 The ExpressiveOS Project
 *
 * SPDX-License-Identifier: Apache-2.0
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
package org.expressiveos.settings.utils

import android.app.Activity
import android.content.Context
import android.content.ContextWrapper
import android.os.Handler
import android.os.Looper
import android.util.Log
import android.widget.Toast

import com.android.internal.util.expressiveos.Utils
import com.android.settings.R

import org.expressiveos.settings.preferences.showChoiceDialog

object SystemUtils {

    private const val TAG = "SystemUtils"
    private val mainHandler = Handler(Looper.getMainLooper())

    @JvmStatic
    fun showSystemUiRestartDialog(context: Context?) {
        if (context == null) {
            Log.w(TAG, "Cannot show SystemUI restart dialog with a null Context")
            return
        }
        val appContext = context.applicationContext ?: context
        val liveActivity = findLiveActivity(context)
        if (liveActivity == null) {
            Log.w(TAG, "Cannot show SystemUI restart dialog without a live Activity context")
            showToastOnMain(appContext, R.string.systemui_restart_required_toast)
            return
        }

        val shown = liveActivity.showChoiceDialog(
            title = liveActivity.getString(R.string.systemui_restart_title),
            message = liveActivity.getString(R.string.systemui_restart_message),
            confirmText = liveActivity.getString(R.string.action_yes),
            laterText = liveActivity.getString(R.string.systemui_restart_not_now),
            onConfirm = { restartSystemUI(appContext) },
            onLater = {},
        )
        if (shown == null) {
            Log.w(TAG, "Unable to attach SystemUI restart dialog to activity window")
            showToastOnMain(appContext, R.string.systemui_restart_required_toast)
        }
    }

    @JvmStatic
    fun restartSystemUI(context: Context?) {
        if (context == null) {
            Log.w(TAG, "Cannot restart SystemUI with a null Context")
            return
        }
        val appContext = context.applicationContext ?: context
        showToastOnMain(appContext, R.string.systemui_restart_process)
        mainHandler.postDelayed({
            Utils.restartSystemUI()
        }, 2000) // 2-second delay
    }

    private fun findLiveActivity(context: Context): Activity? {
        var current: Context? = context
        while (current is ContextWrapper) {
            if (current is Activity) {
                return if (!current.isFinishing && !current.isDestroyed) current else null
            }
            current = current.baseContext
        }
        return null
    }

    private fun showToastOnMain(appContext: Context, messageResId: Int) {
        val show = {
            Toast.makeText(appContext, messageResId, Toast.LENGTH_LONG).show()
        }
        if (Looper.myLooper() == Looper.getMainLooper()) {
            show()
        } else {
            mainHandler.post(show)
        }
    }
}
