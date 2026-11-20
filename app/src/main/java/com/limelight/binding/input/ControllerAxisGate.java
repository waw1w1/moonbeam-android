package com.limelight.binding.input;

final class ControllerAxisGate {
    static final int LEFT_STICK = 1;
    static final int RIGHT_STICK = 1 << 1;
    static final int LEFT_TRIGGER = 1 << 2;
    static final int RIGHT_TRIGGER = 1 << 3;
    static final int HAT_X = 1 << 4;
    static final int HAT_Y = 1 << 5;

    private int active;
    private int blocked;

    void releaseForUi() {
        blocked = active;
    }

    int filter(int activeAxes, boolean uiOwnsInput) {
        active = activeAxes;
        blocked = uiOwnsInput ? active : blocked & active;
        return active & ~blocked;
    }

    static float normalizeTrigger(float value, boolean idleNegative, boolean axisUsed) {
        // Android may report 0 for a signed trigger until the first physical sample.
        return idleNegative && axisUsed ? (value + 1) / 2 : value;
    }
}
