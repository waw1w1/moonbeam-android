package com.limelight.binding.input;

import android.util.SparseBooleanArray;

public final class NativeInputContacts {
    private final SparseBooleanArray contacts = new SparseBooleanArray();

    public void begin(int pointer) {
        contacts.put(pointer, true);
    }

    public boolean contains(int pointer) {
        return contacts.get(pointer);
    }

    public boolean end(int pointer) {
        if (!contains(pointer)) return false;
        contacts.delete(pointer);
        return true;
    }

    public void cancelAll(Runnable sendCancel) {
        if (contacts.size() == 0) return;
        contacts.clear();
        sendCancel.run();
    }
}
