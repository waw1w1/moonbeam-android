package com.limelight.preferences

import android.annotation.SuppressLint
import android.app.Activity
import android.app.LocaleManager
import android.content.ActivityNotFoundException
import android.content.Intent
import android.net.Uri
import android.os.Build
import android.os.Bundle
import android.provider.Settings
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import androidx.activity.ComponentActivity
import androidx.activity.enableEdgeToEdge
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.drawWithContent
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.RoundRect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.drawscope.clipPath
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.unit.dp
import androidx.core.view.WindowCompat
import com.limelight.ui.focus.FocusHub
import com.limelight.ui.focus.Nav
import com.limelight.ui.library.LibraryActivity
import com.limelight.ui.settings.SettingsScreen
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.rememberMotion
import com.limelight.utils.UiHelper

/** Retains the original activity component for every existing settings entry point. */
class StreamSettings : ComponentActivity() {
    private val hub = FocusHub()
    private var editingSearch = false
    private var stopEditing: () -> Unit = {}
    private var closeWithMotion: (() -> Unit)? = null

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        UiHelper.setLocale(this)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = true
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = true
        // Keep native focus across pointer-to-controller transitions so Android delivers the first direction key.
        val content = ComposeView(this).apply {
            isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        }
        val anchor = intent.getFloatArrayExtra(EXTRA_REVEAL_ANCHOR)?.takeIf { it.size == 4 }
        if (anchor != null && Build.VERSION.SDK_INT >= 34) {
            overrideActivityTransition(Activity.OVERRIDE_TRANSITION_CLOSE, 0, 0)
        }
        content.setContent {
            val motion = rememberMotion(this)
            CompositionLocalProvider(LocalMotion provides motion) {
                val animated = anchor != null && !motion.reduced
                var exiting by remember { mutableStateOf(false) }
                val progress = remember { Animatable(if (animated && savedInstanceState == null) 0f else 1f) }
                SideEffect { closeWithMotion = if (animated) ({ exiting = true }) else null }
                LaunchedEffect(exiting, animated) {
                    if (exiting) {
                        progress.animateTo(0f, motion.water(325))
                        finishImmediately()
                    } else if (progress.value < 1f) progress.animateTo(1f, motion.water(420))
                }
                val reveal = if (anchor == null) Modifier else Modifier.drawWithContent {
                    val fraction = progress.value
                    if (fraction >= 1f) {
                        drawContent()
                    } else {
                        val start = Rect(anchor[0] * size.width, anchor[1] * size.height, anchor[2] * size.width, anchor[3] * size.height)
                        val frame = lerp(start, Rect(0f, 0f, size.width, size.height), fraction)
                        val outline = Path().apply { addRoundRect(RoundRect(frame, CornerRadius(24.dp.toPx() * (1f - fraction)))) }
                        clipPath(outline) {
                            drawRect(Palette.Stage)
                            this@drawWithContent.drawContent()
                        }
                    }
                }
                Box(Modifier.fillMaxSize().then(reveal)) {
                    Box(Modifier.fillMaxSize().graphicsLayer { alpha = ((progress.value - .28f) / .72f).coerceIn(0f, 1f) }) {
                        SettingsScreen(this@StreamSettings, hub, onEditingSearch = { editing ->
                            editingSearch = editing
                            if (!editing) content.post { if (!editingSearch) content.requestFocus() }
                        }) { stopEditing = it }
                    }
                }
            }
        }
        setContentView(content)
        content.requestFocus()
    }

    override fun finish() {
        closeWithMotion?.invoke() ?: finishImmediately()
    }

    @Suppress("DEPRECATION")
    private fun finishImmediately() {
        super.finish()
        if (Build.VERSION.SDK_INT < 34 && intent.hasExtra(EXTRA_REVEAL_ANCHOR)) overridePendingTransition(0, 0)
    }

    companion object {
        private const val EXTRA_REVEAL_ANCHOR = "settings.revealAnchor"

        internal fun launchIntent(activity: Activity, anchor: Rect?): Intent = Intent(activity, StreamSettings::class.java).apply {
            val decor = activity.window.decorView
            if (anchor != null && decor.width > 0 && decor.height > 0) {
                putExtra(EXTRA_REVEAL_ANCHOR, floatArrayOf(anchor.left / decor.width, anchor.top / decor.height,
                    anchor.right / decor.width, anchor.bottom / decor.height))
            }
        }
    }

    override fun dispatchTouchEvent(event: MotionEvent): Boolean {
        if (event.actionMasked == MotionEvent.ACTION_DOWN && event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN) &&
            event.getToolType(0) != MotionEvent.TOOL_TYPE_MOUSE
        ) hub.touched()
        return super.dispatchTouchEvent(event)
    }

    // Activity owns both physical-key dispatch and the Compose focus lens.
    @SuppressLint("RestrictedApi")
    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        val nav = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_UP -> Nav.Up
            KeyEvent.KEYCODE_DPAD_DOWN -> Nav.Down
            KeyEvent.KEYCODE_DPAD_LEFT -> Nav.Left
            KeyEvent.KEYCODE_DPAD_RIGHT -> Nav.Right
            KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_DPAD_CENTER,
            KeyEvent.KEYCODE_SPACE, KeyEvent.KEYCODE_BUTTON_A -> Nav.Confirm
            KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> Nav.Back
            KeyEvent.KEYCODE_TAB -> if (event.isShiftPressed) Nav.Up else Nav.Down
            KeyEvent.KEYCODE_BUTTON_L1, KeyEvent.KEYCODE_PAGE_UP -> Nav.Up
            KeyEvent.KEYCODE_BUTTON_R1, KeyEvent.KEYCODE_PAGE_DOWN -> Nav.Down
            else -> return super.dispatchKeyEvent(event)
        }
        if (editingSearch && nav != Nav.Back && event.keyCode != KeyEvent.KEYCODE_BUTTON_A &&
            event.keyCode != KeyEvent.KEYCODE_TAB &&
            !(event.isFromSource(InputDevice.SOURCE_GAMEPAD) || event.isFromSource(InputDevice.SOURCE_JOYSTICK))
        ) return super.dispatchKeyEvent(event)
        if (event.action == KeyEvent.ACTION_DOWN && (event.repeatCount == 0 || nav !in setOf(Nav.Confirm, Nav.Back))) {
            hub.lensOn = true
            if (editingSearch) {
                stopEditing()
                if (nav == Nav.Back || nav == Nav.Confirm) return true
            }
            if (nav == Nav.Back) onBackPressedDispatcher.onBackPressed() else hub.handle(nav)
        }
        return true
    }

    internal fun openSystemLanguageSettings(): Boolean {
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.TIRAMISU) return false
        val intent = Intent(Settings.ACTION_APP_LOCALE_SETTINGS, Uri.fromParts("package", packageName, null))
            .addCategory(Intent.CATEGORY_DEFAULT)
        return try {
            startActivity(intent)
            true
        } catch (_: ActivityNotFoundException) {
            false
        }
    }

    internal fun applyLanguageChange() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            UiHelper.setLocale(this)
        } else {
            startActivity(Intent(this, LibraryActivity::class.java)
                .addFlags(Intent.FLAG_ACTIVITY_CLEAR_TASK or Intent.FLAG_ACTIVITY_NEW_TASK))
            finish()
        }
    }

    internal fun applicationLanguage(): String? = if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
        getSystemService(LocaleManager::class.java)?.applicationLocales?.get(0)?.getDisplayName()
    } else null
}
