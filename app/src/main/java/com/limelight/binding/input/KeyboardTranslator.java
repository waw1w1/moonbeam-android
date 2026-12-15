package com.limelight.binding.input;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.hardware.input.InputManager;
import android.os.Build;
import android.util.SparseArray;
import android.view.InputDevice;
import android.view.KeyEvent;

/**
 * Translate Android key codes to the Windows virtual keys expected by GFE.
 * @author Diego Waxemberg
 * @author Cameron Gutman
 */
public class KeyboardTranslator implements InputManager.InputDeviceListener {

    private static final int KEY_PREFIX = 0x8000;
    private final SparseArray<int[]> keyboardMappings = new SparseArray<>();

    public KeyboardTranslator() {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            for (int id : InputDevice.getDeviceIds()) updateMapping(id);
        }
    }

    @TargetApi(33)
    private void updateMapping(int id) {
        InputDevice device = InputDevice.getDevice(id);
        if (device == null || device.getKeyboardType() != InputDevice.KEYBOARD_TYPE_ALPHABETIC) return;

        // GFE assumes a QWERTY layout. Unmapped entries stay KEYCODE_UNKNOWN (0).
        int[] qwerty = new int[KeyEvent.getMaxKeyCode() + 1];
        for (int location = 0; location < qwerty.length; location++) {
            int code = device.getKeyCodeForKeyLocation(location);
            if (code != KeyEvent.KEYCODE_UNKNOWN) qwerty[code] = location;
        }
        keyboardMappings.put(id, qwerty);
    }

    private int normalizedKey(int keycode, int deviceId) {
        int[] mapping = deviceId < 0 ? null : keyboardMappings.get(deviceId);
        return mapping != null && keycode < mapping.length ? mapping[keycode] : KeyEvent.KEYCODE_UNKNOWN;
    }

    public boolean hasNormalizedMapping(int keycode, int deviceId) {
        return normalizedKey(keycode, deviceId) != KeyEvent.KEYCODE_UNKNOWN;
    }

    public short translate(int keycode, int deviceId) {
        int normalized = normalizedKey(keycode, deviceId);
        int vk = virtualKey(normalized != KeyEvent.KEYCODE_UNKNOWN ? normalized : keycode);
        return vk == 0 ? 0 : (short) (KEY_PREFIX | vk);
    }

    @SuppressLint("InlinedApi")
    private static int virtualKey(int keycode) {
        if (keycode >= KeyEvent.KEYCODE_0 && keycode <= KeyEvent.KEYCODE_9)
            return '0' + keycode - KeyEvent.KEYCODE_0;
        if (keycode >= KeyEvent.KEYCODE_A && keycode <= KeyEvent.KEYCODE_Z)
            return 'A' + keycode - KeyEvent.KEYCODE_A;
        if (keycode >= KeyEvent.KEYCODE_NUMPAD_0 && keycode <= KeyEvent.KEYCODE_NUMPAD_9)
            return 0x60 + keycode - KeyEvent.KEYCODE_NUMPAD_0;
        if (keycode >= KeyEvent.KEYCODE_F1 && keycode <= KeyEvent.KEYCODE_F12)
            return 0x70 + keycode - KeyEvent.KEYCODE_F1;
        if (keycode >= KeyEvent.KEYCODE_F13 && keycode <= KeyEvent.KEYCODE_F24)
            return 0x7C + keycode - KeyEvent.KEYCODE_F13;

        return switch (keycode) {
            case KeyEvent.KEYCODE_ALT_LEFT -> 0xA4;
            case KeyEvent.KEYCODE_ALT_RIGHT -> 0xA5;
            case KeyEvent.KEYCODE_BACKSLASH -> 0xDC;
            case KeyEvent.KEYCODE_CAPS_LOCK -> 0x14;
            case KeyEvent.KEYCODE_CLEAR -> 0x0C;
            case KeyEvent.KEYCODE_COMMA -> 0xBC;
            case KeyEvent.KEYCODE_CTRL_LEFT -> 0xA2;
            case KeyEvent.KEYCODE_CTRL_RIGHT -> 0xA3;
            case KeyEvent.KEYCODE_DEL -> 0x08;
            case KeyEvent.KEYCODE_NUMPAD_ENTER, KeyEvent.KEYCODE_ENTER -> 0x0D;
            case KeyEvent.KEYCODE_PLUS, KeyEvent.KEYCODE_EQUALS -> 0xBB;
            case KeyEvent.KEYCODE_ESCAPE -> 0x1B;
            case KeyEvent.KEYCODE_FORWARD_DEL -> 0x2E;
            case KeyEvent.KEYCODE_INSERT -> 0x2D;
            case KeyEvent.KEYCODE_LEFT_BRACKET -> 0xDB;
            case KeyEvent.KEYCODE_META_LEFT -> 0x5B;
            case KeyEvent.KEYCODE_META_RIGHT -> 0x5C;
            case KeyEvent.KEYCODE_MENU -> 0x5D;
            case KeyEvent.KEYCODE_MINUS -> 0xBD;
            case KeyEvent.KEYCODE_MOVE_END -> 0x23;
            case KeyEvent.KEYCODE_MOVE_HOME -> 0x24;
            case KeyEvent.KEYCODE_NUM_LOCK -> 0x90;
            case KeyEvent.KEYCODE_PAGE_DOWN -> 0x22;
            case KeyEvent.KEYCODE_PAGE_UP -> 0x21;
            case KeyEvent.KEYCODE_PERIOD -> 0xBE;
            case KeyEvent.KEYCODE_RIGHT_BRACKET -> 0xDD;
            case KeyEvent.KEYCODE_SCROLL_LOCK -> 0x91;
            case KeyEvent.KEYCODE_SEMICOLON -> 0xBA;
            case KeyEvent.KEYCODE_SHIFT_LEFT -> 0xA0;
            case KeyEvent.KEYCODE_SHIFT_RIGHT -> 0xA1;
            case KeyEvent.KEYCODE_SLASH -> 0xBF;
            case KeyEvent.KEYCODE_SPACE -> 0x20;
            case KeyEvent.KEYCODE_SYSRQ, KeyEvent.KEYCODE_SCREENSHOT -> 0x2C;
            case KeyEvent.KEYCODE_TAB -> 0x09;
            case KeyEvent.KEYCODE_DPAD_LEFT -> 0x25;
            case KeyEvent.KEYCODE_DPAD_RIGHT -> 0x27;
            case KeyEvent.KEYCODE_DPAD_UP -> 0x26;
            case KeyEvent.KEYCODE_DPAD_DOWN -> 0x28;
            case KeyEvent.KEYCODE_GRAVE -> 0xC0;
            case KeyEvent.KEYCODE_APOSTROPHE -> 0xDE;
            case KeyEvent.KEYCODE_BREAK -> 0x13;
            case KeyEvent.KEYCODE_NUMPAD_DIVIDE -> 0x6F;
            case KeyEvent.KEYCODE_NUMPAD_MULTIPLY -> 0x6A;
            case KeyEvent.KEYCODE_NUMPAD_SUBTRACT -> 0x6D;
            case KeyEvent.KEYCODE_NUMPAD_ADD -> 0x6B;
            case KeyEvent.KEYCODE_NUMPAD_DOT -> 0x6E;
            case KeyEvent.KEYCODE_MEDIA_NEXT -> 0xB0;
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS -> 0xB1;
            case KeyEvent.KEYCODE_MEDIA_STOP -> 0xB2;
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE -> 0xB3;
            case KeyEvent.KEYCODE_VOLUME_MUTE -> 0xAD;
            case KeyEvent.KEYCODE_VOLUME_DOWN -> 0xAE;
            case KeyEvent.KEYCODE_VOLUME_UP -> 0xAF;
            case KeyEvent.KEYCODE_FORWARD -> 0xA7;
            case KeyEvent.KEYCODE_PRINT -> 0x2A;
            default -> 0;
        };
    }

    @Override
    public void onInputDeviceAdded(int id) {
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) updateMapping(id);
    }

    @Override
    public void onInputDeviceRemoved(int id) {
        keyboardMappings.remove(id);
    }

    @Override
    public void onInputDeviceChanged(int id) {
        keyboardMappings.remove(id);
        onInputDeviceAdded(id);
    }
}
