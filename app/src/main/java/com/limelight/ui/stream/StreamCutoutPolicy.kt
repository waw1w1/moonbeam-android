package com.limelight.ui.stream

import android.app.Activity
import android.os.Build
import android.view.View
import android.view.WindowManager.LayoutParams
import androidx.core.graphics.Insets
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.limelight.preferences.PreferenceConfiguration

internal class StreamCutoutPolicy(private val activity: Activity, private val content: View) {
    private var fillCutout = false
    private var cutoutInsets = Insets.NONE

    init {
        // New Android versions force edge-to-edge in non-floating activities.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            ViewCompat.setOnApplyWindowInsetsListener(content) { _, insets ->
                cutoutInsets = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
                updateCutoutPadding()
                insets
            }
        }
    }

    @Suppress("DEPRECATION")
    fun apply(stretch: Boolean, width: Int, height: Int) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        fillCutout = stretch || (PreferenceConfiguration.isNativeResolution(width, height) &&
            activity.windowManager.defaultDisplay.supportedModes.any { mode ->
                (width == mode.physicalWidth && height == mode.physicalHeight) ||
                    (height == mode.physicalWidth && width == mode.physicalHeight)
            })
        val mode = when {
            !fillCutout -> LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER
            Build.VERSION.SDK_INT >= Build.VERSION_CODES.R -> LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
            else -> LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        val window = activity.window
        val attrs = window.attributes
        if (attrs.layoutInDisplayCutoutMode != mode) {
            attrs.layoutInDisplayCutoutMode = mode
            window.attributes = attrs
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
            ViewCompat.getRootWindowInsets(content)?.let { insets ->
                cutoutInsets = insets.getInsets(WindowInsetsCompat.Type.displayCutout())
            }
            updateCutoutPadding()
            ViewCompat.requestApplyInsets(content)
        }
    }

    private fun updateCutoutPadding() {
        val padding = if (fillCutout) Insets.NONE else cutoutInsets
        if (content.paddingLeft != padding.left || content.paddingTop != padding.top ||
            content.paddingRight != padding.right || content.paddingBottom != padding.bottom
        ) {
            content.setPadding(padding.left, padding.top, padding.right, padding.bottom)
        }
    }
}
