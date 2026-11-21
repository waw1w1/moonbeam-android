package com.limelight.ui.library

import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.core.Animatable
import androidx.compose.animation.core.animateDpAsState
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.displayCutout
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.collectAsState
import androidx.compose.runtime.getValue
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.CornerRadius
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Size
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.graphics.drawscope.Stroke
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.text.style.TextOverflow
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import com.limelight.Game
import com.limelight.R
import com.limelight.ui.data.AppsState
import com.limelight.ui.data.HostState
import com.limelight.ui.data.PairStep
import com.limelight.ui.focus.FocusLens
import com.limelight.ui.focus.focusTarget
import com.limelight.ui.glass.Icon
import com.limelight.ui.glass.LineIcon
import com.limelight.ui.glass.StatusDot
import com.limelight.ui.glass.clearGlass
import com.limelight.ui.library.LibraryModel.Companion.KEY_HOST_FACE
import com.limelight.ui.library.LibraryModel.Companion.KEY_SETTINGS
import com.limelight.ui.library.LibraryModel.Companion.SCOPE_LIBRARY
import com.limelight.ui.library.LibraryModel.Companion.SCOPE_HOSTS
import com.limelight.ui.stream.StreamCover
import com.limelight.ui.stream.StreamCoverHandoff
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.Type
import com.limelight.ui.theme.pageTransition

internal const val DesktopActionKey = "home:desktop"

@Composable
internal fun DesktopHome(model: LibraryModel, actions: LibraryActions, tvPadding: Dp) {
    val hosts by model.backend.hosts.collectAsState()
    LaunchedEffect(hosts) { model.reconcile(hosts) }
    val host = model.selectedHost(hosts)
    val apps = host?.let { selected -> key(selected.uuid) { model.backend.apps(selected.uuid).collectAsState().value } }
    val desktop = (apps as? AppsState.Ready)?.apps?.let { entries ->
        entries.firstOrNull { it.id == host.runningAppId && isDesktopEntry(it.name) }
            ?: entries.firstOrNull { isDesktopEntry(it.name) }
    }
    val motion = LocalMotion.current
    val launch = model.streamLaunch
    val progress = remember { Animatable(0f) }
    LaunchedEffect(launch, model.returningFromStream) {
        if (launch == null) return@LaunchedEffect
        if (model.returningFromStream) {
            progress.animateTo(0f, motion.water(230))
            model.finishStreamTransition()
        } else {
            progress.animateTo(1f, motion.water(290))
            StreamCoverHandoff.offer(launch, StreamCover(launch.getStringExtra(Game.EXTRA_APP_NAME).orEmpty(), null, desktop = true))
            actions.launchPreparedStream(launch)
        }
    }

    val page = model.hostPages?.lastOrNull()
    val open = page != null
    val hub = model.hub
    LaunchedEffect(open, page, host?.uuid) {
        withFrameNanos { }
        if (!open && hub.current?.let(hub::node)?.enabled != true) hub.setFocus(KEY_HOST_FACE, scroll = false)
        hub.ensureFocus()
    }
    val pair = host?.let { model.pairingStep(it.uuid) }
    val waking = host?.let { model.wakeState(it.uuid) }
    val action = when {
        launch != null -> R.string.ui_add_working
        host == null -> R.string.ui_add_host
        pair == PairStep.Connecting || pair is PairStep.ShowPin -> android.R.string.cancel
        host.state == HostState.Offline -> waking?.labelRes ?: if (host.canWake) R.string.ui_act_wake else R.string.ui_host_offline
        host.state == HostState.Unknown -> R.string.ui_host_connecting
        !host.paired -> R.string.ui_pair_start
        apps is AppsState.Failed -> R.string.ui_retry
        else -> R.string.ui_connect_desktop
    }
    val enabled = !open && launch == null && when {
        host == null -> true
        pair == PairStep.Connecting || pair is PairStep.ShowPin -> true
        host.state == HostState.Offline -> host.canWake && waking == null
        host.state == HostState.Unknown -> false
        !host.paired -> true
        apps is AppsState.Failed -> true
        else -> desktop != null
    }
    val radius by animateDpAsState(if (open) 23.dp else 19.dp, motion.water(420), label = "host glass")
    val actionRadius = (18f + progress.value * 11f).dp

    Box(Modifier.fillMaxSize()) {
        PearlBackground()
        BoxWithConstraints(Modifier.fillMaxSize().windowInsetsPadding(WindowInsets.displayCutout)
            .padding(horizontal = maxOf(20.dp, tvPadding), vertical = maxOf(16.dp, tvPadding))) {
            val usableHeight = maxHeight
            val portrait = maxHeight > maxWidth
            Column(Modifier.fillMaxSize().verticalScroll(rememberScrollState())) {
                Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween,
                    verticalAlignment = Alignment.CenterVertically) {
                    BasicText(stringResource(R.string.app_label), style = Type.Title)
                    Row(Modifier.clearGlass({ 24.dp })
                        .focusTarget(hub, KEY_SETTINGS, SCOPE_LIBRARY, enabled = !open && launch == null, radius = 24.dp) { actions.openSettings() }
                        .heightIn(min = 48.dp).padding(horizontal = 14.dp),
                        horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                        LineIcon(Icon.Sliders, size = 17.dp)
                        BasicText(stringResource(R.string.ui_settings), style = Type.Small)
                    }
                }
                Column(Modifier.align(Alignment.CenterHorizontally)
                    .padding(top = (usableHeight * if (portrait) .13f else .18f).coerceIn(14.dp, 122.dp))
                    .widthIn(max = 470.dp).fillMaxWidth().clearGlass({ 31.dp }, tint = Color.White.copy(alpha = .12f))
                    .padding(if (portrait) 16.dp else 22.dp), verticalArrangement = Arrangement.spacedBy(12.dp)) {
                    Column(Modifier.fillMaxWidth().clearGlass({ radius })) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 68.dp)
                            .focusTarget(hub, KEY_HOST_FACE, if (open) SCOPE_HOSTS else SCOPE_LIBRARY, enabled = launch == null, radius = 19.dp,
                                onMenu = host?.let { selected -> { model.openHosts(HostPage.Actions(selected.uuid)) } }) {
                                if (open) model.closeHosts()
                                else if (hosts.isEmpty()) model.openHosts(HostPage.Add) else model.openHosts()
                            }.padding(horizontal = 12.dp, vertical = 9.dp),
                            horizontalArrangement = Arrangement.spacedBy(12.dp), verticalAlignment = Alignment.CenterVertically) {
                            MonitorGlyph()
                            Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(3.dp)) {
                                BasicText(host?.name ?: stringResource(R.string.ui_hosts_searching), style = Type.Label,
                                    maxLines = 2, overflow = TextOverflow.Ellipsis)
                                if (host != null) Row(horizontalArrangement = Arrangement.spacedBy(6.dp), verticalAlignment = Alignment.CenterVertically) {
                                    StatusDot(dotOf(host))
                                    BasicText(hostStatus(host), style = Type.Small, maxLines = 1, overflow = TextOverflow.Ellipsis)
                                }
                            }
                            LineIcon(Icon.ChevronDown, size = 18.dp)
                        }
                        AnimatedVisibility(open,
                            enter = expandVertically(motion.water(420), expandFrom = Alignment.Top) + fadeIn(motion.water(240, 105)),
                            exit = shrinkVertically(motion.water(390), shrinkTowards = Alignment.Top) + fadeOut(motion.water(165))) {
                            var retained by remember { mutableStateOf(page) }
                            if (page != null) SideEffect { retained = page }
                            val shown = page ?: retained ?: HostPage.List
                            val ownsScroll = shown is HostPage.Details || shown == HostPage.NetTest
                            Column(Modifier.heightIn(max = (usableHeight * .53f).coerceAtLeast(92.dp))
                                .pageTransition(shown, model.hostPages?.size ?: 1)
                                .then(if (ownsScroll) Modifier else Modifier.verticalScroll(rememberScrollState())).padding(6.dp)) {
                                HostPageContent(model, hosts, shown, actions, desktopOnly = true)
                            }
                        }
                    }
                    if (!open) {
                        Row(Modifier.fillMaxWidth().heightIn(min = 54.dp)
                            .clearGlass({ actionRadius }, tint = if (enabled || launch != null) Color(0x5584D2E6) else Color.White.copy(alpha = .06f))
                            .focusTarget(hub, DesktopActionKey, SCOPE_LIBRARY, enabled = enabled, radius = 18.dp) {
                                when {
                                    host == null -> model.openHosts(HostPage.Add)
                                    pair == PairStep.Connecting || pair is PairStep.ShowPin -> model.cancelPairing(host.uuid)
                                    host.state == HostState.Offline -> model.wake(host)
                                    !host.paired -> model.pair(host)
                                    apps is AppsState.Failed -> model.select(host.uuid)
                                    desktop != null -> {
                                        val (intent, why) = model.backend.startIntent(host.uuid, desktop)
                                        if (intent != null) actions.launch(intent) else model.toast(why)
                                    }
                                }
                            }.padding(horizontal = 12.dp),
                            horizontalArrangement = Arrangement.spacedBy(8.dp, Alignment.CenterHorizontally),
                            verticalAlignment = Alignment.CenterVertically) {
                            BasicText(stringResource(action), style = Type.Button.copy(color = if (enabled || launch != null) Palette.Ink else Palette.Ink2))
                            if (action == R.string.ui_connect_desktop && enabled) LineIcon(Icon.ChevronRight, size = 15.dp)
                        }
                        val detail = when {
                            pair is PairStep.ShowPin -> stringResource(R.string.ui_pin_body) + "\n" + pair.pin
                            pair is PairStep.Failed && !host.paired -> pair.message
                            apps is AppsState.Failed && host.state == HostState.Online && host.paired -> apps.reason
                            apps is AppsState.Ready && desktop == null && host.state == HostState.Online && host.paired -> stringResource(R.string.ui_desktop_missing)
                            host?.state == HostState.Online && host.paired && apps == AppsState.Loading -> stringResource(R.string.ui_desktop_checking)
                            else -> null
                        }
                        if (detail != null) BasicText(detail, Modifier.padding(horizontal = 6.dp), style = Type.Small)
                    }
                }
            }
        }
        HintBar(model.toast, 0.dp)
        FocusLens(hub, Offset.Zero, null, coverRect = { it }, ringColor = Palette.PaperAccent)
    }
}

internal fun isDesktopEntry(name: String): Boolean = name.trim().let {
    it.equals("Desktop", ignoreCase = true) || it.equals("Windows Desktop", ignoreCase = true) ||
        it == "桌面" || it.equals("Windows 桌面", ignoreCase = true)
}

@Composable
private fun MonitorGlyph() {
    Box(Modifier.size(42.dp).clearGlass({ 13.dp }, tint = Color(0x25A5D7E7)), contentAlignment = Alignment.Center) {
        Canvas(Modifier.size(23.dp)) {
            val ink = Palette.PaperAccent
            val stroke = 1.4.dp.toPx()
            drawRoundRect(ink, Offset(stroke, stroke), Size(size.width - stroke * 2, size.height * .65f),
                CornerRadius(2.dp.toPx()), style = Stroke(stroke))
            drawLine(ink, Offset(center.x, size.height * .70f), Offset(center.x, size.height * .9f), stroke)
            drawLine(ink, Offset(size.width * .32f, size.height * .9f), Offset(size.width * .68f, size.height * .9f), stroke)
        }
    }
}
