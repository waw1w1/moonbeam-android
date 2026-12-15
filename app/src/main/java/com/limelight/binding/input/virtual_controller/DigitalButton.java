/**
 * Created by Karim Mreisi.
 */

package com.limelight.binding.input.virtual_controller;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.graphics.RectF;
import android.view.MotionEvent;

public class DigitalButton extends VirtualControllerElement {
    private static final long LONG_PRESS_MS = 3000;
    private final Paint paint = new Paint();
    private final RectF rect = new RectF();
    private final String text;
    private final int flag;
    private final int layer;
    private final Runnable longPress = () -> virtualController.sendControllerInputContext();
    private DigitalButton movingButton;

    DigitalButton(VirtualController controller, Context context, int elementId, String text, int flag) {
        super(controller, context, elementId);
        this.text = text;
        this.flag = flag;
        // Back and Start each have a separate layer to prevent accidental slide presses.
        layer = elementId == EID_BACK ? 2 : elementId == EID_START ? 3 : 1;
    }

    public String getText() {
        return text;
    }

    private void reportPress(boolean down) {
        if (elementId == EID_LT || elementId == EID_RT) {
            byte value = down ? (byte) 0xff : 0;
            VirtualController.ControllerInputContext input = virtualController.getControllerInputContext();
            if (elementId == EID_LT) input.leftTrigger = value;
            else input.rightTrigger = value;
            virtualController.sendControllerInputContext();
        } else {
            virtualController.setButton(flag, down);
            // A long press repeats the current state without adding any flags.
            virtualController.getHandler().removeCallbacks(longPress);
            if (down) virtualController.getHandler().postDelayed(longPress, LONG_PRESS_MS);
        }
    }

    private void checkMovement(float x, float y, DigitalButton source) {
        if (source.layer != layer || (movingButton != null && source != movingButton)) return;
        boolean inside = getX() < x && x < getX() + getWidth() && getY() < y && y < getY() + getHeight();
        if (!inside && source != movingButton) return;
        boolean down = inside && source.isPressed();
        if (isPressed() == down) return;

        setPressed(down);
        movingButton = down ? source : null;
        reportPress(down);
        invalidate();
    }

    private void checkMovementForAllButtons(MotionEvent event) {
        float x = getX() + event.getX();
        float y = getY() + event.getY();
        for (VirtualControllerElement element : virtualController.getElements()) {
            if (element != this && element instanceof DigitalButton button) {
                button.checkMovement(x, y, this);
            }
        }
    }

    @Override
    protected void onElementDraw(Canvas canvas) {
        canvas.drawColor(Color.TRANSPARENT);
        paint.setTextSize(getPercent(getWidth(), 25));
        paint.setTextAlign(Paint.Align.CENTER);
        paint.setStrokeWidth(getDefaultStrokeWidth());
        paint.setColor(isPressed() ? pressedColor : getDefaultColor());
        paint.setStyle(Paint.Style.STROKE);
        float inset = paint.getStrokeWidth();
        rect.set(inset, inset, getWidth() - inset, getHeight() - inset);
        canvas.drawOval(rect, paint);

        paint.setStyle(Paint.Style.FILL_AND_STROKE);
        paint.setStrokeWidth(getDefaultStrokeWidth() / 2);
        canvas.drawText(text, getPercent(getWidth(), 50), getPercent(getHeight(), 63), paint);
    }

    @Override
    public boolean onElementTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                movingButton = null;
                setPressed(true);
                reportPress(true);
                invalidate();
            }
            case MotionEvent.ACTION_MOVE -> checkMovementForAllButtons(event);
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                setPressed(false);
                reportPress(false);
                checkMovementForAllButtons(event);
                invalidate();
            }
        }
        return true;
    }
}
