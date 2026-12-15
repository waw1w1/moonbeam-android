/**
 * Created by Karim Mreisi.
 */

package com.limelight.binding.input.virtual_controller;

import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Color;
import android.graphics.Paint;
import android.view.MotionEvent;

import static com.limelight.nvstream.input.ControllerPacket.*;

public class DigitalPad extends VirtualControllerElement {
    private static final int DIRECTIONS = LEFT_FLAG | UP_FLAG | RIGHT_FLAG | DOWN_FLAG;
    private static final int DPAD_MARGIN = 5;
    private final Paint paint = new Paint();
    private int direction;

    public DigitalPad(VirtualController controller, Context context) {
        super(controller, context, EID_DPAD);
    }

    private int colorFor(int mask) {
        return (direction & mask) == mask ? pressedColor : getDefaultColor();
    }

    @Override
    protected void onElementDraw(Canvas canvas) {
        canvas.drawColor(Color.TRANSPARENT);
        paint.setStyle(Paint.Style.STROKE);
        paint.setStrokeWidth(getDefaultStrokeWidth());
        float inset = paint.getStrokeWidth() + DPAD_MARGIN;
        float left = getPercent(getWidth(), 33);
        float right = getPercent(getWidth(), 66);
        float top = getPercent(getHeight(), 33);
        float bottom = getPercent(getHeight(), 66);
        float endX = getWidth() - inset;
        float endY = getHeight() - inset;

        if (direction == 0) {
            paint.setColor(getDefaultColor());
            canvas.drawRect(getPercent(getWidth(), 36), getPercent(getHeight(), 36),
                    getPercent(getWidth(), 63), getPercent(getHeight(), 63), paint);
        }

        paint.setColor(colorFor(LEFT_FLAG));
        canvas.drawRect(inset, top, left, bottom, paint);
        paint.setColor(colorFor(UP_FLAG));
        canvas.drawRect(left, inset, right, top, paint);
        paint.setColor(colorFor(RIGHT_FLAG));
        canvas.drawRect(right, top, endX, bottom, paint);
        paint.setColor(colorFor(DOWN_FLAG));
        canvas.drawRect(left, bottom, right, endY, paint);

        paint.setColor(colorFor(LEFT_FLAG | UP_FLAG));
        canvas.drawLine(inset, top, left, inset, paint);
        paint.setColor(colorFor(UP_FLAG | RIGHT_FLAG));
        canvas.drawLine(right, inset, endX, top, paint);
        paint.setColor(colorFor(RIGHT_FLAG | DOWN_FLAG));
        // The original lower-right diagonal extends through the margin.
        canvas.drawLine(getWidth() - paint.getStrokeWidth(), bottom, right, endY, paint);
        paint.setColor(colorFor(DOWN_FLAG | LEFT_FLAG));
        canvas.drawLine(left, endY, inset, bottom, paint);
    }

    @Override
    public boolean onElementTouchEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN, MotionEvent.ACTION_MOVE -> {
                direction = 0;
                if (event.getX() < getPercent(getWidth(), 33)) direction |= LEFT_FLAG;
                if (event.getX() > getPercent(getWidth(), 66)) direction |= RIGHT_FLAG;
                if (event.getY() > getPercent(getHeight(), 66)) direction |= DOWN_FLAG;
                if (event.getY() < getPercent(getHeight(), 33)) direction |= UP_FLAG;
            }
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> direction = 0;
            default -> { return true; }
        }
        VirtualController.ControllerInputContext input = virtualController.getControllerInputContext();
        input.inputMap = (short) ((input.inputMap & ~DIRECTIONS) | direction);
        virtualController.sendControllerInputContext();
        invalidate();
        return true;
    }
}
