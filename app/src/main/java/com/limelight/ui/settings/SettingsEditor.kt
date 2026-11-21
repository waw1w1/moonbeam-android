package com.limelight.ui.settings

import androidx.compose.animation.core.animateFloatAsState
import androidx.compose.foundation.interaction.MutableInteractionSource
import androidx.compose.foundation.interaction.collectIsPressedAsState
import androidx.compose.runtime.remember
import androidx.compose.ui.graphics.graphicsLayer
import androidx.compose.ui.unit.Dp
import com.limelight.ui.glass.RimLight
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Springs
import androidx.compose.foundation.Canvas
import androidx.compose.foundation.gestures.detectHorizontalDragGestures
import androidx.compose.foundation.gestures.detectTapGestures
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.height
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.rememberUpdatedState
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.input.pointer.pointerInput
import androidx.compose.ui.res.stringResource
import androidx.compose.ui.semantics.ProgressBarRangeInfo
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.progressBarRangeInfo
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.setProgress
import androidx.compose.ui.unit.dp
import com.limelight.R
import com.limelight.ui.focus.FocusHub
import com.limelight.ui.focus.focusTarget
import com.limelight.ui.glass.Icon
import com.limelight.ui.glass.LineIcon
import com.limelight.ui.glass.clearGlass
import com.limelight.ui.glass.drawGlassRange
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.Type
import java.text.NumberFormat
import kotlin.math.roundToInt

@Composable
internal fun Modifier.settingsGlass(
    radius: Dp = 18.dp,
    interaction: MutableInteractionSource? = null,
): Modifier {
    val pressed = interaction?.collectIsPressedAsState()?.value == true
    val motion = LocalMotion.current
    val scale by animateFloatAsState(
        if (pressed && !motion.reduced) 0.975f else 1f,
        motion.spring(Springs.OrbShow), label = "glass press",
    )
    return graphicsLayer { scaleX = scale; scaleY = scale }
        .clearGlass({ radius }, Color.White.copy(alpha = .10f), RimLight.Diagonal)
}

@Composable
internal fun SettingsRow(
    hub: FocusHub,
    key: String,
    scope: String,
    title: String,
    detail: String = "",
    meta: String = "",
    enabled: Boolean = true,
    role: Role = Role.Button,
    modifier: Modifier = Modifier,
    trailing: (@Composable () -> Unit)? = null,
    onAdjust: ((Int) -> Boolean)? = null,
    glass: Boolean = true,
    onClick: () -> Unit,
) {
    val interaction = remember { MutableInteractionSource() }
    Row(
        modifier.fillMaxWidth().heightIn(min = 52.dp).then(if (glass) Modifier.settingsGlass(interaction = interaction) else Modifier)
            .focusTarget(hub, key, scope, radius = 18.dp, enabled = enabled, interactionSource = interaction, role = role, onAdjust = onAdjust, onActivate = onClick)
            .padding(horizontal = 16.dp, vertical = 12.dp),
        verticalAlignment = Alignment.CenterVertically,
        horizontalArrangement = Arrangement.spacedBy(12.dp),
    ) {
        Column(Modifier.weight(1f), verticalArrangement = Arrangement.spacedBy(4.dp)) {
            BasicText(title, style = Type.Label.copy(color = if (enabled) Palette.PaperInk else Palette.PaperSecondary))
            if (detail.isNotBlank()) BasicText(detail, style = Type.Small.copy(color = Palette.PaperSecondary))
            if (meta.isNotBlank()) BasicText(meta, style = Type.Caption.copy(color = Palette.PaperAccent))
        }
        trailing?.invoke()
    }
}

@Composable
internal fun SettingsEditor(hub: FocusHub, entry: SettingEntry, current: String, enabled: Boolean, onSave: (String) -> Unit) {
    Column(Modifier.fillMaxWidth().padding(8.dp), verticalArrangement = Arrangement.spacedBy(6.dp)) {
        if (entry.kind == SettingKind.CHOICE) {
            entry.options.forEach { option ->
                val checked = option.value == current
                SettingsRow(hub, "editor:${entry.key}:${option.value}", EditorScope, option.label, role = Role.RadioButton,
                    enabled = enabled,
                    modifier = Modifier.semantics { selected = checked },
                    trailing = if (checked) ({ LineIcon(Icon.Check, color = Palette.PaperAccent) }) else null) {
                    onSave(option.value)
                }
            }
        } else if (entry.kind == SettingKind.RANGE) {
            val initial = current.toIntOrNull() ?: entry.min
            var draft by rememberSaveable(entry.key, initial) { mutableIntStateOf(initial.coerceIn(entry.min, entry.max)) }
            RangeEditor(hub, entry, draft, enabled) { draft = it }
            val save = stringResource(R.string.ui_save)
            SettingsRow(hub, "editor:${entry.key}:save", EditorScope, save, enabled = enabled, onClick = { onSave(draft.toString()) })
        }
    }
}

@Composable
internal fun SettingsPrompt(hub: FocusHub, title: String, message: String, accept: String, onBack: () -> Unit, onAccept: () -> Unit) {
    EditorLayout(hub, title, onBack) {
        BasicText(message, Modifier.padding(8.dp), style = Type.Body.copy(color = Palette.PaperSecondary))
        SettingsRow(hub, "editor:confirm", EditorScope, accept, onClick = onAccept)
    }
}

@Composable
private fun EditorLayout(hub: FocusHub, title: String, onBack: () -> Unit, content: @Composable () -> Unit) {
    Column(Modifier.fillMaxWidth(), verticalArrangement = Arrangement.spacedBy(12.dp)) {
        val back = stringResource(R.string.ui_back)
        Row(Modifier.fillMaxWidth().settingsGlass(26.dp)
            .padding(horizontal = 12.dp, vertical = 8.dp), verticalAlignment = Alignment.CenterVertically) {
            Row(Modifier.heightIn(min = 48.dp)
                .focusTarget(hub, "editor:back", EditorScope, radius = 18.dp, onActivate = onBack)
                .padding(horizontal = 6.dp), verticalAlignment = Alignment.CenterVertically) {
                LineIcon(Icon.ChevronLeft, color = Palette.PaperInk)
                BasicText(back, style = Type.Button.copy(color = Palette.PaperInk))
            }
            BasicText(title, Modifier.weight(1f).padding(start = 12.dp).semantics { heading() }, style = Type.Title.copy(color = Palette.PaperInk))
        }
        Column(Modifier.weight(1f, fill = false).verticalScroll(rememberScrollState()).padding(4.dp),
            verticalArrangement = Arrangement.spacedBy(8.dp), content = { content() })
    }
}

@Composable
private fun RangeEditor(hub: FocusHub, entry: SettingEntry, value: Int, enabled: Boolean, onChange: (Int) -> Unit) {
    val change by rememberUpdatedState(onChange)
    val range = entry.max - entry.min
    val displayed = settingRangeValue(entry, value)
    fun snap(raw: Float): Int = (entry.min + ((raw - entry.min) / entry.step).roundToInt() * entry.step)
        .coerceIn(entry.min, entry.max)
    fun updateAt(x: Float, width: Int, inset: Float) {
        val fraction = ((x - inset) / (width - inset * 2f).coerceAtLeast(1f)).coerceIn(0f, 1f)
        change(snap(entry.min + fraction * range))
    }
    Column(Modifier.fillMaxWidth().settingsGlass()
        .focusTarget(hub, "editor:${entry.key}:range", EditorScope, radius = 18.dp, clickable = false, role = null, enabled = enabled,
            onAdjust = { delta -> change(snap(value + delta * entry.keyStep.toFloat())); true }) {
            change(snap(value + entry.keyStep.toFloat()))
        }.semantics(mergeDescendants = true) {
            progressBarRangeInfo = ProgressBarRangeInfo(value.toFloat(), entry.min.toFloat()..entry.max.toFloat(),
                (range / entry.step - 1).coerceAtLeast(0))
            if (enabled) setProgress { change(snap(it)); true }
        }.padding(16.dp)) {
        BasicText(displayed, style = Type.Title.copy(color = Palette.PaperInk))
        if (entry.key == "seekbar_bitrate_kbps") BasicText(bitrateUsage(value), style = Type.Small.copy(color = Palette.PaperSecondary))
        Canvas(Modifier.fillMaxWidth().height(52.dp)
            .pointerInput(entry, enabled) { if (enabled) detectTapGestures { updateAt(it.x, size.width, 12.dp.toPx()) } }
            .pointerInput(entry, enabled) {
                if (enabled) detectHorizontalDragGestures(onDragStart = { updateAt(it.x, size.width, 12.dp.toPx()) }) { event, _ ->
                    updateAt(event.position.x, size.width, 12.dp.toPx())
                }
            }) {
            val left = 12.dp.toPx()
            val right = (size.width - left).coerceAtLeast(left)
            val y = size.height / 2f
            val x = left + (right - left) * (value - entry.min) / range.coerceAtLeast(1)
            drawGlassRange(left, right, x, y)
        }
    }
}

private fun number(value: Double): String = NumberFormat.getNumberInstance().apply { maximumFractionDigits = 1 }.format(value)

internal fun settingRangeValue(entry: SettingEntry, value: Int): String {
    val formatted = number(value.toDouble() / entry.divisor)
    return when {
        entry.unit.isBlank() -> formatted
        entry.unit.length == 1 -> formatted + entry.unit
        else -> "$formatted ${entry.unit}"
    }
}

@Composable
internal fun bitrateUsage(kbps: Int): String = stringResource(R.string.settings_bitrate_usage, number(kbps * 0.00045))
