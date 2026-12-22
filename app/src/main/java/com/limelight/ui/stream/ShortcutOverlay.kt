package com.limelight.ui.stream

import android.view.KeyEvent
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.horizontalScroll
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.text.TextAutoSize
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.geometry.lerp
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalLayoutDirection
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.unit.*
import com.limelight.R
import com.limelight.clientText
import com.limelight.ui.glass.clearGlass
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.Type
import com.limelight.ui.theme.Springs
import kotlin.math.*

private val KeyTint = Color(0x42101825)
private val ActiveTint = Color(0x99577FB2)

@Composable
internal fun BoxWithConstraintsScope.ShortcutOverlay(
    keys: StreamShortcuts, orbFrame: Rect, panel: Boolean, right: Boolean, radius: Float, root: Offset,
    onPanel: (Offset, Float) -> Unit,
) {
    val motion = LocalMotion.current
    val orb = orbFrame.center
    val wheel by animateFloatAsState(if (keys.wheel) 1f else 0f,
        motion.spring(if (keys.wheel) Springs.OrbShow else Springs.IslandHeight), label = "wheel")
    val keyboard by animateFloatAsState(if (keys.keyboard) 1f else 0f,
        motion.spring(if (keys.keyboard) Springs.HostOpen else Springs.IslandHeight), label = "pc-keys")
    if (wheel > .001f || keys.wheel) {
        DisposableEffect(keys) {
            keys.wheelVisible = true
            onDispose { keys.wheelVisible = false }
        }
        // Keep the closing arc independent of the island expanding from its last button.
        var departure by remember { mutableStateOf(orb) }
        if (keys.wheel) SideEffect { departure = orb }
        val pivot = if (panel || keys.keyboard) departure else orb
        val sourceWeight by animateFloatAsState(if (keys.wheel) 1f else 0f,
            motion.ease(180), label = "wheel-source")
        val start = if (keys.wheelSource.isEmpty) pivot
            else pivot + (keys.wheelSource.center - root - pivot) * sourceWeight
        val density = LocalDensity.current
        val h = constraints.maxHeight.toFloat()
        val size = radius * .42f
        val side = if (right) -1 else 1
        val center = Offset(pivot.x, pivot.y.coerceIn(radius * 1.25f, h - radius * 1.25f))
        if (keys.wheel) {
            Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, null) { keys.dismiss() })
        }
        val labels = keys.slots.map { it.keyLabel() } +
            listOf(clientText(R.array.wheel_keyboard), clientText(R.array.wheel_panel))
        labels.forEachIndexed { i, label ->
            val angle = Math.PI * (i / 7.0 - .5)
            val target = center + Offset(side * radius * cos(angle).toFloat(), radius * sin(angle).toFloat())
            // A single reversible spring drives the fan. The outer buttons trail the middle slightly.
            val travel = if (wheel <= 1f) wheel - abs(i - 3.5f) * .17f * wheel * (1f - wheel)
                else 1f + (wheel - 1f) * .45f
            val pos = start + (target - start) * travel
            val editable = i < keys.slots.size
            val active = editable && keys.slots[i].all { it in keys.held }
            val press by animateFloatAsState(if (active) .88f else 1f, motion.spring(Springs.OrbShow), label = "press")
            val source = Rect(root + pos - Offset(size / 2, size / 2), androidx.compose.ui.geometry.Size(size, size))
            val action = when {
                !keys.wheel -> Modifier
                editable && !keys.choosingSlot -> Modifier.liveKey(keys, i, false,
                    down = { keys.pressSlot(i) }, up = { keys.releaseSlot() })
                else -> Modifier.clickable(role = Role.Button) {
                    when {
                        editable -> keys.openKeyboard(i, source)
                        i == keys.slots.size -> keys.openKeyboard(source = source)
                        else -> onPanel(pos, size)
                    }
                }
            }
            Box(Modifier.absoluteOffset { IntOffset((pos.x - size / 2).roundToInt(), (pos.y - size / 2).roundToInt()) }
                .size(with(density) { size.toDp() })
                .graphicsLayer {
                    alpha = (travel * 2f).coerceIn(0f, 1f)
                    scaleX = (.52f + .48f * travel) * press
                    scaleY = scaleX
                }
                .clearGlass({ 48.dp }, if (active || (editable && keys.choosingSlot)) ActiveTint else KeyTint)
                .then(action), contentAlignment = Alignment.Center) {
                BasicText(label, Modifier.padding(3.dp).graphicsLayer { alpha = ((travel - .45f) * 2.5f).coerceIn(0f, 1f) },
                    autoSize = TextAutoSize.StepBased(8.sp, 14.sp),
                    style = Type.style(14.sp, FontWeight.SemiBold).onVideo().copy(textAlign = TextAlign.Center),
                    maxLines = 3)
            }
        }
        val editWidth = minOf(radius * .52f, with(density) { 76.dp.toPx() })
        val editHeight = minOf(radius * .36f, with(density) { 44.dp.toPx() })
        val editPos = start + (center + Offset(side * radius * .5f, 0f) - start) * wheel
        Box(Modifier.absoluteOffset {
            IntOffset((editPos.x - editWidth / 2).roundToInt(), (editPos.y - editHeight / 2).roundToInt())
        }.size(with(density) { editWidth.toDp() }, with(density) { editHeight.toDp() })
            .graphicsLayer { alpha = ((wheel - .55f) * 3f).coerceIn(0f, 1f) }
            .clearGlass({ 22.dp }, KeyTint)
            .clickable(enabled = keys.wheel && keys.held.isEmpty()) { keys.choosingSlot = !keys.choosingSlot },
            contentAlignment = Alignment.Center) {
            BasicText(clientText(if (keys.choosingSlot) R.array.wheel_cancel else R.array.wheel_edit),
                style = Type.Caption.onVideo())
        }
    }
    if (keyboard > .001f || keys.keyboard) {
        DisposableEffect(keys) { onDispose { keys.bounds = Rect.Zero } }
        val unit = ((maxWidth - 16.dp) / KeyboardWidth).coerceIn(36.dp, 66.dp)
        val row = ((maxHeight * .65f - 52.dp) / KeyboardHeight).coerceIn(26.dp, unit)
        val scrollable = unit * KeyboardWidth > maxWidth - 16.dp
        val scroll = rememberScrollState()
        CompositionLocalProvider(LocalLayoutDirection provides LayoutDirection.Ltr) {
            var destination by remember { mutableStateOf(Rect.Zero) }
            Box(Modifier.align(Alignment.BottomCenter).navigationBarsPadding().padding(4.dp)
                .widthIn(max = unit * KeyboardWidth + 8.dp)
                .onGloballyPositioned { destination = it.boundsInRoot() }) {
                // Follow the orb as it settles back to its saved position, even when
                // the user closes the keyboard partway through its opening spring.
                val sourceWeight by animateFloatAsState(if (keys.keyboard) 1f else 0f,
                    motion.ease(180), label = "keyboard-source")
                val home = orbFrame.translate(root)
                val source = if (keys.keyboardSource.isEmpty) home else lerp(home, keys.keyboardSource, sourceWeight)
                val p = keyboard.coerceIn(0f, 1f)
                val content = ((p - .48f) / .46f).coerceIn(0f, 1f)
                val frame = if (source.isEmpty || destination.isEmpty || motion.reduced) destination
                    else lerp(source, destination, p)
                val bounce = (keyboard - p) * .44f
                val offset = frame.topLeft - destination.topLeft
                SideEffect { keys.bounds = frame }
                val corner = with(LocalDensity.current) { (frame.minDimension * .5f).toDp() }
                // Resize only the glass rim. Scaling it would flatten the circular source.
                // The 104 keys keep their final layout throughout the transition.
                Box(Modifier.matchParentSize().layout { measurable, constraints ->
                    val rim = measurable.measure(Constraints.fixed(
                        frame.width.roundToInt().coerceAtLeast(1), frame.height.roundToInt().coerceAtLeast(1)))
                    layout(constraints.maxWidth, constraints.maxHeight) {
                        rim.place(offset.x.roundToInt(), offset.y.roundToInt())
                    }
                }.graphicsLayer {
                    alpha = (p * 4f).coerceIn(0f, 1f)
                    scaleX = 1f + bounce
                    scaleY = 1f + bounce
                }.clearGlass({ corner * (1f - p) + 20.dp * p }, Color(0x59101825)))
                Column(Modifier.graphicsLayer {
                    alpha = content
                    translationX = frame.center.x - destination.center.x
                    translationY = frame.center.y - destination.center.y
                    scaleX = frame.width / size.width.coerceAtLeast(1f) + bounce
                    scaleY = frame.height / size.height.coerceAtLeast(1f) + bounce
                }.padding(4.dp)) {
                    KeyboardHeader(keys)
                    Box(Modifier.horizontalScroll(scroll)) {
                        Box(Modifier.size(unit * KeyboardWidth, row * KeyboardHeight)) {
                            val shift = keys.held.any { it == KeyEvent.KEYCODE_SHIFT_LEFT || it == KeyEvent.KEYCODE_SHIFT_RIGHT }
                            pcKeys.values.forEach { key ->
                                KeyCap(keys, key, shift, scrollable, Modifier
                                    .offset(unit * key.x, row * key.y)
                                    .size(unit * key.width, row * key.height))
                            }
                        }
                    }
                }
            }
        }
    }
}

@Composable
private fun KeyboardHeader(keys: StreamShortcuts) {
    val editing = keys.editing
    Row(Modifier.fillMaxWidth().height(40.dp).padding(horizontal = 6.dp),
        verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
        val modifiers = keys.held.filter { modifierBit(it) != 0 }
        val title = when {
            editing >= 0 -> keys.slots[editing].keyLabel() + "  →  " +
                keys.draft.keyLabel().ifEmpty { clientText(R.array.wheel_pick) }
            modifiers.isNotEmpty() -> modifiers.keyLabel()
            else -> clientText(R.array.wheel_pc)
        }
        BasicText(title, Modifier.weight(1f), style = Type.Small.onVideo(), maxLines = 2)
        if (editing >= 0) {
            HeaderAction(R.array.wheel_reset) { keys.save(reset = true) }
            HeaderAction(R.array.wheel_save, keys.draft.isNotEmpty()) { keys.save() }
        }
        HeaderAction(R.array.wheel_close) { keys.dismiss() }
    }
}

@Composable
private fun HeaderAction(label: Int, enabled: Boolean = true, action: () -> Unit) {
    Box(Modifier.height(36.dp).clearGlass({ 16.dp }).clickable(enabled = enabled, onClick = action)
        .padding(horizontal = 12.dp), contentAlignment = Alignment.Center) {
        BasicText(clientText(label), style = Type.Small.onVideo(if (enabled) Palette.VideoInk else Palette.VideoSecondary))
    }
}

@Composable
private fun KeyCap(keys: StreamShortcuts, key: PcKey, shift: Boolean, scrollable: Boolean, modifier: Modifier) {
    val code = key.code
    val editing = keys.editing >= 0
    val active = code in (if (editing) keys.draft else keys.held)
    val touch = if (editing) Modifier.clickable(role = Role.Button) { keys.pick(code) }
    else Modifier.liveKey(keys, code, scrollable && modifierBit(code) == 0,
        down = { keys.keyboard && keys.editing < 0 && keys.press(code) },
        up = { keys.release(code) })
    val scale by animateFloatAsState(if (active) .91f else 1f, LocalMotion.current.spring(Springs.OrbShow), label = "key")
    Box(modifier.then(touch).semantics { selected = active }.padding(2.dp)
        .graphicsLayer { scaleX = scale; scaleY = scale }
        .clearGlass({ 9.dp }, if (active) ActiveTint else KeyTint), contentAlignment = Alignment.Center) {
        val label = if (shift) key.shifted ?: key.label else key.label
        BasicText(label, autoSize = TextAutoSize.StepBased(8.sp, if (label.length > 2) 13.sp else 16.sp),
            style = Type.style(16.sp, FontWeight.Medium).onVideo(), maxLines = 1)
    }
}

// Track each finger independently. A second key must never delay or release the first one.
private fun Modifier.liveKey(
    keys: StreamShortcuts, id: Int, scrollable: Boolean, down: () -> Boolean, up: () -> Unit,
) = pointerInput(keys, id, scrollable) {
    awaitEachGesture {
        val first = awaitFirstDown()
        first.consume()
        var pressed = false
        try {
            // A narrow keyboard can scroll. Only defer a lone non-modifier while a swipe is possible.
            if (scrollable && keys.held.isEmpty()) {
                val tap = withTimeoutOrNull(90L) {
                    while (true) {
                        val change = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: return@withTimeoutOrNull false
                        if (change.isConsumed || (change.position - first.position).getDistance() > viewConfiguration.touchSlop) {
                            return@withTimeoutOrNull false
                        }
                        if (!change.pressed) break
                    }
                    true
                }
                if (tap != null) {
                    if (tap && down()) up()
                    return@awaitEachGesture
                }
            }
            pressed = down()
            if (pressed) {
                while (true) {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == first.id } ?: break
                    if (!change.pressed || change.isConsumed) break
                    change.consume()
                }
            }
        } finally {
            if (pressed) up()
        }
    }
}.semantics { onClick { if (down()) up(); true } }
