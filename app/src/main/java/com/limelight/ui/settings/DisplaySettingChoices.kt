package com.limelight.ui.settings

import android.app.Activity
import android.content.pm.PackageManager
import android.os.Build
import android.util.DisplayMetrics
import android.view.Display
import com.limelight.R
import com.limelight.clientText
import com.limelight.binding.video.MediaCodecHelper
import com.limelight.preferences.GlPreferences
import com.limelight.preferences.PreferenceConfiguration
import kotlin.math.roundToInt

/** Device and display rules shared by the streaming overlay and the global settings page. */
@Suppress("DEPRECATION")
internal class DisplaySettingChoices(private val activity: Activity) {
    private val display get() = activity.windowManager.defaultDisplay
    private val modes get() = display.supportedModes.toList()
    private val resolutionLimit by lazy { resolutionLimit() }
    private val nativeResolutions by lazy { nativeResolutions() }

    fun supportsHdr10(): Boolean = Build.VERSION.SDK_INT >= Build.VERSION_CODES.N &&
        display.hdrCapabilities?.supportedHdrTypes?.contains(Display.HdrCapabilities.HDR_TYPE_HDR10) == true

    fun resolutions(base: List<SettingChoice>, current: String): List<SettingChoice> {
        val maxDimensions = mapOf(
            PreferenceConfiguration.RES_4K to 3840,
            PreferenceConfiguration.RES_1440P to 2560,
            PreferenceConfiguration.RES_1080P to 1920,
        )
        val supported = base.filter { (maxDimensions[it.value] ?: 0) <= resolutionLimit || resolutionLimit == 0 }
        return (supported + nativeResolutions).distinctBy { it.value }
            .withCurrent(current) { base.firstOrNull { it.value == current } ?: SettingChoice(current, current) }
    }

    fun frameRates(base: List<SettingChoice>, unlocked: Boolean): List<SettingChoice> {
        val currentDisplay = display
        val maxRefreshRate = maxOf(
            currentDisplay.refreshRate,
            currentDisplay.supportedModes.maxOfOrNull { it.refreshRate } ?: 0f,
        )
        val choices = base.filter { unlocked || when (it.value) {
            "120" -> maxRefreshRate >= 118
            "90" -> maxRefreshRate >= 88
            else -> true
        } }.toMutableList()
        val native = maxRefreshRate.roundToInt()
        if (native > 0 && choices.none { it.value == native.toString() }) {
            val name = activity.clientText(R.array.resolution_prefix_native)
            val unit = activity.clientText(R.array.fps_suffix_fps)
            choices += SettingChoice(native.toString(), "$name ($native $unit)", native = true)
        }
        return choices
    }

    private fun List<SettingChoice>.withCurrent(current: String, choice: () -> SettingChoice): List<SettingChoice> =
        if (current.isEmpty() || any { it.value == current }) this else this + choice()

    private fun resolutionLimit(): Int {
        var limit = modes.maxOfOrNull { mode ->
            val width = maxOf(mode.physicalWidth, mode.physicalHeight)
            val height = minOf(mode.physicalWidth, mode.physicalHeight)
            when {
                width >= 3840 || height >= 2160 -> 3840
                width >= 2560 || height >= 1440 -> 2560
                width >= 1920 || height >= 1080 -> 1920
                else -> 0
            }
        } ?: 0
        MediaCodecHelper.initialize(activity, GlPreferences.readPreferences(activity).glRenderer)
        for (mime in listOf("video/avc", "video/hevc")) {
            val decoder = MediaCodecHelper.findProbableSafeDecoder(mime, -1) ?: continue
            val widths = decoder.getCapabilitiesForType(mime).videoCapabilities?.supportedWidths ?: continue
            if (!widths.contains(1280)) continue
            limit = maxOf(limit, when {
                widths.contains(3840) -> 3840
                widths.contains(1920) -> 1920
                else -> 1280
            })
        }
        return limit
    }

    private fun nativeResolutions(): List<SettingChoice> = buildList {
        var hasInsets = false
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            val cutout = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) display.cutout
                else activity.window.decorView.rootWindowInsets?.displayCutout
            if (cutout != null) {
                val widthInsets = cutout.safeInsetLeft + cutout.safeInsetRight
                val heightInsets = cutout.safeInsetTop + cutout.safeInsetBottom
                hasInsets = widthInsets != 0 || heightInsets != 0
                if (hasInsets) {
                    val metrics = DisplayMetrics()
                    display.getRealMetrics(metrics)
                    val width = metrics.widthPixels - widthInsets
                    val height = metrics.heightPixels - heightInsets
                    addAll(nativeChoices(maxOf(width, height), minOf(width, height), fullscreen = false))
                }
            }
        }
        val isTelevision = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_TELEVISION)
        for (mode in modes) {
            val width = maxOf(mode.physicalWidth, mode.physicalHeight)
            val height = minOf(mode.physicalWidth, mode.physicalHeight)
            if (!isTelevision || width > 3840 || height > 2160) {
                addAll(nativeChoices(width, height, fullscreen = hasInsets))
            }
        }
    }

    private fun nativeChoices(width: Int, height: Int, fullscreen: Boolean): List<SettingChoice> {
        if (width <= 0 || height <= 0) return emptyList()
        val prefix = activity.clientText(if (fullscreen) R.array.resolution_prefix_native_fullscreen else R.array.resolution_prefix_native)
        fun choice(w: Int, h: Int, label: String): SettingChoice {
            val value = "${w}x$h"
            return SettingChoice(value, "$label ($value)", native = true)
        }
        if (!PreferenceConfiguration.isSquarishScreen(width, height)) return listOf(choice(width, height, prefix))
        val portrait = activity.clientText(R.array.resolution_prefix_native_portrait)
        val landscape = activity.clientText(R.array.resolution_prefix_native_landscape)
        return listOf(choice(height, width, "$prefix $portrait"), choice(width, height, "$prefix $landscape"))
    }
}
