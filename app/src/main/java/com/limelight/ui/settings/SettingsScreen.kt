package com.limelight.ui.settings

import android.widget.Toast
import androidx.compose.animation.AnimatedVisibility
import androidx.compose.animation.expandVertically
import androidx.compose.animation.fadeIn
import androidx.compose.animation.fadeOut
import androidx.compose.animation.shrinkVertically
import com.limelight.ui.glass.SlidingGlassThumb
import androidx.compose.foundation.background
import androidx.compose.foundation.shape.RoundedCornerShape
import androidx.compose.runtime.mutableStateMapOf
import androidx.compose.ui.geometry.Rect
import androidx.compose.ui.graphics.Color
import androidx.compose.ui.layout.onPlaced
import androidx.compose.ui.layout.positionInParent
import androidx.compose.ui.unit.toSize
import androidx.activity.compose.BackHandler
import androidx.compose.foundation.layout.Arrangement
import androidx.compose.foundation.layout.Box
import androidx.compose.foundation.layout.BoxWithConstraints
import androidx.compose.foundation.layout.Column
import androidx.compose.foundation.layout.ExperimentalLayoutApi
import androidx.compose.foundation.layout.FlowRow
import androidx.compose.foundation.layout.Row
import androidx.compose.foundation.layout.Spacer
import androidx.compose.foundation.layout.WindowInsets
import androidx.compose.foundation.layout.fillMaxSize
import androidx.compose.foundation.layout.fillMaxWidth
import androidx.compose.foundation.layout.heightIn
import androidx.compose.foundation.layout.ime
import androidx.compose.foundation.layout.padding
import androidx.compose.foundation.layout.safeDrawing
import androidx.compose.foundation.layout.size
import androidx.compose.foundation.layout.width
import androidx.compose.foundation.layout.widthIn
import androidx.compose.foundation.layout.windowInsetsPadding
import androidx.compose.foundation.rememberScrollState
import androidx.compose.foundation.text.BasicText
import androidx.compose.foundation.verticalScroll
import androidx.compose.runtime.getValue
import androidx.compose.runtime.setValue
import androidx.compose.runtime.Composable
import androidx.compose.runtime.CompositionLocalProvider
import androidx.compose.runtime.LaunchedEffect
import androidx.compose.runtime.SideEffect
import androidx.compose.runtime.key
import androidx.compose.runtime.mutableIntStateOf
import androidx.compose.runtime.mutableStateOf
import androidx.compose.runtime.remember
import androidx.compose.runtime.saveable.rememberSaveable
import androidx.compose.ui.Alignment
import androidx.compose.ui.Modifier
import androidx.compose.ui.geometry.Offset
import androidx.compose.ui.platform.LocalConfiguration
import androidx.compose.ui.platform.LocalDensity
import androidx.compose.ui.platform.LocalFocusManager
import androidx.compose.ui.platform.LocalSoftwareKeyboardController
import androidx.compose.ui.semantics.Role
import androidx.compose.ui.semantics.contentDescription
import androidx.compose.ui.semantics.heading
import androidx.compose.ui.semantics.selected
import androidx.compose.ui.semantics.semantics
import androidx.compose.ui.semantics.toggleableState
import androidx.compose.ui.state.ToggleableState
import androidx.compose.ui.unit.dp
import com.kyant.backdrop.backdrops.layerBackdrop
import com.kyant.backdrop.backdrops.rememberLayerBackdrop
import com.limelight.R
import com.limelight.clientText
import com.limelight.preferences.StreamSettings
import com.limelight.ui.focus.FocusHub
import com.limelight.ui.focus.FocusLens
import com.limelight.ui.focus.focusTarget
import com.limelight.ui.glass.GlassSwitch
import com.limelight.ui.glass.GlassTextField
import com.limelight.ui.glass.Icon
import com.limelight.ui.glass.LineIcon
import com.limelight.ui.glass.LocalBackdrop
import com.limelight.ui.library.PearlBackground
import com.limelight.ui.theme.Palette
import com.limelight.ui.theme.LocalMotion
import com.limelight.ui.theme.Type
import com.limelight.ui.theme.pageTransition

internal const val SettingsScope = "settings"
internal const val EditorScope = "settings-editor"

private enum class SettingsGroup(val title: Int, vararg val sections: Int) {
    Video(R.array.settings_group_video, R.array.category_basic_settings),
    Audio(R.array.settings_group_audio, R.array.category_audio_settings),
    Controls(R.array.settings_group_controls, R.array.category_input_settings),
    Controllers(R.array.settings_group_controllers, R.array.category_gamepad_settings, R.array.category_on_screen_controls_settings),
    Host(R.array.settings_group_host, R.array.category_host_settings),
    Interface(R.array.settings_group_interface, R.array.category_ui_settings, R.array.settings_stream_shortcuts, R.array.category_advanced_settings),
}

private data class Prompt(val title: Int, val message: Int, val accept: Int, val commit: () -> Unit)

@Composable
@OptIn(ExperimentalLayoutApi::class)
internal fun SettingsScreen(
    activity: StreamSettings,
    hub: FocusHub,
    onEditingSearch: (Boolean) -> Unit,
    registerStopEditing: (() -> Unit) -> Unit,
) {
    val configuration = LocalConfiguration.current
    val catalog = remember(configuration) { SettingsCatalog(activity) }
    var group by rememberSaveable { mutableStateOf(SettingsGroup.Video) }
    var query by rememberSaveable { mutableStateOf("") }
    var revision by remember { mutableIntStateOf(0) }
    var editorKey by rememberSaveable { mutableStateOf<String?>(null) }
    var prompt by remember { mutableStateOf<Prompt?>(null) }
    var requestedFocus by remember { mutableStateOf<String?>(null) }
    var enteringGroup by remember { mutableStateOf<SettingsGroup?>(null) }
    val scroll = rememberScrollState()
    val focusManager = LocalFocusManager.current
    val keyboard = LocalSoftwareKeyboardController.current
    val density = LocalDensity.current.density
    fun stopEditing() {
        keyboard?.hide()
        focusManager.clearFocus(force = true)
    }
    SideEffect {
        hub.density = density
        registerStopEditing(::stopEditing)
    }

    // Settings without a global category are exclusive to the stream overlay.
    val entries = remember(catalog, revision) { catalog.entries.filter { it.category.isNotEmpty() } }
    val edited = editorKey?.let(catalog::entry)
    val scope = if (edited != null || prompt != null) EditorScope else SettingsScope
    LaunchedEffect(hub, scope, requestedFocus, prompt, editorKey) {
        val target = when {
            prompt != null -> "editor:back"
            edited?.kind == SettingKind.RANGE -> "editor:${edited.key}:range"
            edited != null -> edited.options.firstOrNull()?.let { "editor:${edited.key}:${it.value}" }
            else -> requestedFocus
        }
        hub.enterScope(scope, focus = target, scroll = scope == SettingsScope)
        hub.ensureFocus()
    }
    fun back() {
        when {
            prompt != null -> prompt = null
            editorKey != null -> editorKey = null
            query.isNotEmpty() -> { query = ""; stopEditing() }
            else -> activity.finish()
        }
    }
    BackHandler(onBack = ::back)
    fun commit(entry: SettingEntry, value: String) {
        catalog.save(mapOf(entry.key to value))
        revision++
        editorKey = null
        if (entry.key == "list_languages") activity.applyLanguageChange()
    }

    val sections = group.sections.map { clientText(it) }
    val formatSection = clientText(R.array.settings_video_format)
    val filtered = if (query.isBlank()) entries.filter {
        if (it.key in AdvancedVideoKeys) group == SettingsGroup.Video else it.category in sections
    } else {
        val words = query.trim().split(Regex("\\s+"))
        entries.filter { entry ->
            words.all { word ->
                entry.title.contains(word, true) || entry.summary.contains(word, true) ||
                    entry.category.contains(word, true) || entry.options.any { it.label.contains(word, true) }
            }
        }
    }
    val grouped = filtered.groupBy { if (it.key in AdvancedVideoKeys) formatSection else it.category }.entries
    val groups = if (query.isBlank()) grouped.sortedBy { (sections + formatSection).indexOf(it.key) } else grouped
    val firstSetting = groups.asSequence().flatMap { it.value.asSequence() }.firstOrNull(catalog::isEnabled)?.key
    LaunchedEffect(group, query, enteringGroup) {
        scroll.scrollTo(0)
        if (enteringGroup == group && query.isBlank()) {
            firstSetting?.let { hub.setFocus(it, scroll = false) }
            enteringGroup = null
        }
    }
    val backdrop = rememberLayerBackdrop()
    CompositionLocalProvider(LocalBackdrop provides backdrop) {
        val motion = LocalMotion.current
        Box(Modifier.fillMaxSize()) {
            PearlBackground(Modifier.layerBackdrop(backdrop))
            Column(
                Modifier.widthIn(max = 1120.dp).fillMaxSize().align(Alignment.TopCenter)
                    .pageTransition(prompt?.title, if (prompt != null) 1 else 0)
                    .windowInsetsPadding(WindowInsets.safeDrawing).windowInsetsPadding(WindowInsets.ime)
                    .padding(horizontal = 14.dp, vertical = 10.dp),
                verticalArrangement = Arrangement.spacedBy(12.dp),
            ) {
                val pending = prompt
                if (pending != null) {
                        SettingsPrompt(hub, clientText(pending.title), clientText(pending.message),
                            clientText(pending.accept), ::back) {
                            prompt = null
                            pending.commit()
                        }
                } else {
                    SettingsHeader(hub, query, { query = it; requestedFocus = null; editorKey = null }, onEditingSearch, ::stopEditing, ::back)
                    BoxWithConstraints(Modifier.fillMaxWidth().weight(1f)) {
                        val wide = maxWidth >= 760.dp
                        val select: (SettingsGroup) -> Unit = {
                            stopEditing()
                            query = ""
                            editorKey = null
                            enteringGroup = null
                            group = it
                        }
                        val adjustSetting: ((Int) -> Boolean)? = if (wide) {
                            { direction ->
                                if (direction < 0) hub.setFocus(group.focusKey)
                                true
                            }
                        } else null
                        val onSetting: (SettingEntry) -> Unit = { entry ->
                            requestedFocus = entry.key
                            stopEditing()
                            when (entry.kind) {
                                SettingKind.TOGGLE -> commit(entry, (!catalog.value(entry.key).toBoolean()).toString())
                                SettingKind.ACTION -> prompt = Prompt(R.array.dialog_title_reset_osc,
                                    R.array.dialog_text_reset_osc, R.array.settings_reset) {
                                    catalog.resetControllerLayout()
                                    Toast.makeText(activity, activity.clientText(R.array.toast_reset_osc_success), Toast.LENGTH_SHORT).show()
                                }
                                else -> if (entry.key != "list_languages" || !activity.openSystemLanguageSettings()) {
                                    editorKey = entry.key.takeUnless { it == editorKey }
                                }
                            }
                        }
                        Row(Modifier.fillMaxSize(), horizontalArrangement = Arrangement.spacedBy(22.dp)) {
                            if (wide) Box(Modifier.width(206.dp).verticalScroll(rememberScrollState())) {
                                GroupButtons(hub, group, query.isBlank(), fillWidth = true, select, onRight = {
                                    if (it == group && query.isBlank()) {
                                        firstSetting?.let { setting -> hub.setFocus(setting) }
                                    } else {
                                        select(it)
                                        enteringGroup = it
                                    }
                                })
                            }
                            Column(Modifier.weight(1f).pageTransition(group to query.isBlank(), group.ordinal).verticalScroll(scroll).padding(horizontal = 4.dp, vertical = 4.dp),
                                verticalArrangement = Arrangement.spacedBy(8.dp)) {
                                if (!wide) {
                                    GroupButtons(hub, group, query.isBlank(), fillWidth = false, select)
                                }
                                val heading = if (query.isBlank()) clientText(group.title) else clientText(R.array.settings_results)
                                BasicText(heading, Modifier.padding(start = 8.dp, top = 8.dp).semantics { heading() }, style = Type.Title.copy(color = Palette.PaperInk))
                                if (filtered.isEmpty()) BasicText(clientText(R.array.settings_no_results), Modifier.padding(8.dp), style = Type.Body.copy(color = Palette.PaperSecondary))
                                for ((section, settings) in groups) {
                                    if (groups.size > 1) BasicText(section, Modifier.padding(start = 8.dp, top = 8.dp).semantics { heading() }, style = Type.Small.copy(color = Palette.PaperSecondary))
                                    settings.forEach { entry -> key(entry.key) {
                                        val value = remember(catalog, revision, entry.key) { catalog.value(entry.key) }
                                        val label = if (entry.key == "list_languages") activity.applicationLanguage() else null
                                        val showEditor = editorKey == entry.key
                                        Column(Modifier.settingsGlass(if (showEditor) 23.dp else 18.dp)) {
                                            SettingCard(hub, entry, value, label, catalog.isEnabled(entry), adjustSetting, showEditor) { onSetting(entry) }
                                            AnimatedVisibility(showEditor,
                                                enter = expandVertically(motion.water(410), expandFrom = Alignment.Top) + fadeIn(motion.water(230, 110)),
                                                exit = shrinkVertically(motion.water(390), shrinkTowards = Alignment.Top) + fadeOut(motion.water(170))) {
                                                SettingsEditor(hub, entry, value, showEditor) { next ->
                                                    if (entry.options.any { it.value == next && it.native } && next != value) {
                                                        val title = if (entry.key == "list_fps") R.array.title_native_fps_dialog else R.array.title_native_res_dialog
                                                        prompt = Prompt(title, R.array.text_native_res_dialog, R.array.ui_save) { commit(entry, next) }
                                                    } else commit(entry, next)
                                                }
                                            }
                                        }
                                    } }
                                }
                                Spacer(Modifier.size(8.dp))
                            }
                        }
                    }
                }
            }
            FocusLens(hub, Offset.Zero, backdrop, coverRect = { it }, ringColor = Palette.PaperAccent)
        }
    }
}

@Composable
private fun SettingsHeader(hub: FocusHub, query: String, onQuery: (String) -> Unit,
    onEditing: (Boolean) -> Unit, onSearchDone: () -> Unit, onBack: () -> Unit,
) {
    Row(Modifier.fillMaxWidth(), horizontalArrangement = Arrangement.spacedBy(12.dp),
        verticalAlignment = Alignment.CenterVertically) {
        val backLabel = clientText(R.array.ui_back)
        val clearLabel = clientText(R.array.settings_clear_search)
        Row(verticalAlignment = Alignment.CenterVertically) {
            Box(Modifier.size(48.dp).settingsGlass(24.dp).semantics { contentDescription = backLabel }
                .focusTarget(hub, "settings:back", SettingsScope, radius = 24.dp, onActivate = onBack),
                contentAlignment = Alignment.Center) {
                LineIcon(Icon.ChevronLeft, color = Palette.PaperInk)
            }
            BasicText(clientText(R.string.ui_settings), Modifier.padding(start = 8.dp).semantics { heading() }, style = Type.Title.copy(color = Palette.PaperInk))
        }
        Row(Modifier.weight(1f), verticalAlignment = Alignment.CenterVertically, horizontalArrangement = Arrangement.spacedBy(6.dp)) {
            GlassTextField(hub, "settings:search", SettingsScope, query, onQuery, clientText(R.array.settings_search),
                modifier = Modifier.weight(1f), light = true, onEditing = onEditing, onDone = onSearchDone)
            if (query.isNotEmpty()) Box(Modifier.size(48.dp)
                .semantics { contentDescription = clearLabel }
                .focusTarget(hub, "settings:clear", SettingsScope, radius = 24.dp, onActivate = { onQuery(""); onSearchDone() }),
                contentAlignment = Alignment.Center) {
                LineIcon(Icon.Close, color = Palette.PaperSecondary)
            }
        }
    }
}

private val SettingsGroup.focusKey get() = "settings:category:$name"

@Composable
@OptIn(ExperimentalLayoutApi::class)
private fun GroupButtons(
    hub: FocusHub,
    group: SettingsGroup,
    visible: Boolean,
    fillWidth: Boolean,
    onSelect: (SettingsGroup) -> Unit,
    onRight: ((SettingsGroup) -> Unit)? = null,
) {
    val bounds = remember(fillWidth) { mutableStateMapOf<SettingsGroup, Rect>() }
    val gap = Arrangement.spacedBy(6.dp)
    Box(Modifier.fillMaxWidth().padding(5.dp)) {
        SlidingGlassThumb(if (visible) bounds[group] else null, 28.dp)
        val labels: @Composable () -> Unit = {
            for (item in SettingsGroup.entries) {
                val selected = visible && item == group
                val width = if (fillWidth) Modifier.fillMaxWidth() else Modifier
                Box(width.heightIn(min = 48.dp)
                    .onPlaced { bounds[item] = Rect(it.positionInParent(), it.size.toSize()) }
                    .focusTarget(hub, item.focusKey, SettingsScope, radius = 24.dp, onAdjust = { direction ->
                        if (direction > 0 && onRight != null) {
                            onRight(item)
                            true
                        } else false
                    }) { onSelect(item) }
                    .semantics { this.selected = selected }.padding(horizontal = 16.dp, vertical = 10.dp),
                    contentAlignment = Alignment.CenterStart) {
                    BasicText(clientText(item.title), style = Type.Label.copy(color =
                        if (selected) Palette.PaperInk else Palette.PaperSecondary))
                }
            }
        }
        if (fillWidth) Column(verticalArrangement = gap) { labels() }
        else FlowRow(horizontalArrangement = gap, verticalArrangement = gap) { labels() }
    }
}

@Composable
private fun SettingCard(hub: FocusHub, entry: SettingEntry, value: String, label: String?, enabled: Boolean,
    onAdjust: ((Int) -> Boolean)?, expanded: Boolean, onClick: () -> Unit,
) {
    val timing = clientText(when {
        entry.key in ImmediateKeys -> R.array.settings_timing_live
        entry.key in InterfaceKeys -> R.array.settings_timing_local
        else -> R.array.settings_timing_connect
    })
    val checked = value.toBoolean()
    val readout = when (entry.kind) {
        SettingKind.CHOICE -> label ?: entry.options.find { it.value == value }?.label ?: value
        SettingKind.RANGE -> settingRangeValue(entry, value.toIntOrNull() ?: entry.min)
        else -> null
    }
    val details = if (entry.key == "seekbar_bitrate_kbps") {
        listOf(entry.summary, bitrateUsage(value.toIntOrNull() ?: 0)).filter(String::isNotBlank).joinToString("\n")
    } else entry.summary
    SettingsRow(hub, entry.key, SettingsScope, entry.title, details,
        meta = listOfNotNull(readout, timing).joinToString("  ·  "), enabled = enabled,
        role = if (entry.kind == SettingKind.TOGGLE) Role.Switch else Role.Button,
        modifier = if (entry.kind == SettingKind.TOGGLE) Modifier.semantics { toggleableState = ToggleableState(checked) } else Modifier,
        onAdjust = onAdjust, glass = false,
        trailing = {
            if (entry.kind == SettingKind.TOGGLE) GlassSwitch(checked)
            else LineIcon(if (expanded) Icon.ChevronDown else Icon.ChevronRight, color = Palette.PaperSecondary)
        }, onClick = onClick)
}

private val AdvancedVideoKeys = setOf("checkbox_unlock_fps", "checkbox_reduce_refresh_rate", "video_format", "checkbox_enable_hdr", "checkbox_full_range")
private val InterfaceKeys = setOf("list_languages", "checkbox_small_icon_mode", "checkbox_unlock_fps")
private val ImmediateKeys = setOf("checkbox_auto_keyboard", "checkbox_enable_perf_overlay", "checkbox_stretch_video", "checkbox_touchscreen_trackpad",
    "checkbox_absolute_mouse_mode", "checkbox_show_onscreen_controls", "seekbar_osc_opacity",
    "checkbox_keyboard_volume_to_host", "checkbox_mouse_nav_buttons", "checkbox_flip_face_buttons", "checkbox_mouse_emulation", "analog_scrolling",
    "checkbox_vibrate_fallback", "seekbar_vibrate_fallback_strength", "checkbox_vibrate_osc")
