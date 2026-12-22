package com.limelight.ui.stream

import android.view.KeyEvent.*
import com.limelight.nvstream.input.KeyboardPacket

internal data class PcKey(
    val code: Int, val label: String, val x: Float, val y: Float,
    val width: Float, val height: Float, val shifted: String?,
)

internal fun modifierBit(code: Int): Int = when (code) {
    KEYCODE_CTRL_LEFT, KEYCODE_CTRL_RIGHT -> KeyboardPacket.MODIFIER_CTRL.toInt()
    KEYCODE_ALT_LEFT, KEYCODE_ALT_RIGHT -> KeyboardPacket.MODIFIER_ALT.toInt()
    KEYCODE_SHIFT_LEFT, KEYCODE_SHIFT_RIGHT -> KeyboardPacket.MODIFIER_SHIFT.toInt()
    KEYCODE_META_LEFT, KEYCODE_META_RIGHT -> KeyboardPacket.MODIFIER_META.toInt()
    else -> 0
}

// ANSI 104. Positions and key sizes are in units of one letter key.
internal const val KeyboardWidth = 22.6f
internal const val KeyboardHeight = 6.25f
internal val pcKeys = buildList {
    var x = 0f
    var y = 0f
    fun key(code: Int, label: String, width: Float = 1f, height: Float = 1f, shift: String? = null) {
        add(PcKey(code, label, x, y, width, height, shift))
        x += width
    }
    fun row(index: Int, start: Float = 0f) {
        x = start
        y = if (index == 0) 0f else index + .25f
    }
    fun letters(text: String) = text.forEach { key(KEYCODE_A + (it - 'A'), it.toString()) }

    key(KEYCODE_ESCAPE, "Esc")
    for (i in 0..11) {
        if (i % 4 == 0) x += if (i == 0) 1f else .5f
        key(KEYCODE_F1 + i, "F${i + 1}")
    }
    row(1)
    key(KEYCODE_GRAVE, "`", shift = "~")
    "1234567890".forEachIndexed { i, digit ->
        key(KEYCODE_0 + (digit - '0'), digit.toString(), shift = "!@#$%^&*()"[i].toString())
    }
    key(KEYCODE_MINUS, "-", shift = "_")
    key(KEYCODE_EQUALS, "=", shift = "+")
    key(KEYCODE_DEL, "Backspace", 2f)
    row(2)
    key(KEYCODE_TAB, "Tab", 1.5f)
    letters("QWERTYUIOP")
    key(KEYCODE_LEFT_BRACKET, "[", shift = "{")
    key(KEYCODE_RIGHT_BRACKET, "]", shift = "}")
    key(KEYCODE_BACKSLASH, "\\", 1.5f, shift = "|")
    row(3)
    key(KEYCODE_CAPS_LOCK, "Caps", 1.75f)
    letters("ASDFGHJKL")
    key(KEYCODE_SEMICOLON, ";", shift = ":")
    key(KEYCODE_APOSTROPHE, "'", shift = "\"")
    key(KEYCODE_ENTER, "Enter", 2.25f)
    row(4)
    key(KEYCODE_SHIFT_LEFT, "Shift", 2.25f)
    letters("ZXCVBNM")
    key(KEYCODE_COMMA, ",", shift = "<")
    key(KEYCODE_PERIOD, ".", shift = ">")
    key(KEYCODE_SLASH, "/", shift = "?")
    key(KEYCODE_SHIFT_RIGHT, "Shift", 2.75f)
    row(5)
    key(KEYCODE_CTRL_LEFT, "Ctrl", 1.25f)
    key(KEYCODE_META_LEFT, "Win", 1.25f)
    key(KEYCODE_ALT_LEFT, "Alt", 1.25f)
    key(KEYCODE_SPACE, "Space", 6.25f)
    key(KEYCODE_ALT_RIGHT, "Alt", 1.25f)
    key(KEYCODE_META_RIGHT, "Win", 1.25f)
    key(KEYCODE_MENU, "Menu", 1.25f)
    key(KEYCODE_CTRL_RIGHT, "Ctrl", 1.25f)

    row(0, 15.3f)
    key(KEYCODE_SYSRQ, "PrtSc")
    key(KEYCODE_SCROLL_LOCK, "ScrLk")
    key(KEYCODE_BREAK, "Pause")
    row(1, 15.3f)
    key(KEYCODE_INSERT, "Ins")
    key(KEYCODE_MOVE_HOME, "Home")
    key(KEYCODE_PAGE_UP, "PgUp")
    row(2, 15.3f)
    key(KEYCODE_FORWARD_DEL, "Del")
    key(KEYCODE_MOVE_END, "End")
    key(KEYCODE_PAGE_DOWN, "PgDn")
    row(4, 16.3f)
    key(KEYCODE_DPAD_UP, "↑")
    row(5, 15.3f)
    key(KEYCODE_DPAD_LEFT, "←")
    key(KEYCODE_DPAD_DOWN, "↓")
    key(KEYCODE_DPAD_RIGHT, "→")

    row(1, 18.6f)
    key(KEYCODE_NUM_LOCK, "Num")
    key(KEYCODE_NUMPAD_DIVIDE, "/")
    key(KEYCODE_NUMPAD_MULTIPLY, "*")
    key(KEYCODE_NUMPAD_SUBTRACT, "-")
    for (i in 2..4) {
        row(i, 18.6f)
        for (n in 1..3) {
            val digit = (4 - i) * 3 + n
            key(KEYCODE_NUMPAD_0 + digit, digit.toString())
        }
        if (i == 2) key(KEYCODE_NUMPAD_ADD, "+", height = 2f)
        if (i == 4) key(KEYCODE_NUMPAD_ENTER, "Enter", height = 2f)
    }
    row(5, 18.6f)
    key(KEYCODE_NUMPAD_0, "0", 2f)
    key(KEYCODE_NUMPAD_DOT, ".")
}.associateBy { it.code }
