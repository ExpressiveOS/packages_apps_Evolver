/*
 * Copyright (C) 2024-2025 Lunaris AOSP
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

package org.expressiveos.settings.fragments.themes

import android.os.Bundle
import android.view.LayoutInflater
import android.view.View
import android.view.ViewGroup
import android.view.WindowManager
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.toArgb
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.ViewCompositionStrategy
import androidx.fragment.app.DialogFragment
import androidx.fragment.app.setFragmentResult
import com.android.settings.R
import org.expressiveos.settings.fragments.miscellaneous.ExpressiveTheme
import org.expressiveos.settings.utils.WallpaperColorPickerDialog

class WallpaperColorPickerDialogFragment : DialogFragment() {

    private var onColorSelected: ((Color) -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        super.onCreate(savedInstanceState)
        setStyle(STYLE_NO_FRAME, R.style.Transparent)
    }

    override fun onStart() {
        super.onStart()
        dialog?.window?.apply {
            setBackgroundDrawableResource(android.R.color.transparent)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        }
    }

    override fun onCreateView(
        inflater: LayoutInflater,
        container: ViewGroup?,
        savedInstanceState: Bundle?
    ): View {
        return ComposeView(requireContext()).apply {
            setViewCompositionStrategy(ViewCompositionStrategy.DisposeOnViewTreeLifecycleDestroyed)
            
            setContent {
                ExpressiveTheme {
                    WallpaperColorPickerDialog(
                        onDismiss = { dismissAllowingStateLoss() },
                        onColorSelected = { color ->
                            setFragmentResult(
                                REQUEST_KEY,
                                Bundle().apply { putInt(RESULT_COLOR_ARGB, color.toArgb()) }
                            )
                            onColorSelected?.invoke(color)
                            dismissAllowingStateLoss()
                        }
                    )
                }
            }
        }
    }

    fun setOnColorSelectedListener(listener: (Color) -> Unit) {
        onColorSelected = listener
    }

    companion object {
        const val TAG = "WallpaperColorPickerDialogFragment"
        const val REQUEST_KEY = "wallpaper_color_picker_result"
        const val RESULT_COLOR_ARGB = "color_argb"

        fun newInstance(): WallpaperColorPickerDialogFragment {
            return WallpaperColorPickerDialogFragment()
        }
    }
}
