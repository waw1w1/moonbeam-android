package com.limelight;

import android.view.Choreographer;
import android.view.InputDevice;
import android.view.MotionEvent;

import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.input.KeyboardPacket;
import com.limelight.nvstream.input.MouseButtonPacket;

// Raw SOURCE_TOUCHPAD coordinates are in device units. Use fractions of the
// reported range so gesture thresholds don't depend on the pad's resolution.
final class CapturedTouchpad {
    private static final int TAP_MS = 250;
    private static final float SLOP = .012f;
    private static final float WHEEL_PER_PAD = 120 * 12;
    private static final float ZOOM_STEP = .055f;
    private static final short LEFT_CTRL = (short) 0x80A2; // GameStream prefix + VK_LCONTROL
    private enum Mode { PENDING, DRAG, VERTICAL, HORIZONTAL, ZOOM, IGNORE }

    private final Choreographer frames = Choreographer.getInstance();
    private final float[] originX = new float[32], originY = new float[32]; // Android pointer IDs
    private NvConnection target;
    private Mode mode = Mode.IGNORE;
    private int device, fingers;
    private boolean tap, dragCandidate;
    private long down, lastTap = -1, sampleTime, lastMotion;
    private float width, height, tapX, tapY, lastX, lastY, span, remainder, velocity;

    private boolean framePending, coasting, wheelVertical;
    private long lastFrameNs;
    private float pending;

    void reset() {
        stopFling();
        if (mode == Mode.DRAG) target.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
        mode = Mode.IGNORE;
        fingers = 0;
        lastTap = -1;
        target = null;
    }

    void observeMouse(MotionEvent e) {
        if (e.getActionMasked() == MotionEvent.ACTION_SCROLL || e.getButtonState() != 0 ||
                e.getActionMasked() == MotionEvent.ACTION_BUTTON_PRESS ||
                e.getActionMasked() == MotionEvent.ACTION_BUTTON_RELEASE) {
            stopFling();
            lastTap = -1;
            if (device == e.getDeviceId()) ignore();
        }
    }

    private void ignore() {
        stopFling();
        if (mode == Mode.DRAG) target.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
        mode = Mode.IGNORE;
    }

    private static float range(MotionEvent e, int axis) {
        InputDevice d = e.getDevice();
        InputDevice.MotionRange r = d == null ? null : d.getMotionRange(axis, e.getSource());
        return r != null && r.getRange() > 0 ? r.getRange() : 1000;
    }

    // Return true only to suppress cursor movement. Game forwards physical buttons.
    boolean handle(MotionEvent e, NvConnection conn, int previousButtons, int modifiers) {
        int action = e.getActionMasked();
        int count = e.getPointerCount();
        long time = e.getEventTime();
        if (action == MotionEvent.ACTION_CANCEL || device != e.getDeviceId() || target != conn) reset();
        if (action == MotionEvent.ACTION_CANCEL) return true;
        if (action == MotionEvent.ACTION_DOWN) {
            boolean repeat = lastTap >= 0 && time >= lastTap && time - lastTap <= 300;
            reset();
            target = conn;
            device = e.getDeviceId();
            down = time;
            width = range(e, MotionEvent.AXIS_X);
            height = range(e, MotionEvent.AXIS_Y);
            dragCandidate = repeat && Math.abs(e.getX() - tapX) < width * .08f &&
                    Math.abs(e.getY() - tapY) < height * .08f;
            tap = true;
            mode = Mode.PENDING;
            velocity = remainder = 0;
        }
        observeMouse(e);
        if (action == MotionEvent.ACTION_SCROLL) return true;
        if (previousButtons != 0 || count > 3 || (e.getFlags() & MotionEvent.FLAG_CANCELED) != 0) ignore();
        if (action == MotionEvent.ACTION_DOWN || action == MotionEvent.ACTION_POINTER_DOWN) {
            if (count != fingers + 1 || mode != Mode.PENDING) ignore();
            fingers = Math.max(count, fingers);
            int index = e.getActionIndex();
            int id = e.getPointerId(index);
            originX[id] = e.getX(index);
            originY[id] = e.getY(index);
            if (count == 2) {
                lastX = (e.getX(0) + e.getX(1)) / (2 * width);
                lastY = (e.getY(0) + e.getY(1)) / (2 * height);
                span = distance(e.getX(0) - e.getX(1), e.getY(0) - e.getY(1));
                sampleTime = time;
            }
        }
        if (mode != Mode.IGNORE) {
            for (int h = 0; h <= e.getHistorySize(); h++) {
                boolean now = h == e.getHistorySize();
                if (tap) {
                    for (int i = 0; i < count; i++) {
                        int id = e.getPointerId(i);
                        float x = now ? e.getX(i) : e.getHistoricalX(i, h);
                        float y = now ? e.getY(i) : e.getHistoricalY(i, h);
                        if (Math.abs(x - originX[id]) > width * SLOP ||
                                Math.abs(y - originY[id]) > height * SLOP) tap = false;
                    }
                }
                if (fingers == 2 && count == 2 &&
                        (action == MotionEvent.ACTION_MOVE || action == MotionEvent.ACTION_POINTER_UP)) {
                    float x = now ? e.getX(0) : e.getHistoricalX(0, h);
                    float y = now ? e.getY(0) : e.getHistoricalY(0, h);
                    float x2 = now ? e.getX(1) : e.getHistoricalX(1, h);
                    float y2 = now ? e.getY(1) : e.getHistoricalY(1, h);
                    twoFingers((x + x2) / (2 * width), (y + y2) / (2 * height),
                            distance(x - x2, y - y2), now ? time : e.getHistoricalEventTime(h), modifiers);
                }
            }
            if (fingers == 1 && dragCandidate && !tap && mode == Mode.PENDING &&
                    action == MotionEvent.ACTION_MOVE) {
                mode = Mode.DRAG;
                conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_LEFT);
            }
        }
        boolean suppress = fingers > 1 || count > 1;
        if (action == MotionEvent.ACTION_UP) {
            if (mode == Mode.DRAG) conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
            if (mode == Mode.PENDING && tap && time - down <= TAP_MS) {
                byte button = fingers == 3 ? MouseButtonPacket.BUTTON_MIDDLE :
                        fingers == 2 ? MouseButtonPacket.BUTTON_RIGHT : MouseButtonPacket.BUTTON_LEFT;
                conn.sendMouseButtonDown(button);
                conn.sendMouseButtonUp(button);
                if (fingers == 1) {
                    lastTap = time;
                    tapX = e.getX();
                    tapY = e.getY();
                }
                suppress = true;
            }
            if (mode == Mode.VERTICAL || mode == Mode.HORIZONTAL) {
                // A new touch may cancel inertia before the next frame. Deliver
                // the actual finger movement now so a short swipe is never lost.
                if (pending != 0) wheel(wheelVertical, pending);
                pending = 0;
                coasting = time - lastMotion <= 65 && Math.abs(velocity) >= .9f && modifiers == 0;
                if (coasting) {
                    lastFrameNs = time * 1_000_000L;
                    requestFrame();
                }
                else stopFling();
            }
            fingers = 0;
            mode = Mode.IGNORE;
        }
        return suppress;
    }

    private float distance(float dx, float dy) {
        return (float) Math.hypot(dx / width, dy / height);
    }

    // Lock the gesture once classified. A moving pinch must not also scroll.
    private void twoFingers(float x, float y, float separation, long time, int modifiers) {
        float dx = x - lastX, dy = y - lastY;
        if (mode == Mode.PENDING) {
            float travel = Math.max(Math.abs(dx), Math.abs(dy));
            float spread = Math.abs(separation - span);
            if (spread > travel * 1.5f && spread > SLOP) {
                if (spread < ZOOM_STEP) return;
                mode = Mode.ZOOM;
            }
            else if (travel > SLOP) mode = Math.abs(dy) >= Math.abs(dx) ? Mode.VERTICAL : Mode.HORIZONTAL;
            else return;
            tap = false;
        }
        if (mode == Mode.ZOOM) {
            int steps = (int) ((separation - span) / ZOOM_STEP);
            if (steps == 0) return;
            span += steps * ZOOM_STEP;
            // Never release Ctrl held by the user, or hold synthetic Ctrl between samples.
            boolean ctrl = (modifiers & KeyboardPacket.MODIFIER_CTRL) != 0;
            if (!ctrl) target.sendKeyboardInput(LEFT_CTRL, KeyboardPacket.KEY_DOWN,
                    (byte) (modifiers | KeyboardPacket.MODIFIER_CTRL), (byte) 0);
            try {
                target.sendMouseScroll((byte) Math.max(-3, Math.min(3, steps)));
            }
            finally {
                if (!ctrl) target.sendKeyboardInput(LEFT_CTRL, KeyboardPacket.KEY_UP, (byte) modifiers, (byte) 0);
            }
            return;
        }
        boolean vertical = mode == Mode.VERTICAL;
        // Raw horizontal motion follows the finger. Native mouse wheels bypass this path.
        float delta = (vertical ? dy : dx) * WHEEL_PER_PAD;
        long elapsed = time - sampleTime;
        if (delta != 0) {
            if (elapsed > 0) {
                float speed = Math.max(-4f, Math.min(4f, delta / elapsed));
                float weight = (float) -Math.expm1(-elapsed / 18.0);
                if (elapsed > 100) velocity = 0;
                else if (velocity * speed <= 0) velocity = speed;
                else velocity += weight * (speed - velocity);
            }
            lastMotion = time;
            wheelVertical = vertical;
            pending += delta;
            requestFrame();
        }
        lastX = x;
        lastY = y;
        sampleTime = time;
    }

    private void wheel(boolean vertical, float delta) {
        remainder += delta;
        short amount = (short) remainder;
        remainder -= amount;
        if (amount == 0) return;
        if (vertical) target.sendMouseHighResScroll(amount);
        else target.sendMouseHighResHScroll(amount);
    }

    private void requestFrame() {
        if (framePending) return;
        framePending = true;
        frames.postFrameCallback(scrollFrame);
    }

    // Android can deliver many historical samples in one callback. Combine them
    // into one high-resolution wheel update per frame, preserving fractional units.
    private final Choreographer.FrameCallback scrollFrame = frameNs -> {
        framePending = false;
        float ms = lastFrameNs == 0 ? 8f :
                Math.max(0f, Math.min(32f, (frameNs - lastFrameNs) / 1_000_000f));
        lastFrameNs = Math.max(frameNs, lastFrameNs);
        if (coasting) {
            // Integrate the decay over real frame time, independent of panel refresh rate.
            float decay = (float) Math.exp(-ms / 115.0);
            pending += velocity * 115f * (1 - decay);
            velocity *= decay;
            coasting = Math.abs(velocity) > .08f;
        }
        // Spread short input bursts over adjacent frames. Flush the final unit
        // and never defer a slow gesture's remaining travel past finger lift.
        float tail = coasting ? 0 : pending * (float) Math.exp(-ms / 8.0);
        if (Math.abs(tail) < 1) tail = 0;
        wheel(wheelVertical, pending - tail);
        pending = tail;
        if (coasting || pending != 0) requestFrame();
    };

    void stopFling() {
        if (framePending) frames.removeFrameCallback(scrollFrame);
        framePending = coasting = false;
        lastFrameNs = 0;
        pending = velocity = 0;
    }
}
