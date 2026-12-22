package com.limelight.ui.stream

import android.content.pm.PackageManager
import android.os.SystemClock
import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.background
import androidx.compose.foundation.border
import androidx.compose.foundation.clickable
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.CircleShape
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.DisposableEffect
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.layout.boundsInRoot
import androidx.compose.ui.layout.onGloballyPositioned
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.Path
import androidx.compose.ui.graphics.PathEffect
import androidx.compose.ui.graphics.StrokeCap
import androidx.compose.ui.graphics.StrokeJoin
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.semantics.stateDescription
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextAlign
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.R
import com.limelight.clientText
import com.limelight.nvstream.SuperScreenConfig
import com.limelight.ui.theme.pageTransition
import com.limelight.ui.glass.clearGlass
import com.limelight.ui.glass.drawGlassRange
import com.limelight.ui.settings.settingRangeValue
import com.limelight.ui.focus.focusTarget
import com.limelight.ui.glass.GlassSwitch
import com.limelight.ui.glass.GlassTextField
import com.limelight.ui.glass.Icon
import com.limelight.ui.glass.LineIcon
import com.limelight.ui.glass.PanelRow
import com.limelight.ui.glass.Pill
import com.limelight.ui.glass.PillStyle
import com.limelight.ui.glass.Segmented
import com.limelight.ui.settings.SettingChoice
import com.limelight.preferences.PreferenceConfiguration
import com.limelight.ui.settings.SettingEntry
import com.limelight.ui.settings.SettingKind
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.Springs
import com.limelight.ui.theme.Type
import kotlinx.coroutines.delay
import kotlin.math.roundToInt

private const val IslandScope = "island"
private const val TabsKey = "island:tabs"
private const val Trackpad = "checkbox_touchscreen_trackpad"
private const val VirtualController = "checkbox_show_onscreen_controls"
private const val FrameRate = "list_fps"
private const val UnlockFrameRate = "checkbox_unlock_fps"
private const val SampleCount = 60
private val RowFill = Color.White.copy(alpha = 0.045f)

@Composable
internal fun IslandPages(host: StreamOverlayHost, modifier: Modifier = Modifier) {
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val editEndTick = host.editEndTick
    LaunchedEffect(host.tab, host.panel, host.pictureEditor, editEndTick, host.handingOffKeyboard) {
        // The incoming stream editor owns the IME during this panel close.
        if (host.handingOffKeyboard) return@LaunchedEffect
        if (editEndTick != 0 || host.tab != 1 || !host.panel || !host.pictureEditor) {
            host.textEditing = false
            focusManager.clearFocus(force = true)
            keyboard?.hide()
        }
    }
    Column(modifier.padding(14.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        IslandTabs(host)
        val subpage = host.tab to host.pictureEditor
        Box(Modifier.weight(1f, fill = false).fillMaxWidth()
            .pageTransition(subpage, host.tab * 2 + if (host.pictureEditor) 1 else 0)) {
            key(subpage) {
                Column(Modifier.fillMaxWidth().verticalScroll(rememberScrollState()),
                    verticalArrangement = Arrangement.spacedBy(6.dp)) {
                    when (host.tab) {
                        0 -> StatusPage(host)
                        1 -> if (host.pictureEditor) {
                            IslandRow(host, "island:pictureBack", clientText(R.array.ui_back),
                                trailing = { LineIcon(Icon.ChevronLeft, color = Palette.VideoInk) }) { host.editPicture(false) }
                            PicturePage(host)
                        } else PictureOverview(host)
                        2 -> InputPage(host)
                        3 -> SessionPage(host)
                    }
                }
            }
        }
    }
}

@Composable
private fun IslandTabs(host: StreamOverlayHost) {
    val labels = listOf(
        clientText(R.array.island_tab_status),
        clientText(R.array.island_tab_picture),
        clientText(R.array.island_tab_input),
        clientText(R.array.island_tab_session),
    )
    val selection by animateFloatAsState(host.tab.toFloat(), LocalMotion.current.spring(Springs.GlassSlide), label = "islandTab")
    BoxWithConstraints(
        Modifier
            .fillMaxWidth()
            .height(48.dp)
            .focusTarget(host.hub, TabsKey, IslandScope, radius = 24.dp, clickable = false, role = null,
                onAdjust = { delta -> host.selectTab((host.tab + delta).coerceIn(labels.indices)); true }) {}
            .background(Color.White.copy(alpha = 0.10f), CircleShape)
            .padding(4.dp),
    ) {
        val tabWidth = maxWidth / labels.size
        Box(
            Modifier
                .offset(x = tabWidth * selection)
                .size(tabWidth, 40.dp)
                .clearGlass({ 20.dp }, Color(0x2882BCEB)),
        )
        Row(Modifier.fillMaxWidth()) {
            labels.forEachIndexed { index, label ->
                Box(
                    Modifier
                        .weight(1f)
                        .height(40.dp)
                        .clip(CircleShape)
                        .clickable(enabled = host.panel, role = Role.Tab) { host.selectTab(index) }
                        .semantics { selected = host.tab == index },
                    contentAlignment = Alignment.Center,
                ) {
                    BasicText(label, style = Type.Button.onVideo().copy(fontSize = 15.sp), maxLines = 1)
                }
            }
        }
    }
}

@Composable
private fun StatusPage(host: StreamOverlayHost) {
    (host.activity as? com.limelight.Game)?.streamAssist?.let { assist ->
        IslandRow(host, "island:mic", clientText(R.array.assist_mic),
            enabled = assist.available,
            detail = when {
                !assist.available -> clientText(R.array.assist_update)
                assist.micEnabled && !assist.recording -> clientText(R.array.assist_connecting)
                assist.recording -> clientText(R.array.assist_active)
                else -> null
            },
            trailing = { GlassSwitch(assist.micEnabled) }, onClick = assist::toggleMic)
    }
    val stats = host.stats
    val hostMs = reading(stats?.hostMs)
    val networkMs = reading(stats?.networkMs, whole = true)
    val jitterMs = reading(stats?.jitterMs, whole = true)
    val decodeMs = reading(stats?.decodeMs)
    val received = reading(stats?.receivedFps, whole = true)
    val rendered = reading(stats?.renderedFps, whole = true)
    val loss = reading(stats?.lossPercent)
    val known = stats != null && listOf(stats.hostMs, stats.networkMs, stats.decodeMs, stats.receivedFps).any { it.isFinite() }
    val severity = when (host.alert) {
        StreamAlert.NETWORK -> Palette.VideoDanger
        StreamAlert.DECODE, StreamAlert.HOST -> Palette.VideoWarning
        StreamAlert.NONE -> if (known) Color(0xFF78D2B0) else Palette.VideoSecondary
    }
    val title = when (host.alert) {
        StreamAlert.NETWORK -> clientText(R.array.island_network_title)
        StreamAlert.DECODE -> clientText(R.array.island_decoder_title)
        StreamAlert.HOST -> clientText(R.array.island_host_title)
        StreamAlert.NONE -> clientText(if (known) R.array.island_smooth else R.array.island_waiting)
    }
    val detail = when (host.alert) {
        StreamAlert.NETWORK -> clientText(R.array.island_network_detail, networkMs, jitterMs, loss)
        StreamAlert.DECODE -> clientText(R.array.island_decoder_detail, decodeMs, rendered)
        StreamAlert.HOST -> clientText(R.array.island_host_detail, hostMs, received)
        StreamAlert.NONE -> clientText(if (known) R.array.island_smooth_detail else R.array.island_waiting_detail)
    }
    Row(Modifier.padding(horizontal = 8.dp, vertical = 4.dp), horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        Box(Modifier.padding(top = 8.dp).size(12.dp).background(severity, CircleShape))
        Column {
            BasicText(title, style = Type.Title.onVideo())
            BasicText(detail, style = Type.Small.onVideo(Palette.VideoSecondary))
        }
    }
    Row(Modifier.fillMaxWidth().padding(horizontal = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        LatencyCell(clientText(R.array.island_host), hostMs,
            if (host.alert == StreamAlert.HOST) severity else null, Modifier.weight(1f))
        LineIcon(Icon.ChevronRight, size = 14.dp, color = Palette.VideoSecondary)
        LatencyCell(clientText(R.array.island_network), networkMs,
            if (host.alert == StreamAlert.NETWORK) severity else null, Modifier.weight(1f))
        LineIcon(Icon.ChevronRight, size = 14.dp, color = Palette.VideoSecondary)
        LatencyCell(clientText(R.array.island_decoder), decodeMs,
            if (host.alert == StreamAlert.DECODE) severity else null, Modifier.weight(1f))
    }
    FrameChart(host.samples, host.diagnosticTargetFps, stats?.frameTimeMs,
        if (host.alert == StreamAlert.NONE) Palette.VideoInk else severity)
    Column(Modifier.padding(horizontal = 8.dp), verticalArrangement = Arrangement.spacedBy(5.dp)) {
        Metric(clientText(R.array.island_fps), clientText(R.array.island_fps_detail, received, rendered))
        if (stats != null && stats.localUpdatesPerSecond.isFinite()) {
            Metric(clientText(R.array.island_local_updates),
                clientText(R.array.island_local_rate, reading(stats.localUpdatesPerSecond, whole = true)))
        }
        Metric(clientText(R.array.island_loss), clientText(R.array.island_percent, loss))
        val picture = if (stats != null && stats.width > 0 && stats.height > 0) {
            val decoder = stats.decoder.orEmpty()
            if (decoder.isBlank()) clientText(R.array.island_size, stats.width, stats.height)
            else clientText(R.array.island_video_detail, stats.width, stats.height, decoder)
        } else clientText(R.array.island_unavailable)
        Metric(clientText(R.array.island_tab_picture), picture)
        val rate = if (host.configuredKbps > 0) reading(host.configuredKbps / 1000f) else clientText(R.array.island_unavailable)
        Metric(clientText(R.array.island_bitrate_configured), clientText(R.array.island_mbps, rate))
        Metric(clientText(R.array.island_traffic), receiveRate(host.receiveMbps))
    }
    SwitchRow(host, "island:pin", clientText(R.array.island_pin), host.pinned) { host.setPinned(!host.pinned) }
    if (host.pinned) {
        SwitchRow(host, "island:pinTraffic", clientText(R.array.island_pin_traffic), host.trafficPinned) {
            host.toggleTrafficPin()
        }
    }
}

@Composable
private fun LatencyCell(label: String, reading: String, highlight: Color?, modifier: Modifier) {
    val shape = RoundedCornerShape(16.dp)
    Column(
        modifier
            .background(highlight?.copy(alpha = 0.20f) ?: RowFill, shape)
            .then(if (highlight != null) Modifier.border(1.5.dp, highlight, shape) else Modifier)
            .padding(horizontal = 12.dp, vertical = 10.dp),
    ) {
        BasicText(label, style = Type.Caption.onVideo(Palette.VideoSecondary))
        Row(verticalAlignment = Alignment.Bottom, horizontalArrangement = Arrangement.spacedBy(3.dp)) {
            BasicText(reading, style = Type.Title.onVideo().copy(fontFeatureSettings = "tnum"), maxLines = 1)
            BasicText(clientText(R.array.island_ms_unit), style = Type.Caption.onVideo(Palette.VideoSecondary), modifier = Modifier.padding(bottom = 3.dp))
        }
    }
}

@Composable
private fun Metric(label: String, value: String) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(14.dp)) {
        BasicText(label, style = Type.Small.onVideo(Palette.VideoSecondary))
        BasicText(
            value,
            modifier = Modifier.weight(1f),
            style = Type.style(14.sp, tabular = true).onVideo().copy(textAlign = TextAlign.End),
            maxLines = 2,
            overflow = TextOverflow.Ellipsis,
        )
    }
}

@Composable
private fun FrameChart(samples: List<Float>, fps: Int, current: Float?, color: Color) {
    Column(Modifier.padding(horizontal = 8.dp).padding(top = 4.dp)) {
        Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
            BasicText(clientText(R.array.island_frame_history), style = Type.Caption.onVideo(Palette.VideoSecondary))
            BasicText(clientText(R.array.island_ms, reading(current)), style = Type.Caption.onVideo().copy(fontFeatureSettings = "tnum"))
        }
        val budget = if (fps > 0) 1000f / fps else null
        Canvas(Modifier.fillMaxWidth().height(72.dp)) {
            val step = size.width / (SampleCount - 1)
            val history = samples.takeLast(SampleCount)
            val observedMax = history.filter { it.isFinite() && it > 0f }.maxOrNull()
            val upperBound = maxOf(budget?.times(3) ?: 0f, observedMax ?: 0f)
            if (upperBound <= 0f) return@Canvas
            val inset = 4.dp.toPx()
            fun y(value: Float) = size.height - inset - (value / upperBound).coerceIn(0f, 1f) * (size.height - 2 * inset)
            if (budget != null) {
                drawLine(Palette.VideoSecondary.copy(alpha = 0.35f), Offset(0f, y(budget)), Offset(size.width, y(budget)),
                    strokeWidth = 1.dp.toPx(), pathEffect = PathEffect.dashPathEffect(floatArrayOf(3.dp.toPx(), 4.dp.toPx())))
            }
            val path = Path()
            var previous = false
            history.forEachIndexed { index, value ->
                if (value.isFinite() && value > 0f) {
                    val point = Offset((SampleCount - history.size + index) * step, y(value))
                    if (previous) path.lineTo(point.x, point.y) else drawCircle(color, 1.dp.toPx(), point)
                    if (!previous) path.moveTo(point.x, point.y)
                    previous = true
                } else previous = false
            }
            drawPath(path, color, style = Stroke(2.dp.toPx(), cap = StrokeCap.Round, join = StrokeJoin.Round))
        }
    }
}

@Composable
private fun reading(value: Float?, whole: Boolean = false): String = when {
    value == null || !value.isFinite() -> clientText(R.array.island_unavailable)
    whole -> clientText(R.array.island_whole, value.roundToInt())
    else -> clientText(R.array.island_decimal, value)
}

@Composable
private fun PictureOverview(host: StreamOverlayHost) {
    val entries = remember(host.catalog, host.revision) { host.catalog.entries.associateBy(SettingEntry::key) }
    for (key in listOf("list_resolution", FrameRate, "seekbar_bitrate_kbps", "video_format")) {
        val entry = entries[key] ?: continue
        val saved = host.pending[key] ?: host.catalog.value(key)
        val value = when {
            key == FrameRate && host.configuredSuperScreen?.enabled == true -> "${host.targetFps} FPS"
            entry.kind == SettingKind.RANGE -> settingRangeValue(entry, saved.toIntOrNull() ?: entry.min)
            else -> entry.options.firstOrNull { it.value == saved }?.label ?: saved
        }
        Metric(entry.title, value)
    }
    IslandRow(host, "island:pictureEdit", clientText(R.array.island_edit_picture),
        trailing = { LineIcon(Icon.ChevronRight, color = Palette.VideoInk) }) { host.editPicture(true) }
}

@Composable
private fun PicturePage(host: StreamOverlayHost) {
    val catalogEntries = remember(host.catalog, host.revision) { host.catalog.entries.associateBy(SettingEntry::key) }
    val stretch = catalogEntries["checkbox_stretch_video"]
    val superScreen = host.configuredSuperScreen
    val superScreenFps = superScreen?.takeIf { it.enabled }?.hz
    val pendingUnlock = host.pending[UnlockFrameRate]
    val unlocked = (pendingUnlock ?: host.catalog.value(UnlockFrameRate)).toBoolean()
    val locking = pendingUnlock == "false"
    val requestedFps = host.pending[FrameRate] ?: host.catalog.value(FrameRate)
    val nextGlobalFps = if (locking) host.catalog.frameRateAfterLock(requestedFps) else requestedFps
    if (stretch != null || superScreen != null) {
        SectionTitle(R.array.island_live)
        if (stretch != null) SettingRow(host, stretch, live = true)
        if (superScreen != null) SuperScreenControls(host, superScreen)
    }
    val reconnectEntries = listOfNotNull(
        catalogEntries["list_resolution"],
        catalogEntries[UnlockFrameRate]?.takeIf { superScreenFps == null },
        host.catalog.frameRateEntry(unlocked, locking).takeIf { superScreenFps == null },
        catalogEntries["seekbar_bitrate_kbps"],
        catalogEntries["frame_pacing"],
        catalogEntries["video_format"],
        catalogEntries["checkbox_enable_hdr"],
        catalogEntries["list_audio_config"],
        catalogEntries["checkbox_enable_sops"],
        catalogEntries["checkbox_host_audio"],
        catalogEntries["checkbox_mute_host_audio_on_exit"],
    )
    if (reconnectEntries.isNotEmpty()) {
        SectionTitle(R.array.island_after_reconnect)
        if (superScreenFps != null) {
            BasicText(clientText(R.array.island_super_screen_fps, superScreenFps),
                modifier = Modifier.padding(horizontal = 8.dp), style = Type.Small.onVideo())
        }
        reconnectEntries.forEach { entry ->
            key(entry.key) {
                SettingRow(host, entry, live = false,
                    displayedValue = nextGlobalFps.takeIf { entry.key == FrameRate })
            }
        }
    }
    val changes = host.pending.filterKeys { superScreenFps == null || (it != FrameRate && it != UnlockFrameRate) }
    val nextFps = superScreenFps ?: nextGlobalFps.toIntOrNull()
    val superScreenNeedsReconnect = superScreen != null && nextFps != null && nextFps != host.targetFps
    if (changes.isNotEmpty() || superScreenNeedsReconnect) {
        Pill(host.hub, "island:apply", IslandScope, clientText(R.array.island_apply_reconnect),
            if (host.superScreenApplying) PillStyle.Disabled else PillStyle.Primary, modifier = Modifier.fillMaxWidth()) {
            if (host.panel && !host.superScreenApplying) host.reconnect(changes)
        }
    }
}

@Composable
private fun SuperScreenControls(host: StreamOverlayHost, config: SuperScreenConfig) {
    val applying = host.superScreenApplying
    val modeLabels = stringArrayResource(R.array.super_screen_modes).toList()
    val modes = SuperScreenConfig.Mode.values()
    val context = host.activity
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    DisposableEffect(host) { onDispose { host.textEditing = false } }
    key(config.enabled, config.mode, config.width, config.height, config.hz) {
        var mode by remember { mutableStateOf(config.mode) }
        var width by remember { mutableStateOf(config.width.toString()) }
        var height by remember { mutableStateOf(config.height.toString()) }
        var hz by remember { mutableStateOf(config.hz.toString()) }
        var error by remember { mutableStateOf<String?>(null) }
        val custom = mode == SuperScreenConfig.Mode.custom

        val done: () -> Unit = {
            focusManager.clearFocus(force = true)
            keyboard?.hide()
        }
        val screenToggleLabel = clientText(R.array.super_screen)
        val state = clientText(if (config.enabled) R.array.island_on else R.array.island_off)
        IslandRow(host, "island:super-screen", screenToggleLabel,
            modifier = Modifier.semantics { stateDescription = state },
            detail = clientText(if (applying) R.array.island_super_screen_applying else R.array.island_super_screen_note),
            enabled = !applying, trailing = { GlassSwitch(config.enabled) }) {
            if (!applying) {
                done()
                host.applySuperScreen(SuperScreenConfig(!config.enabled, config.mode, config.width, config.height, config.hz))
            }
        }
        if (config.enabled && !applying) {
            val selectMode: (Int) -> Unit = { index ->
                host.hub.setFocus("island:ss:mode", scroll = false)
                mode = modes[index]
                error = null
                if (mode != SuperScreenConfig.Mode.custom && mode != config.mode && hz == config.hz.toString()) {
                    done()
                    host.hub.setFocus("island:super-screen", scroll = false)
                    host.applySuperScreen(SuperScreenConfig(true, mode, config.width, config.height, config.hz))
                }
            }
            IslandRow(host, "island:ss:mode", clientText(R.array.super_screen_mode),
                onAdjust = { delta -> selectMode((mode.ordinal + delta).coerceIn(modes.indices)); true },
                trailing = { Segmented(modeLabels, mode.ordinal, selectMode) }) {
                selectMode((mode.ordinal + 1) % modes.size)
            }

            if (custom) {
                SuperScreenNumber(host, "island:ss:width", R.array.super_screen_width, width, done) { width = it; error = null }
                SuperScreenNumber(host, "island:ss:height", R.array.super_screen_height, height, done) { height = it; error = null }
            }
            SuperScreenNumber(host, "island:ss:hz", R.array.super_screen_hz, hz, done) { hz = it; error = null }
            error?.let { message ->
                BasicText(message, modifier = Modifier.padding(horizontal = 8.dp), style = Type.Small.onVideo(Palette.VideoWarning))
            }
            val changed = mode != config.mode || hz != config.hz.toString() ||
                (custom && (width != config.width.toString() || height != config.height.toString()))
            if (changed) {
                IslandRow(host, "island:ss:submit", clientText(R.array.island_apply_super_screen),
                    trailing = { LineIcon(Icon.Check, color = Palette.VideoInk) }) {
                    val w = if (custom) width.toIntOrNull()?.takeIf { it in 1..SuperScreenConfig.MAX_DIMENSION } else config.width
                    val h = if (custom) height.toIntOrNull()?.takeIf { it in 1..SuperScreenConfig.MAX_DIMENSION } else config.height
                    val rate = hz.toIntOrNull()?.takeIf { it in 1..SuperScreenConfig.MAX_HZ }
                    if (w == null || h == null) {
                        error = context.clientText(R.array.super_screen_invalid, SuperScreenConfig.MAX_DIMENSION)
                    } else if (rate == null) {
                        error = context.clientText(R.array.super_screen_invalid, SuperScreenConfig.MAX_HZ)
                    } else {
                        done()
                        host.hub.setFocus("island:super-screen", scroll = false)
                        host.applySuperScreen(SuperScreenConfig(true, mode, w, h, rate))
                    }
                }
            }
        }
    }
}

@Composable
private fun SuperScreenNumber(host: StreamOverlayHost, key: String, labelRes: Int, value: String,
                              onDone: () -> Unit, onChange: (String) -> Unit) {
    val label = clientText(labelRes)
    Row(Modifier.padding(horizontal = 8.dp), verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(10.dp)) {
        BasicText(label, modifier = Modifier.weight(1f), style = Type.Row.onVideo())
        GlassTextField(host.hub, key, IslandScope, value, { next -> onChange(next.filter { it.isDigit() }.take(5)) },
            placeholder = label, modifier = Modifier.weight(1f), number = true,
            onEditing = { host.textEditing = it }, onDone = onDone)
    }
}

@Composable
private fun InputPage(host: StreamOverlayHost) {
    val entries = remember(host.catalog, host.revision) { host.catalog.entries.associateBy(SettingEntry::key) }
    LaunchedEffect(host, host.keyboardServicePending) {
        while (host.keyboardServicePending) {
            delay(1_000L)
            host.refreshKeyboardService()
        }
    }
    if (host.shortcuts != null) {
        var keyboardRow by remember { mutableStateOf(Rect.Zero) }
        var wheelRow by remember { mutableStateOf(Rect.Zero) }
        IslandRow(host, "island:pcKeyboard", clientText(R.array.wheel_pc),
            modifier = Modifier.onGloballyPositioned { keyboardRow = it.boundsInRoot() },
            trailing = { LineIcon(Icon.ChevronRight) }) { host.openShortcutFromPanel(true, keyboardRow) }
        IslandRow(host, "island:wheel", clientText(R.array.wheel_title), detail = clientText(R.array.wheel_orb_hint),
            modifier = Modifier.onGloballyPositioned { wheelRow = it.boundsInRoot() },
            trailing = { LineIcon(Icon.ChevronRight) }) { host.openShortcutFromPanel(false, wheelRow) }
        SwitchRow(host, "island:alwaysWheel", clientText(R.array.wheel_always), host.alwaysWheel, host::toggleAlwaysWheel)
    }
    val mode = host.keyboardCaptureBeforePanel
    Column(Modifier.fillMaxWidth().padding(horizontal = 8.dp, vertical = 4.dp),
        verticalArrangement = Arrangement.spacedBy(4.dp)) {
        Metric(clientText(R.array.stream_keyboard_status), clientText(mode.label))
        if (mode != KeyboardCaptureMode.OFF) {
            BasicText(clientText(if (mode == KeyboardCaptureMode.BASIC) R.array.stream_keyboard_basic_hint
                else R.array.stream_keyboard_paused), style = Type.Caption.onVideo(Palette.VideoSecondary))
        }
    }
    IslandRow(host, "island:keyboardAccessibility", clientText(R.array.stream_keyboard_settings),
        detail = clientText(when {
            host.keyboardServicePending -> R.array.stream_keyboard_pending_hint
            host.keyboardServiceEnabled -> R.array.stream_keyboard_enabled_hint
            else -> R.array.stream_keyboard_settings_hint
        }),
        trailing = {
            Row(verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(4.dp)) {
                BasicText(clientText(if (host.keyboardServiceEnabled) R.array.island_on else R.array.island_off),
                    style = Type.Small.onVideo())
                LineIcon(Icon.ChevronRight)
            }
        }, onClick = host::openKeyboardSettings)
    entries["checkbox_keyboard_volume_to_host"]?.let { SettingRow(host, it, live = true) }
    (host.activity as? com.limelight.Game)?.streamAssist?.let { assist ->
        if (assist.available) {
            LaunchedEffect(assist, host.panel) {
                if (host.panel) assist.refreshKeyboard()
            }
            val autoState = clientText(if (assist.automatic) R.array.island_on else R.array.island_off)
            IslandRow(host, "island:autoKeyboard", clientText(R.array.assist_auto),
                modifier = Modifier.semantics { stateDescription = autoState },
                detail = clientText(assist.keyboardMode),
                trailing = { GlassSwitch(assist.automatic) }, onClick = assist::toggleAutomatic)
            if (assist.automatic) {
                val softState = clientText(if (assist.preferSoft) R.array.island_on else R.array.island_off)
                IslandRow(host, "island:preferSoft", clientText(R.array.assist_prefer),
                    modifier = Modifier.semantics { stateDescription = softState },
                    detail = clientText(R.array.assist_prefer_hint),
                    trailing = { GlassSwitch(assist.preferSoft) }, onClick = assist::togglePreferSoft)
                BasicText(clientText(R.array.assist_last_click, clientText(assist.keyboardResult)),
                    modifier = Modifier.padding(horizontal = 8.dp, vertical = 4.dp),
                    style = Type.Caption.onVideo(Palette.VideoSecondary))
            }
        } else {
            BasicText(clientText(R.array.assist_update), style = Type.Caption.onVideo(Palette.VideoSecondary))
        }
    }
    if (host.phoneKeyboardAvailable) {
        IslandRow(host, "island:phoneKeyboard", clientText(R.array.island_phone_keyboard),
            trailing = { LineIcon(Icon.ChevronRight) }, onClick = host::openPhoneKeyboard)
    }
    val hasTouchscreen = remember(host.activity) {
        host.activity.packageManager.hasSystemFeature(PackageManager.FEATURE_TOUCHSCREEN)
    }
    val touch = entries[Trackpad]?.takeIf { hasTouchscreen }
    if (touch != null) {
        SectionTitle(R.array.island_touch)
        val trackpad = host.catalog.value(Trackpad).toBoolean()
        val labels = listOf(clientText(R.array.island_direct_touch), clientText(R.array.island_trackpad))
        val update: (Int) -> Unit = {
            host.hub.setFocus("island:touchMode", scroll = false)
            val useTrackpad = it == 1
            if (host.panel && useTrackpad != trackpad) host.applyLive(Trackpad, useTrackpad.toString())
        }
        IslandRow(host, "island:touchMode", clientText(R.array.island_touch_mode),
            onAdjust = { update(if (it < 0) 0 else 1); true },
            trailing = { Segmented(labels, if (trackpad) 1 else 0, update) }) { update(if (trackpad) 0 else 1) }
        if (trackpad) {
            entries[PreferenceConfiguration.TRACKPAD_SPEED]?.let { SettingRow(host, it, live = true) }
        }
    }

    LiveInputSettings(host, entries, R.array.island_mouse,
        "checkbox_absolute_mouse_mode", "checkbox_mouse_nav_buttons")
    LiveInputSettings(host, entries, R.array.island_gamepad,
        "checkbox_flip_face_buttons", "checkbox_mouse_emulation", "analog_scrolling",
        "checkbox_vibrate_fallback", "seekbar_vibrate_fallback_strength")

    val osc = entries[VirtualController]
    if (osc != null) {
        SectionTitle(R.array.island_virtual_controller)
        SettingRow(host, osc, live = true)
        if (host.catalog.value(VirtualController).toBoolean()) {
            entries["seekbar_osc_opacity"]?.let { SettingRow(host, it, live = true) }
            if (!host.catalog.value("checkbox_only_show_L3R3").toBoolean()) {
                entries["checkbox_vibrate_osc"]?.let { SettingRow(host, it, live = true) }
            }
            IslandRow(host, "island:layout", clientText(R.array.island_layout),
                trailing = { LineIcon(Icon.ChevronRight) }) { host.callbacks.openVirtualControllerEditor() }
        }
    }
}

@Composable
private fun LiveInputSettings(host: StreamOverlayHost, entries: Map<String, SettingEntry>, title: Int, vararg keys: String) {
    val visibleEntries = keys.mapNotNull { entries[it]?.takeIf(host.catalog::isEnabled) }
    if (visibleEntries.isEmpty()) return
    SectionTitle(title)
    visibleEntries.forEach { entry -> key(entry.key) { SettingRow(host, entry, live = true) } }
}

@Composable
private fun SessionPage(host: StreamOverlayHost) {
    var armed by remember(host.panel) { mutableStateOf(false) }
    LaunchedEffect(armed) {
        if (armed) {
            delay(4_000L)
            armed = false
        }
    }
    Column(Modifier.padding(horizontal = 8.dp, vertical = 8.dp), verticalArrangement = Arrangement.spacedBy(2.dp)) {
        BasicText(host.appName, style = Type.Title.onVideo())
        SessionTime(host.pcName, host.startedAtMs)
    }
    IslandRow(host, "island:reconnect", clientText(R.array.island_reconnect)) { host.reconnectCurrent() }
    IslandRow(host, "island:disconnect", clientText(R.array.island_disconnect)) { host.callbacks.disconnect() }
    IslandRow(host, "island:quit", clientText(if (armed) R.array.island_quit_armed else R.array.island_quit),
        danger = true) {
        if (armed) {
            armed = false
            host.callbacks.quit()
        } else {
            armed = true
        }
    }
}

@Composable
private fun SessionTime(pcName: String, startedAtMs: Long) {
    if (startedAtMs <= 0L) {
        if (pcName.isNotBlank()) BasicText(pcName, style = Type.Small.onVideo(Palette.VideoSecondary))
        return
    }
    fun elapsedMs() = (SystemClock.elapsedRealtime() - startedAtMs).coerceAtLeast(0L)
    var seconds by remember(startedAtMs) { mutableStateOf(elapsedMs() / 1_000L) }
    LaunchedEffect(startedAtMs) {
        while (true) {
            val elapsed = elapsedMs()
            seconds = elapsed / 1_000L
            delay(1_000L - elapsed % 1_000L)
        }
    }
    val duration = clientText(R.array.island_duration, seconds / 60, seconds % 60)
    val text = if (pcName.isBlank()) clientText(R.array.island_elapsed, duration)
    else clientText(R.array.island_session_detail, pcName, duration)
    BasicText(text, style = Type.Small.onVideo().copy(fontFeatureSettings = "tnum"))
}

@Composable
private fun SettingRow(host: StreamOverlayHost, entry: SettingEntry, live: Boolean, displayedValue: String? = null) {
    if (!entry.enabled) return
    val saved = remember(host.catalog, host.revision, entry.key) { host.catalog.value(entry.key) }
    val value = displayedValue ?: if (live) saved else host.pending[entry.key] ?: saved
    fun change(next: String) {
        if (!host.panel || next == value) return
        if (live) {
            host.applyLive(entry.key, next)
        } else if (next == saved) {
            host.pending.remove(entry.key)
        } else {
            host.pending[entry.key] = next
        }
    }
    val focusKey = "island:setting:" + entry.key
    when (entry.kind) {
        SettingKind.TOGGLE -> SwitchRow(host, focusKey, entry.title, value.toBoolean()) { change((!value.toBoolean()).toString()) }
        SettingKind.CHOICE -> ChoiceRow(host, focusKey, entry, value, ::change)
        SettingKind.RANGE -> RangeRow(host, focusKey, entry, value.toIntOrNull() ?: entry.min) { change(it.toString()) }
        SettingKind.ACTION -> Unit
    }
}

@Composable
private fun ChoiceRow(host: StreamOverlayHost, focusKey: String, entry: SettingEntry, value: String, onChange: (String) -> Unit) {
    if (entry.options.isEmpty()) return
    var expanded by remember { mutableStateOf(false) }
    val index = entry.options.indexOfFirst { it.value == value }
    val label = entry.options.getOrNull(index)?.label ?: value
    IslandRow(host, focusKey, entry.title, detail = label,
        onAdjust = { delta ->
            val next = if (index < 0) 0 else (index + delta).coerceIn(entry.options.indices)
            onChange(entry.options[next].value)
            true
        },
        trailing = { LineIcon(if (expanded) Icon.ChevronDown else Icon.ChevronRight, color = Palette.VideoSecondary) }) {
        expanded = !expanded
    }
    val reveal by animateFloatAsState(if (expanded) 1f else 0f, LocalMotion.current.spring(Springs.OrbShow), label = "options")
    if (expanded) {
        val choose: (SettingChoice) -> Unit = {
            host.hub.setFocus(focusKey)
            onChange(it.value)
            expanded = false
        }
        Column(Modifier.padding(start = 10.dp).graphicsLayer { alpha = reveal.coerceIn(0f, 1f); translationY = (reveal - 1f) * 8.dp.toPx() }, verticalArrangement = Arrangement.spacedBy(3.dp)) {
            entry.options.forEach { option ->
                IslandRow(host, focusKey + ":" + option.value, option.label,
                    modifier = Modifier.semantics { selected = option.value == value },
                    trailing = if (option.value == value) ({ LineIcon(Icon.Check, color = Palette.VideoInk) }) else null) { choose(option) }
            }
        }
    }
}

@Composable
private fun RangeRow(host: StreamOverlayHost, focusKey: String, entry: SettingEntry, value: Int, onChange: (Int) -> Unit) {
    if (entry.min >= entry.max) return
    val normalized = value.coerceIn(entry.min, entry.max)
    val display = when (entry.key) {
        "seekbar_bitrate_kbps" -> clientText(R.array.island_mbps, reading(value / 1000f))
        else -> clientText(R.array.island_percent, reading(value.toFloat(), whole = true))
    }
    val preview by rememberUpdatedState(onChange)
    fun snap(raw: Float): Int =
        (entry.min + ((raw.coerceIn(entry.min.toFloat(), entry.max.toFloat()) - entry.min) / entry.step).roundToInt() * entry.step)
            .coerceIn(entry.min, entry.max)
    fun adjust(delta: Int) = onChange(snap(normalized + delta * entry.keyStep.toFloat()))
    Row(
        Modifier
            .fillMaxWidth()
            .heightIn(min = 52.dp)
            .clearGlass({ 18.dp }, RowFill)
            .focusTarget(host.hub, focusKey, IslandScope, radius = 18.dp, clickable = false, role = null,
                onAdjust = { delta -> adjust(delta); true }) { adjust(1) }
            .semantics(mergeDescendants = true) {
                progressBarRangeInfo = ProgressBarRangeInfo(normalized.toFloat(), entry.min.toFloat()..entry.max.toFloat(),
                    ((entry.max - entry.min) / entry.step - 1).coerceAtLeast(0))
                setProgress { requested -> onChange(snap(requested)); true }
            }
            .padding(horizontal = 12.dp),
        horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically,
    ) {
        Column(Modifier.weight(1f)) {
            BasicText(entry.title, style = Type.Button.onVideo())
            BasicText(display, style = Type.Caption.onVideo().copy(fontFeatureSettings = "tnum"))
        }
        val setFromX: (Float, Int, Float) -> Unit = { x, width, inset ->
            host.hub.setFocus(focusKey, scroll = false)
            val fraction = ((x - inset) / (width - inset * 2).coerceAtLeast(1f)).coerceIn(0f, 1f)
            preview(snap(entry.min + fraction * (entry.max - entry.min)))
        }
        Canvas(
            Modifier
                .weight(1f)
                .height(48.dp)
                .pointerInput(entry.key, entry.min, entry.max, entry.step) {
                    detectTapGestures { point -> setFromX(point.x, size.width, 8.dp.toPx()) }
                }
                .pointerInput(entry.key, entry.min, entry.max, entry.step) {
                    detectHorizontalDragGestures(
                        onDragStart = { point -> setFromX(point.x, size.width, 8.dp.toPx()) },
                    ) { change, _ ->
                        setFromX(change.position.x, size.width, 8.dp.toPx())
                    }
                },
        ) {
            val centerY = size.height / 2
            val inset = 8.dp.toPx()
            val x = inset + (size.width - inset * 2).coerceAtLeast(0f) * (normalized - entry.min) / (entry.max - entry.min)
            drawGlassRange(inset, (size.width - inset).coerceAtLeast(inset), x, centerY)
        }
    }
}

@Composable
private fun SectionTitle(resource: Int) {
    Spacer(Modifier.height(2.dp))
    BasicText(clientText(resource), modifier = Modifier.padding(horizontal = 8.dp),
        style = Type.style(15.sp, FontWeight.Bold).onVideo())
}

@Composable
private fun SwitchRow(host: StreamOverlayHost, key: String, label: String, checked: Boolean, onToggle: () -> Unit) {
    val state = clientText(if (checked) R.array.island_on else R.array.island_off)
    IslandRow(host, key, label, modifier = Modifier.semantics { stateDescription = state },
        trailing = { GlassSwitch(checked) }, onClick = onToggle)
}

@Composable
private fun IslandRow(
    host: StreamOverlayHost,
    key: String,
    label: String,
    modifier: Modifier = Modifier,
    detail: String? = null,
    danger: Boolean = false,
    enabled: Boolean = true,
    onAdjust: ((Int) -> Boolean)? = null,
    trailing: (@Composable () -> Unit)? = null,
    onClick: () -> Unit,
) {
    PanelRow(host.hub, key, IslandScope, label,
        modifier = modifier.clearGlass({ 18.dp }, if (danger) Palette.VideoDanger.copy(alpha = 0.07f) else RowFill),
        detail = detail, danger = danger, enabled = enabled && host.panel, radius = 18.dp, onAdjust = onAdjust,
        trailing = trailing?.let { content -> { content() } }, onVideo = true) {
        if (enabled && host.panel) onClick()
    }
}
