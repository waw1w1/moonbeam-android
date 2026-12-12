package com.limelight.ui.demo

import android.annotation.SuppressLint
import android.app.Dialog
import android.content.Intent
import android.media.AudioManager
import android.os.Bundle
import android.preference.PreferenceManager
import android.util.Log
import android.view.Gravity
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.enableEdgeToEdge
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.Lifecycle
import androidx.lifecycle.lifecycleScope
import androidx.lifecycle.repeatOnLifecycle
import com.limelight.Game
import com.limelight.R
import com.limelight.binding.input.StreamInputKeyState
import com.limelight.binding.input.virtual_controller.VirtualController
import com.limelight.nvstream.SuperScreenConfig
import com.limelight.preferences.PreferenceConfiguration
import com.limelight.preferences.SuperScreenSettings
import com.limelight.ui.stream.StreamCutoutPolicy
import com.limelight.ui.stream.StreamOverlayHost
import com.limelight.ui.stream.StreamPhase
import com.limelight.ui.stream.StreamTelemetry
import com.limelight.ui.stream.VirtualControllerEditor
import com.limelight.ui.theme.Type
import com.limelight.utils.UiHelper
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.isActive
import kotlinx.coroutines.launch
import kotlin.math.roundToInt

/** Drives the same controls as Game, using only local drawing and synthetic telemetry. */
class DemoStreamActivity : ComponentActivity(), StreamOverlayHost.Callbacks {
    private lateinit var root: FrameLayout
    private lateinit var controllerLayer: FrameLayout
    private lateinit var video: DemoVideoView
    private lateinit var overlay: StreamOverlayHost
    private lateinit var scenarios: View
    private lateinit var streamPreferences: PreferenceConfiguration
    private lateinit var streamCutoutPolicy: StreamCutoutPolicy
    private var virtualController: VirtualController? = null
    private var editor: Dialog? = null
    private var connection: Job? = null
    private var hadFrame = false
    private var ending = false
    private var scene by mutableStateOf(DemoStreamScene.NORMAL)
    private val chord = mutableSetOf<Int>()
    private var chordKeys = setOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_SELECT)
    private var openWithF8 = false

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        setVolumeControlStream(AudioManager.STREAM_MUSIC)
        UiHelper.setLocale(this)
        val preferences = PreferenceManager.getDefaultSharedPreferences(this)
        openWithF8 = preferences.getString("stream_key_open", "m") == "f8"
        if (preferences.getString("stream_pad_open", "lb_rb_back") == "lb_rb_start") {
            chordKeys = setOf(KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_BUTTON_START)
        }
        val appId = intent.getIntExtra(Game.EXTRA_APP_ID, -1)
        val artwork = DemoArt.IDS.entries.firstOrNull { it.value == appId }?.key?.let(DemoArt.ALL::get)
            ?: DemoArt.ALL.getValue("tide")
        scene = DemoStreamScene.entries.firstOrNull { it.name.equals(intent.getStringExtra(EXTRA_SCENE), ignoreCase = true) }
            ?: DemoStreamScene.NORMAL
        root = FrameLayout(this).apply { setBackgroundColor(android.graphics.Color.BLACK) }
        video = DemoVideoView(this, artwork.c).apply { condition = scene }
        root.addView(video, FrameLayout.LayoutParams(-1, -1))
        controllerLayer = FrameLayout(this)
        root.addView(controllerLayer, FrameLayout.LayoutParams(-1, -1))
        scenarios = ComposeView(this).apply {
            setContent {
                Row(
                    Modifier
                        .background(Color(0xE51A1D25), RoundedCornerShape(24.dp))
                        .padding(horizontal = 4.dp),
                    verticalAlignment = Alignment.CenterVertically,
                ) {
                    BasicText(stringResource(R.string.demo_stream), Modifier.padding(horizontal = 10.dp), style = Type.Caption)
                    DemoStreamScene.entries.forEach { condition ->
                        val checked = condition == scene
                        Box(
                            Modifier
                                .heightIn(min = 48.dp)
                                .clip(RoundedCornerShape(24.dp))
                                .background(if (checked) Color(0x50FFFFFF) else Color.Transparent)
                                .semantics { selected = checked }
                                .clickable(role = Role.RadioButton) { selectScene(condition) }
                                .padding(horizontal = 10.dp),
                            contentAlignment = Alignment.Center,
                        ) { BasicText(stringResource(condition.label), style = Type.Caption) }
                    }
                }
            }
            visibility = View.GONE
        }
        root.addView(scenarios, FrameLayout.LayoutParams(-2, -2, Gravity.TOP or Gravity.CENTER_HORIZONTAL).apply {
            topMargin = (12 * resources.displayMetrics.density).roundToInt()
        })
        setContentView(root)
        streamCutoutPolicy = StreamCutoutPolicy(this, root)
        overlay = StreamOverlayHost.attach(this, root, this)
        overlay.setSuperScreenAvailable(intent.getBooleanExtra(EXTRA_HAS_SUPER_SCREEN, false))
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() {
                if (overlay.panel) overlay.closePanel() else disconnect()
            }
        })
        connect(reconnect = false)
        lifecycleScope.launch {
            repeatOnLifecycle(Lifecycle.State.STARTED) {
                while (isActive) {
                    if (overlay.phase == StreamPhase.LIVE) publishStats()
                    delay(1_000)
                }
            }
        }
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            WindowCompat.getInsetsController(window, window.decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        } else chord.clear()
    }

    override fun onStop() {
        super.onStop()
        editor?.dismiss()
    }

    private fun connect(reconnect: Boolean) {
        connection?.cancel()
        streamPreferences = PreferenceConfiguration.readPreferences(this)
        video.playing = false
        video.dimmed = reconnect
        scenarios.visibility = View.GONE
        overlay.setConnecting(0, reconnect)
        with(streamPreferences) {
            video.streamAspectRatio = width.toFloat() / height
            Log.d(SettingsLogTag, "connected settings (reconnect=$reconnect): ${width}x$height, " +
                "globalFps=$fps, targetFps=${overlay.targetFps}, unlockFps=$unlockFps, bitrate=$bitrate, " +
                "videoFormat=$videoFormat, hdr=$enableHdr, framePacing=$framePacing, " +
                "audioChannels=${audioConfiguration.channelCount}, optimizeHost=$enableSops, hostAudio=$playHostAudio")
        }
        connection = lifecycleScope.launch {
            for (stage in 0..3) {
                delay(330)
                overlay.setConnecting((1 shl (stage + 1)) - 1, reconnect)
            }
            if (!reconnect) delay(260)
            if (!reconnect && intent.getStringExtra(EXTRA_SCENE) == "long-error") {
                overlay.showError(getString(R.string.conn_error_title),
                    (1..24).joinToString("\n") { "Connection diagnostic line $it" } + "\nEnd of diagnostics")
                return@launch
            }
            video.firstFrame = firstFrame@{
                if (ending || overlay.phase != StreamPhase.CONNECTING) return@firstFrame
                hadFrame = true
                recordResult(false)
                overlay.onFirstFrame()
                publishStats()
                // Don't cover the connection artwork at the first frame.
                lifecycleScope.launch {
                    delay(700)
                    if (overlay.phase == StreamPhase.LIVE && !overlay.isPanelOpen()) scenarios.visibility = View.VISIBLE
                }
            }
            video.dimmed = false
            video.playing = true
            applyLiveSetting("")
        }
    }

    private fun publishStats() {
        val fps = overlay.targetFps.coerceAtLeast(1).toFloat()
        val received = (fps * scene.receivedFactor).roundToInt().coerceAtLeast(1).toFloat()
        val rendered = (fps * scene.renderedFactor).roundToInt().coerceIn(1, received.toInt()).toFloat()
        overlay.updateStats(StreamTelemetry(
            scene.hostMs, scene.networkMs, scene.jitterMs, scene.decoderMs,
            received, rendered, scene.loss, 1000f / rendered,
            streamPreferences.width, streamPreferences.height,
            when (streamPreferences.videoFormat.name) {
                "FORCE_H264" -> "H.264"
                "FORCE_AV1" -> "AV1"
                else -> "HEVC"
            }, Float.NaN,
        ))
        overlay.updateConnectionPoor(scene == DemoStreamScene.NETWORK)
    }

    private fun selectScene(value: DemoStreamScene) {
        scene = value
        video.condition = value
        if (overlay.phase == StreamPhase.LIVE) publishStats()
    }

    @SuppressLint("RestrictedApi") // Overrides the Activity key hook to route the demo's real stream controls.
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!::overlay.isInitialized || StreamInputKeyState.isSystemVolumeKey(event)) {
            return super.dispatchKeyEvent(event)
        }
        if (event.keyCode in chordKeys) {
            if (event.action == KeyEvent.ACTION_DOWN) {
                if (chord.add(event.keyCode) && chord.containsAll(chordKeys)) {
                    overlay.togglePanel()
                    return true
                }
            } else chord.remove(event.keyCode)
        }
        val openWithKeyboard = if (openWithF8) event.keyCode == KeyEvent.KEYCODE_F8 else
            event.keyCode == KeyEvent.KEYCODE_M && event.isCtrlPressed && event.isAltPressed && event.isShiftPressed
        if (openWithKeyboard) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) overlay.togglePanel()
            return true
        }
        if (event.keyCode in KeyEvent.KEYCODE_F1..KeyEvent.KEYCODE_F4 && overlay.phase == StreamPhase.LIVE) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                selectScene(DemoStreamScene.entries[event.keyCode - KeyEvent.KEYCODE_F1])
            }
            return true
        }
        if (overlay.dispatchKeyEvent(event)) return true
        if (event.keyCode == KeyEvent.KEYCODE_BUTTON_Y && overlay.phase == StreamPhase.LIVE) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) {
                selectScene(DemoStreamScene.entries[(scene.ordinal + 1) % DemoStreamScene.entries.size])
            }
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_ESCAPE && event.action == KeyEvent.ACTION_DOWN) {
            disconnect()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean =
        (::overlay.isInitialized && overlay.dispatchGenericMotionEvent(event)) || super.dispatchGenericMotionEvent(event)

    override fun requestReconnect() = connect(reconnect = true)

    override fun disconnect() = finishStream(false)

    override fun quit() = finishStream(true)

    private fun finishStream(quit: Boolean) {
        if (ending) return
        ending = true
        editor?.dismiss()
        connection?.cancel()
        video.firstFrame = null
        video.playing = false
        scenarios.visibility = View.GONE
        if (hadFrame) recordResult(quit)
        overlay.finishTransition { finish() }
    }

    private fun recordResult(quit: Boolean) {
        setResult(RESULT_OK, Intent()
            .putExtra(Game.EXTRA_PC_UUID, intent.getStringExtra(Game.EXTRA_PC_UUID))
            .putExtra(Game.EXTRA_APP_ID, intent.getIntExtra(Game.EXTRA_APP_ID, -1))
            .putExtra(Game.EXTRA_APP_NAME, intent.getStringExtra(Game.EXTRA_APP_NAME))
            .putExtra(EXTRA_QUIT, quit))
    }

    override fun setPanelOpen(open: Boolean) {
        scenarios.visibility = if (!open && overlay.phase == StreamPhase.LIVE && !ending && editor == null) View.VISIBLE else View.GONE
        applyLiveSetting("")
    }

    override fun applyLiveSetting(key: String) {
        val prefs = PreferenceConfiguration.readPreferences(this)
        video.stretched = prefs.stretchVideo
        streamCutoutPolicy.apply(prefs.stretchVideo, streamPreferences.width, streamPreferences.height)
        if (key.isNotEmpty()) {
            // Read from the same typed preferences as Game to verify the in-session save path.
            val applied = with(prefs) {
                when (key) {
                    "checkbox_stretch_video" -> stretchVideo
                    "checkbox_touchscreen_trackpad" -> touchscreenTrackpad
                    "checkbox_absolute_mouse_mode" -> absoluteMouseMode
                    "checkbox_mouse_nav_buttons" -> mouseNavButtons
                    "checkbox_flip_face_buttons" -> flipFaceButtons
                    "checkbox_mouse_emulation" -> mouseEmulation
                    "analog_scrolling" -> analogStickForScrolling
                    "checkbox_vibrate_fallback" -> vibrateFallbackToDevice
                    "seekbar_vibrate_fallback_strength" -> vibrateFallbackToDeviceStrength
                    "checkbox_vibrate_osc" -> vibrateOsc
                    "checkbox_enable_perf_overlay" -> enablePerfOverlay
                    "checkbox_show_onscreen_controls" -> onscreenController
                    "seekbar_osc_opacity" -> oscOpacity
                    else -> null
                }
            }
            if (applied != null) Log.d(SettingsLogTag, "live setting: $key=$applied")
        }
        if (key == "checkbox_flip_face_buttons") virtualController?.let(::reloadVirtualControllerLayout)
        if (prefs.onscreenController && video.playing && !overlay.isPanelOpen() && editor == null && !ending) {
            ensureVirtualController().apply {
                setOpacity(prefs.oscOpacity)
                show()
                VirtualControllerEditor.hideLegacyButton(controllerLayer)
            }
        } else virtualController?.hide()
    }

    private fun ensureVirtualController(): VirtualController = virtualController ?: run {
        VirtualController(null, controllerLayer, this).also {
            reloadVirtualControllerLayout(it)
            virtualController = it
        }
    }

    private fun reloadVirtualControllerLayout(controller: VirtualController) {
        controller.refreshLayout()
        VirtualControllerEditor.alignDefaultGuide(controller, this)
    }

    override fun applySuperScreen(config: SuperScreenConfig) {
        val uuid = intent.getStringExtra(Game.EXTRA_PC_UUID) ?: return
        SuperScreenSettings.save(this, uuid, config)
        overlay.refreshSettings()
    }

    override fun openVirtualControllerEditor() {
        if (editor != null || overlay.phase != StreamPhase.LIVE || ending) return
        overlay.hideForPip(true)
        virtualController?.hide()
        scenarios.visibility = View.GONE
        editor = VirtualControllerEditor.show(this, {
            virtualController?.let(::reloadVirtualControllerLayout)
            VirtualControllerEditor.hideLegacyButton(controllerLayer)
        }, {
            editor = null
            overlay.hideForPip(false)
            setPanelOpen(false)
        })
    }

    companion object {
        private const val SettingsLogTag = "MoonbeamDemoSettings"
        const val EXTRA_HAS_SUPER_SCREEN = "demoHasSuperScreen"
        const val EXTRA_SCENE = "demoStreamScene"
        const val EXTRA_QUIT = "demoStreamQuit"
    }
}

internal enum class DemoStreamScene(
    val label: Int,
    val hostMs: Float,
    val networkMs: Float,
    val jitterMs: Float,
    val decoderMs: Float,
    val receivedFactor: Float,
    val renderedFactor: Float,
    val loss: Float,
) {
    NORMAL(R.string.demo_stream_normal, 4.2f, 6f, 1.2f, 3.1f, 1f, 1f, 0f),
    NETWORK(R.string.demo_stream_network, 4.4f, 38f, 19f, 3.2f, 0.93f, 0.9f, 3.4f),
    DECODE(R.string.demo_stream_decode, 4.3f, 6f, 1.4f, 14.8f, 1f, 0.7f, 0f),
    HOST(R.string.demo_stream_host, 21.5f, 6f, 1.3f, 3f, 0.6f, 0.6f, 0f),
}
