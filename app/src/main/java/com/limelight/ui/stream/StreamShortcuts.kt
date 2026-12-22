package com.limelight.ui.stream

import android.content.SharedPreferences
import android.view.KeyEvent.*
import androidx.compose.runtime.*
import androidx.compose.ui.geometry.Rect

private val defaults = listOf(
    listOf(KEYCODE_ESCAPE), listOf(KEYCODE_META_LEFT), listOf(KEYCODE_CTRL_LEFT),
    listOf(KEYCODE_CTRL_LEFT, KEYCODE_C), listOf(KEYCODE_CTRL_LEFT, KEYCODE_V),
    listOf(KEYCODE_ALT_LEFT, KEYCODE_TAB),
)

internal fun List<Int>.keyLabel() = joinToString("+") { pcKeys.getValue(it).label }

internal class StreamShortcuts(
    private val prefs: SharedPreferences,
    private val prepareKeyboard: () -> Boolean,
    private val send: (Int, Boolean, Int) -> Boolean,
) {
    private var wheelOpen by mutableStateOf(false)
    var wheel: Boolean
        get() = wheelOpen
        set(value) {
            wheelOpen = value
            if (!value) choosingSlot = false
        }
    var choosingSlot by mutableStateOf(false)
    var keyboardSource = Rect.Zero
    var wheelSource = Rect.Zero
    var keyboard by mutableStateOf(false)
        private set
    // Hit regions outlive the logical state until the closing animation finishes.
    var bounds = Rect.Zero
    var wheelVisible = false
    var editing by mutableIntStateOf(-1)
        private set
    var draft by mutableStateOf(emptyList<Int>())
        private set
    val held = mutableStateListOf<Int>()
    val slots = mutableStateListOf<List<Int>>().apply {
        defaults.forEachIndexed { i, fallback ->
            val codes = prefs.getString("shortcut_$i", null)?.split(",")?.mapNotNull(String::toIntOrNull)
            add(codes?.takeIf { it.isNotEmpty() && it.all(pcKeys::containsKey) } ?: fallback)
        }
    }

    fun openKeyboard(slot: Int = -1, source: Rect = Rect.Zero) {
        if (!keyboard && !prepareKeyboard()) return
        keyboardSource = source
        wheel = false
        releaseAll()
        keyboard = true
        editing = slot
        draft = emptyList()
    }

    fun pick(code: Int) {
        if (editing < 0) return
        draft = when {
            code in draft -> draft - code
            modifierBit(code) == 0 -> draft.filter { modifierBit(it) != 0 } + code
            else -> draft.filter { modifierBit(it) != 0 } + code + draft.filter { modifierBit(it) == 0 }
        }
    }

    fun save(reset: Boolean = false) {
        if (editing < 0 || (!reset && draft.isEmpty())) return
        val codes = if (reset) defaults[editing] else draft
        slots[editing] = codes
        prefs.edit().putString("shortcut_$editing", codes.joinToString(",")).apply()
        dismiss()
    }

    private fun modifiers() = held.fold(0) { mask, code -> mask or modifierBit(code) }

    fun press(code: Int): Boolean {
        if (code in held || !send(code, true, modifiers() or modifierBit(code))) return false
        held.add(code)
        return true
    }

    fun release(code: Int) {
        if (held.remove(code)) send(code, false, modifiers())
    }

    fun pressSlot(index: Int): Boolean {
        if (!wheel || choosingSlot || held.isNotEmpty()) return false
        for (code in slots[index]) {
            if (!press(code)) {
                releaseAll()
                return false
            }
        }
        return true
    }

    fun releaseSlot() {
        releaseAll()
        wheel = false
    }

    private fun releaseAll() {
        held.toList().asReversed().forEach(::release)
    }

    fun dismiss(): Boolean {
        val active = wheel || keyboard || held.isNotEmpty()
        wheel = false
        keyboard = false
        editing = -1
        draft = emptyList()
        releaseAll()
        return active
    }
}
