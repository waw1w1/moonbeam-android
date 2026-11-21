package com.limelight.ui.glass

import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.runtime.remember
import android.app.Activity
import android.app.Dialog
import android.graphics.drawable.ColorDrawable
import android.view.InputDevice
import android.view.KeyEvent
import android.view.MotionEvent
import android.view.ViewGroup
import android.view.ViewGroup.LayoutParams.MATCH_PARENT
import android.view.ViewGroup.LayoutParams.WRAP_CONTENT
import android.view.Window
import android.view.WindowManager
import androidx.activity.ComponentDialog
import androidx.compose.animation.core.LinearEasing
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.ComposeView
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.unit.dp
import androidx.lifecycle.DefaultLifecycleObserver
import androidx.lifecycle.LifecycleOwner
import com.limelight.R
import com.limelight.ui.focus.FocusHub
import com.limelight.ui.focus.FocusLens
import com.limelight.ui.focus.Nav
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Motion
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.Type
import com.limelight.utils.HelpLauncher

/** Small modal windows for the shortcut and the library's decoder warning. */
object GlassDialogs {
    private const val Scope = "dialog"

    private data class Action(val label: Int, val primary: Boolean = false, val invoke: Runnable)

    @JvmStatic
    fun loading(activity: Activity, title: CharSequence, message: CharSequence, onCancel: Runnable?): Dialog? =
        show(activity, title, message, onCancel?.let { listOf(Action(android.R.string.cancel, invoke = it)) }.orEmpty(),
            loading = true, onCancel = onCancel)

    @JvmStatic
    fun message(activity: Activity, title: CharSequence, message: CharSequence, acknowledge: Runnable, onClosed: Runnable?): Dialog? =
        show(activity, title, message, listOf(
            Action(android.R.string.ok, primary = true, invoke = acknowledge),
            Action(R.string.help) {
                acknowledge.run()
                HelpLauncher.launchTroubleshooting(activity)
            },
        ), onClosed = onClosed)

    @JvmStatic
    fun confirmQuit(activity: Activity, onYes: Runnable, onNo: Runnable): Dialog? =
        show(activity, null, activity.getText(R.string.applist_quit_confirmation),
            listOf(Action(R.string.no, invoke = onNo), Action(R.string.yes, primary = true, invoke = onYes)),
            outsideCancel = true, onCancel = onNo)

    private fun show(
        activity: Activity,
        title: CharSequence?,
        message: CharSequence,
        actions: List<Action>,
        loading: Boolean = false,
        outsideCancel: Boolean = false,
        onCancel: Runnable? = null,
        onClosed: Runnable? = null,
    ): Dialog? {
        if (activity.isFinishing || activity.isDestroyed) return null
        val hub = FocusHub()
        val dialog = object : ComponentDialog(activity) {
            private var stickDirection: Nav? = null

            override fun dispatchKeyEvent(event: KeyEvent): Boolean {
                val nav = when (event.keyCode) {
                    KeyEvent.KEYCODE_DPAD_UP -> Nav.Up
                    KeyEvent.KEYCODE_DPAD_DOWN -> Nav.Down
                    KeyEvent.KEYCODE_DPAD_LEFT -> Nav.Left
                    KeyEvent.KEYCODE_DPAD_RIGHT -> Nav.Right
                    KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_ENTER, KeyEvent.KEYCODE_NUMPAD_ENTER,
                    KeyEvent.KEYCODE_DPAD_CENTER, KeyEvent.KEYCODE_SPACE -> Nav.Confirm
                    KeyEvent.KEYCODE_TAB -> if (event.isShiftPressed) Nav.Up else Nav.Down
                    KeyEvent.KEYCODE_ESCAPE, KeyEvent.KEYCODE_BUTTON_B -> Nav.Back
                    else -> return super.dispatchKeyEvent(event)
                }
                if (event.action == KeyEvent.ACTION_DOWN && (event.repeatCount == 0 || nav != Nav.Confirm)) {
                    if (nav == Nav.Back) {
                        if (onCancel != null) cancel()
                    } else navigate(hub, actions, nav)
                }
                return true
            }

            override fun dispatchGenericMotionEvent(event: MotionEvent): Boolean {
                if (!event.isFromSource(InputDevice.SOURCE_JOYSTICK)) return super.dispatchGenericMotionEvent(event)
                val stickY = event.getAxisValue(MotionEvent.AXIS_Y)
                val hatY = event.getAxisValue(MotionEvent.AXIS_HAT_Y)
                val nav = when {
                    stickY < -.55f || hatY < -.5f -> Nav.Up
                    stickY > .55f || hatY > .5f -> Nav.Down
                    else -> null
                }
                if (nav != null && nav != stickDirection) navigate(hub, actions, nav)
                stickDirection = nav
                return true
            }
        }
        dialog.requestWindowFeature(Window.FEATURE_NO_TITLE)
        dialog.setCancelable(onCancel != null)
        dialog.setCanceledOnTouchOutside(outsideCancel)
        dialog.setOnCancelListener { onCancel?.run() }
        val owner = activity as? LifecycleOwner
        val observer = object : DefaultLifecycleObserver {
            override fun onDestroy(owner: LifecycleOwner) { dialog.dismiss() }
        }
        val content = ComposeView(activity).apply {
            isFocusableInTouchMode = true
            descendantFocusability = ViewGroup.FOCUS_BEFORE_DESCENDANTS
            setContent {
                CompositionLocalProvider(LocalMotion provides Motion.from(activity)) {
                    ModalContent(hub, actions.firstOrNull()?.label, title?.toString(), message.toString(), loading) {
                        for (action in actions) {
                            Pill(hub, action.label, Scope, activity.getString(action.label),
                                if (action.primary) PillStyle.Primary else PillStyle.Glass,
                                modifier = Modifier.fillMaxWidth()) {
                                if (!dialog.isShowing) return@Pill
                                dialog.dismiss()
                                action.invoke.run()
                            }
                        }
                    }
                }
            }
        }
        dialog.setOnDismissListener {
            owner?.lifecycle?.removeObserver(observer)
            onClosed?.run()
        }
        owner?.lifecycle?.addObserver(observer)
        dialog.setContentView(content)
        dialog.window?.setBackgroundDrawable(ColorDrawable(android.graphics.Color.TRANSPARENT))
        dialog.window?.addFlags(WindowManager.LayoutParams.FLAG_DIM_BEHIND)
        dialog.window?.setDimAmount(0.6f)
        dialog.show()
        dialog.window?.setLayout(MATCH_PARENT, WRAP_CONTENT)
        content.requestFocus()
        return dialog
    }

    private fun navigate(hub: FocusHub, actions: List<Action>, nav: Nav) {
        if (actions.isEmpty()) return
        if (nav == Nav.Up || nav == Nav.Down) {
            val current = actions.indexOfFirst { it.label == hub.current }.coerceAtLeast(0)
            val step = if (nav == Nav.Up) -1 else 1
            hub.lensOn = true
            hub.setFocus(actions[(current + step).coerceIn(actions.indices)].label)
        } else hub.handle(nav)
    }

    @Composable
    private fun ModalContent(hub: FocusHub, initialFocus: Int?, title: String?, message: String, loading: Boolean,
                             actions: @Composable () -> Unit) {
        val density = LocalDensity.current.density
        val maxHeight = (LocalConfiguration.current.screenHeightDp * 0.86f).dp
        SideEffect { hub.density = density }
        LaunchedEffect(hub) { hub.enterScope(Scope, initialFocus) }
        val motion = LocalMotion.current
        val entrance = remember { androidx.compose.animation.core.Animatable(if (motion.reduced) 1f else 0.92f) }
        LaunchedEffect(entrance) { entrance.animateTo(1f, motion.spring(com.limelight.ui.theme.Springs.GlassSlide)) }
        Box(Modifier.fillMaxWidth().graphicsLayer { scaleX = entrance.value; scaleY = entrance.value }) {
            Column(Modifier.align(Alignment.Center).onGloballyPositioned {
                if (hub.current == null && initialFocus != null) hub.setFocus(initialFocus, scroll = false)
            }.padding(16.dp).widthIn(max = 460.dp).fillMaxWidth().heightIn(max = maxHeight)
                .tintGlass({ Palette.LibraryTintNoBlur }, { 28.dp }).verticalScroll(rememberScrollState()).padding(20.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp)) {
                if (title != null) BasicText(title, Modifier.semantics { heading() }, style = Type.Title)
                BasicText(message, style = Type.Body)
                if (loading) Progress()
                actions()
            }
            Box(Modifier.matchParentSize()) {
                FocusLens(hub, Offset.Zero, null, coverRect = { it }, elevated = true)
            }
        }
    }

    @Composable
    private fun Progress() {
        val angle = if (LocalMotion.current.reduced) null else rememberInfiniteTransition(label = "loading").animateFloat(
            initialValue = 0f, targetValue = 360f, animationSpec = infiniteRepeatable(tween(950, easing = LinearEasing)), label = "arc",
        )
        Canvas(Modifier.size(24.dp).semantics { progressBarRangeInfo = ProgressBarRangeInfo.Indeterminate }) {
            val stroke = Stroke(width = 3.dp.toPx(), cap = StrokeCap.Round)
            drawCircle(Palette.Ink2.copy(alpha = 0.24f), radius = size.minDimension / 2 - stroke.width / 2, style = stroke)
            drawArc(Palette.Accent, angle?.value ?: 0f, 100f, useCenter = false, style = stroke)
        }
    }
}
