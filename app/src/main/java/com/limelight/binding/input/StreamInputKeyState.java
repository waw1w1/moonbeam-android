package com.limelight.binding.input;

import android.util.SparseIntArray;
import android.view.KeyEvent;

import java.util.Collection;
import java.util.HashSet;

public final class StreamInputKeyState {
    private final HashSet<Long> suppressed = new HashSet<>();
    private final SparseIntArray chord = new SparseIntArray();

    public static long identity(KeyEvent event) {
        return ((long) event.getDeviceId() << 32) | (event.getKeyCode() & 0xffffffffL);
    }

    public static boolean isSystemVolumeKey(KeyEvent event) {
        int code = event.getKeyCode();
        return code == KeyEvent.KEYCODE_VOLUME_UP || code == KeyEvent.KEYCODE_VOLUME_DOWN ||
                code == KeyEvent.KEYCODE_VOLUME_MUTE;
    }

    public void suppress(Collection<Long> keys) {
        suppressed.addAll(keys);
    }

    public void observeUiKey(KeyEvent event) {
        if (event.getAction() == KeyEvent.ACTION_DOWN) suppressed.add(identity(event));
        else if (event.getAction() == KeyEvent.ACTION_UP) suppressed.remove(identity(event));
    }

    public boolean consumePreviouslyHeldKey(KeyEvent event) {
        long key = identity(event);
        if (event.getAction() == KeyEvent.ACTION_UP) return suppressed.remove(key);
        if (event.getAction() != KeyEvent.ACTION_DOWN) return false;
        // The original window can lose the UP, but a new physical DOWN starts a new press.
        if (event.getRepeatCount() == 0) suppressed.remove(key);
        return suppressed.contains(key);
    }

    public boolean updateChord(KeyEvent event, int button, int mask) {
        if (button == 0 || event.getAction() == KeyEvent.ACTION_MULTIPLE) return false;
        int id = event.getDeviceId();
        int before = chord.get(id);
        int after = event.getAction() == KeyEvent.ACTION_DOWN ? before | button : before & ~button;
        if (after == 0) chord.delete(id);
        else chord.put(id, after);
        return (before & mask) != mask && (after & mask) == mask;
    }
}
