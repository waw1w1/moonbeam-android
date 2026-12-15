/**
 * Created by Karim Mreisi.
 */

package com.limelight.binding.input.virtual_controller;

import android.animation.ValueAnimator;
import android.content.Context;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.LinearGradient;
import android.graphics.Shader;
import android.view.animation.OvershootInterpolator;
import android.util.DisplayMetrics;
import android.view.MotionEvent;
import android.view.View;
import android.widget.FrameLayout;

import org.json.JSONException;
import org.json.JSONObject;

public abstract class VirtualControllerElement extends View {

    public static final int EID_DPAD = 1;
    public static final int EID_LT = 2;
    public static final int EID_RT = 3;
    public static final int EID_LB = 4;
    public static final int EID_RB = 5;
    public static final int EID_A = 6;
    public static final int EID_B = 7;
    public static final int EID_X = 8;
    public static final int EID_Y = 9;
    public static final int EID_BACK = 10;
    public static final int EID_START = 11;
    public static final int EID_LS = 12;
    public static final int EID_RS = 13;
    public static final int EID_LSB = 14;
    public static final int EID_RSB = 15;
    public static final int EID_GDB = 16;

    protected final VirtualController virtualController;
    protected final int elementId;

    private final Paint paint = new Paint();

    private final Paint glassPaint = new Paint(Paint.ANTI_ALIAS_FLAG);
    private final ValueAnimator pressAnimator = new ValueAnimator();
    private float visualScale = 1f;

    private int normalColor = 0xF0D9E8F4;
    protected int pressedColor = 0xF06FADDA;
    private int configMoveColor = 0xF0FF0000;
    private int configResizeColor = 0xF0FF00FF;
    private int configSelectedColor = 0xF000FF00;

    private int startWidth, startHeight, pressedX, pressedY;
    private VirtualController.ControllerMode editMode = VirtualController.ControllerMode.Active;

    protected VirtualControllerElement(VirtualController controller, Context context, int elementId) {
        super(context);

        this.virtualController = controller;
        this.elementId = elementId;
        pressAnimator.setDuration(210);
        pressAnimator.setInterpolator(new OvershootInterpolator(1.5f));
        pressAnimator.addUpdateListener(animation -> {
            visualScale = (float) animation.getAnimatedValue();
            invalidate();
        });
    }

    public int getElementId() {
        return elementId;
    }

    private void editLayout(MotionEvent event) {
        int dx = (int) event.getX() - pressedX;
        int dy = (int) event.getY() - pressedY;
        FrameLayout.LayoutParams params = (FrameLayout.LayoutParams) getLayoutParams();
        if (editMode == VirtualController.ControllerMode.MoveButtons) {
            params.leftMargin = Math.max(0, (int) getX() + dx);
            params.topMargin = Math.max(0, (int) getY() + dy);
            params.rightMargin = params.bottomMargin = 0;
        } else if (editMode == VirtualController.ControllerMode.ResizeButtons) {
            params.width = Math.max(20, startWidth + dx);
            params.height = Math.max(20, startHeight + dy);
        } else {
            return;
        }
        requestLayout();
    }

    @Override
    protected void onSizeChanged(int w, int h, int oldWidth, int oldHeight) {
        super.onSizeChanged(w, h, oldWidth, oldHeight);
        if (w > 0 && h > 0) {
            glassPaint.setShader(new LinearGradient(0, 0, w * 0.25f, h,
                    new int[]{0x99FFFFFF, 0x24EAF6FF, 0x30426079, 0x78F4FDFF},
                    new float[]{0f, 0.28f, 0.78f, 1f}, Shader.TileMode.CLAMP));
        }
    }

    @Override
    protected void onDraw(Canvas canvas) {
        int saved = canvas.save();
        canvas.scale(visualScale, visualScale, getWidth() / 2f, getHeight() / 2f);
        float inset = getDefaultStrokeWidth();
        glassPaint.setAlpha(normalColor >>> 24);
        canvas.drawOval(inset, inset, getWidth() - inset, getHeight() - inset, glassPaint);
        onElementDraw(canvas);
        canvas.restoreToCount(saved);

        if (editMode != VirtualController.ControllerMode.Active) {
            paint.setColor(configSelectedColor);
            paint.setStrokeWidth(getDefaultStrokeWidth());
            paint.setStyle(Paint.Style.STROKE);

            canvas.drawRect(paint.getStrokeWidth(), paint.getStrokeWidth(),
                    getWidth()-paint.getStrokeWidth(), getHeight()-paint.getStrokeWidth(),
                    paint);
        }

        super.onDraw(canvas);
    }

    protected int getDefaultColor() {
        if (virtualController.getControllerMode() == VirtualController.ControllerMode.MoveButtons)
            return configMoveColor;
        else if (virtualController.getControllerMode() == VirtualController.ControllerMode.ResizeButtons)
            return configResizeColor;
        else
            return normalColor;
    }

    protected int getDefaultStrokeWidth() {
        DisplayMetrics screen = getResources().getDisplayMetrics();
        return (int)(screen.heightPixels*0.004f);
    }

    @Override
    public boolean onTouchEvent(MotionEvent event) {
        // Ignore secondary touches on controls
        //
        // NB: We can get an additional pointer down if the user touches a non-StreamView area
        // while also touching an OSC control, even if that pointer down doesn't correspond to
        // an area of the OSC control.
        if (event.getActionIndex() != 0) {
            return true;
        }

        if (virtualController.getControllerMode() == VirtualController.ControllerMode.Active) {
            boolean handled = onElementTouchEvent(event);
            int action = event.getActionMasked();
            if ((handled && action == MotionEvent.ACTION_DOWN) || action == MotionEvent.ACTION_UP ||
                    action == MotionEvent.ACTION_CANCEL) {
                pressAnimator.cancel();
                pressAnimator.setFloatValues(visualScale, action == MotionEvent.ACTION_DOWN ? 0.965f : 1f);
                pressAnimator.start();
            }
            return handled;
        }

        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN -> {
                pressedX = (int) event.getX();
                pressedY = (int) event.getY();
                startWidth = getWidth();
                startHeight = getHeight();
                editMode = virtualController.getControllerMode();
            }
            case MotionEvent.ACTION_MOVE -> editLayout(event);
            case MotionEvent.ACTION_CANCEL, MotionEvent.ACTION_UP -> {
                editMode = VirtualController.ControllerMode.Active;
                invalidate();
            }
        }
        return true;
    }

    abstract protected void onElementDraw(Canvas canvas);

    abstract public boolean onElementTouchEvent(MotionEvent event);

    public void setOpacity(int opacity) {
        int hexOpacity = opacity * 255 / 100;
        this.normalColor = (hexOpacity << 24) | (normalColor & 0x00FFFFFF);
        this.pressedColor = (hexOpacity << 24) | (pressedColor & 0x00FFFFFF);

        invalidate();
    }

    protected final float getPercent(float value, float percent) {
        return value / 100 * percent;
    }

    protected final int getCorrectWidth() {
        return Math.min(getWidth(), getHeight());
    }

    public JSONObject getConfiguration() throws JSONException {
        JSONObject configuration = new JSONObject();

        FrameLayout.LayoutParams layoutParams = (FrameLayout.LayoutParams) getLayoutParams();

        configuration.put("LEFT", layoutParams.leftMargin);
        configuration.put("TOP", layoutParams.topMargin);
        configuration.put("WIDTH", layoutParams.width);
        configuration.put("HEIGHT", layoutParams.height);

        return configuration;
    }

    public void loadConfiguration(JSONObject configuration) throws JSONException {
        FrameLayout.LayoutParams layoutParams = (FrameLayout.LayoutParams) getLayoutParams();

        layoutParams.leftMargin = configuration.getInt("LEFT");
        layoutParams.topMargin = configuration.getInt("TOP");
        layoutParams.width = configuration.getInt("WIDTH");
        layoutParams.height = configuration.getInt("HEIGHT");

        requestLayout();
    }
}
