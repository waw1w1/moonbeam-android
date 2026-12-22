package com.limelight.ui.stream

import android.Manifest
import android.content.pm.PackageManager
import android.content.res.Configuration
import android.graphics.Rect
import android.hardware.input.InputManager
import android.os.Build
import android.os.SystemClock
import android.preference.PreferenceManager
import android.view.InputDevice
import android.view.KeyEvent
import android.view.ViewGroup
import android.widget.Toast
import androidx.activity.ComponentActivity
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.setValue
import androidx.core.view.ViewCompat
import androidx.core.view.WindowInsetsCompat
import com.limelight.R
import com.limelight.nvstream.jni.MoonBridge
import com.limelight.ui.StreamView
import kotlin.math.roundToInt

class StreamAssist(
    private val activity: ComponentActivity,
    private val video: StreamView,
    private val showKeyboard: Runnable,
    private val hideKeyboard: Runnable
) : InputManager.InputDeviceListener {
    private val devices = activity.getSystemService(InputManager::class.java)
    private var keyboardAttached by mutableStateOf(false)
    // A folded cover may stay enumerated. Reuse the full IME confirmation, not a separate device scan.
    private var coverUsesIme by mutableStateOf(false)
    val useShortcutWheel get() = !keyboardAttached || preferSoft || coverUsesIme
    private val colorPad = (Build.MANUFACTURER.equals("OPPO", ignoreCase = true) ||
        Build.BRAND.equals("OPPO", ignoreCase = true)) &&
        (Build.MODEL.startsWith("OPD", ignoreCase = true) ||
            activity.resources.configuration.smallestScreenWidthDp >= 600)
    var screenFinger = false
    private var touchClick = false
    private var checkingCover = false
    private var imeVisible = false
    var preferSoft by mutableStateOf(false)
        private set
    var keyboardResult by mutableStateOf(R.array.assist_no_click)
        private set
    val keyboardMode get() = when {
        !automatic -> R.array.assist_disabled
        preferSoft -> R.array.assist_prefer
        !keyboardAttached -> R.array.assist_ready
        colorPad -> R.array.assist_cover
        else -> R.array.assist_hardware
    }
    @Suppress("DEPRECATION")
    private val prefs = PreferenceManager.getDefaultSharedPreferences(activity)
    var available by mutableStateOf(false)
        private set
    var automatic by mutableStateOf(prefs.getBoolean("checkbox_auto_keyboard", true))
        private set
    var micEnabled by mutableStateOf(false)
        private set
    var recording by mutableStateOf(false)
        private set
    private var microphone: StreamMicrophone? = null
    private var tap = 0
    private var pressedAt: Long? = null
    private var requestedAt = 0L
    private var anchor = 0
    private var automaticIme = false
    private var imeHeight = 0
    private val location = IntArray(2)
    private var awaitingPermission = false
    private val permission = activity.registerForActivityResult(ActivityResultContracts.RequestPermission()) {
        if (awaitingPermission && available) {
            if (it) startMic() else message(R.array.assist_permission)
        }
        awaitingPermission = false
    }
    private val timeout = Runnable {
        if (micEnabled && !recording) stopMic(R.array.assist_timeout)
    }

    private val hostTimeout = Runnable {
        ++tap
        keyboardResult = R.array.assist_host_timeout
    }
    private val imeTimeout: Runnable = Runnable {
        if (!automaticIme) return@Runnable
        // An editor connection alone does not mean that Android showed a keyboard.
        if (Build.VERSION.SDK_INT >= 30) {
            ViewCompat.getRootWindowInsets(video)?.let { insets ->
                val ime = WindowInsetsCompat.Type.ime()
                updateIme(insets.isVisible(ime), insets.getInsets(ime).bottom)
            }
        }
        if (!imeVisible || (checkingCover && !fullKeyboard())) {
            if (checkingCover) coverUsesIme = false
            keyboardResult = R.array.assist_ime_missing
            cancelAutomatic()
        }
    }

    init {
        devices.registerInputDeviceListener(this, null)
        refreshKeyboard()
        ViewCompat.setOnApplyWindowInsetsListener(video) { _, insets ->
            val ime = WindowInsetsCompat.Type.ime()
            if (Build.VERSION.SDK_INT >= 30) updateIme(insets.isVisible(ime), insets.getInsets(ime).bottom)
            insets
        }
        // With adjustNothing, older Android releases may only expose the visible frame.
        if (Build.VERSION.SDK_INT < 30) {
            val frame = Rect()
            video.viewTreeObserver.addOnGlobalLayoutListener {
                if (video.onCheckIsTextEditor() || imeHeight > 0) {
                    video.getWindowVisibleDisplayFrame(frame)
                    val occlusion = video.rootView.height - frame.bottom
                    updateIme(occlusion > 80 * video.resources.displayMetrics.density, occlusion)
                }
            }
        }
        video.addOnLayoutChangeListener { _, _, _, _, _, _, _, _, _ -> reposition() }
    }

    fun destroy() {
        video.removeCallbacks(hostTimeout)
        video.removeCallbacks(imeTimeout)
        devices.unregisterInputDeviceListener(this)
    }

    override fun onInputDeviceAdded(deviceId: Int) = refreshKeyboard()
    override fun onInputDeviceChanged(deviceId: Int) = refreshKeyboard()
    override fun onInputDeviceRemoved(deviceId: Int) = refreshKeyboard()

    private fun physicalDevice(device: InputDevice): Boolean {
        if (device.isVirtual || !device.supportsSource(InputDevice.SOURCE_KEYBOARD)) return false
        if (Build.VERSION.SDK_INT >= 27 && !device.isEnabled) return false
        // Software keyboards can also be registered with a positive device ID.
        val name = device.name.lowercase()
        return !name.contains("virtual") && !name.contains("accessibility") &&
            !name.contains("虚拟") && !name.contains("无障碍")
    }

    private fun usableKeyboard(device: InputDevice): Boolean {
        if (device.keyboardType != InputDevice.KEYBOARD_TYPE_ALPHABETIC || !physicalDevice(device)) return false
        // Check the typing keys even on keyboard-only endpoints. Mice and remotes
        // can expose a separate keyboard for a handful of shortcuts.
        return device.hasKeys(KeyEvent.KEYCODE_A, KeyEvent.KEYCODE_Z,
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_ENTER).all { it }
    }

    fun refreshKeyboard() {
        val config = activity.resources.configuration
        // Folded tablet covers may stay enumerated and even report isExternal.
        val attached = config.hardKeyboardHidden != Configuration.HARDKEYBOARDHIDDEN_YES &&
            config.keyboardHidden != Configuration.KEYBOARDHIDDEN_YES &&
            config.keyboard != Configuration.KEYBOARD_NOKEYS &&
            devices.inputDeviceIds.any { id -> devices.getInputDevice(id)?.let(::usableKeyboard) == true }
        if (keyboardAttached == attached) return
        coverUsesIme = false
        keyboardAttached = attached
        if (attached) {
            preferSoft = false
            cancelAutomatic()
        }
    }

    fun togglePreferSoft() {
        preferSoft = !preferSoft
        cancelAutomatic()
    }

    fun physicalKey(event: KeyEvent) {
        if (!automatic || !available ||
            !event.isFromSource(InputDevice.SOURCE_KEYBOARD) ||
            event.flags and (KeyEvent.FLAG_SOFT_KEYBOARD or KeyEvent.FLAG_VIRTUAL_HARD_KEY) != 0) return
        val device = event.device ?: return
        if (!physicalDevice(device)) return
        if ((device.supportsSource(InputDevice.SOURCE_GAMEPAD) ||
                device.supportsSource(InputDevice.SOURCE_JOYSTICK) ||
                device.supportsSource(InputDevice.SOURCE_MOUSE)) && !usableKeyboard(device)) return
        if (device.keyboardType == InputDevice.KEYBOARD_TYPE_ALPHABETIC ||
            event.keyCode in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z) {
            physicalKey(event.keyCode)
        }
    }

    fun physicalKey(key: Int) {
        // Root evdev and some docks can deliver keys before Android lists the device.
        if (!automatic || !available) return
        if (key !in KeyEvent.KEYCODE_A..KeyEvent.KEYCODE_Z &&
            key !in KeyEvent.KEYCODE_0..KeyEvent.KEYCODE_9 &&
            key !in KeyEvent.KEYCODE_NUMPAD_0..KeyEvent.KEYCODE_NUMPAD_9 &&
            key != KeyEvent.KEYCODE_SPACE && key != KeyEvent.KEYCODE_DEL &&
            key != KeyEvent.KEYCODE_ENTER) return
        preferSoft = false
        coverUsesIme = false
        keyboardResult = R.array.assist_typed
        cancelAutomatic()
    }

    private fun cancelAutomatic() {
        if (automaticIme) hideKeyboard.run() else keyboardClosed()
    }

    private fun fullKeyboard() = imeHeight >= 80 * video.resources.displayMetrics.density

    private fun updateIme(visible: Boolean, bottom: Int) {
        val wasFull = fullKeyboard()
        val wasVisible = imeVisible
        imeVisible = visible
        imeHeight = if (visible) bottom else 0
        if (wasVisible && !visible && video.onCheckIsTextEditor()) {
            keyboardClosed()
            video.setImeEnabled(false)
        } else {
            if (automaticIme && visible && (!checkingCover || fullKeyboard())) {
                if (checkingCover) coverUsesIme = true
                keyboardResult = R.array.assist_shown
                video.removeCallbacks(imeTimeout)
            } else if (automaticIme && checkingCover && wasFull && !fullKeyboard()) {
                // A cover can be unfolded while typing. A narrow toolbar may
                // replace the keyboard without sending a visibility change.
                video.removeCallbacks(imeTimeout)
                video.postDelayed(imeTimeout, 350L)
            }
            reposition()
        }
    }

    fun connected(firstForegroundConnection: Boolean) {
        keyboardResult = R.array.assist_no_click
        available = MoonBridge.canUseStreamAssist()
        if (!available) return
        if (firstForegroundConnection && prefs.getBoolean("checkbox_stream_microphone", false)) {
            toggleMic()
        } else if (automatic) configure()
    }

    fun disconnected() {
        available = false
        coverUsesIme = false
        preferSoft = false
        awaitingPermission = false
        stopMic()
        keyboardClosed()
    }

    fun pause() {
        if (micEnabled) stopMic()
        cancelAutomatic()
    }

    fun toggleAutomatic() {
        automatic = !automatic
        prefs.edit().putBoolean("checkbox_auto_keyboard", automatic).apply()
        if (!automatic) {
            coverUsesIme = false
            preferSoft = false
            cancelAutomatic()
        }
        configure()
    }

    fun toggleMic() {
        if (!available) return
        if (micEnabled) stopMic()
        else if (activity.checkSelfPermission(Manifest.permission.RECORD_AUDIO) == PackageManager.PERMISSION_GRANTED) {
            startMic()
        } else {
            awaitingPermission = true
            permission.launch(Manifest.permission.RECORD_AUDIO)
        }
    }

    private fun startMic() {
        micEnabled = true
        if (configure()) video.postDelayed(timeout, 4000) else stopMic(R.array.assist_timeout)
    }

    private fun stopMic(error: Int = 0) {
        video.removeCallbacks(timeout)
        microphone?.close()
        microphone = null
        recording = false
        val notify = micEnabled && available
        micEnabled = false
        if (notify) configure()
        if (error != 0) message(error)
    }

    private fun message(id: Int) = Toast.makeText(activity, id, Toast.LENGTH_LONG).show()

    private fun configure(id: Int = 0) = available && MoonBridge.configureStreamAssist(
        (if (automatic) 1 else 0) or (if (micEnabled) 2 else 0), id
    )

    private fun blockClick() = keyboardAttached && !preferSoft && !(colorPad && touchClick)

    fun primaryButton(down: Boolean, canInput: Boolean) {
        if (!available || !automatic || !canInput) {
            if (down) keyboardResult = R.array.assist_unsent
            pressedAt = null
            return
        }
        val now = SystemClock.uptimeMillis()
        if (down) {
            // Invalidate an earlier reply before the new field has focus.
            video.removeCallbacks(hostTimeout)
            ++tap
            touchClick = screenFinger
            pressedAt = now
            return
        }
        // Both touch modes may hold a synthetic click for 100 ms. Some editors
        // acquire focus only on release. Ignore cleanup releases and long holds.
        val start = pressedAt ?: return
        pressedAt = null
        if (now - start >= 500) return
        // A missed removal/disable notification must not permanently block taps.
        refreshKeyboard()
        // A ColorOS cover may stay enabled in InputManager in both positions.
        // Only an actual screen tap may ask the system to resolve that ambiguity.
        if (blockClick()) {
            keyboardResult = R.array.assist_blocked
            return
        }
        requestedAt = now
        if (configure(++tap)) {
            keyboardResult = R.array.assist_checking
            video.postDelayed(hostTimeout, 1500)
        } else keyboardResult = R.array.assist_unsent
    }

    fun status(id: Int, bottom: Int, micStatus: Int) {
        // Discard the legacy reserved ID before processing either part of the reply.
        if (!available || id == -1) return
        if (micEnabled && micStatus == 2) stopMic(R.array.assist_no_cable)
        if (micEnabled && micStatus == 1 && microphone == null) {
            microphone = StreamMicrophone(
                started = { source -> video.post {
                    if (microphone === source) {
                        video.removeCallbacks(timeout)
                        recording = true
                    }
                } },
                failed = { source -> video.post {
                    if (microphone === source) stopMic(R.array.assist_record_failed)
                } }
            ).also { it.start() }
        }
        if (id == 0 || id != tap || !automatic || SystemClock.uptimeMillis() - requestedAt > 1500) return
        video.removeCallbacks(hostTimeout)
        refreshKeyboard()
        if (id != tap || blockClick()) {
            keyboardResult = R.array.assist_blocked
            return
        }
        if (bottom == 0) {
            keyboardResult = R.array.assist_not_editor
            cancelAutomatic()
            return
        }
        anchor = bottom
        if (!video.onCheckIsTextEditor() || !imeVisible || !video.hasImeConnection()) {
            val manual = video.onCheckIsTextEditor() && !automaticIme
            checkingCover = keyboardAttached && !preferSoft && !manual
            showKeyboard.run()
            automaticIme = !manual && video.onCheckIsTextEditor()
            if (automaticIme) {
                video.removeCallbacks(imeTimeout)
                video.postDelayed(imeTimeout, if (checkingCover) 650L else 1200L)
            }
        }
        keyboardResult = if (video.onCheckIsTextEditor() && imeVisible && (!checkingCover || fullKeyboard()))
            R.array.assist_shown else R.array.assist_ime_missing
        reposition()
    }

    fun keyboardClosed() {
        if (keyboardResult == R.array.assist_checking) keyboardResult = R.array.assist_cancelled
        video.removeCallbacks(hostTimeout)
        video.removeCallbacks(imeTimeout)
        checkingCover = false
        pressedAt = null
        ++tap // Ignore late replies after Back, panel entry or disconnect.
        anchor = 0
        automaticIme = false
        reposition()
    }

    private fun reposition() {
        var shift = 0
        if (anchor > 0 && imeHeight > 0 && (!checkingCover || fullKeyboard()) && video.onCheckIsTextEditor()) {
            video.getLocationInWindow(location)
            val top = location[1] - video.translationY.roundToInt()
            val bottom = top + (video.height * anchor / 10000f).roundToInt()
            val gap = (16 * video.resources.displayMetrics.density).roundToInt()
            shift = (bottom + gap - (video.rootView.height - imeHeight)).coerceAtLeast(0)
        }
        if (video.translationY == -shift.toFloat()) return
        video.translationY = -shift.toFloat()
        // LocalUpdateLayer draws with the video's matrix in a separate display list.
        val parent = video.parent as? ViewGroup ?: return
        for (i in 0 until parent.childCount) parent.getChildAt(i).invalidate()
    }
}
