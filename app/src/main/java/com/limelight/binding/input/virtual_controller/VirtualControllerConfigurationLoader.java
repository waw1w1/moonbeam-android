/**
 * Created by Karim Mreisi.
 */

package com.limelight.binding.input.virtual_controller;

import android.app.Activity;
import android.content.Context;
import android.content.SharedPreferences;
import android.util.DisplayMetrics;

import com.limelight.preferences.PreferenceConfiguration;

import org.json.JSONException;
import org.json.JSONObject;

import static com.limelight.binding.input.virtual_controller.VirtualControllerElement.*;
import static com.limelight.nvstream.input.ControllerPacket.*;

public final class VirtualControllerConfigurationLoader {
    public static final String OSC_PREFERENCE = "OSC";

    private final VirtualController controller;
    private final Context context;
    private final float unit;

    private VirtualControllerConfigurationLoader(VirtualController controller, Context context, int height) {
        this.controller = controller;
        this.context = context;
        unit = height / 72f;
    }

    private DigitalButton button(int id, String label, int flag) {
        return new DigitalButton(controller, context, id, label, flag);
    }

    // Coordinates use the original 128 x 72 grid. Round each value separately
    // before shifting right-aligned controls for the actual aspect ratio.
    private void place(int offset, VirtualControllerElement element, int x, int y, int width, int height) {
        controller.addElement(element, (int) (unit * x) + offset, (int) (unit * y),
                (int) (unit * width), (int) (unit * height));
    }

    public static void createDefaultLayout(VirtualController controller, Context context) {
        DisplayMetrics screen = context.getResources().getDisplayMetrics();
        PreferenceConfiguration config = PreferenceConfiguration.readPreferences(context);
        new VirtualControllerConfigurationLoader(controller, context, screen.heightPixels)
                .createControls(config, screen.widthPixels - screen.heightPixels * 16 / 9);
    }

    private void createControls(PreferenceConfiguration config, int right) {
        final int left = 0;
        if (config.onlyL3R3) {
            place(left, button(EID_LSB, "L3", LS_CLK_FLAG), 1, 60, 12, 9);
            place(right, button(EID_RSB, "R3", RS_CLK_FLAG), 115, 60, 12, 9);
        } else {
            place(left, new DigitalPad(controller, context), 4, 41, 30, 30);

            // Flipping swaps the labels and flags, never the saved layout IDs.
            boolean flip = config.flipFaceButtons;
            place(right, button(EID_A, flip ? "B" : "A", flip ? B_FLAG : A_FLAG), 106, 21, 10, 10);
            place(right, button(EID_B, flip ? "A" : "B", flip ? A_FLAG : B_FLAG), 116, 11, 10, 10);
            place(right, button(EID_X, flip ? "Y" : "X", flip ? Y_FLAG : X_FLAG), 96, 11, 10, 10);
            place(right, button(EID_Y, flip ? "X" : "Y", flip ? X_FLAG : Y_FLAG), 106, 1, 10, 10);

            place(left, button(EID_LT, "LT", 0), 1, 31, 12, 9);
            place(right, button(EID_RT, "RT", 0), 115, 31, 12, 9);
            place(left, button(EID_LB, "LB", LB_FLAG), 24, 31, 12, 9);
            place(right, button(EID_RB, "RB", RB_FLAG), 92, 31, 12, 9);
            place(left, new AnalogStick(controller, context, true), 6, 4, 26, 26);
            place(right, new AnalogStick(controller, context, false), 98, 42, 26, 26);
            place(left, button(EID_BACK, "BACK", BACK_FLAG), 34, 64, 12, 7);
            place(right, button(EID_START, "START", PLAY_FLAG), 83, 64, 12, 7);
        }
        if (config.showGuideButton) {
            place(right, button(EID_GDB, "GUIDE", SPECIAL_BUTTON_FLAG), 49, 64, 12, 7);
        }
        controller.setOpacity(config.oscOpacity);
    }

    public static void saveProfile(final VirtualController controller,
                                   final Context context) {
        SharedPreferences.Editor prefEditor = context.getSharedPreferences(OSC_PREFERENCE, Activity.MODE_PRIVATE).edit();

        for (VirtualControllerElement element : controller.getElements()) {
            String prefKey = Integer.toString(element.elementId);
            try {
                prefEditor.putString(prefKey, element.getConfiguration().toString());
            } catch (JSONException e) {
                e.printStackTrace();
            }
        }

        prefEditor.apply();
    }

    public static void loadFromPreferences(final VirtualController controller, final Context context) {
        SharedPreferences pref = context.getSharedPreferences(OSC_PREFERENCE, Activity.MODE_PRIVATE);

        for (VirtualControllerElement element : controller.getElements()) {
            String prefKey = Integer.toString(element.elementId);

            String jsonConfig = pref.getString(prefKey, null);
            if (jsonConfig != null) {
                try {
                    element.loadConfiguration(new JSONObject(jsonConfig));
                } catch (JSONException e) {
                    e.printStackTrace();

                    // Remove the corrupt element from the preferences
                    pref.edit().remove(prefKey).apply();
                }
            }
        }
    }
}
