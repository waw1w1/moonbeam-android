package com.limelight.ui.settings

import android.app.Instrumentation
import android.content.Context
import android.content.Intent
import android.content.SharedPreferences
import android.content.pm.PackageManager
import android.graphics.Insets
import android.graphics.Rect
import android.os.Build
import android.os.SystemClock
import android.os.Vibrator
import android.preference.PreferenceManager
import android.view.DisplayCutout
import android.view.MotionEvent
import android.view.WindowInsets
import android.view.WindowManager.LayoutParams
import android.widget.FrameLayout
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.limelight.Game
import com.limelight.binding.input.virtual_controller.DigitalButton
import com.limelight.binding.input.virtual_controller.VirtualController
import com.limelight.binding.input.virtual_controller.VirtualControllerElement
import com.limelight.nvstream.SuperScreenConfig
import com.limelight.nvstream.input.ControllerPacket
import com.limelight.preferences.PreferenceConfiguration
import com.limelight.preferences.StreamSettings
import com.limelight.preferences.SuperScreenSettings
import com.limelight.ui.stream.StreamCutoutPolicy
import com.limelight.ui.stream.StreamOverlayHost
import java.util.UUID
import kotlin.math.ceil
import kotlin.math.roundToInt

@Suppress("DEPRECATION")
object IslandSettingsTest {
    private const val Fps = "list_fps"
    private const val UnlockFps = "checkbox_unlock_fps"
    private const val MouseButtons = "checkbox_mouse_nav_buttons"
    private const val FlipButtons = "checkbox_flip_face_buttons"
    private const val MouseMode = "checkbox_mouse_emulation"
    private const val ScrollStick = "analog_scrolling"
    private const val ShowVirtualController = "checkbox_show_onscreen_controls"
    private const val OnlyL3R3 = "checkbox_only_show_L3R3"
    private const val VirtualRumble = "checkbox_vibrate_osc"
    private const val FallbackRumble = "checkbox_vibrate_fallback"
    private const val RumbleStrength = "seekbar_vibrate_fallback_strength"

    private val reconnectSettings = mapOf(
        "list_audio_config" to "51",
        "frame_pacing" to "cap-fps",
        "checkbox_enable_sops" to "true",
        "checkbox_host_audio" to "true",
        "checkbox_mute_host_audio_on_exit" to "true",
    )

    @JvmStatic
    fun run(instrumentation: Instrumentation) {
        val context = instrumentation.targetContext
        val prefs = PreferenceManager.getDefaultSharedPreferences(context)
        val touchedKeys = reconnectSettings.keys + listOf(
            Fps, UnlockFps, MouseButtons, FlipButtons, MouseMode, ScrollStick,
            ShowVirtualController, OnlyL3R3, VirtualRumble, FallbackRumble, RumbleStrength,
        )
        val original = prefs.all.filterKeys { it in touchedKeys }
        val hostId = "island-test-${UUID.randomUUID()}"
        val activity = instrumentation.startActivitySync(
            Intent(context, StreamSettings::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK)
                .putExtra(Game.EXTRA_PC_UUID, hostId),
        ) as StreamSettings
        try {
            var failure: Throwable? = null
            instrumentation.runOnMainSync {
                failure = runCatching { exercise(activity, prefs, hostId) }.exceptionOrNull()
            }
            failure?.let { throw it }
        } finally {
            val editor = prefs.edit()
            for (key in touchedKeys) {
                when (val value = original[key]) {
                    is String -> editor.putString(key, value)
                    is Boolean -> editor.putBoolean(key, value)
                    is Int -> editor.putInt(key, value)
                    else -> editor.remove(key)
                }
            }
            check(editor.commit()) { "Could not restore test preferences" }
            val superScreenFile = "super_screen_$hostId"
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                context.deleteSharedPreferences(superScreenFile)
            } else {
                context.getSharedPreferences(superScreenFile, Context.MODE_PRIVATE).edit().clear().commit()
            }
            instrumentation.runOnMainSync { activity.finish() }
        }
    }

    private fun exercise(activity: StreamSettings, prefs: SharedPreferences, hostId: String) {
        val global = SettingsCatalog(activity)
        val display = activity.windowManager.defaultDisplay
        val maxHz = maxOf(display.refreshRate, display.supportedModes.maxOfOrNull { it.refreshRate } ?: 0f)
        // A saved rate can become unavailable when the device changes displays.
        val unsupported = if (maxHz < 118f) 120 else maxOf(121, ceil(maxHz.toDouble()).toInt() + 1)
        val lockedFps = maxOf(
            60,
            if (maxHz >= 88f && unsupported >= 90) 90 else 0,
            if (maxHz >= 118f && unsupported >= 120) 120 else 0,
            maxHz.roundToInt().takeIf { it <= unsupported } ?: 0,
        )
        prefs.edit().putString(Fps, unsupported.toString()).putBoolean(UnlockFps, false).apply()
        check(global.entry(Fps)?.options?.any { it.value == unsupported.toString() } == true)
        global.save(mapOf(MouseButtons to "false"))
        check(PreferenceConfiguration.readPreferences(activity).fps == unsupported) {
            "An unrelated save overwrote a saved frame rate from another display"
        }
        if (unsupported == 120) {
            global.save(mapOf(Fps to "60"))
            global.save(mapOf(UnlockFps to "true", Fps to "120"))
        } else {
            global.save(mapOf(UnlockFps to "true"))
        }
        check(PreferenceConfiguration.readPreferences(activity).fps == unsupported)
        prefs.edit().putString("list_audio_config", "2").putString("frame_pacing", "latency")
            .putBoolean("checkbox_enable_sops", false).putBoolean("checkbox_host_audio", false).putBoolean("checkbox_mute_host_audio_on_exit", false)
            .putBoolean(FlipButtons, false).putBoolean(MouseMode, false).putString(ScrollStick, "right")
            .putBoolean(ShowVirtualController, true).putBoolean(OnlyL3R3, false).apply()

        // Exercise Game's live callback against the same mutable configuration it gives its input handler.
        val game = LiveSettingsGame(activity)
        val currentGame = PreferenceConfiguration.readPreferences(activity)
        val controllerLayer = FrameLayout(activity)
        val controller = VirtualController(null, controllerLayer, activity).apply { refreshLayout() }
        setGameField(game, "prefConfig", currentGame)
        setGameField(game, "controllerLayer", controllerLayer)
        setGameField(game, "virtualController", controller)
        verifyVirtualFaceButton(controller, "A", ControllerPacket.A_FLAG)
        val gameApplyLive = Game::class.java.getDeclaredMethod("applyLiveSetting", String::class.java)
            .apply { isAccessible = true }

        val superScreen = SuperScreenConfig(true, SuperScreenConfig.Mode.custom, 1920, 1080, 144)
        SuperScreenSettings.save(activity, hostId, superScreen)
        var reconnectCount = 0
        val appliedLive = mutableListOf<String>()
        val keyboardHandoff = mutableListOf<String>()
        val host = StreamOverlayHost.attach(activity, FrameLayout(activity), object : StreamOverlayHost.Callbacks {
            override fun requestReconnect() { reconnectCount++ }
            override fun applyLiveSetting(key: String) {
                gameApplyLive.invoke(game, key)
                appliedLive += key
            }
            override fun disconnect() = Unit
            override fun quit() = Unit
            override fun setPanelOpen(open: Boolean) {
                keyboardHandoff += if (open) "panel opened" else "input returned to stream"
            }
            override fun applySuperScreen(config: SuperScreenConfig) = Unit
            override fun openVirtualControllerEditor() = Unit
        }, Runnable { keyboardHandoff += "keyboard requested" })
        check(host.phoneKeyboardAvailable)
        host.openPhoneKeyboard()
        check(keyboardHandoff.isEmpty())
        host.onFirstFrame()
        host.togglePanel()
        host.selectTab(2)
        host.openPhoneKeyboard()
        check(!host.panel && host.handingOffKeyboard)
        check(keyboardHandoff == listOf("panel opened", "input returned to stream", "keyboard requested"))
        host.openPhoneKeyboard()
        check(keyboardHandoff.size == 3)
        host.togglePanel()
        check(!host.handingOffKeyboard)
        host.closePanel()
        val liveSettings = mapOf(MouseButtons to "true", FlipButtons to "true", MouseMode to "true", ScrollStick to "left")
        liveSettings.forEach { (key, value) -> host.applyLive(key, value) }
        check(appliedLive == liveSettings.keys.toList() && reconnectCount == 0)
        check(liveSettings.all { (key, value) -> global.value(key) == value })
        val live = PreferenceConfiguration.readPreferences(activity)
        check(live.mouseNavButtons && live.flipFaceButtons && live.mouseEmulation)
        check(live.analogStickForScrolling == PreferenceConfiguration.AnalogStickForScrolling.LEFT)
        check(currentGame.mouseNavButtons && currentGame.flipFaceButtons && currentGame.mouseEmulation)
        check(currentGame.analogStickForScrolling == PreferenceConfiguration.AnalogStickForScrolling.LEFT)
        check(currentGame.fps == unsupported) { "Live input changes replaced the current stream configuration" }
        verifyVirtualFaceButton(controller, "B", ControllerPacket.B_FLAG)

        host.pending.putAll(reconnectSettings + (UnlockFps to "false"))
        val before = PreferenceConfiguration.readPreferences(activity)
        check(before.fps == unsupported && before.unlockFps)
        check(before.audioConfiguration.channelCount == 2 && !before.enableSops && !before.playHostAudio && !before.muteHostAudioOnExit)
        check(before.framePacing == PreferenceConfiguration.FRAME_PACING_MIN_LATENCY)
        host.reconnect(host.pending.toMap())
        val after = PreferenceConfiguration.readPreferences(activity)
        check(reconnectCount == 1 && host.pending.isEmpty())
        check(after.fps == lockedFps && !after.unlockFps) {
            "Explicitly disabling frame-rate unlock at $maxHz Hz kept ${after.fps} FPS, expected $lockedFps"
        }
        check(after.audioConfiguration.channelCount == 6 && after.enableSops && after.playHostAudio && after.muteHostAudioOnExit)
        check(after.framePacing == PreferenceConfiguration.FRAME_PACING_CAP_FPS)
        host.setConnecting(0, true)
        check(host.targetFps == 144 && SuperScreenSettings.load(activity, hostId).hz == 144)

        verifyRumbleAvailability(activity, global)
        verifyCutoutPolicy(activity)
    }

    private fun verifyRumbleAvailability(activity: StreamSettings, catalog: SettingsCatalog) {
        val vibrator = activity.getSystemService(Context.VIBRATOR_SERVICE) as? Vibrator
        val hasVibrator = vibrator?.hasVibrator() == true
        val hasAmplitude = hasVibrator && Build.VERSION.SDK_INT >= Build.VERSION_CODES.O &&
            vibrator?.hasAmplitudeControl() == true
        val hasTouch = activity.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
        check((catalog.entry(FallbackRumble) != null) == hasVibrator)
        check((catalog.entry(RumbleStrength) != null) == hasAmplitude)
        check((catalog.entry(VirtualRumble) != null) == (hasTouch && hasVibrator))
        catalog.entry(RumbleStrength)?.let { strength ->
            catalog.save(mapOf(FallbackRumble to "false"))
            check(!catalog.isEnabled(strength))
            catalog.save(mapOf(FallbackRumble to "true", RumbleStrength to "150"))
            val saved = PreferenceConfiguration.readPreferences(activity)
            check(catalog.isEnabled(strength) && saved.vibrateFallbackToDevice && saved.vibrateFallbackToDeviceStrength == 150)
        }
        catalog.entry(VirtualRumble)?.let { rumble ->
            catalog.save(mapOf(ShowVirtualController to "false"))
            check(!catalog.isEnabled(rumble))
            catalog.save(mapOf(ShowVirtualController to "true", VirtualRumble to "false"))
            check(catalog.isEnabled(rumble) && !PreferenceConfiguration.readPreferences(activity).vibrateOsc)
        }
    }

    private fun verifyCutoutPolicy(activity: StreamSettings) {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.P) return
        val originalMode = activity.window.attributes.layoutInDisplayCutoutMode
        val content = FrameLayout(activity)
        val policy = StreamCutoutPolicy(activity, content)
        val fillMode = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_ALWAYS
        } else LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        try {
            policy.apply(false, 1280, 720)
            check(activity.window.attributes.layoutInDisplayCutoutMode == LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER) {
                "Ordinary aspect-fit stream did not select cutout avoidance"
            }
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                val cutout = DisplayCutout(Rect(42, 0, 0, 0), listOf(Rect(0, 90, 42, 240)))
                val platformInsets = WindowInsets.Builder()
                    .setDisplayCutout(cutout)
                    .setInsets(WindowInsets.Type.displayCutout(), Insets.of(cutout.safeInsetLeft, 0, 0, 0))
                    .build()
                check(platformInsets.getInsets(WindowInsets.Type.displayCutout()).left == 42)
                ViewCompat.dispatchApplyWindowInsets(content, WindowInsetsCompat.toWindowInsetsCompat(platformInsets))
                check(content.paddingLeft == 42 && content.paddingTop == 0 && content.paddingRight == 0) {
                    "The content did not apply the delivered cutout inset, paddingLeft=${content.paddingLeft}"
                }
            }

            policy.apply(true, 1280, 720)
            check(activity.window.attributes.layoutInDisplayCutoutMode == fillMode)
            check(content.paddingLeft == 0) { "Live stretch left the inset padding in place" }

            policy.apply(false, 1280, 720)
            check(activity.window.attributes.layoutInDisplayCutoutMode == LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_NEVER)
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.VANILLA_ICE_CREAM) {
                check(content.paddingLeft == 42) { "Disabling stretch did not restore the last known cutout inset" }
            }
        } finally {
            activity.window.attributes = activity.window.attributes.apply { layoutInDisplayCutoutMode = originalMode }
        }
    }

    private fun setGameField(game: Game, name: String, value: Any) {
        Game::class.java.getDeclaredField(name).apply { isAccessible = true }.set(game, value)
    }

    private fun verifyVirtualFaceButton(controller: VirtualController, label: String, flag: Int) {
        val id = VirtualControllerElement::class.java.getDeclaredField("elementId").apply { isAccessible = true }
        val button = controller.elements.single { id.getInt(it) == VirtualControllerElement.EID_A } as DigitalButton
        val text = DigitalButton::class.java.getDeclaredField("text").apply { isAccessible = true }
        check(text.get(button) == label) { "Virtual controller did not refresh the face button label" }
        val now = SystemClock.uptimeMillis()
        val down = MotionEvent.obtain(now, now, MotionEvent.ACTION_DOWN, 4f, 4f, 0)
        val up = MotionEvent.obtain(now, now, MotionEvent.ACTION_UP, 4f, 4f, 0)
        try {
            check(button.onTouchEvent(down))
            check((controller.controllerInputContext.inputMap.toInt() and 0xffff) == flag) {
                "Virtual controller did not refresh the face button flag"
            }
            check(button.onTouchEvent(up) && controller.controllerInputContext.inputMap.toInt() == 0)
        } finally {
            down.recycle()
            up.recycle()
        }
    }

    private class LiveSettingsGame(context: Context) : Game() {
        init {
            attachBaseContext(context)
        }
    }
}
