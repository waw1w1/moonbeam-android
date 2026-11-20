package com.limelight.preferences

import android.annotation.SuppressLint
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
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.ui.platform.ComposeView
import androidx.core.view.WindowCompat
import com.limelight.ui.focus.FocusHub
import com.limelight.ui.focus.Nav
import com.limelight.ui.library.LibraryActivity
import com.limelight.ui.settings.SettingsScreen
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.rememberMotion
import com.limelight.utils.UiHelper

/** Retains the original activity component for every existing settings entry point. */
class StreamSettings : ComponentActivity() {
    private val hub = FocusHub()
    private var editingSearch = false
    private var stopEditing: () -> Unit = {}

    override fun onCreate(savedInstanceState: Bundle?) {
        enableEdgeToEdge()
        super.onCreate(savedInstanceState)
        UiHelper.setLocale(this)
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightStatusBars = false
        WindowCompat.getInsetsController(window, window.decorView).isAppearanceLightNavigationBars = false
        // Keep native focus across pointer-to-controller transitions so Android delivers the first direction key.
        val content = ComposeView(this).apply {
            isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
        }
        content.setContent {
            CompositionLocalProvider(LocalMotion provides rememberMotion(this)) {
                SettingsScreen(this, hub, onEditingSearch = { editing ->
                    editingSearch = editing
                    if (!editing) {
                        content.post { if (!editingSearch) content.requestFocus() }
                    }
                }) { stopEditing = it }
            }
        }
        setContentView(content)
        content.requestFocus()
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
