/**
 * Created by Karim Mreisi.
 */

package com.limelight.binding.input.virtual_controller;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;

import com.limelight.nvstream.input.ControllerPacket;

/** The dead zone ends after a short hold or the first movement outside it. */
public class AnalogStick extends VirtualControllerElement {
    private static final long DOUBLE_CLICK_MS = 350;
    private static final long DEAD_ZONE_MS = 150;

    private final boolean left;
    private final Paint paint = new Paint();
    private float outerRadius, stickRadius, deadZoneRadius;
    private float stickX, stickY;
    private long lastClick;
    private boolean doubleClick;
    private enum Movement { IDLE, DEAD_ZONE, ACTIVE }
    private Movement movement = Movement.IDLE;

    AnalogStick(VirtualController controller, Context context, boolean left) {
        super(controller, context, left ? EID_LS : EID_RS);
        this.left = left;
    }

    // Keep the original per-quadrant ratios and float rounding for the host axes.
    private static double getAngle(float x, float y) {
        if (x == 0) return y < 0 ? Math.PI : 0;
        if (y == 0) return x > 0 ? Math.PI * 3 / 2 : Math.PI / 2;
        if (x > 0) {
            return y < 0 ? 3 * Math.PI / 2 + Math.atan(-y / x) : Math.PI + Math.atan(x / y);
        }
        return y > 0 ? Math.PI / 2 + Math.atan(y / -x) : Math.atan(-x / -y);
    }

    private void sendMovement(float x, float y) {
        VirtualController.ControllerInputContext input = virtualController.getControllerInputContext();
        if (left) {
            input.leftStickX = (short) (x * 0x7FFE);
            input.leftStickY = (short) (y * 0x7FFE);
        } else {
            input.rightStickX = (short) (x * 0x7FFE);
            input.rightStickY = (short) (y * 0x7FFE);
        }
        virtualController.sendControllerInputContext();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldw, int oldh) {
        int half = getCorrectWidth() / 2;
        outerRadius = getPercent(half, 100) - 2 * getDefaultStrokeWidth();
        deadZoneRadius = getPercent(half, 30);
        stickRadius = getPercent(half, 20);
        super.onSizeChanged(w, h, oldw, oldh);
    }

    @Override
    protected void onElementDraw(Canvas canvas) {
        canvas.drawColor(Color.TRANSPARENT);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(getDefaultStrokeWidth());
        int cx = getWidth() / 2, cy = getHeight() / 2;
        paint.setColor(isPressed() && doubleClick ? pressedColor : getDefaultColor());
        canvas.drawCircle(cx, cy, outerRadius, paint);
        paint.setColor(getDefaultColor());
        canvas.drawCircle(cx, cy, deadZoneRadius, paint);
        if (movement != Movement.IDLE) {
            paint.setColor(pressedColor);
            canvas.drawCircle(stickX, stickY, stickRadius, paint);
        } else {
            canvas.drawCircle(cx, cy, stickRadius, paint);
        }
    }

    @Override
    public boolean onElementTouchEvent(MotionEvent event) {
        int cx = getWidth() / 2, cy = getHeight() / 2;
        float x = event.getX() - cx, y = event.getY() - cy;
        double radius = Math.sqrt(x * x + y * y);
        if (radius > outerRadius && !isPressed()) return false;

        int click = left ? ControllerPacket.LS_CLK_FLAG : ControllerPacket.RS_CLK_FLAG;
        long time = event.getEventTime();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                movement = Movement.DEAD_ZONE;
                doubleClick = !doubleClick && time - lastClick <= DOUBLE_CLICK_MS;
                if (doubleClick) virtualController.setButton(click, true);
                lastClick = time;
                setPressed(true);
            }
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> setPressed(false);
        }

        if (isPressed()) {
            float travel = outerRadius - stickRadius;
            radius = Math.min(radius, travel);
            double angle = Math.PI / 2 - getAngle(x, y);
            float dx = (float) (Math.cos(angle) * radius);
            float dy = (float) (Math.sin(angle) * radius);
            stickX = cx - dx;
            stickY = cy - dy;
            if (movement == Movement.ACTIVE || time - lastClick > DEAD_ZONE_MS || radius > deadZoneRadius) {
                movement = Movement.ACTIVE;
                sendMovement(-dx / travel, dy / travel);
            }
        } else {
            movement = Movement.IDLE;
            // Preserve the two reports on release, first the click then the axes.
            virtualController.setButton(click, false);
            sendMovement(0, 0);
        }
        invalidate();
        return true;
    }
}
