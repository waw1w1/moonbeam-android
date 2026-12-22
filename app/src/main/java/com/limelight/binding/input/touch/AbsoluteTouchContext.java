package com.limelight.binding.input.touch;

import android.os.Handler;
import android.os.Looper;
import android.view.HapticFeedbackConstants;
import android.view.View;
import android.view.ViewConfiguration;

import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.input.MouseButtonPacket;

public class AbsoluteTouchContext implements TouchContext {
    private int lastTouchDownX = 0;
    private int lastTouchDownY = 0;
    private long lastTouchDownTime = 0;
    private int lastTouchLocationY;
    private int lastTapX, lastTapY;
    private long lastTapTime = -1;
    private boolean cancelled;
    private byte pressedButton;
    private final int touchSlop;

    private final NvConnection conn;
    private final int actionIndex;
    private final View targetView;
    private final Handler handler;

    private final Runnable releaseTap = this::releaseButton;
    private final Runnable longPress = this::startRightClick;

    private static final int SCROLL_SPEED_FACTOR = 3;
    private static final int LONG_PRESS_MS = 400;
    private static final int DOUBLE_TAP_TIME_THRESHOLD = 250;
    private static final int DOUBLE_TAP_DISTANCE_THRESHOLD = 60;

    public AbsoluteTouchContext(NvConnection conn, int actionIndex, View view)
    {
        this.conn = conn;
        this.actionIndex = actionIndex;
        this.targetView = view;
        touchSlop = ViewConfiguration.get(view.getContext()).getScaledTouchSlop();
        this.handler = new Handler(Looper.getMainLooper());
    }

    @Override
    public int getActionIndex()
    {
        return actionIndex;
    }

    @Override
    public boolean touchDownEvent(int eventX, int eventY, long eventTime, boolean isNewFinger)
    {
        if (!isNewFinger) {
            // We don't handle finger transitions for absolute mode
            return true;
        }

        releaseButton();
        lastTouchDownX = eventX;
        lastTouchLocationY = lastTouchDownY = eventY;
        lastTouchDownTime = eventTime;
        cancelled = false;
        if (actionIndex == 0) {
            handler.postAtTime(longPress, eventTime + LONG_PRESS_MS);
        }
        return true;
    }

    private void startRightClick() {
        if (cancelled || pressedButton != 0) return;
        lastTapTime = -1;
        updatePosition(lastTouchDownX, lastTouchDownY);
        pressedButton = MouseButtonPacket.BUTTON_RIGHT;
        conn.sendMouseButtonDown(pressedButton);
        targetView.performHapticFeedback(HapticFeedbackConstants.LONG_PRESS);
    }

    private void releaseButton() {
        handler.removeCallbacks(releaseTap);
        if (pressedButton != 0) {
            conn.sendMouseButtonUp(pressedButton);
            pressedButton = 0;
        }
    }

    private void updatePosition(int eventX, int eventY) {
        // We may get values slightly outside our view region on ACTION_HOVER_ENTER and ACTION_HOVER_EXIT.
        // Normalize these to the view size. We can't just drop them because we won't always get an event
        // right at the boundary of the view, so dropping them would result in our cursor never really
        // reaching the sides of the screen.
        eventX = Math.min(Math.max(eventX, 0), targetView.getWidth());
        eventY = Math.min(Math.max(eventY, 0), targetView.getHeight());

        conn.sendMousePosition((short)eventX, (short)eventY, (short)targetView.getWidth(), (short)targetView.getHeight());
    }

    @Override
    public void touchUpEvent(int eventX, int eventY, long eventTime)
    {
        if (cancelled || actionIndex != 0) return;
        handler.removeCallbacks(longPress);
        if (pressedButton == 0) {
            resolveGesture(eventX, eventY, eventTime);
        }
        if (pressedButton != 0) {
            releaseButton();
            return;
        }

        // Keep successive taps on the same target despite slight finger movement.
        if (lastTapTime < 0 || lastTouchDownTime - lastTapTime > DOUBLE_TAP_TIME_THRESHOLD ||
                Math.hypot(lastTouchDownX - lastTapX, lastTouchDownY - lastTapY) > DOUBLE_TAP_DISTANCE_THRESHOLD) {
            updatePosition(lastTouchDownX, lastTouchDownY);
        }
        lastTapX = lastTouchDownX;
        lastTapY = lastTouchDownY;
        lastTapTime = eventTime;
        pressedButton = MouseButtonPacket.BUTTON_LEFT;
        conn.sendMouseButtonDown(pressedButton);
        // Allow polling apps to observe a tap. The next touch flushes this release.
        handler.postDelayed(releaseTap, 100);
    }

    private void resolveGesture(int x, int y, long eventTime) {
        // Keep the host buttons up until the gesture is unambiguous.
        if (eventTime - lastTouchDownTime >= LONG_PRESS_MS) {
            startRightClick();
        } else if (Math.hypot(x - lastTouchDownX, y - lastTouchDownY) > touchSlop) {
            handler.removeCallbacks(longPress);
            lastTapTime = -1;
            updatePosition(lastTouchDownX, lastTouchDownY);
            pressedButton = MouseButtonPacket.BUTTON_LEFT;
            conn.sendMouseButtonDown(pressedButton);
            updatePosition(x, y);
        }
    }

    @Override
    public boolean touchMoveEvent(int eventX, int eventY, long eventTime)
    {
        if (cancelled) return true;
        if (actionIndex == 1) {
            conn.sendMouseHighResScroll((short)((eventY - lastTouchLocationY) * SCROLL_SPEED_FACTOR));
            lastTouchLocationY = eventY;
        } else if (pressedButton == 0) {
            resolveGesture(eventX, eventY, eventTime);
        } else if (pressedButton == MouseButtonPacket.BUTTON_LEFT ||
                Math.hypot(eventX - lastTouchDownX, eventY - lastTouchDownY) > touchSlop) {
            updatePosition(eventX, eventY);
        }
        return true;
    }

    @Override
    public void cancelTouch() {
        cancelled = true;
        lastTapTime = -1;
        handler.removeCallbacks(longPress);
        releaseButton();
    }

    @Override
    public boolean isCancelled() {
        return cancelled;
    }

    @Override
    public void setPointerCount(int pointerCount) {
        if (actionIndex == 0 && pointerCount > 1) {
            cancelTouch();
        }
    }
}
