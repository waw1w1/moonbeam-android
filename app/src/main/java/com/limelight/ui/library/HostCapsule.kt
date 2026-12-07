package com.limelight.ui.library

import android.os.Build
import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.requiredWidth
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.wrapContentSize
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.SideEffect
import com.limelight.ui.VariantHooks
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.rememberCoroutineScope
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.draw.clip
import androidx.compose.ui.graphics.BlurEffect
import androidx.compose.ui.graphics.TileMode
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.layout
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringArrayResource
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Constraints
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.R
import com.limelight.nvstream.StreamStartPolicy
import com.limelight.nvstream.SuperScreenConfig
import com.limelight.ui.data.HostState
import com.limelight.ui.data.HostUi
import com.limelight.ui.focus.focusTarget
import com.limelight.ui.glass.DotKind
import com.limelight.ui.glass.GlassSwitch
import com.limelight.ui.glass.GlassTextField
import com.limelight.ui.glass.Icon
import com.limelight.ui.glass.LineIcon
import com.limelight.ui.glass.LocalBackdrop
import com.limelight.ui.glass.PanelRow
import com.limelight.ui.glass.Pill
import com.limelight.ui.glass.PillStyle
import com.limelight.ui.glass.Segmented
import com.limelight.ui.glass.StatusDot
import com.limelight.ui.glass.libraryGlass
import com.limelight.ui.library.LibraryModel.Companion.KEY_HOST_FACE
import com.limelight.ui.library.LibraryModel.Companion.SCOPE_HOSTS
import com.limelight.ui.library.LibraryModel.Companion.SCOPE_LIBRARY
import com.limelight.ui.theme.Dimens
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.Springs
import com.limelight.ui.theme.Type
import kotlinx.coroutines.launch
import kotlin.math.max
import kotlin.math.roundToInt

private fun lerp(a: Float, b: Float, t: Float) = a + (b - a) * t

@Composable
fun hostStatus(h: HostUi): String = when {
    h.state == HostState.Offline -> stringResource(R.string.ui_host_offline)
    h.state == HostState.Unknown -> stringResource(R.string.ui_host_connecting)
    !h.paired -> stringResource(R.string.ui_host_unpaired)
    h.runningAppId != 0 && h.runningAppName != null -> stringResource(R.string.ui_host_running, h.runningAppName)
    h.runningAppId != 0 -> stringResource(R.string.ui_host_running_unknown)
    else -> stringResource(R.string.ui_host_online)
}

fun dotOf(h: HostUi?): DotKind = when {
    h == null -> DotKind.Offline
    h.state == HostState.Online && h.paired -> DotKind.Online
    h.state == HostState.Online -> DotKind.Attention
    else -> DotKind.Offline
}

/**
 * The host capsule. It pours open, as the same glass shape, into the host
 * list and the host's pages (actions, add, Super Screen, details, network
 * test), and drains back into the capsule.
 */
@Composable
fun HostCapsule(
    model: LibraryModel,
    hosts: List<HostUi>,
    ready: Boolean,
    topInset: Dp,
    leftInset: Dp,
    maxHeight: Dp,
    maxFaceWidth: Dp,
    panelWidth: Dp,
    faceHeight: Dp,
    stacked: Boolean,
    actions: LibraryActions,
) {
    SideEffect { VariantHooks.recomposed("HostCapsule") }
    val hub = model.hub
    val motion = LocalMotion.current
    val density = LocalDensity.current
    val backdrop = LocalBackdrop.current
    val pages = model.hostPages
    val open = pages != null
    val page = pages?.lastOrNull() ?: HostPage.List
    val host = model.selectedHost(hosts)

    val p = remember { Animatable(0f) }
    LaunchedEffect(open) { p.animateTo(if (open) 1f else 0f, motion.spring(Springs.HostOpen)) }
    var faceW by remember { mutableIntStateOf(0) }
    var listH by remember { mutableIntStateOf(0) }
    val height = remember { Animatable(0f) }
    var shownPage by remember { mutableStateOf<HostPage>(HostPage.List) }
    if (open) shownPage = page
    LaunchedEffect(listH) {
        if (listH <= 0) return@LaunchedEffect
        if (height.value == 0f || p.value < 0.05f) height.snapTo(listH.toFloat())
        else height.animateTo(listH.toFloat(), motion.spring(Springs.IslandHeight))
    }
    LaunchedEffect(page, open) {
        if (!open) return@LaunchedEffect
        withFrameNanos { }
        hub.ensureFocus()
    }

    val panelW = with(density) { panelWidth.roundToPx() }
    val capsuleH = with(density) { faceHeight.toPx() }
    val maxH = with(density) { maxHeight.toPx() }

    Box(
        Modifier
            .padding(start = leftInset, top = topInset + Dimens.CapsuleTop)
            .layout { measurable, _ ->
                val t = p.value
                val w = lerp(faceW.toFloat(), panelW.toFloat(), t).roundToInt().coerceAtLeast(1)
                val target = minOf(height.value.coerceAtLeast(capsuleH), maxH)
                val h = max(40.dp.toPx(), lerp(capsuleH, target, t)).roundToInt()
                val placeable = measurable.measure(Constraints.fixed(w, h))
                layout(w, h) { placeable.place(0, 0) }
            }
            .libraryGlass(
                backdrop,
                radius = { lerp(28f, 30f, p.value.coerceIn(0f, 1f)).dp },
                refract = { p.targetValue == 0f && !p.isRunning },
            ),
    ) {
        // The face: dot, host name, status, chevron
        Row(
            Modifier
                .wrapContentSize(Alignment.TopStart, unbounded = true)
                .widthIn(max = maxFaceWidth)
                .onSizeChanged { faceW = it.width }
                .height(faceHeight)
                .graphicsLayer { alpha = (1f - p.value * 2.5f).coerceIn(0f, 1f) }
                .focusTarget(
                    hub, KEY_HOST_FACE, SCOPE_LIBRARY, radius = 28.dp, enabled = !open,
                    onMenu = if (host != null) ({ model.openHosts(HostPage.Actions(host.uuid)) }) else null,
                ) { if (hosts.isEmpty()) model.openHosts(HostPage.Add) else model.openHosts() }
                .padding(start = 22.dp, end = 20.dp)
                .widthIn(max = 640.dp),
            verticalAlignment = Alignment.CenterVertically,
            horizontalArrangement = Arrangement.spacedBy(10.dp),
        ) {
            StatusDot(dotOf(host))
            if (host != null && stacked) {
                Column(Modifier.weight(1f, fill = false)) {
                    BasicText(host.name, style = Type.style(17.sp, FontWeight.SemiBold, onGlass = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(hostStatus(host), style = Type.Small, maxLines = 2, overflow = TextOverflow.Ellipsis)
                }
            } else if (host != null) {
                BasicText(host.name, style = Type.style(17.sp, FontWeight.SemiBold, onGlass = true), maxLines = 1)
                BasicText(hostStatus(host), style = Type.style(15.sp, color = Palette.Ink2, onGlass = true),
                    maxLines = 1, overflow = TextOverflow.Ellipsis, modifier = Modifier.weight(1f, fill = false))
            } else {
                BasicText(
                    stringResource(if (ready || hosts.isEmpty()) R.string.ui_hosts_searching else R.string.ui_host_connecting),
                    style = Type.style(17.sp, FontWeight.SemiBold, onGlass = true), maxLines = 1,
                )
            }
            LineIcon(Icon.ChevronDown)
        }
        // The open panel
        val t = ((p.value - 0.3f) / 0.5f).coerceIn(0f, 1f)
        if (p.value > 0.001f || open) {
            Column(
                Modifier
                    .wrapContentSize(Alignment.TopStart, unbounded = true)
                    .requiredWidth(panelWidth)
                    .onSizeChanged { listH = it.height }
                    .graphicsLayer {
                        alpha = t
                        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && t < 0.999f) {
                            val r = (1f - t) * 8.dp.toPx()
                            renderEffect = if (r > 0.5f) BlurEffect(r, r, TileMode.Decal) else null
                        } else renderEffect = null
                    }
                    .padding(8.dp),
            ) {
                val pageScroll = rememberScrollState()
                val textPage = shownPage is HostPage.Details || shownPage == HostPage.NetTest
                SettleIn(shownPage, pages?.size ?: 1, Modifier.heightIn(max = maxHeight - 16.dp)
                    .then(if (textPage) Modifier else Modifier.verticalScroll(pageScroll))) {
                    HostPageContent(model, hosts, shownPage, actions)
                }
            }
        }
    }
}

@Composable
internal fun HostPageContent(model: LibraryModel, hosts: List<HostUi>, page: HostPage, actions: LibraryActions, desktopOnly: Boolean = false) {
    when (page) {
        HostPage.List -> HostListPage(model, hosts)
        is HostPage.Actions -> hosts.firstOrNull { it.uuid == page.uuid }?.let { HostActionsPage(model, it, actions, desktopOnly) }
        HostPage.Add -> AddHostPage(model)
        is HostPage.SuperScreen -> hosts.firstOrNull { it.uuid == page.uuid }?.let { SuperScreenPage(model, it) }
        is HostPage.Details -> DetailsPage(model, hosts.firstOrNull { it.uuid == page.uuid }?.name ?: "", model.backend.hostDetails(page.uuid))
        HostPage.NetTest -> NetTestPage(model)
    }
}

@Composable
private fun HostListPage(model: LibraryModel, hosts: List<HostUi>) {
    val hub = model.hub
    for (h in hosts) {
        val sel = h.uuid == model.selected
        Row(Modifier.fillMaxWidth(), verticalAlignment = Alignment.CenterVertically) {
            Row(
                Modifier
                    .weight(1f)
                    .height(Dimens.HostRowHeight)
                    .clip(RoundedCornerShape(22.dp))
                    .focusTarget(hub, "host:${h.uuid}", SCOPE_HOSTS, radius = 22.dp,
                        onMenu = { model.pushHostPage(HostPage.Actions(h.uuid)) }) {
                        model.closeHosts()
                        if (!sel) model.select(h.uuid)
                    }
                    .padding(horizontal = 16.dp),
                verticalAlignment = Alignment.CenterVertically,
                horizontalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                StatusDot(dotOf(h))
                Column(Modifier.weight(1f)) {
                    BasicText(h.name, style = Type.style(17.sp, FontWeight.SemiBold, onGlass = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
                    BasicText(hostStatus(h), style = Type.style(14.sp, color = Palette.Ink2, onGlass = true), maxLines = 1, overflow = TextOverflow.Ellipsis)
                }
                if (sel) LineIcon(Icon.Check)
            }
            val label = stringResource(R.string.ui_host_actions, h.name)
            Box(
                Modifier
                    .size(48.dp)
                    .clip(RoundedCornerShape(24.dp))
                    .focusTarget(hub, "hostMore:${h.uuid}", SCOPE_HOSTS, radius = 24.dp) { model.pushHostPage(HostPage.Actions(h.uuid)) }
                    .semantics { contentDescription = label },
                contentAlignment = Alignment.Center,
            ) { LineIcon(Icon.More, color = Palette.Ink2) }
        }
    }
    Row(
        Modifier
            .fillMaxWidth()
            .height(Dimens.HostRowHeight)
            .clip(RoundedCornerShape(22.dp))
            .focusTarget(hub, "host:add", SCOPE_HOSTS, radius = 22.dp) { model.pushHostPage(HostPage.Add) }
            .padding(horizontal = 16.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        LineIcon(Icon.Plus, color = Palette.Ink2)
        BasicText(stringResource(R.string.ui_add_host), style = Type.style(16.sp, color = Palette.Ink2))
    }
}

@Composable
private fun HostActionsPage(model: LibraryModel, h: HostUi, actions: LibraryActions, desktopOnly: Boolean) {
    val hub = model.hub
    val backend = model.backend
    val back = stringResource(R.string.ui_back)
    PanelHeader(hub, SCOPE_HOSTS, h.name, hostStatus(h), "hostAct:back", back) { model.popHostPage() }
    val online = h.state == HostState.Online
    if (online && h.paired && h.runningAppId != 0) {
        val runningAppId = h.runningAppId
        val name = h.runningAppName ?: stringResource(R.string.ui_running_app_fallback)
        if (!desktopOnly) PanelRow(hub, "hostAct:resume", SCOPE_HOSTS, stringResource(R.string.ui_act_resume, name)) {
            val (intent, why) = backend.startIntent(h.uuid,
                com.limelight.ui.data.AppUi(runningAppId, name, false, false), StreamStartPolicy.RESUME_ONLY)
            if (intent != null) { model.closeHosts(); actions.launch(intent) } else model.toast(why)
        }
        val quitKey = "hostAct:quit:${h.uuid}:$runningAppId"
        val armedQuit = model.armed[quitKey] == true
        PanelRow(hub, "hostAct:quit", SCOPE_HOSTS,
            if (armedQuit) stringResource(R.string.ui_quit_armed) else stringResource(R.string.ui_act_quit, name), danger = true) {
            model.twoStep(quitKey) { model.launch { model.toast(backend.quit(h.uuid, runningAppId).message) } }
        }
    }
    if (!online && h.canWake) {
        val wake = model.wakeState(h.uuid)
        PanelRow(hub, "hostAct:wake", SCOPE_HOSTS, stringResource(wake?.labelRes ?: R.string.ui_act_wake), enabled = wake == null) {
            model.wake(h)
        }
    }
    if (model.isPairing(h.uuid)) {
        PanelRow(hub, "hostAct:cancelPair", SCOPE_HOSTS, stringResource(android.R.string.cancel)) {
            model.cancelPairing(h.uuid)
        }
    } else if (online && !h.paired) {
        PanelRow(hub, "hostAct:pair", SCOPE_HOSTS, stringResource(R.string.ui_pair_start)) {
            model.closeHosts()
            model.select(h.uuid)
            model.pair(h)
        }
    }
    if (online && h.paired) {
        val showing = model.showHidden[h.uuid] == true
        if (!desktopOnly) PanelRow(hub, "hostAct:hidden", SCOPE_HOSTS, stringResource(R.string.ui_act_show_hidden), trailing = { GlassSwitch(showing) }) {
            model.showHidden[h.uuid] = !showing
            if (model.selected != h.uuid) model.select(h.uuid)
        }
        if (h.supportsSuperScreen || h.superScreenEnabled) {
            PanelRow(hub, "hostAct:ss", SCOPE_HOSTS, stringResource(R.string.super_screen),
                detail = if (h.superScreenEnabled) stringResource(R.string.ui_ss_on) else stringResource(R.string.ui_ss_off),
                trailing = { LineIcon(Icon.ChevronRight, color = Palette.Ink2) }) {
                model.pushHostPage(HostPage.SuperScreen(h.uuid))
            }
        }
    }
    if (h.nvidiaServer) {
        PanelRow(hub, "hostAct:eol", SCOPE_HOSTS, stringResource(R.string.pcview_menu_eol).trim()) { actions.openEolFaq() }
    }
    PanelRow(hub, "hostAct:net", SCOPE_HOSTS, stringResource(R.string.pcview_menu_test_network).trim(),
        trailing = { LineIcon(Icon.ChevronRight, color = Palette.Ink2) }) { model.pushHostPage(HostPage.NetTest) }
    PanelRow(hub, "hostAct:details", SCOPE_HOSTS, stringResource(R.string.pcview_menu_details).trim(),
        trailing = { LineIcon(Icon.ChevronRight, color = Palette.Ink2) }) { model.pushHostPage(HostPage.Details(h.uuid)) }
    if (online && h.paired) {
        val armed = model.armed["hostAct:unpair"] == true
        PanelRow(hub, "hostAct:unpair", SCOPE_HOSTS,
            stringResource(if (armed) R.string.ui_unpair_armed else R.string.ui_act_unpair), danger = armed) {
            model.twoStep("hostAct:unpair") { model.launch { model.toast(backend.unpair(h.uuid).message) } }
        }
    }
    val armedDelete = model.armed["hostAct:delete"] == true
    val deleted = stringResource(R.string.ui_deleted, h.name)
    PanelRow(hub, "hostAct:delete", SCOPE_HOSTS,
        stringResource(if (armedDelete) R.string.ui_delete_armed else R.string.ui_act_delete), danger = true) {
        model.twoStep("hostAct:delete") {
            model.closeHosts()
            model.deleteHost(h.uuid)
            model.toast(deleted)
        }
    }
}

@Composable
private fun AddHostPage(model: LibraryModel) {
    val hub = model.hub
    val scope = rememberCoroutineScope()
    val emptyAddress = stringResource(R.string.addpc_enter_ip)
    val checkingAddress = stringResource(R.string.ui_add_working)
    var address by remember { mutableStateOf("") }
    var working by remember { mutableStateOf(false) }
    var message by remember { mutableStateOf<String?>(null) }
    val submit: () -> Unit = {
        if (!working) {
            if (address.isBlank()) message = emptyAddress
            else {
                working = true
                message = checkingAddress
                scope.launch {
                    val r = model.backend.addHost(address)
                    working = false
                    if (r.ok) {
                        model.toast(r.message)
                        model.closeHosts()
                    } else message = r.message
                }
            }
        }
    }
    PanelHeader(hub, SCOPE_HOSTS, stringResource(R.string.ui_add_host), stringResource(R.string.ui_add_hint),
        if ((model.hostPages?.size ?: 0) > 1) "add:back" else null, stringResource(R.string.ui_back)) { model.popHostPage() }
    PanelSpacer(6.dp)
    GlassTextField(
        hub, "add:field", SCOPE_HOSTS, address, {
            // Chinese keyboards type full-width punctuation; addresses need ASCII
            address = it.replace('。', '.').replace('．', '.').replace('：', ':')
            message = null
        },
        placeholder = stringResource(R.string.ui_add_placeholder),
        modifier = Modifier.padding(horizontal = 6.dp),
        onEditing = { model.textEditing = it },
        onDone = submit,
    )
    if (message != null) {
        BasicText(message!!, style = Type.Caption.copy(lineHeight = 18.sp), modifier = Modifier.padding(horizontal = 14.dp, vertical = 8.dp))
    } else PanelSpacer(10.dp)
    Pill(model.hub, "add:go", SCOPE_HOSTS, stringResource(R.string.ui_add_button),
        if (working) PillStyle.Disabled else PillStyle.Primary,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp), onClick = submit)
    PanelSpacer(6.dp)
}

@Composable
private fun SuperScreenPage(model: LibraryModel, h: HostUi) {
    val hub = model.hub
    val invalidDimension = stringResource(R.string.super_screen_invalid, SuperScreenConfig.MAX_DIMENSION)
    val invalidRate = stringResource(R.string.super_screen_invalid, SuperScreenConfig.MAX_HZ)
    val saved = stringResource(R.string.ui_ss_saved)
    val initial = remember(h.uuid) { model.backend.superScreen(h.uuid) }
    var enabled by remember { mutableStateOf(initial.enabled) }
    var mode by remember { mutableStateOf(initial.mode) }
    var width by remember { mutableStateOf(initial.width.toString()) }
    var heightText by remember { mutableStateOf(initial.height.toString()) }
    var hz by remember { mutableStateOf(initial.hz.toString()) }
    var error by remember { mutableStateOf<String?>(null) }
    val modes = stringArrayResource(R.array.super_screen_modes).toList()
    PanelHeader(hub, SCOPE_HOSTS, stringResource(R.string.super_screen), h.name, "ss:back", stringResource(R.string.ui_back)) { model.popHostPage() }
    PanelRow(hub, "ss:enabled", SCOPE_HOSTS, stringResource(R.string.super_screen_enable), trailing = { GlassSwitch(enabled) }) { enabled = !enabled }
    if (enabled) {
        val modeValues = SuperScreenConfig.Mode.values()
        PanelRow(hub, "ss:mode", SCOPE_HOSTS, stringResource(R.string.super_screen_mode),
            onAdjust = { d ->
                val i = (mode.ordinal + d).coerceIn(0, modeValues.size - 1)
                mode = modeValues[i]
                true
            }) {
            mode = modeValues[(mode.ordinal + 1) % modeValues.size]
        }
        Segmented(modes, mode.ordinal, { mode = modeValues[it] }, Modifier.padding(start = 8.dp, bottom = 4.dp))
        if (mode == SuperScreenConfig.Mode.custom) {
            NumberField(model, "ss:w", stringResource(R.string.super_screen_width), width) { width = it }
            NumberField(model, "ss:h", stringResource(R.string.super_screen_height), heightText) { heightText = it }
        }
        NumberField(model, "ss:hz", stringResource(R.string.super_screen_hz), hz) { hz = it }
    }
    if (error != null) BasicText(error!!, style = Type.Caption.copy(color = Palette.Warn), modifier = Modifier.padding(horizontal = 14.dp, vertical = 6.dp))
    PanelSpacer(6.dp)
    Pill(hub, "ss:save", SCOPE_HOSTS, stringResource(R.string.ui_save), PillStyle.Primary,
        modifier = Modifier.fillMaxWidth().padding(horizontal = 6.dp)) {
        fun read(text: String, maximum: Int): Int? = text.trim().toIntOrNull()?.takeIf { it in 1..maximum }
        val custom = enabled && mode == SuperScreenConfig.Mode.custom
        val w = if (custom) read(width, SuperScreenConfig.MAX_DIMENSION) else initial.width
        val hh = if (custom) read(heightText, SuperScreenConfig.MAX_DIMENSION) else initial.height
        val rate = if (enabled) read(hz, SuperScreenConfig.MAX_HZ) else initial.hz
        if (w == null || hh == null) {
            error = invalidDimension
        } else if (rate == null) {
            error = invalidRate
        } else {
            model.backend.saveSuperScreen(h.uuid, SuperScreenConfig(enabled, mode, w, hh, rate))
            model.toast(saved)
            model.popHostPage()
        }
    }
    PanelSpacer(6.dp)
}

@Composable
private fun NumberField(model: LibraryModel, key: String, label: String, value: String, onChange: (String) -> Unit) {
    Row(Modifier.fillMaxWidth().padding(start = 14.dp, end = 6.dp, top = 4.dp), verticalAlignment = Alignment.CenterVertically) {
        BasicText(label, style = Type.Row, modifier = Modifier.weight(1f))
        GlassTextField(model.hub, key, SCOPE_HOSTS, value, { v -> onChange(v.filter { it.isDigit() }.take(5)) },
            placeholder = label, number = true, modifier = Modifier.requiredWidth(132.dp),
            onEditing = { model.textEditing = it })
    }
}

@Composable
private fun DetailsPage(model: LibraryModel, name: String, text: String) {
    PanelHeader(model.hub, SCOPE_HOSTS, stringResource(R.string.title_details).trim(), name, "details:back", stringResource(R.string.ui_back)) { model.popHostPage() }
    PanelText(text, model.hub, SCOPE_HOSTS, mono = true)
    PanelSpacer(6.dp)
}

@Composable
private fun NetTestPage(model: LibraryModel) {
    var result by remember { mutableStateOf<String?>(null) }
    LaunchedEffect(Unit) { result = model.backend.testNetwork() }
    PanelHeader(model.hub, SCOPE_HOSTS,
        stringResource(if (result == null) R.string.nettest_title_waiting else R.string.nettest_title_done).trim(), null,
        "net:back", stringResource(R.string.ui_back)) { model.popHostPage() }
    PanelText(result ?: stringResource(R.string.nettest_text_waiting), model.hub, SCOPE_HOSTS)
    PanelSpacer(6.dp)
}

