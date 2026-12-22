package com.limelight.ui.stream

import android.content.Context
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.awaitEachGesture
import androidx.compose.foundation.gestures.awaitFirstDown
import androidx.compose.foundation.gestures.detectDragGestures
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.layout.*
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.*
import androidx.compose.ui.AbsoluteAlignment
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Shadow
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.onClick
import androidx.compose.ui.semantics.role
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.TextStyle
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.R
import com.limelight.clientText
import com.limelight.ui.focus.FocusLens
import com.limelight.ui.focus.scrollableDetails
import com.limelight.ui.glass.PanelRow
import com.limelight.ui.glass.Icon
import com.limelight.ui.glass.LineIcon
import com.limelight.ui.glass.RimLight
import com.limelight.ui.glass.clearGlass
import com.limelight.ui.glass.tintGlass
import com.limelight.ui.theme.*
import kotlinx.coroutines.delay
import kotlin.math.abs
import kotlin.math.roundToInt
import java.util.Locale

internal fun TextStyle.onVideo(color: Color = Palette.VideoInk): TextStyle =
    copy(color = color, shadow = Shadow(Color.Black, Offset(0f, 1f), 3f))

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
                    if (host.pinned) PinnedStats(host, Modifier.align(AbsoluteAlignment.TopLeft).padding(16.dp))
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
    val label = if (host.reconnecting) R.array.stream_reconnecting else R.array.stream_connecting
    Column(modifier.padding(horizontal = 16.dp, vertical = 32.dp)
        .tintGlass({ Palette.StreamTint.copy(alpha = .84f) }, { 28.dp })
        .padding(horizontal = 24.dp, vertical = 10.dp), horizontalAlignment = Alignment.CenterHorizontally) {
        BasicText(clientText(label, host.appName), style = Type.Button)
        Row(horizontalArrangement = Arrangement.spacedBy(12.dp)) {
            listOf(R.array.stream_handshake, R.array.stream_video, R.array.stream_audio, R.array.stream_input)
                .forEachIndexed { index, name ->
                    val done = host.stages and (1 shl index) != 0
                    BasicText((if (done) "✓ " else "") + clientText(name), style = Type.Caption.copy(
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
            PanelRow(host.hub, "error:retry", "stream-error", clientText(R.array.stream_retry), Modifier.weight(1f)) {
                host.callbacks.requestReconnect()
            }
            PanelRow(host.hub, "error:back", "stream-error", clientText(R.array.stream_return), Modifier.weight(1f)) {
                host.callbacks.disconnect()
            }
        }
    }
    LaunchedEffect(error) {
        withFrameNanos { }
        host.hub.setFocus("error:retry", scroll = false)
    }
}

private fun formatMetric(value: Float, pattern: String = "%.0f"): String =
    if (value.isFinite()) String.format(Locale.getDefault(), pattern, value) else "—"

@Composable
internal fun receiveRate(mbps: Float): String {
    if (!mbps.isFinite()) return clientText(R.array.island_unavailable)
    val value = formatMetric(mbps, if (mbps < 1f) "%.3f" else "%.2f")
    return clientText(R.array.island_mbps, value)
}

@Composable
private fun PinnedStats(host: StreamOverlayHost, modifier: Modifier) {
    val s = host.stats
    if (s == null && !host.trafficPinned) return
    val style = Type.style(14.sp, FontWeight.SemiBold, tabular = true).onVideo()
    Column(modifier.clearGlass({ 18.dp }, Color(0x17101620))
        .padding(horizontal = 14.dp, vertical = 7.dp)) {
        if (s != null) BasicText(clientText(R.array.stream_pinned_format,
            formatMetric(s.renderedFps), formatMetric(s.networkMs), formatMetric(s.lossPercent, "%.1f")), style = style)
        if (s != null && s.localUpdatesPerSecond.isFinite()) BasicText(
            clientText(R.array.island_local_updates) + "  " +
                clientText(R.array.island_local_rate, formatMetric(s.localUpdatesPerSecond)), style = style)
        if (host.trafficPinned) BasicText(
            clientText(R.array.island_traffic) + "  " + receiveRate(host.receiveMbps), style = style)
    }
}

@Composable
private fun ControlIsland(host: StreamOverlayHost) {
    val keys = host.shortcuts
    val useWheel = host.useWheel
    LaunchedEffect(useWheel) { if (!useWheel) host.dismissShortcuts() }
    val wheel = keys?.wheel == true
    val keyboard = keys?.keyboard == true
    var root by remember { mutableStateOf(Offset.Zero) }
    var panelStart by remember { mutableStateOf<Offset?>(null) }
    var startSize by remember { mutableFloatStateOf(0f) }
    val motion = LocalMotion.current
    val density = LocalDensity.current
    val prefs = remember(host) { host.activity.getSharedPreferences("stream_controls", Context.MODE_PRIVATE) }
    val appearance = remember { Animatable(0f) }
    LaunchedEffect(host) { appearance.animateTo(1f, motion.spring(Springs.OrbShow)) }
    var xFraction by remember { mutableFloatStateOf(prefs.getFloat("x", if (prefs.getBoolean("right", true)) 1f else 0f).coerceIn(0f, 1f)) }
    var yFraction by remember { mutableFloatStateOf(prefs.getFloat("y", .5f).coerceIn(0f, 1f)) }
    var drag by remember { mutableStateOf<Offset?>(null) }
    var velocity by remember { mutableStateOf(Offset.Zero) }
    var touched by remember { mutableIntStateOf(0) }
    var idle by remember { mutableStateOf(false) }
    val open by animateFloatAsState(if (host.panel) 1f else 0f,
        motion.spring(if (host.panel) Springs.HostOpen else Springs.IslandHeight), label = "island")
    LaunchedEffect(host.panel, open >= 1f, open <= 0f) {
        if (open >= 1f || (!host.panel && open <= 0f)) panelStart = null
    }
    val warning by animateFloatAsState(if (host.orbAlert == StreamAlert.NONE) 0f else 1f,
        motion.spring(Springs.OrbAlert), label = "warning")
    LaunchedEffect(touched, host.panel, host.orbAlert, drag != null, wheel, keyboard) {
        idle = false
        if (!host.panel && !wheel && !keyboard && host.orbAlert == StreamAlert.NONE && drag == null) { delay(3500); idle = true }
    }
    val opacity by animateFloatAsState(if (idle) .42f else 1f, motion.ease(250), label = "opacity")
    val openLabel = clientText(when {
        keyboard || wheel -> R.array.wheel_close
        useWheel -> R.array.wheel_title
        else -> R.array.stream_open
    })
    BoxWithConstraints(Modifier.fillMaxSize().then(if (useWheel && !host.panel && !keyboard) Modifier.imePadding() else Modifier)
        .onGloballyPositioned { root = it.localToRoot(Offset.Zero) }) {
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
        val source = panelStart
        val closedW = when {
            source != null -> startSize
            wheel || keyboard -> ball
            else -> ball + (alertWidth - ball) * warning.coerceIn(0f, 1f)
        }
        val closedH = if (source != null) startSize else ball
        val w = closedW + (panelWidth - closedW) * progress
        val h = closedH + (panelH - closedH) * progress
        fun range(length: Float, extent: Float) = (length - margin * 2 - extent).coerceAtLeast(0f)
        val restX = margin + range(maxW, w) * xFraction
        val normalY = margin + range(maxH, h) * yFraction
        val wheelRadius = minOf(with(density) { 164.dp.toPx() }, maxH * .39f, maxW * .35f)
        val edge = wheelRadius * 1.25f
        val restY = when {
            wheel -> (normalY + ball / 2).coerceIn(edge, maxH - edge) - ball / 2
            keyboard -> minOf(normalY, maxH * .35f - h).coerceAtLeast(0f)
            else -> normalY
        }
        // Interpolate the frame and its position together. A second spring following the
        // changing width would lag behind and push the right edge outside the screen.
        val settleY by animateFloatAsState(restY - normalY, motion.spring(Springs.OrbPosition), label = "edge-y")
        val orbOrigin = Offset(restX, normalY + settleY * (1f - progress))
        val origin = drag ?: if (source != null) {
            val from = source - Offset(startSize / 2, startSize / 2)
            val to = Offset(margin + range(maxW, panelWidth) * xFraction, margin + range(maxH, panelH) * yFraction)
            val handoff by animateFloatAsState(if (host.panel) 1f else 0f, motion.ease(180), label = "island-source")
            orbOrigin + (from + (to - from) * progress - orbOrigin) * handoff
        } else orbOrigin
        val currentOrigin by rememberUpdatedState(origin)
        val currentW by rememberUpdatedState(w)
        val currentH by rememberUpdatedState(h)
        val radius = (28f + 10f * progress).dp
        val tint = Color(0xFF101825).copy(alpha = .13f + .09f * progress)

        fun moveIsland(position: Offset): Offset = Offset(
            position.x.coerceIn(margin, margin + range(maxW, currentW)),
            position.y.coerceIn(margin, margin + range(maxH, currentH)),
        )

        fun savePosition(position: Offset) {
            val xRange = range(maxW, currentW)
            val yRange = range(maxH, currentH)
            if (xRange > 0f) xFraction = ((position.x - margin) / xRange).coerceIn(0f, 1f)
            if (yRange > 0f) yFraction = ((position.y - margin) / yRange).coerceIn(0f, 1f)
            prefs.edit().putFloat("x", xFraction).putFloat("y", yFraction).apply()
        }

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
                        drag = moveIsland(start + delta)
                        if (change.pressed) {
                            val dt = (change.uptimeMillis - lastTime).coerceAtLeast(1L) / 1000f
                            velocity = (change.position - change.previousPosition) / dt
                        }
                    }
                    lastTime = change.uptimeMillis
                    change.consume()
                } while (change.pressed)
                if (moved) {
                    savePosition(drag ?: start)
                } else host.tapOrb(longPress = lastTime - down.uptimeMillis >= viewConfiguration.longPressTimeoutMillis)
                drag = null
                velocity = Offset.Zero
                touched++
            }
        })
        if (keys != null) {
            val orbFrame = Rect(origin.x, origin.y, origin.x + w, origin.y + h)
            ShortcutOverlay(keys, orbFrame, host.panel, xFraction >= .5f, wheelRadius, root) { pos, size ->
                panelStart = pos
                startSize = size
                host.togglePanel()
            }
        }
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
            .clearGlass({ radius }, tint, RimLight.Diagonal)
            .then(if (!host.panel) Modifier.semantics {
                contentDescription = openLabel; role = Role.Button
                onClick { host.tapOrb(); true }
            } else Modifier.clickable(remember { MutableInteractionSource() }, null) {}),
            contentAlignment = Alignment.TopStart) {
            if (progress < .6f && source == null) {
                val face = Modifier.align(Alignment.Center).graphicsLayer { alpha = (1f - progress * 3f).coerceIn(0f, 1f) }
                when {
                    keyboard || wheel -> LineIcon(Icon.Close, face, color = Palette.VideoInk)
                    else -> OrbFace(host, face)
                }
            }
            if (host.panel || progress > .02f) {
                val fade = ((progress - .4f) / .45f).coerceIn(0f, 1f)
                Box(Modifier.wrapContentSize(Alignment.TopStart, unbounded = true)
                    .width(with(density) { panelWidth.toDp() }).heightIn(max = with(density) { maxPanelH.toDp() })
                    .onSizeChanged { measured = it.height.toFloat() }
                    .graphicsLayer { alpha = fade; translationY = if (motion.reduced) 0f else 6.dp.toPx() * (1f - fade) }) {
                    Column {
                        Box(Modifier.fillMaxWidth().height(20.dp).pointerInput(host, maxW, maxH) {
                            detectDragGestures(
                                onDragStart = { if (host.panel) drag = currentOrigin },
                                onDragEnd = { drag?.let(::savePosition); drag = null },
                                onDragCancel = { drag = null },
                            ) { change, delta ->
                                if (host.panel && drag != null) {
                                    change.consume()
                                    drag = moveIsland(checkNotNull(drag) + delta)
                                }
                            }
                        }, contentAlignment = Alignment.Center) {
                            Box(Modifier.size(36.dp, 3.dp).background(Color.White.copy(alpha = .38f), CircleShape))
                        }
                        IslandPages(host, Modifier.weight(1f, fill = false))
                    }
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
            StreamAlert.NONE -> Palette.VideoInk
            StreamAlert.NETWORK -> Palette.VideoDanger
            else -> Palette.VideoWarning
        }
        Canvas(Modifier.size(24.dp)) {
            drawCircle(color, size.minDimension * .37f, style = Stroke(2.dp.toPx()))
        }
        if (host.orbAlert != StreamAlert.NONE) {
            val label = when (host.orbAlert) {
                StreamAlert.NETWORK -> R.array.stream_network
                StreamAlert.DECODE -> R.array.stream_decoder
                else -> R.array.stream_host
            }
            BasicText(clientText(label) + (if (host.alertMs >= 0) " ${host.alertMs} ms" else ""),
                style = Type.Button.onVideo(), maxLines = 1)
        }
    }
}
