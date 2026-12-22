package com.limelight.ui.stream

import android.accessibilityservice.AccessibilityServiceInfo
import android.content.ActivityNotFoundException
import android.content.ComponentName
import android.content.Intent
import android.os.SystemClock
import android.provider.Settings
import android.view.accessibility.AccessibilityManager
import android.widget.Toast
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.ViewGroup
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.platform.ComposeView
import androidx.lifecycle.lifecycleScope
import com.limelight.Game
import com.limelight.R
import com.limelight.clientText
import com.limelight.StreamKeyboardService
import com.limelight.nvstream.SuperScreenConfig
import com.limelight.preferences.PreferenceConfiguration
import com.limelight.preferences.SuperScreenSettings
import com.limelight.ui.focus.FocusHub
import com.limelight.ui.focus.Nav
import com.limelight.ui.settings.SettingsCatalog
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Motion
import com.limelight.ui.theme.rememberMotion
import kotlinx.coroutines.Job
import kotlinx.coroutines.delay
import kotlinx.coroutines.launch
import kotlin.math.abs

enum class StreamPhase { CONNECTING, LIVE, ERROR, LEAVING }
enum class StreamAlert { NONE, NETWORK, DECODE, HOST }
enum class KeyboardCaptureMode(val label: Int) {
    NATIVE(R.array.stream_keyboard_native),
    ACCESSIBILITY(R.array.stream_keyboard_accessibility),
    BASIC(R.array.stream_keyboard_basic),
    OFF(R.array.stream_keyboard_off),
}

/** Owns only the controls above the video. The video surface continues to receive normal input outside them. */
class StreamOverlayHost private constructor(
    val activity: ComponentActivity,
    val callbacks: Callbacks,
    private val showPhoneKeyboard: Runnable?,
) {
    interface Callbacks {
        fun requestReconnect()
        fun disconnect()
        fun quit()
        fun setPanelOpen(open: Boolean)
        fun applyLiveSetting(key: String)
        fun applySuperScreen(config: SuperScreenConfig)
        fun openVirtualControllerEditor()
    }

    val hub = FocusHub()
    val catalog by lazy { SettingsCatalog(activity) }
    val appName = activity.intent.getStringExtra(Game.EXTRA_APP_NAME).orEmpty()
    val pcName = activity.intent.getStringExtra(Game.EXTRA_PC_NAME).orEmpty()
    private val hostId = activity.intent.getStringExtra(Game.EXTRA_PC_UUID)
    val pending = mutableStateMapOf<String, String>()
    var tab by mutableIntStateOf(0)
        private set
    internal var pictureEditor by mutableStateOf(false)
        private set
    var phase by mutableStateOf(StreamPhase.CONNECTING)
        private set
    var reconnecting by mutableStateOf(false)
        private set
    var stages by mutableIntStateOf(0)
        private set
    var revision by mutableIntStateOf(0)
        private set
    private var hasSuperScreen by mutableStateOf(false)
    val configuredSuperScreen: SuperScreenConfig? get() {
        if (!hasSuperScreen) return null
        return hostId?.let { SuperScreenSettings.load(activity, it) }
    }
    var panel by mutableStateOf(false)
        private set
    val phoneKeyboardAvailable get() = showPhoneKeyboard != null
    var keyboardCaptureBeforePanel by mutableStateOf(KeyboardCaptureMode.OFF)
    var keyboardServiceEnabled by mutableStateOf(false)
        private set

    var keyboardServicePending by mutableStateOf(false)
        private set

    fun refreshKeyboardService() {
        val service = ComponentName(activity, StreamKeyboardService::class.java)
        val connected = activity.getSystemService(AccessibilityManager::class.java)
            ?.getEnabledAccessibilityServiceList(AccessibilityServiceInfo.FEEDBACK_ALL_MASK)
            ?.any { ComponentName.unflattenFromString(it.id) == service } == true
        // Android may restore the saved grant before binding the service after startup.
        val saved = try {
            Settings.Secure.getString(activity.contentResolver, Settings.Secure.ENABLED_ACCESSIBILITY_SERVICES)
        } catch (_: SecurityException) {
            null
        }
        keyboardServiceEnabled = saved?.split(':')?.any { ComponentName.unflattenFromString(it) == service }
            ?: connected
        keyboardServicePending = keyboardServiceEnabled && !connected
    }

    fun openKeyboardSettings() {
        if (!panel) return
        try {
            activity.startActivity(Intent(Settings.ACTION_ACCESSIBILITY_SETTINGS))
            return
        } catch (_: ActivityNotFoundException) {
            // Some devices omit the accessibility settings activity.
        } catch (_: SecurityException) {
            // Device policy can restrict access to system settings.
        }
        Toast.makeText(activity, activity.clientText(R.array.stream_keyboard_settings_error), Toast.LENGTH_LONG).show()
    }
    internal var handingOffKeyboard by mutableStateOf(false)
        private set
    var textEditing by mutableStateOf(false)
    var editEndTick by mutableIntStateOf(0)
        private set
    var superScreenApplying by mutableStateOf(false)
        private set
    var error by mutableStateOf<Pair<String, String>?>(null)
        private set
    var message by mutableStateOf<String?>(null)
        private set
    var alert by mutableStateOf(StreamAlert.NONE)
        private set
    var alertMs by mutableIntStateOf(-1)
        private set
    var startedAtMs by mutableLongStateOf(0L)
        private set
    internal val orbAlert get() = if (warnings) alert else StreamAlert.NONE
    var stats by mutableStateOf<StreamTelemetry?>(null)
        private set
    var samples by mutableStateOf<List<Float>>(emptyList())
        private set
    private var pinEnabled by mutableStateOf(false)
    val pinned get() = pinEnabled
    private val controls = activity.getSharedPreferences("stream_controls", android.content.Context.MODE_PRIVATE)
    internal val shortcuts = (activity as? Game)?.let { StreamShortcuts(controls, it::preparePcKeyboard, it::sendOverlayKey) }
    private val hasTouchscreen = activity.packageManager.hasSystemFeature(android.content.pm.PackageManager.FEATURE_TOUCHSCREEN)
    internal var alwaysWheel by mutableStateOf(controls.getBoolean("alwaysWheel", false))
        private set
    internal val useWheel get() = shortcuts != null &&
        (alwaysWheel || (hasTouchscreen && (activity as Game).streamAssist.useShortcutWheel))
    internal fun toggleAlwaysWheel() {
        alwaysWheel = !alwaysWheel
        controls.edit().putBoolean("alwaysWheel", alwaysWheel).apply()
    }
    internal fun openShortcutFromPanel(keyboard: Boolean, source: Rect) {
        val keys = shortcuts ?: return
        if (phase != StreamPhase.LIVE || !panel) return
        closePanel()
        if (keyboard) keys.openKeyboard(source = source) else {
            keys.wheelSource = source
            keys.wheel = true
        }
    }
    fun isPcKeyboardOpen() = shortcuts?.keyboard == true
    fun dismissShortcuts() = shortcuts?.dismiss() == true
    internal fun tapOrb(longPress: Boolean = false) {
        if (panel || phase != StreamPhase.LIVE) return
        val keys = shortcuts
        if (keys != null && !keys.keyboard && !keys.wheel) (activity as Game).streamAssist.refreshKeyboard()
        when {
            keys == null -> togglePanel()
            keys.keyboard -> keys.dismiss()
            keys.wheel -> keys.wheel = false
            longPress || useWheel -> {
                keys.wheelSource = Rect.Zero
                keys.wheel = true
            }
            else -> togglePanel()
        }
    }
    var trafficPinned by mutableStateOf(controls.getBoolean("pinTraffic", true))
        private set
    var receiveMbps by mutableFloatStateOf(Float.NaN)
        private set
    internal var coverSettled by mutableStateOf(false)
        private set
    var configuredKbps by mutableIntStateOf(0)
        private set
    var targetFps by mutableIntStateOf(0)
        private set
    internal var diagnosticTargetFps by mutableIntStateOf(0)
        private set
    internal var orbBounds = Rect.Zero
    private var lastStats: StreamTelemetry? = null
    private var returnToControls = false
    private var poor = false
    private var warnings = true
    private val history = ArrayDeque<Pair<Long, Float>>()
    private var toastJob: Job? = null
    private var stick: Nav? = null
    private var stickJob: Job? = null
    private lateinit var layer: FrameLayout
    private lateinit var compose: ComposeView

    private fun readStreamConfig() {
        val p = PreferenceConfiguration.readPreferences(activity)
        targetFps = hostId?.let { SuperScreenSettings.load(activity, it).streamFps(p.fps) } ?: p.fps
        diagnosticTargetFps = targetFps
        configuredKbps = p.bitrate
        warnings = !p.disableWarnings
        pinEnabled = p.enablePerfOverlay
    }

    fun setConnecting(completedMask: Int, reconnect: Boolean) {
        if (phase == StreamPhase.LEAVING) return
        if (phase != StreamPhase.CONNECTING || reconnect != reconnecting || completedMask == 0) {
            closePanel()
            error = null
            lastStats = null
            receiveMbps = Float.NaN
            stats = null
            poor = false
            alert = StreamAlert.NONE
            history.clear()
            samples = emptyList()
            readStreamConfig()
        }
        phase = StreamPhase.CONNECTING
        if (!reconnect) coverSettled = false
        stages = completedMask
        reconnecting = reconnect
    }

    fun onFirstFrame() {
        if (phase != StreamPhase.CONNECTING) return
        if (startedAtMs == 0L) startedAtMs = SystemClock.elapsedRealtime()
        stages = 15
        phase = StreamPhase.LIVE
        val applied = reconnecting && returnToControls
        reconnecting = false
        layer.bringToFront()
        if (applied) {
            returnToControls = false
            togglePanel()
            showMessage(activity.clientText(R.array.stream_reconnected))
        }
    }

    fun updateReceiveRate(mbps: Float) {
        if (phase == StreamPhase.LIVE || phase == StreamPhase.CONNECTING) receiveMbps = mbps
    }

    fun toggleTrafficPin() {
        trafficPinned = !trafficPinned
        controls.edit().putBoolean("pinTraffic", trafficPinned).apply()
    }

    fun updateStats(sample: StreamTelemetry) {
        if (phase == StreamPhase.LEAVING) return
        lastStats = sample
        val now = SystemClock.elapsedRealtime()
        while (history.isNotEmpty() && now - history.first().first >= 60_000) history.removeFirst()
        history.addLast(now to sample.frameTimeMs)
        updateAlert()
        // Keep idle rendering asleep when there is nothing new on screen.
        if (panel || pinned) stats = sample
        if (panel && tab == 0) samples = history.map { it.second }
    }

    fun updateConnectionPoor(value: Boolean) {
        poor = value
        updateAlert()
    }

    fun setActualTargetFps(fps: Int) {
        diagnosticTargetFps = fps
        updateAlert()
    }

    private fun updateAlert() {
        val s = lastStats
        alert = when {
            poor || (s != null && (s.lossPercent > 1f || s.jitterMs > 10f)) -> StreamAlert.NETWORK
            s == null -> StreamAlert.NONE
            s.decodeMs > 10f || s.receivedFps - s.renderedFps > 10f -> StreamAlert.DECODE
            // A local-update host may intentionally send sparse video or just
            // a base frame. Keep measured encode/decode and network warnings.
            s.hostMs > 12f || (!s.localUpdatesPerSecond.isFinite() &&
                diagnosticTargetFps > 0 && s.receivedFps < diagnosticTargetFps * 0.85f) -> StreamAlert.HOST
            else -> StreamAlert.NONE
        }
        val duration = when (alert) {
            StreamAlert.NETWORK -> s?.networkMs
            StreamAlert.DECODE -> s?.decodeMs
            StreamAlert.HOST -> s?.hostMs
            else -> null
        }
        alertMs = duration?.takeIf { it.isFinite() && it >= 0f }?.let { Math.round(it) } ?: -1
    }

    fun showError(title: String, description: String) {
        if (phase == StreamPhase.LEAVING) return
        closePanel()
        error = title to description
        phase = StreamPhase.ERROR
        hub.enterScope("stream-error")
    }

    fun onCoverTransitionSettled() { coverSettled = true }
    fun refreshSettings() {
        superScreenApplying = false
        revision++
    }
    fun applySuperScreen(config: SuperScreenConfig) {
        if (!hasSuperScreen || superScreenApplying) return
        superScreenApplying = true
        callbacks.applySuperScreen(config)
    }
    fun setSuperScreenAvailable(value: Boolean) {
        hasSuperScreen = value
        if (!value) superScreenApplying = false
    }
    fun hideForPip(hidden: Boolean) {
        if (hidden) closePanel()
        layer.visibility = if (hidden) View.GONE else View.VISIBLE
    }
    fun isPanelOpen() = panel || phase == StreamPhase.ERROR
    fun togglePanel() {
        if (phase != StreamPhase.LIVE) return
        if (panel) { closePanel(); return }
        handingOffKeyboard = false
        panel = true
        stats = lastStats
        samples = history.map { it.second }
        hub.enterScope("island", "island:tabs")
        callbacks.setPanelOpen(true)
    }
    fun closePanel() {
        dismissShortcuts()
        if (!panel) return
        textEditing = false
        pictureEditor = false
        panel = false
        stickJob?.cancel()
        stick = null
        callbacks.setPanelOpen(false)
    }
    fun openPhoneKeyboard() {
        val showKeyboard = showPhoneKeyboard ?: return
        if (phase != StreamPhase.LIVE || !panel) return
        handingOffKeyboard = true
        closePanel()
        showKeyboard.run()
    }
    fun selectTab(index: Int) {
        if (index != tab) pictureEditor = false
        tab = index.coerceIn(0, 3)
        hub.setFocus("island:tabs", false)
        if (tab == 0) samples = history.map { it.second }
    }
    internal fun editPicture(open: Boolean) {
        if (!panel || tab != 1) return
        pictureEditor = open
        hub.setFocus(if (open) "island:pictureBack" else "island:pictureEdit", scroll = false)
    }

    fun backFromPanel() {
        if (pictureEditor) editPicture(false) else closePanel()
    }
    fun setPinned(value: Boolean) {
        applyLive("checkbox_enable_perf_overlay", value.toString())
        pinEnabled = value
        if (value) stats = lastStats
    }
    fun applyLive(key: String, value: String) {
        catalog.save(mapOf(key to value))
        revision++
        callbacks.applyLiveSetting(key)
        layer.bringToFront()
    }
    fun reconnect(changes: Map<String, String>) {
        if (phase != StreamPhase.LIVE) return
        catalog.save(changes.toMap())
        pending.clear()
        revision++
        reconnectCurrent()
    }
    internal fun reconnectCurrent() {
        if (phase != StreamPhase.LIVE) return
        returnToControls = panel
        callbacks.requestReconnect()
    }
    fun showMessage(text: String) {
        toastJob?.cancel()
        message = text
        toastJob = activity.lifecycleScope.launch { delay(2600); message = null }
    }
    fun finishTransition(done: Runnable) {
        if (phase == StreamPhase.LEAVING) return
        closePanel()
        phase = StreamPhase.LEAVING
        activity.lifecycleScope.launch {
            delay(if (Motion.from(activity).reduced) 100 else 600)
            done.run()
            @Suppress("DEPRECATION")
            activity.overridePendingTransition(0, 0)
        }
    }

    fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (!isPanelOpen()) return false
        if (textEditing) {
            when (event.keyCode) {
                KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BACK,
                KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_DPAD_DOWN -> {
                    if (event.action == KeyEvent.ACTION_DOWN) { textEditing = false; editEndTick++ }
                }
                else -> compose.dispatchKeyEvent(event)
            }
            return true
        }
        if (event.action != KeyEvent.ACTION_DOWN) return true
        val nav = when (event.keyCode) {
            KeyEvent.KEYCODE_BACK -> Nav.Back
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_PAGE_UP -> Nav.Prev
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_PAGE_DOWN -> Nav.Next
            else -> Nav.fromKeyCode(event.keyCode) ?: return true
        }
        if (event.repeatCount > 0 && !nav.isDirection) return true
        when {
            nav == Nav.Back && phase == StreamPhase.ERROR -> callbacks.disconnect()
            nav == Nav.Back -> backFromPanel()
            nav == Nav.Prev && panel -> selectTab(tab - 1)
            nav == Nav.Next && panel -> selectTab(tab + 1)
            else -> hub.handle(nav)
        }
        return true
    }

    fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        if (!isPanelOpen() || !event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return false
        fun axis(main: Int, hat: Int) = event.getAxisValue(main).let { if (abs(it) > 0.55f) it else event.getAxisValue(hat) }
        val x = axis(MotionEvent.AXIS_X, MotionEvent.AXIS_HAT_X)
        val y = axis(MotionEvent.AXIS_Y, MotionEvent.AXIS_HAT_Y)
        val nav = when {
            abs(x) < 0.55f && abs(y) < 0.55f -> null
            abs(x) > abs(y) -> if (x > 0) Nav.Right else Nav.Left
            else -> if (y > 0) Nav.Down else Nav.Up
        }
        if (nav == stick) return true
        stick = nav
        stickJob?.cancel()
        if (nav != null) {
            hub.handle(nav)
            stickJob = activity.lifecycleScope.launch {
                delay(340)
                while (isPanelOpen() && stick == nav) { hub.handle(nav); delay(130) }
            }
        }
        return true
    }

    companion object {
        @JvmStatic
        @JvmOverloads
        fun attach(activity: ComponentActivity, parent: ViewGroup, callbacks: Callbacks,
                   showPhoneKeyboard: Runnable? = null): StreamOverlayHost {
            val host = StreamOverlayHost(activity, callbacks, showPhoneKeyboard)
            host.readStreamConfig()
            val layer = object : FrameLayout(activity) {
                override fun dispatchTouchEvent(event: MotionEvent): Boolean {
                    if (event.actionMasked == MotionEvent.ACTION_DOWN) {
                        val point = androidx.compose.ui.geometry.Offset(event.x, event.y)
                        val keys = host.shortcuts
                        if (host.phase == StreamPhase.LIVE && !host.panel && !host.orbBounds.contains(point) &&
                            keys?.wheel != true && keys?.wheelVisible != true &&
                            keys?.bounds?.contains(point) != true) return false
                        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_FINGER) host.hub.touched()
                    }
                    return super.dispatchTouchEvent(event) || host.phase != StreamPhase.LIVE || host.panel
                }
            }
            host.layer = layer
            host.compose = ComposeView(activity).apply {
                setContent {
                    CompositionLocalProvider(LocalMotion provides rememberMotion(activity)) { StreamOverlay(host) }
                }
            }
            layer.addView(host.compose)
            parent.addView(layer, ViewGroup.LayoutParams(-1, -1))
            return host
        }
    }
}
