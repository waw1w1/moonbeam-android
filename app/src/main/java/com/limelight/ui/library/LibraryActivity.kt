package com.limelight.ui.library

import android.annotation.SuppressLint
import android.app.UiModeManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.content.res.Configuration
import android.opengl.GLSurfaceView
import android.os.Build
import android.os.Bundle
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.WindowManager
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.OnBackPressedCallback
import androidx.activity.compose.setContent
import androidx.activity.enableEdgeToEdge
import androidx.activity.result.contract.ActivityResultContracts
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.snapshotFlow
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import androidx.lifecycle.lifecycleScope
import androidx.core.app.ActivityOptionsCompat
import com.limelight.AppView
import com.limelight.LimeLog
import com.limelight.R
import com.limelight.preferences.GlPreferences
import com.limelight.preferences.StreamSettings
import com.limelight.ui.VariantHooks
import com.limelight.ui.data.CmsBackend
import com.limelight.ui.data.LibraryBackend
import com.limelight.ui.focus.FocusHub
import com.limelight.ui.focus.Nav
import com.limelight.ui.stream.StreamCoverHandoff
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.rememberMotion
import com.limelight.utils.HelpLauncher
import com.limelight.utils.UiHelper
import kotlinx.coroutines.launch
import kotlin.math.abs
import javax.microedition.khronos.egl.EGLConfig
import javax.microedition.khronos.opengles.GL10

/**
 * The game library: hosts, their apps and everything around them. Replaces
 * PcView, AppView, AddComputerManually and the pairing dialogs. The old
 * component names `.PcView` and `.AppView` are aliases of this activity, so
 * launcher icons, pinned shortcuts and TV channels keep working.
 */
class LibraryActivity : ComponentActivity(), LibraryActions {
    private lateinit var backend: LibraryBackend
    private lateinit var model: LibraryModel
    private lateinit var coverNetworkMonitor: LibraryNetworkMonitor
    private val hub = FocusHub()
    private var tvPadding = 0.dp
    private var streamOpened = false
    private var streamTookFocus = false
    private val streamResult = registerForActivityResult(ActivityResultContracts.StartActivityForResult()) { result ->
        VariantHooks.onStreamResult(backend, result)
    }

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        UiHelper.setLocale(this)
        // Set GameState.MODE_NONE for this non-streaming activity
        UiHelper.notifyStreamEnded(this)
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.P) {
            window.attributes.layoutInDisplayCutoutMode = WindowManager.LayoutParams.LAYOUT_IN_DISPLAY_CUTOUT_MODE_SHORT_EDGES
        }
        // Allow floating expanded PiP overlays while browsing
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) setShouldDockBigOverlays(false)
        val uiMode = getSystemService(UI_MODE_SERVICE) as UiModeManager
        if (uiMode.currentModeType == Configuration.UI_MODE_TYPE_TELEVISION) tvPadding = 27.dp

        backend = VariantHooks.demoBackend(this, intent) ?: CmsBackend(this)
        model = LibraryModel(backend, hub, lifecycleScope, this)
        coverNetworkMonitor = LibraryNetworkMonitor(this, model::retryVisibleCovers)
        hub.density = resources.displayMetrics.density
        hub.enterScope(LibraryModel.SCOPE_LIBRARY)
        applyIntent(intent)

        val back = object : OnBackPressedCallback(false) {
            override fun handleOnBackPressed() {
                if (!model.back()) {
                    isEnabled = false
                    onBackPressedDispatcher.onBackPressed()
                }
            }
        }
        onBackPressedDispatcher.addCallback(this, back)
        lifecycleScope.launch { snapshotFlow { model.canGoBack }.collect { back.isEnabled = it } }

        setContent {
            CompositionLocalProvider(LocalMotion provides rememberMotion(this)) {
                if (backend.isDemo) LibraryScreen(model, this, tvPadding)
                else DesktopHome(model, this, tvPadding)
            }
        }
        probeGlRenderer()
    }

    /**
     * The library is a full-stage surface like the prototype: system bars stay
     * hidden until swiped in (gestures and back keep working), and the layout
     * still honours cutout insets.
     */
    private fun hideSystemBars() {
        val controller = WindowCompat.getInsetsController(window, window.decorView)
        controller.systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
        controller.hide(WindowInsetsCompat.Type.systemBars())
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (hasFocus) {
            hideSystemBars()
            if (streamTookFocus) returnFromStream()
        } else if (streamOpened) {
            streamTookFocus = true
        }
    }

    override fun onNewIntent(intent: Intent) {
        super.onNewIntent(intent)
        setIntent(intent)
        applyIntent(intent)
    }

    /** Extras that used to open AppView for one host (shortcuts, TV channels, settings). */
    private fun applyIntent(intent: Intent) {
        val uuid = intent.getStringExtra(AppView.UUID_EXTRA) ?: return
        if (intent.getBooleanExtra(AppView.SHOW_HIDDEN_APPS_EXTRA, false)) model.showHidden[uuid] = true
        model.select(uuid, user = true)
    }

    override fun onResume() {
        super.onResume()
        model.refreshLayoutPreference()
        // Display a decoder crash notification if we've returned after a crash
        UiHelper.showDecoderCrashDialog(this)
        backend.start()
        if (!backend.isDemo) coverNetworkMonitor.start()
        if (streamTookFocus) returnFromStream()
    }

    override fun onPause() {
        super.onPause()
        if (streamOpened) streamTookFocus = true
        coverNetworkMonitor.stop()
        stickNav = null
        window.decorView.removeCallbacks(stickRepeat)
        backend.stop()
    }

    override fun onDestroy() {
        super.onDestroy()
        model.streamLaunch?.let(StreamCoverHandoff::clear)
        backend.destroy()
    }

    private fun returnFromStream() {
        streamOpened = false
        streamTookFocus = false
        model.streamLaunch?.let(StreamCoverHandoff::clear)
        model.returnFromStream()
    }

    /**
     * The video decoder picks workarounds by GL renderer, which PcView used to
     * fetch on first start. Probe it once per OS build with a 1 px surface.
     */
    private fun probeGlRenderer() {
        val glPrefs = GlPreferences.readPreferences(this)
        if (glPrefs.savedFingerprint == Build.FINGERPRINT && glPrefs.glRenderer.isNotEmpty()) {
            LimeLog.info("Cached GL Renderer: " + glPrefs.glRenderer)
            return
        }
        val surface = GLSurfaceView(this)
        surface.setRenderer(object : GLSurfaceView.Renderer {
            override fun onSurfaceCreated(gl: GL10, config: EGLConfig) {
                glPrefs.glRenderer = gl.glGetString(GL10.GL_RENDERER)
                glPrefs.savedFingerprint = Build.FINGERPRINT
                glPrefs.writePreferences()
                LimeLog.info("Fetched GL Renderer: " + glPrefs.glRenderer)
                runOnUiThread { (surface.parent as? ViewGroup)?.removeView(surface) }
            }

            override fun onSurfaceChanged(gl: GL10, width: Int, height: Int) {}
            override fun onDrawFrame(gl: GL10) {}
        })
        addContentView(surface, FrameLayout.LayoutParams(1, 1))
    }

    // ---- input -------------------------------------------------------------

    override fun dispatchTouchEvent(ev: MotionEvent): Boolean {
        if (model.streamLaunch != null) return true
        if (ev.actionMasked == MotionEvent.ACTION_DOWN && ev.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) &&
            ev.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE
        ) hub.touched()
        return super.dispatchTouchEvent(ev)
    }

    // This is the public Activity override, with the AndroidX dispatch path for unhandled keys.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (model.streamLaunch != null) return true
        replaySearchKeys()
        if (isSearchKey(event) && model.bufferSearchKey(event)) return true
        val nav = navFor(event.keyCode)
        if (nav == null) return super.dispatchKeyEvent(event)
        // While typing, the text field keeps its own keys; only leaving the field is ours
        if (model.textEditing && nav !in setOf(Nav.Up, Nav.Down, Nav.Back) && event.keyCode != KeyEvent.KEYCODE_BUTTON_A) {
            return super.dispatchKeyEvent(event)
        }
        if (event.action == KeyEvent.ACTION_DOWN) {
            if (nav == Nav.Confirm && event.repeatCount > 0) return true
            onNav(nav)
        }
        return true
    }

    private fun isSearchKey(event: KeyEvent): Boolean {
        if (!model.searchFocusPending || !event.isFromSource(InputDevice.SOURCE_KEYBOARD) ||
            event.flags and KeyEvent.FLAG_SOFT_KEYBOARD != 0) return false
        return event.isPrintingKey || KeyEvent.isModifierKey(event.keyCode) || when (event.keyCode) {
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_DEL, KeyEvent.KEYCODE_FORWARD_DEL,
            KeyEvent.KEYCODE_MOVE_HOME, KeyEvent.KEYCODE_MOVE_END, KeyEvent.KEYCODE_DPAD_LEFT,
            KeyEvent.KEYCODE_DPAD_RIGHT, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER -> true
            else -> false
        }
    }

    // Resume the same public Activity dispatch path as unbuffered physical keys.
    @SuppressLint("RestrictedApi")
    private fun replaySearchKeys() {
        for (event in model.takeSearchKeys()) super.dispatchKeyEvent(event)
    }

    override fun onSearchInputFocused() {
        // Replay with the original meta state once Compose has installed the focused input target.
        window.decorView.post { replaySearchKeys() }
    }

    /**
     * Left stick and hat switch. Android would otherwise synthesize d-pad keys
     * from unhandled joystick motion (ViewRootImpl) with its own repeat; we use
     * the prototype's numbers instead: 0.55 deflection, first repeat after
     * 340 ms, then every 130 ms, released below the threshold.
     */
    private var stickNav: Nav? = null
    private val stickRepeat = object : Runnable {
        override fun run() {
            val nav = stickNav ?: return
            onNav(nav)
            window.decorView.postDelayed(this, STICK_REPEAT_MS)
        }
    }

    override fun dispatchGenericMotionEvent(ev: MotionEvent): Boolean {
        if (model.streamLaunch != null) return true
        if (ev.isFromSource(InputDevice.SOURCE_JOYSTICK) && ev.actionMasked == MotionEvent.ACTION_MOVE) {
            val x = ev.getAxisValue(MotionEvent.AXIS_X).let { if (abs(it) < STICK_THRESHOLD) ev.getAxisValue(MotionEvent.AXIS_HAT_X) else it }
            val y = ev.getAxisValue(MotionEvent.AXIS_Y).let { if (abs(it) < STICK_THRESHOLD) ev.getAxisValue(MotionEvent.AXIS_HAT_Y) else it }
            val nav = when {
                x < -STICK_THRESHOLD -> Nav.Left
                x > STICK_THRESHOLD -> Nav.Right
                y < -STICK_THRESHOLD -> Nav.Up
                y > STICK_THRESHOLD -> Nav.Down
                else -> null
            }
            if (nav != stickNav) {
                window.decorView.removeCallbacks(stickRepeat)
                stickNav = nav
                if (nav != null) {
                    if (model.textEditing || model.searchFocusPending) model.clearTextFocus()
                    onNav(nav)
                    window.decorView.postDelayed(stickRepeat, STICK_FIRST_REPEAT_MS)
                }
            }
            return true
        }
        return super.dispatchGenericMotionEvent(ev)
    }

    private fun navFor(code: Int): Nav? = when (code) {
        KeyEvent.KEYCODE_DPAD_LEFT -> Nav.Left
        KeyEvent.KEYCODE_DPAD_RIGHT -> Nav.Right
        KeyEvent.KEYCODE_DPAD_UP -> Nav.Up
        KeyEvent.KEYCODE_DPAD_DOWN -> Nav.Down
        KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
        KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_SPACE -> Nav.Confirm
        KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> Nav.Back
        KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_Q, KeyEvent.KEYCODE_PAGE_UP -> Nav.Prev
        KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_E, KeyEvent.KEYCODE_PAGE_DOWN -> Nav.Next
        KeyEvent.KEYCODE_BUTTON_Y, KeyEvent.KEYCODE_MENU, KeyEvent.KEYCODE_BUTTON_X -> Nav.Menu
        else -> null
    }

    private fun onNav(nav: Nav) {
        when (nav) {
            Nav.Back -> {
                if (model.textEditing || model.searchFocusPending) {
                    model.clearTextFocus()
                    return
                }
                onBackPressedDispatcher.onBackPressed()
            }
            Nav.Prev, Nav.Next -> {
                hub.lensOn = true
                if (!model.hostOpen && model.appMenu == null) {
                    model.cycleHost(backend.hosts.value, if (nav == Nav.Prev) -1 else 1)
                }
            }
            Nav.Up, Nav.Down -> {
                if (model.textEditing || model.searchFocusPending) model.clearTextFocus()
                hub.handle(nav)
            }
            else -> hub.handle(nav)
        }
    }

    companion object {
        private const val STICK_THRESHOLD = 0.55f
        private const val STICK_FIRST_REPEAT_MS = 340L
        private const val STICK_REPEAT_MS = 130L
    }

    // ---- LibraryActions ------------------------------------------------------

    override fun launch(intent: Intent) {
        model.requestStream(intent)
    }

    override fun launchPreparedStream(intent: Intent) {
        try {
            streamOpened = true
            val options = ActivityOptionsCompat.makeCustomAnimation(this, 0, 0)
            if (backend.isDemo) streamResult.launch(intent, options)
            else startActivity(intent, options.toBundle())
        } catch (e: ActivityNotFoundException) {
            LimeLog.warning("Unable to open stream: ${e.message}")
            returnFromStream()
            model.toast(getString(R.string.conn_error_title))
        }
    }

    override fun openSettings() {
        val anchor = hub.node(LibraryModel.KEY_SETTINGS)?.rect()
        startActivity(StreamSettings.launchIntent(this, anchor), ActivityOptionsCompat.makeCustomAnimation(this, 0, 0).toBundle())
    }

    override fun openHelp() {
        HelpLauncher.launchSetupGuide(this)
    }

    override fun openEolFaq() {
        HelpLauncher.launchGameStreamEolFaq(this)
    }
}
