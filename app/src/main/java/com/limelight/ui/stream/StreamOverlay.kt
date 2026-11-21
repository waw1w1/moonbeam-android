package com.limelight.ui.stream

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.blur
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.R
import com.limelight.ui.focus.FocusLens
import com.limelight.ui.focus.scrollableDetails
import com.limelight.ui.glass.PanelRow
import com.limelight.ui.glass.RimLight
import com.limelight.ui.glass.tintGlass
import com.limelight.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt
import java.util.Locale

@Composable
internal fun StreamOverlay(host: StreamOverlayHost) {
    val fade = if (LocalMotion.current.reduced) Modifier.reducedTransition(listOf(host.phase,host.panel,host.tab,host.hub.current)) else Modifier
    Box(Modifier.fillMaxSize().then(fade)) {
        StreamCoverTransition(host)
        Box(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)) {
            when (host.phase) {
                StreamPhase.CONNECTING -> ConnectionCapsule(host, Modifier.align(Alignment.BottomCenter))
                StreamPhase.ERROR -> ErrorPanel(host, Modifier.align(Alignment.Center))
                StreamPhase.LIVE -> {
                    if (host.pinned) PinnedStats(host, Modifier.align(Alignment.TopStart).padding(16.dp))
                    if (host.coverSettled) ControlIsland(host)
                }
                StreamPhase.LEAVING -> Unit
            }
            host.message?.let {
                BasicText(it, Modifier.align(Alignment.TopCenter).padding(top = 26.dp)
                    .tintGlass({ Palette.StreamTint.copy(alpha = .84f) }, { 24.dp })
                    .padding(horizontal = 20.dp, vertical = 12.dp), style = Type.Button)
            }
        }
        if (host.panel || host.phase == StreamPhase.ERROR) {
            FocusLens(host.hub, Offset.Zero, null, { it })
        }
    }
}

@Composable
private fun ConnectionCapsule(host: StreamOverlayHost, modifier: Modifier) {
    val label = if (host.reconnecting) R.string.stream_reconnecting else R.string.stream_connecting
    Column(modifier.padding(horizontal = 16.dp, vertical = 32.dp)
        .tintGlass({ Palette.StreamTint.copy(alpha = .84f) }, { 28.dp })
        .padding(horizontal = 24.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText(stringResource(label, host.appName), style = Type.Button)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(R.string.stream_handshake, R.string.stream_video, R.string.stream_audio, R.string.stream_input)
                .forEachIndexed { index, name ->
                    val done = host.stages and (1 shl index) != 0
                    BasicText((if (done) "✓ " else "") + stringResource(name), style = Type.Caption.copy(
                        color = if (done) Palette.Ok else Palette.Ink2))
                }
        }
    }
}

@Composable
private fun ErrorPanel(host: StreamOverlayHost, modifier: Modifier) {
    val error = host.error ?: return
    Column(modifier.padding(horizontal = 14.dp, vertical = 8.dp).widthIn(max = 460.dp)
        .tintGlass({ Palette.StreamTint.copy(alpha = .94f) }, { 30.dp }, RimLight.Diagonal)
        .padding(14.dp), verticalArrangement = Arrangement.spacedBy(8.dp)) {
        Column(Modifier.weight(1f, fill = false).scrollableDetails(host.hub, "error:text", "stream-error")
            .padding(4.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
            BasicText(error.first, style = Type.Title)
            BasicText(error.second, style = Type.Body)
        }
        Row(horizontalArrangement = Arrangement.spacedBy(8.dp)) {
            PanelRow(host.hub, "error:retry", "stream-error", stringResource(R.string.stream_retry), Modifier.weight(1f)) {
                host.callbacks.requestReconnect()
            }
            PanelRow(host.hub, "error:back", "stream-error", stringResource(R.string.stream_return), Modifier.weight(1f)) {
                host.callbacks.disconnect()
            }
        }
    }
    LaunchedEffect(error) {
        withFrameNanos { }
        host.hub.setFocus("error:retry", scroll = false)
    }
}

@Composable
private fun PinnedStats(host: StreamOverlayHost, modifier: Modifier) {
    val s = host.stats ?: return
    fun format(f: Float, digits: Int) = if (f.isFinite()) String.format(Locale.getDefault(), "%.${digits}f", f) else "—"
    BasicText(stringResource(R.string.stream_pinned_format,
        format(s.renderedFps, 0), format(s.networkMs, 0), format(s.lossPercent, 1)),
        modifier.tintGlass({ Palette.StreamTint.copy(alpha = .83f) }, { 18.dp })
            .padding(horizontal = 14.dp, vertical = 7.dp),
        style = Type.style(14.sp, FontWeight.SemiBold, tabular = true))
}

@Composable
private fun ControlIsland(host: StreamOverlayHost) {
    val motion = LocalMotion.current
    val density = LocalDensity.current
    val prefs = remember(host) { host.activity.getSharedPreferences("stream_controls", Context.MODE_PRIVATE) }
    val appearance = remember { Animatable(0f) }
    LaunchedEffect(host) { appearance.animateTo(1f, motion.spring(Springs.OrbShow)) }
    var right by remember { mutableStateOf(prefs.getBoolean("right", true)) }
    var yFraction by remember { mutableFloatStateOf(prefs.getFloat("y", .5f).coerceIn(0f, 1f)) }
    var drag by remember { mutableStateOf<Offset?>(null) }
    var velocity by remember { mutableStateOf(Offset.Zero) }
    var touched by remember { mutableIntStateOf(0) }
    var idle by remember { mutableStateOf(false) }
    val open by animateFloatAsState(if (host.panel) 1f else 0f, motion.spring(Springs.GlassSlide), label = "island")
    val warning by animateFloatAsState(if (host.orbAlert == StreamAlert.NONE) 0f else 1f,
        motion.spring(Springs.OrbAlert), label = "warning")
    LaunchedEffect(touched, host.panel, host.orbAlert, drag != null) {
        idle = false
        if (!host.panel && host.orbAlert == StreamAlert.NONE && drag == null) { delay(3500); idle = true }
    }
    val opacity by animateFloatAsState(if (idle) .42f else 1f, motion.ease(250), label = "opacity")
    val openLabel = stringResource(R.string.stream_open)
    BoxWithConstraints(Modifier.fillMaxSize()) {
        val maxW = constraints.maxWidth.toFloat()
        val maxH = constraints.maxHeight.toFloat()
        val margin = with(density) { 24.dp.toPx() }.coerceAtMost(minOf(maxW, maxH) / 8)
        val ball = with(density) { 56.dp.toPx() }
        val alertWidth = with(density) { 152.dp.toPx() }
        val panelWidth = minOf(maxW - margin * 2, with(density) { 392.dp.toPx() }).coerceAtLeast(ball)
        val maxPanelH = (maxH - margin * 2).coerceAtLeast(ball)
        var measured by remember { mutableFloatStateOf(with(density) { 430.dp.toPx() }) }
        val panelH by animateFloatAsState(measured.coerceIn(ball, maxPanelH), motion.spring(Springs.IslandHeight), label = "page-height")
        val progress = open.coerceIn(0f, 1f)
        val rebound = (open - progress).coerceIn(-0.1f, 0.1f)
        val closedW = ball + (alertWidth - ball) * warning.coerceIn(0f, 1f)
        val w = closedW + (panelWidth - closedW) * progress
        val h = ball + (panelH - ball) * progress
        val yRange = (maxH - margin * 2 - ball).coerceAtLeast(0f)
        val ballY = margin + yRange * yFraction
        val restX = if (right) maxW - margin - w else margin
        val restY = ballY.coerceIn(margin, maxOf(margin, maxH - h - margin))
        val snapX by animateFloatAsState(drag?.x ?: restX, motion.spring(Springs.OrbPosition), label = "edge-x")
        val snapY by animateFloatAsState(drag?.y ?: restY, motion.spring(Springs.OrbPosition), label = "edge-y")
        val origin = drag ?: Offset(snapX, snapY)
        val currentOrigin by rememberUpdatedState(origin)
        val currentW by rememberUpdatedState(w)
        val currentH by rememberUpdatedState(h)
        val radius = (28f + 10f * progress).dp
        val tint = Palette.StreamTint.copy(alpha = .72f + .18f * maxOf(progress, warning.coerceIn(0f, 1f)))

        Box(Modifier.fillMaxSize().pointerInput(host, maxW, maxH) {
            awaitEachGesture {
                val down = awaitFirstDown(requireUnconsumed = false)
                val start = currentOrigin
                if (host.panel || down.position.x !in start.x..start.x + currentW ||
                    down.position.y !in start.y..start.y + currentH) return@awaitEachGesture
                down.consume()
                touched++
                var moved = false
                var lastTime = down.uptimeMillis
                do {
                    val change = awaitPointerEvent().changes.firstOrNull { it.id == down.id } ?: break
                    val delta = change.position - down.position
                    if (delta.getDistance() > 8.dp.toPx()) moved = true
                    if (moved) {
                        drag = Offset((start.x + delta.x).coerceIn(0f, (maxW - currentW).coerceAtLeast(0f)),
                            (start.y + delta.y).coerceIn(0f, (maxH - ball).coerceAtLeast(0f)))
                        if (change.pressed) {
                            val dt = (change.uptimeMillis - lastTime).coerceAtLeast(1L) / 1000f
                            velocity = (change.position - change.previousPosition) / dt
                        }
                    }
                    lastTime = change.uptimeMillis
                    change.consume()
                } while (change.pressed)
                if (moved) {
                    val at = drag ?: start
                    right = at.x + currentW / 2 >= maxW / 2
                    yFraction = if (yRange > 0f) ((at.y + velocity.y * .08f - margin) / yRange).coerceIn(0f, 1f) else .5f
                    prefs.edit().putBoolean("right", right).putFloat("y", yFraction).apply()
                } else host.togglePanel()
                drag = null
                velocity = Offset.Zero
                touched++
            }
        })
        if (host.panel) {
            Box(Modifier.fillMaxSize().clickable(remember { MutableInteractionSource() }, indication = null) { host.closePanel() })
        }
        Box(Modifier.offset { IntOffset(origin.x.roundToInt(), origin.y.roundToInt()) }
            .size(with(density) { w.toDp() }, with(density) { h.toDp() })
            .onGloballyPositioned { host.orbBounds = it.boundsInRoot() }
            .graphicsLayer {
                alpha = opacity * appearance.value.coerceIn(0f, 1f)
                if (!motion.reduced) {
                    scaleX = appearance.value.coerceAtLeast(.001f) * (1f + rebound * .34f)
                    scaleY = appearance.value.coerceAtLeast(.001f) * (1f - rebound * .20f)
                }
                if (!motion.reduced && drag != null) {
                    val stretch = (velocity.getDistance() / (3200f * density.density)).coerceAtMost(.22f)
                    scaleX = if (abs(velocity.x) >= abs(velocity.y)) 1f + stretch else 1f / (1f + stretch)
                    scaleY = 1f / scaleX
                }
            }
            .tintGlass({ tint }, { radius }, RimLight.Diagonal, 14.dp, 40.dp, .4f)
            .then(if (!host.panel) Modifier.semantics {
                contentDescription = openLabel; role = Role.Button
                onClick { host.togglePanel(); true }
            } else Modifier.clickable(remember { MutableInteractionSource() }, null) {}),
            contentAlignment = Alignment.TopStart) {
            if (progress < .6f) {
                OrbFace(host, Modifier.align(Alignment.Center).graphicsLayer { alpha = (1f - progress * 3f).coerceIn(0f, 1f) })
            }
            if (host.panel || progress > .02f) {
                val fade = ((progress - .4f) / .45f).coerceIn(0f, 1f)
                Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                    .width(with(density) { panelWidth.toDp() }).heightIn(max = with(density) { maxPanelH.toDp() })
                    .onSizeChanged { measured = it.height.toFloat() }
                    .graphicsLayer { alpha = fade }
                    .then(if (!motion.reduced && fade > .01f && fade < .99f) Modifier.blur((8f * (1f - fade)).dp) else Modifier)) {
                    IslandPages(host)
                }
            }
        }
        LaunchedEffect(host.panel) {
            if (host.panel) {
                androidx.compose.runtime.withFrameNanos { }
                host.hub.setFocus("island:tabs", scroll = false)
                host.hub.ensureFocus()
            }
        }
    }
}

@Composable
private fun OrbFace(host: StreamOverlayHost, modifier: Modifier) {
    Row(modifier, horizontalArrangement = Arrangement.spacedBy(8.dp), verticalAlignment = Alignment.CenterVertically) {
        val color = when (host.orbAlert) {
            StreamAlert.NONE -> Palette.Ink
            StreamAlert.NETWORK -> Palette.Bad
            else -> Palette.Warn
        }
        Canvas(Modifier.size(24.dp)) {
            drawCircle(color, size.minDimension * .37f, style = Stroke(2.dp.toPx()))
        }
        if (host.orbAlert != StreamAlert.NONE) {
            val label = when (host.orbAlert) {
                StreamAlert.NETWORK -> R.string.stream_network
                StreamAlert.DECODE -> R.string.stream_decoder
                else -> R.string.stream_host
            }
            BasicText(stringResource(label) + (if (host.alertMs >= 0) " ${host.alertMs} ms" else ""),
                style = Type.Button, maxLines = 1)
        }
    }
}
