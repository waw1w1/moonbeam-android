package com.limelight.ui.library

import androidx.compose.animation.core.Animatable
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.offset
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.Composable
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.getValue
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.setValue
import androidx.compose.runtime.withFrameNanos
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.TransformOrigin
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.layout.onSizeChanged
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.IntOffset
import androidx.compose.ui.unit.dp
import com.limelight.R
import com.limelight.nvstream.StreamStartPolicy
import com.limelight.ui.data.CoverArt
import com.limelight.ui.data.HostUi
import com.limelight.ui.glass.LocalBackdrop
import com.limelight.ui.glass.PanelRow
import com.limelight.ui.glass.RimLight
import com.limelight.ui.glass.libraryGlass
import com.limelight.ui.library.LibraryModel.Companion.SCOPE_APP
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Springs
import kotlin.math.roundToInt

/**
 * The app panel: start, resume, quit, quit-and-start, hide, details and
 * pin-to-launcher for one cover. It opens beside the cover it belongs to.
 */
@Composable
fun AppPanel(
    model: LibraryModel,
    host: HostUi,
    menu: AppMenu,
    art: CoverArt?,
    anchor: Rect?,
    origin: Offset,
    screenW: Float,
    screenH: Float,
    topSafe: Float,
    actions: LibraryActions,
) {
    val hub = model.hub
    val backend = model.backend
    val motion = LocalMotion.current
    val density = LocalDensity.current
    val backdrop = LocalBackdrop.current
    val app = menu.app
    val show = remember { Animatable(0f) }
    LaunchedEffect(Unit) { show.animateTo(1f, motion.spring(Springs.HostOpen)) }
    LaunchedEffect(menu.page) {
        withFrameNanos { }
        hub.ensureFocus()
    }
    var panelH by remember { mutableStateOf(0f) }
    val width: Dp = with(density) { (screenW.toDp() - 48.dp).coerceIn(48.dp, 320.dp) }
    val wPx = with(density) { width.toPx() }
    val gap = with(density) { 20.dp.toPx() }
    val margin = with(density) { 24.dp.toPx() }
    val a = anchor ?: Rect(screenW / 2 - wPx / 2, screenH / 3, screenW / 2 + wPx / 2, screenH / 3)
    val rightSide = a.right + gap + wPx <= screenW - margin
    val x = if (rightSide) a.right + gap else (a.left - gap - wPx).coerceAtLeast(margin)
    val y = a.top.coerceIn(topSafe + margin, (screenH - margin - panelH).coerceAtLeast(topSafe + margin))

    val running = host.runningAppId == app.id
    val otherRunning = host.runningAppId != 0 && !running
    val runningName = host.runningAppName ?: stringResource(R.string.ui_running_app_fallback)

    Box(
        Modifier
            .offset { IntOffset((x - origin.x).roundToInt(), (y - origin.y).roundToInt()) }
            .width(width)
            .onSizeChanged { panelH = it.height.toFloat() }
            .graphicsLayer {
                val p = show.value
                alpha = p.coerceIn(0f, 1f)
                scaleX = 0.9f + 0.1f * p
                scaleY = scaleX
                transformOrigin = TransformOrigin(if (rightSide) 0f else 1f, 0.1f)
            }
            .libraryGlass(backdrop, radius = { 30.dp }, light = RimLight.Top),
    ) {
        val pageScroll = rememberScrollState()
        Column(Modifier.heightIn(max = with(density) { (screenH - topSafe - 2 * margin).toDp().coerceAtLeast(52.dp) })
            .then(if (menu.page == AppPage.Details) Modifier else Modifier.verticalScroll(pageScroll)).padding(8.dp)) {
            SettleIn(menu.page, if (menu.page == AppPage.Actions) 0 else 1) {
                val status = when {
                    running -> stringResource(R.string.ui_app_running_status)
                    app.hidden -> stringResource(R.string.ui_app_hidden_status)
                    else -> host.name
                }
                when (menu.page) {
                    AppPage.Actions -> {
                        PanelHeader(hub, SCOPE_APP, app.name, status, null, "") {}
                        fun launch(policy: StreamStartPolicy) {
                            val (intent, why) = backend.startIntent(host.uuid, app, policy)
                            if (intent != null) {
                                model.closeApp()
                                actions.launch(intent)
                            } else model.toast(why)
                        }
                        when {
                            running -> {
                                PanelRow(hub, "app:resume", SCOPE_APP, stringResource(R.string.ui_app_resume)) {
                                    launch(StreamStartPolicy.RESUME_ONLY)
                                }
                                val quitKey = "app:quit:${host.uuid}:${app.id}"
                                val armed = model.armed[quitKey] == true
                                PanelRow(hub, "app:quit", SCOPE_APP,
                                    stringResource(if (armed) R.string.ui_quit_armed else R.string.ui_app_quit), danger = true) {
                                    model.twoStep(quitKey) {
                                        model.closeApp()
                                        model.launch { model.toast(backend.quit(host.uuid, app.id).message) }
                                    }
                                }
                            }
                            otherRunning -> {
                                val runningAppId = host.runningAppId
                                val quitStartKey = "app:quitStart:${host.uuid}:${app.id}:$runningAppId"
                                val armed = model.armed[quitStartKey] == true
                                PanelRow(hub, "app:quitStart", SCOPE_APP,
                                    if (armed) stringResource(R.string.ui_quit_start_armed, runningName)
                                    else stringResource(R.string.ui_app_quit_start, runningName),
                                    danger = armed) {
                                    model.twoStep(quitStartKey) { launch(StreamStartPolicy.replace(runningAppId)) }
                                }
                            }
                            else -> PanelRow(hub, "app:start", SCOPE_APP, stringResource(R.string.ui_app_start)) {
                                launch(StreamStartPolicy.START_OR_RESUME)
                            }
                        }
                        // Same rule as before: the running app cannot be hidden unless it already is
                        if (!running || app.hidden) {
                            val feedback = stringResource(if (app.hidden) R.string.ui_app_unhidden else R.string.ui_app_hidden, app.name)
                            PanelRow(hub, "app:hide", SCOPE_APP,
                                stringResource(if (app.hidden) R.string.ui_app_unhide else R.string.ui_app_hide)) {
                                backend.setHidden(host.uuid, app.id, !app.hidden)
                                model.toast(feedback)
                                model.closeApp()
                            }
                        }
                        PanelRow(hub, "app:details", SCOPE_APP, stringResource(R.string.applist_menu_details).trim()) {
                            model.appPage(AppPage.Details)
                        }
                        if (backend.canPinShortcut() && (art is CoverArt.Image || backend.isDemo)) {
                            val failure = stringResource(R.string.unable_to_pin_shortcut)
                            PanelRow(hub, "app:pin", SCOPE_APP, stringResource(R.string.ui_app_shortcut)) {
                                if (!backend.pinShortcut(host.uuid, app, art)) model.toast(failure)
                                model.closeApp()
                            }
                        }
                    }
                    AppPage.Details -> {
                        PanelHeader(hub, SCOPE_APP, stringResource(R.string.title_details).trim(), app.name, "app:back",
                            stringResource(R.string.ui_back)) { model.appPage(AppPage.Actions) }
                        PanelText(backend.appDetails(host.uuid, app.id), hub, SCOPE_APP, mono = true)
                    }
                }
            }
        }
    }
}
