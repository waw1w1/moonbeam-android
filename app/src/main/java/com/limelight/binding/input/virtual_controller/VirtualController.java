/**
 * Created by Karim Mreisi.
 */

package com.limelight.binding.input.virtual_controller;

import android.content.Context;
import android.os.Handler;
import android.os.Looper;
import android.util.DisplayMetrics;
import android.view.View;
import android.widget.Button;
import android.widget.FrameLayout;
import android.widget.Toast;

import com.limelight.R;
import com.limelight.binding.input.ControllerHandler;

import java.util.ArrayList;
import java.util.List;

public class VirtualController {
    public static class ControllerInputContext {
        public short inputMap;
        public byte leftTrigger;
        public byte rightTrigger;
        public short rightStickX;
        public short rightStickY;
        public short leftStickX;
        public short leftStickY;
    }

    public enum ControllerMode {
        Active,
        MoveButtons,
        ResizeButtons
    }

    private final ControllerHandler controllerHandler;
    private final Context context;
    private final Handler handler;

    private final Runnable delayedRetransmitRunnable = this::sendControllerInputContextInternal;
    private final FrameLayout frameLayout;
    private final ControllerInputContext inputContext = new ControllerInputContext();
    private final Button buttonConfigure;
    private final List<VirtualControllerElement> elements = new ArrayList<>();
    private ControllerMode currentMode = ControllerMode.Active;

    public VirtualController(ControllerHandler controllerHandler, FrameLayout layout, Context context) {
        this.controllerHandler = controllerHandler;
        this.frameLayout = layout;
        this.context = context;
        handler = new Handler(Looper.getMainLooper());

        buttonConfigure = new Button(context);
        buttonConfigure.setAlpha(0.25f);
        buttonConfigure.setFocusable(false);
        buttonConfigure.setBackgroundResource(R.drawable.ic_settings);
        buttonConfigure.setOnClickListener(v -> changeMode());
    }

    private void changeMode() {
        String message;
        if (currentMode == ControllerMode.Active) {
            currentMode = ControllerMode.MoveButtons;
            message = "Entering configuration mode (Move buttons)";
        } else if (currentMode == ControllerMode.MoveButtons) {
            currentMode = ControllerMode.ResizeButtons;
            message = "Entering configuration mode (Resize buttons)";
        } else {
            currentMode = ControllerMode.Active;
            VirtualControllerConfigurationLoader.saveProfile(this, context);
            message = "Exiting configuration mode";
        }
        Toast.makeText(context, message, Toast.LENGTH_SHORT).show();
        buttonConfigure.invalidate();
        for (VirtualControllerElement element : elements) element.invalidate();
    }

    Handler getHandler() {
        return handler;
    }

    public void hide() {
        setVisibility(View.INVISIBLE);
    }

    public void show() {
        setVisibility(View.VISIBLE);
    }

    private void setVisibility(int visibility) {
        for (VirtualControllerElement element : elements) element.setVisibility(visibility);
        buttonConfigure.setVisibility(visibility);
    }

    public void removeElements() {
        for (VirtualControllerElement element : elements) {
            frameLayout.removeView(element);
        }
        elements.clear();

        frameLayout.removeView(buttonConfigure);
    }

    public void setOpacity(int opacity) {
        for (VirtualControllerElement element : elements) {
            element.setOpacity(opacity);
        }
    }

    public void addElement(VirtualControllerElement element, int x, int y, int width, int height) {
        elements.add(element);
        FrameLayout.LayoutParams layoutParams = new FrameLayout.LayoutParams(width, height);
        layoutParams.setMargins(x, y, 0, 0);

        frameLayout.addView(element, layoutParams);
    }

    public List<VirtualControllerElement> getElements() {
        return elements;
    }

    public void refreshLayout() {
        removeElements();

        DisplayMetrics screen = context.getResources().getDisplayMetrics();

        int buttonSize = (int)(screen.heightPixels*0.06f);
        FrameLayout.LayoutParams params = new FrameLayout.LayoutParams(buttonSize, buttonSize);
        params.leftMargin = 15;
        params.topMargin = 15;
        frameLayout.addView(buttonConfigure, params);

        // Start with the default layout
        VirtualControllerConfigurationLoader.createDefaultLayout(this, context);

        // Apply user preferences onto the default layout
        VirtualControllerConfigurationLoader.loadFromPreferences(this, context);
    }

    public ControllerMode getControllerMode() {
        return currentMode;
    }

    public ControllerInputContext getControllerInputContext() {
        return inputContext;
    }

    void setButton(int flag, boolean down) {
        if (down) inputContext.inputMap |= flag;
        else inputContext.inputMap &= ~flag;
        sendControllerInputContext();
    }

    private void sendControllerInputContextInternal() {
        if (controllerHandler != null) {
            controllerHandler.reportOscState(
                    inputContext.inputMap,
                    inputContext.leftStickX,
                    inputContext.leftStickY,
                    inputContext.rightStickX,
                    inputContext.rightStickY,
                    inputContext.leftTrigger,
                    inputContext.rightTrigger
            );
        }
    }

    void sendControllerInputContext() {
        // Cancel retransmissions of prior gamepad inputs
        handler.removeCallbacks(delayedRetransmitRunnable);

        sendControllerInputContextInternal();

        // HACK: GFE sometimes discards gamepad packets when they are received
        // very shortly after another. This can be critical if an axis zeroing packet
        // is lost and causes an analog stick to get stuck. To avoid this, we retransmit
        // the gamepad state a few times unless another input event happens before then.
        handler.postDelayed(delayedRetransmitRunnable, 25);
        handler.postDelayed(delayedRetransmitRunnable, 50);
        handler.postDelayed(delayedRetransmitRunnable, 75);
    }
}
