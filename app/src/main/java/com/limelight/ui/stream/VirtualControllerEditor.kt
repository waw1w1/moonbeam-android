package com.limelight.ui.stream

import android.app.Dialog
import android.content.Context
import android.graphics.PixelFormat
import android.graphics.drawable.ColorDrawable
import android.media.AudioManager
import android.os.Handler
import android.os.Looper
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.View
import android.view.WindowManager
import android.widget.Button
import android.widget.FrameLayout
import androidx.activity.ComponentActivity
import androidx.activity.ComponentDialog
import androidx.activity.OnBackPressedCallback
import com.limelight.binding.input.StreamInputKeyState
import java.util.function.Consumer
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.calculatePan
import androidx.compose.foundation.gestures.calculateZoom
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxScope
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.absoluteOffset
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.sizeIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.PointerEventType
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.paneTitle
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.viewinterop.AndroidView
import androidx.core.view.WindowCompat
import androidx.core.view.WindowInsetsCompat
import androidx.core.view.WindowInsetsControllerCompat
import com.limelight.R
import com.limelight.binding.input.virtual_controller.VirtualController
import com.limelight.binding.input.virtual_controller.VirtualControllerConfigurationLoader
import com.limelight.preferences.PreferenceConfiguration
import com.limelight.ui.focus.FocusHub
import com.limelight.ui.focus.FocusLens
import com.limelight.ui.focus.Nav
import com.limelight.ui.focus.focusTarget
import com.limelight.ui.glass.tintGlass
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Motion
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.Type
import kotlin.math.abs
import kotlin.math.roundToInt

/** Shared editor for real and demo streams. Gameplay receives no events from its window. */
object VirtualControllerEditor {
    @JvmStatic
    fun alignDefaultGuide(controller: VirtualController, context: Context) {
        val cfg = PreferenceConfiguration.readPreferences(context)
        if (cfg.onlyL3R3 || !cfg.showGuideButton) return
        val prefs = context.getSharedPreferences(VirtualControllerConfigurationLoader.OSC_PREFERENCE, Context.MODE_PRIVATE)
        if (DefaultGuidePlacement.hasSavedPositions(prefs)) return
        val views = controller.elements
        if (views.size < 3) return
        // The original full layout adds BACK, START and optional GUIDE in that order at the end.
        fun bounds(params: FrameLayout.LayoutParams) = Rect(params.leftMargin.toFloat(), params.topMargin.toFloat(),
            (params.leftMargin + params.width).toFloat(), (params.topMargin + params.height).toFloat())
        val back = views[views.size - 3].layoutParams as FrameLayout.LayoutParams
        val start = views[views.size - 2].layoutParams as FrameLayout.LayoutParams
        val guide = views.last()
        val params = guide.layoutParams as FrameLayout.LayoutParams
        val position = DefaultGuidePlacement.correctedGuide(bounds(back), bounds(start), bounds(params)) ?: return
        params.leftMargin = position.left.roundToInt()
        guide.layoutParams = params
    }

    @JvmStatic
    fun show(activity: ComponentActivity, onSaved: Runnable, onClosed: Runnable): Dialog =
        show(activity, {}, {}, onSaved, onClosed)

    @JvmStatic
    fun show(
        activity: ComponentActivity,
        onKey: Consumer<KeyEvent>,
        onMotion: Consumer<MotionEvent>,
        onSaved: Runnable,
        onClosed: Runnable,
    ): Dialog {
        val draft = ControllerLayoutDraft(activity)
        val hub = FocusHub().apply {
            density = activity.resources.displayMetrics.density
            enterScope(EDITOR_SCOPE)
        }
        val dialog = EditorDialog(activity, draft, hub, onKey, onMotion)
        val content = ComposeView(dialog.context).apply {
            setContent {
                CompositionLocalProvider(LocalMotion provides Motion.from(activity)) {
                    EditorScreen(draft, hub, cancel = dialog::dismiss, save = {
                        draft.save()
                        try { onSaved.run() } finally { dialog.dismiss() }
                    })
                }
            }
        }
        dialog.setContentView(content)
        dialog.setOnDismissListener {
            dialog.clearStick()
            onClosed.run()
        }
        dialog.window?.apply {
            setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
            setFormat(PixelFormat.TRANSLUCENT)
            clearFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
            WindowCompat.setDecorFitsSystemWindows(this, false)
        }
        dialog.show()
        dialog.window?.apply {
            setLayout(WindowManager.LayoutParams.MATCH_PARENT, WindowManager.LayoutParams.MATCH_PARENT)
            WindowCompat.getInsetsController(this, decorView).apply {
                systemBarsBehavior = WindowInsetsControllerCompat.BEHAVIOR_SHOW_TRANSIENT_BARS_BY_SWIPE
                hide(WindowInsetsCompat.Type.systemBars())
            }
        }
        return dialog
    }

    @JvmStatic
    fun hideLegacyButton(layer: FrameLayout) {
        for (i in 0 until layer.childCount) {
            val child = layer.getChildAt(i)
            if (child is Button) child.visibility = View.GONE
        }
    }
}

private const val EDITOR_SCOPE = "controller-editor"
private const val MOVE_BUTTON = "editor:move"
private fun controlKey(id: Int) = "editor:control:$id"

private class EditorDialog(
    activity: ComponentActivity,
    private val draft: ControllerLayoutDraft,
    private val hub: FocusHub,
    private val onKey: Consumer<KeyEvent>,
    private val onMotion: Consumer<MotionEvent>,
) : ComponentDialog(activity, R.style.StreamTheme) {
    private val main = Handler(Looper.getMainLooper())
    private var stick: Nav? = null
    private val repeat = object : Runnable {
        override fun run() {
            val nav = stick ?: return
            navigate(nav)
            main.postDelayed(this, 130)
        }
    }

    init {
        setVolumeControlStream(AudioManager.STREAM_MUSIC)
        onBackPressedDispatcher.addCallback(this, object : OnBackPressedCallback(true) {
            override fun handleOnBackPressed() { navigate(Nav.Back) }
        })
    }

    fun clearStick() {
        stick = null
        main.removeCallbacks(repeat)
    }

    override fun dispatchKeyEvent(event: KeyEvent): Boolean {
        if (StreamInputKeyState.isSystemVolumeKey(event)) return super.dispatchKeyEvent(event)
        onKey.accept(event)
        val nav = when (event.keyCode) {
            KeyEvent.KEYCODE_DPAD_LEFT -> Nav.Left
            KeyEvent.KEYCODE_DPAD_RIGHT -> Nav.Right
            KeyEvent.KEYCODE_DPAD_UP -> Nav.Up
            KeyEvent.KEYCODE_DPAD_DOWN -> Nav.Down
            KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_ENTER,
            KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_SPACE -> Nav.Confirm
            KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BACK -> Nav.Back
            KeyEvent.KEYCODE_BUTTON_L1 -> Nav.Prev
            KeyEvent.KEYCODE_BUTTON_R1 -> Nav.Next
            else -> null
        }
        if (nav != null) {
            if (event.action == KeyEvent.ACTION_DOWN &&
                (event.repeatCount == 0 || nav in setOf(Nav.Left, Nav.Right, Nav.Up, Nav.Down))
            ) navigate(nav)
            return true
        }
        if (event.keyCode == KeyEvent.KEYCODE_Z && (event.isCtrlPressed || event.isMetaPressed)) {
            if (event.action == KeyEvent.ACTION_DOWN && event.repeatCount == 0) draft.undoLast()
            return true
        }
        return super.dispatchKeyEvent(event)
    }

    override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
        onMotion.accept(event)
        if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return super.dispatchGenericMotionEvent(event)
        fun axis(main: Int, hat: Int) = event.getAxisValue(main).let { if (abs(it) > 0.55f) it else event.getAxisValue(hat) }
        val x = axis(MotionEvent.AXIS_X, MotionEvent.AXIS_HAT_X)
        val y = axis(MotionEvent.AXIS_Y, MotionEvent.AXIS_HAT_Y)
        val nav = when {
            maxOf(abs(x), abs(y)) < 0.55f -> null
            abs(x) >= abs(y) -> if (x < 0) Nav.Left else Nav.Right
            y < 0 -> Nav.Up
            else -> Nav.Down
        }
        if (nav != stick) {
            clearStick()
            stick = nav
            if (nav != null) {
                navigate(nav)
                main.postDelayed(repeat, 340)
            }
        }
        return true
    }

    override fun onWindowFocusChanged(hasFocus: Boolean) {
        super.onWindowFocusChanged(hasFocus)
        if (!hasFocus) clearStick()
    }

    private fun navigate(nav: Nav) {
        hub.lensOn = true
        when (nav) {
            Nav.Back -> if (draft.active >= 0) draft.active = -1 else dismiss()
            Nav.Prev -> draft.mode = LayoutAdjustment.MOVE
            Nav.Next -> draft.mode = LayoutAdjustment.RESIZE
            else -> {
                val direction = when (nav) {
                    Nav.Left -> Offset(-1f, 0f)
                    Nav.Right -> Offset(1f, 0f)
                    Nav.Up -> Offset(0f, -1f)
                    Nav.Down -> Offset(0f, 1f)
                    else -> null
                }
                if (direction == null || !draft.step(direction)) hub.handle(nav)
            }
        }
    }
}

@Composable
private fun EditorScreen(draft: ControllerLayoutDraft, hub: FocusHub, cancel: () -> Unit, save: () -> Unit) {
    val density = LocalDensity.current
    val title = stringResource(R.string.osc_editor_title)
    LaunchedEffect(hub) {
        withFrameNanos { }
        hub.setFocus(MOVE_BUTTON, scroll = false)
    }
    Box(Modifier.fillMaxSize().background(Color(0xA304060B)).onSizeChanged(draft::setViewport)
        .semantics { paneTitle = title }.editGestures(draft, hub)) {
        Canvas(Modifier.fillMaxSize()) {
            val spacing = 24.dp.toPx()
            var line = spacing
            while (line < size.width) {
                drawLine(Color.White.copy(alpha = 0.10f), Offset(line, 0f), Offset(line, size.height))
                line += spacing
            }
            line = spacing
            while (line < size.height) {
                drawLine(Color.White.copy(alpha = 0.10f), Offset(0f, line), Offset(size.width, line))
                line += spacing
            }
        }
        AndroidView(factory = { draft.preview }, modifier = Modifier.fillMaxSize())
        draft.positions.forEachIndexed { index, rect ->
            key(draft.stableId(index)) {
                var control = Modifier.absoluteOffset { IntOffset(rect.left.roundToInt(), rect.top.roundToInt()) }
                    .size(with(density) { rect.width.toDp() }, with(density) { rect.height.toDp() })
                if (draft.active == index) control = control.border(2.dp, Palette.Accent, RoundedCornerShape(14.dp))
                Box(control)

                val touchTarget = with(density) { 48.dp.toPx() }
                val w = maxOf(touchTarget, rect.width)
                val h = maxOf(touchTarget, rect.height)
                val label = draft.label(index)
                val activate = {
                    if (draft.active == index) {
                        val next = draft.hitTest(rect.center, cycleAfter = index)?.takeUnless { it == index }
                        draft.active = next ?: -1
                        if (next != null) hub.setFocus(controlKey(draft.stableId(next)), scroll = false)
                    } else draft.active = index
                }
                val controlKey = controlKey(draft.stableId(index))
                Box(Modifier
                    .absoluteOffset { IntOffset((rect.center.x - w / 2).roundToInt(), (rect.center.y - h / 2).roundToInt()) }
                    .size(with(density) { w.toDp() }, with(density) { h.toDp() })
                    .focusTarget(hub, controlKey, EDITOR_SCOPE, radius = 14.dp, clickable = false, onActivate = activate)
                    .semantics {
                        contentDescription = label
                        role = Role.Button
                        selected = draft.active == index
                        onClick { hub.setFocus(controlKey, false); activate(); true }
                    })
            }
        }
        Canvas(Modifier.fillMaxSize()) {
            val guide = draft.guides
            val color = Palette.Accent.copy(alpha = 0.85f)
            if (guide.x.isFinite()) drawLine(color, Offset(guide.x, 0f), Offset(guide.x, size.height), 1.dp.toPx())
            if (guide.y.isFinite()) drawLine(color, Offset(0f, guide.y), Offset(size.width, guide.y), 1.dp.toPx())
        }
        EditorBars(draft, hub, cancel, save)
        FocusLens(hub, Offset.Zero, null, coverRect = { it })
    }
}

private fun Modifier.editGestures(draft: ControllerLayoutDraft, hub: FocusHub): Modifier =
    pointerInput(draft, hub) {
        awaitEachGesture {
            val first = awaitFirstDown()
            val previouslySelected = draft.active
            val index = draft.hitTest(first.position, preferred = previouslySelected)
                ?: previouslySelected.takeIf { it >= 0 } ?: return@awaitEachGesture
            hub.setFocus(controlKey(draft.stableId(index)), scroll = false)
            hub.touched()
            draft.active = index
            first.consume()
            val from = draft.beginGesture(index)
            val resizeMode = draft.mode == LayoutAdjustment.RESIZE
            var multiTouch = false
            var pan = Offset.Zero
            var zoom = 1f
            var moved = false
            try {
                do {
                    val event = awaitPointerEvent()
                    val fingers = event.changes.count { it.pressed }
                    pan += event.calculatePan()
                    if (fingers > 1) {
                        multiTouch = true
                        zoom *= event.calculateZoom()
                    }
                    if (fingers > 1 || pan.getDistance() > 3.dp.toPx()) moved = true
                    if (moved) {
                        val dragScale = 1 + (pan.x + pan.y) / (from.width + from.height) * 2
                        val scaling = multiTouch || resizeMode
                        draft.updateGesture(index, from, if (resizeMode && !multiTouch) Offset.Zero else pan,
                            if (multiTouch) zoom else dragScale, scaling)
                        event.changes.forEach { it.consume() }
                    }
                } while (fingers > 0)
            } finally {
                draft.finishGesture()
            }
            if (!moved && previouslySelected == index) {
                val next = draft.hitTest(first.position, cycleAfter = index)
                if (next != null && next != index) {
                    draft.active = next
                    hub.setFocus(controlKey(draft.stableId(next)), scroll = false)
                }
            }
        }
    }.pointerInput(draft, hub) {
        awaitPointerEventScope {
            while (true) {
                val event = awaitPointerEvent()
                val pointer = event.changes.firstOrNull() ?: continue
                if (event.type == PointerEventType.Scroll && pointer.scrollDelta.y != 0f) {
                    val index = draft.hitTest(pointer.position) ?: continue
                    hub.setFocus(controlKey(draft.stableId(index)), scroll = false)
                    draft.resizeWithWheel(index, pointer.scrollDelta.y)
                    pointer.consume()
                }
            }
        }
    }

@OptIn(ExperimentalLayoutApi::class)
@Composable
private fun BoxScope.EditorBars(draft: ControllerLayoutDraft, hub: FocusHub, cancel: () -> Unit, save: () -> Unit) {
    val toolbar = Modifier.windowInsetsPadding(WindowInsets.displayCutout).padding(horizontal = 16.dp, vertical = 12.dp)
    Column(Modifier.align(Alignment.TopCenter).fillMaxWidth().then(toolbar), horizontalAlignment = Alignment.CenterHorizontally) {
        FlowRow(
            Modifier.tintGlass({ Palette.StreamTint.copy(alpha = 0.90f) }, { 26.dp }).padding(4.dp),
            horizontalArrangement = Arrangement.spacedBy(4.dp, Alignment.CenterHorizontally),
            verticalArrangement = Arrangement.spacedBy(4.dp),
        ) {
            EditorButton(hub, MOVE_BUTTON, stringResource(R.string.osc_editor_move), selected = draft.mode == LayoutAdjustment.MOVE) {
                draft.mode = LayoutAdjustment.MOVE
            }
            EditorButton(hub, "editor:resize", stringResource(R.string.osc_editor_resize), selected = draft.mode == LayoutAdjustment.RESIZE) {
                draft.mode = LayoutAdjustment.RESIZE
            }
            EditorButton(hub, "editor:undo", stringResource(R.string.osc_editor_undo), enabled = draft.canUndo, action = draft::undoLast)
            EditorButton(hub, "editor:defaults", stringResource(R.string.osc_editor_default), action = draft::restoreDefaults)
            EditorButton(hub, "editor:cancel", stringResource(android.R.string.cancel), action = cancel)
            EditorButton(hub, "editor:save", stringResource(R.string.osc_editor_save), primary = true, action = save)
        }
        val message = if (draft.active in draft.positions.indices) {
            stringResource(
                if (draft.mode == LayoutAdjustment.MOVE) R.string.osc_editor_moving else R.string.osc_editor_resizing,
                draft.label(draft.active),
            )
        } else stringResource(R.string.osc_editor_help)
        BasicText(message, Modifier.padding(vertical = 8.dp, horizontal = 12.dp), style = Type.Caption.copy(color = Color.White))
    }
}

@Composable
private fun EditorButton(hub: FocusHub, key: String, label: String, selected: Boolean = false,
                         enabled: Boolean = true, primary: Boolean = false, action: () -> Unit) {
    val shape = RoundedCornerShape(22.dp)
    val color = when {
        primary -> Palette.PrimaryFill
        selected -> Palette.PaperAccent.copy(alpha = 0.18f)
        else -> Color.Transparent
    }
    Box(
        Modifier.sizeIn(minWidth = 48.dp, minHeight = 48.dp)
            .background(color, shape)
            .focusTarget(hub, key, EDITOR_SCOPE, radius = 22.dp, enabled = enabled, onActivate = action)
            .semantics { if (selected) this.selected = true }
            .padding(horizontal = 14.dp),
        contentAlignment = Alignment.Center,
    ) {
        BasicText(label, style = Type.Button.copy(color = when {
            primary -> Palette.OnAccent
            !enabled -> Palette.Ink2.copy(alpha = 0.55f)
            else -> Palette.Ink
        }))
    }
}
