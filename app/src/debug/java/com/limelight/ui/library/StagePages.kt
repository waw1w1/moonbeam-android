package com.limelight.ui.library

import androidx.compose.animation.core.RepeatMode
import androidx.compose.animation.core.animateFloat
import androidx.compose.animation.core.infiniteRepeatable
import androidx.compose.animation.core.rememberInfiniteTransition
import androidx.compose.animation.core.tween
import androidx.compose.foundation.background
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.verticalScroll
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.foundation.text.BasicText
import androidx.compose.runtime.Composable
import androidx.compose.runtime.getValue
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.text.font.FontWeight
import androidx.compose.ui.unit.Dp
import androidx.compose.ui.unit.dp
import androidx.compose.ui.unit.sp
import com.limelight.R
import com.limelight.ui.data.PairStep
import com.limelight.ui.glass.Icon
import com.limelight.ui.glass.Pill
import com.limelight.ui.glass.PillStyle
import com.limelight.ui.library.LibraryModel.Companion.SCOPE_LIBRARY
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Type

/**
 * Every non-wall state of the stage, in the prototype's offline layout: a
 * 34 sp title, one line on what happened and what to do, and pill actions.
 */
@Composable
@OptIn(androidx.compose.foundation.layout.ExperimentalLayoutApi::class)
fun StagePage(model: LibraryModel, content: StageContent, actions: LibraryActions, left: Dp, top: Dp) {
    val hub = model.hub
    var title: String
    var body: String
    val buttons = ArrayList<@Composable () -> Unit>()
    val switchHost: @Composable () -> Unit = {
        Pill(hub, "stage:switch", SCOPE_LIBRARY, stringResource(R.string.ui_switch_host), PillStyle.Glass) { model.openHosts() }
    }
    var pin: String? = null
    when (content) {
        StageContent.Searching -> {
            title = stringResource(R.string.ui_searching_title)
            body = stringResource(R.string.ui_searching_body)
            buttons += { Pill(hub, "stage:add", SCOPE_LIBRARY, stringResource(R.string.ui_add_host), PillStyle.Primary, icon = Icon.Plus) { model.openHosts(HostPage.Add) } }
            buttons += { Pill(hub, "stage:help", SCOPE_LIBRARY, stringResource(R.string.help).trim(), PillStyle.Glass) { actions.openHelp() } }
        }
        is StageContent.Offline -> {
            val h = content.host
            title = stringResource(R.string.ui_offline_title, h.name)
            body = stringResource(if (h.canWake) R.string.ui_offline_body else R.string.ui_offline_body_nomac)
            if (h.canWake) {
                val wake = model.wakeState(h.uuid)
                buttons += {
                    Pill(hub, "stage:wake", SCOPE_LIBRARY,
                        stringResource(wake?.labelRes ?: R.string.ui_act_wake),
                        if (wake == null) PillStyle.Primary else PillStyle.Disabled, icon = if (wake == null) Icon.Power else null) {
                        hub.setFocus("stage:switch", scroll = false)
                        model.wake(h)
                    }
                }
            }
            buttons += switchHost
        }
        is StageContent.Unpaired -> {
            val h = content.host
            title = stringResource(R.string.ui_unpaired_title, h.name)
            body = stringResource(R.string.ui_unpaired_body)
            buttons += { Pill(hub, "stage:pair", SCOPE_LIBRARY, stringResource(R.string.ui_pair_start), PillStyle.Primary) { model.pair(h) } }
            buttons += switchHost
        }
        is StageContent.Pairing -> {
            val h = content.host
            when (val s = content.step) {
                PairStep.Connecting, PairStep.Done -> {
                    title = stringResource(R.string.ui_pair_connecting, h.name)
                    body = stringResource(R.string.ui_unpaired_body)
                }
                is PairStep.ShowPin -> {
                    title = stringResource(R.string.ui_pin_title, h.name)
                    body = stringResource(R.string.ui_pin_body)
                    pin = s.pin
                }
                is PairStep.Failed -> {
                    title = stringResource(R.string.ui_pair_failed_title)
                    body = s.message
                    buttons += { Pill(hub, "stage:retry", SCOPE_LIBRARY, stringResource(R.string.ui_retry), PillStyle.Primary) { model.pair(h) } }
                }
            }
            if (model.isPairing(h.uuid)) {
                buttons += {
                    Pill(hub, "stage:cancelPair", SCOPE_LIBRARY, stringResource(android.R.string.cancel), PillStyle.Glass) {
                        model.cancelPairing(h.uuid)
                    }
                }
            }
            buttons += switchHost
        }
        is StageContent.Failed -> {
            title = stringResource(R.string.ui_failed_title, content.host.name)
            body = content.reason + "\n" + content.advice
            buttons += { Pill(hub, "stage:hostMenu", SCOPE_LIBRARY, stringResource(R.string.ui_host_actions, content.host.name), PillStyle.Glass) { model.openHosts(HostPage.Actions(content.host.uuid)) } }
            buttons += switchHost
        }
        is StageContent.Empty -> {
            title = stringResource(R.string.ui_empty_title, content.host.name)
            body = stringResource(if (content.hiddenCount > 0) R.string.ui_empty_hidden_body else R.string.ui_empty_body)
            if (content.hiddenCount > 0) {
                buttons += { Pill(hub, "stage:showHidden", SCOPE_LIBRARY, stringResource(R.string.ui_act_show_hidden), PillStyle.Primary) { model.showHidden[content.host.uuid] = true } }
            }
            buttons += switchHost
        }
        is StageContent.NoMatch -> {
            title = stringResource(R.string.ui_nomatch_title, content.query)
            body = stringResource(R.string.ui_nomatch_body)
        }
        is StageContent.Loading, is StageContent.Wall -> return
    }
    Column(Modifier.padding(start = left, end = 16.dp, top = top, bottom = 16.dp).widthIn(max = 600.dp)
        .verticalScroll(rememberScrollState())) {
        BasicText(title, style = Type.Display.copy(color = Palette.PaperInk))
        Spacer(Modifier.height(10.dp))
        BasicText(body, style = Type.Body.copy(color = Palette.PaperSecondary), modifier = Modifier.widthIn(max = 520.dp))
        if (pin != null) {
            Spacer(Modifier.height(24.dp))
            PinDigits(pin)
        }
        if (buttons.isNotEmpty()) {
            Spacer(Modifier.height(28.dp))
            FlowRow(horizontalArrangement = Arrangement.spacedBy(14.dp), verticalArrangement = Arrangement.spacedBy(10.dp)) {
                buttons.forEach { it() }
            }
        }
    }
}

@Composable
private fun PinDigits(pin: String) {
    val label = stringResource(R.string.ui_pin_label, pin.toCharArray().joinToString(" "))
    Row(Modifier.semantics { contentDescription = label }, horizontalArrangement = Arrangement.spacedBy(12.dp)) {
        for (c in pin) {
            Box(
                Modifier.size(64.dp, 80.dp).background(Color.White.copy(alpha = 0.72f), RoundedCornerShape(18.dp)),
                contentAlignment = Alignment.Center,
            ) {
                BasicText(c.toString(), style = Type.style(44.sp, FontWeight.Bold, color = Palette.PaperInk, tabular = true))
            }
        }
    }
}

/** Cover-shaped placeholders that breathe slowly while a host's apps load. */
@Composable
fun SkeletonWall(columns: Int, coverW: Dp, coverH: Dp, left: Dp, right: Dp, top: Dp, label: String) {
    val motion = LocalMotion.current
    val pulse = if (motion.reduced) {
        0.07f
    } else {
        val t = rememberInfiniteTransition(label = "skeleton")
        val v by t.animateFloat(0.05f, 0.10f, infiniteRepeatable(tween(1100), RepeatMode.Reverse), label = "pulse")
        v
    }
    Column(
        Modifier.padding(start = left, end = right, top = top).semantics { contentDescription = label },
        verticalArrangement = Arrangement.spacedBy(30.dp),
    ) {
        repeat(2) {
            Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.SpaceBetween) {
                repeat(columns) { SkeletonCover(coverW, coverH, pulse) }
            }
        }
    }
}
