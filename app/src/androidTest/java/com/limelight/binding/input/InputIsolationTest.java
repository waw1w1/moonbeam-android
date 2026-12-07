package com.limelight.binding.input;

import android.app.Activity;
import android.app.Dialog;
import android.app.Instrumentation;
import android.content.Intent;
import android.os.SystemClock;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.View;
import android.view.inputmethod.EditorInfo;
import android.view.inputmethod.InputConnection;

import androidx.activity.ComponentActivity;

import com.limelight.Game;
import com.limelight.nvstream.SuperScreenConfig;
import com.limelight.ui.stream.StreamOverlayHost;
import com.limelight.binding.input.driver.AbstractController;
import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.input.ControllerPacket;
import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.ui.StreamView;
import com.limelight.ui.glass.GlassDialogs;
import com.limelight.ui.stream.VirtualControllerEditor;

import java.lang.reflect.Field;
import java.lang.reflect.Method;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;

public final class InputIsolationTest {
    public static void run(Instrumentation instrumentation) throws Exception {
        Intent intent = new Intent(Intent.ACTION_MAIN)
                .setClassName(instrumentation.getTargetContext(), "com.limelight.ui.demo.DemoStreamActivity")
                .addFlags(Intent.FLAG_ACTIVITY_NEW_TASK);
        ComponentActivity activity = (ComponentActivity) instrumentation.startActivitySync(intent);
        AtomicReference<Throwable> failure = new AtomicReference<>();
        try {
            instrumentation.runOnMainSync(() -> {
                try {
                    verifyControllerReports(activity);
                    verifyEditorReleases(activity);
                    verifyStreamIme(activity);
                    verifyKeyboardGesture();
                } catch (Throwable caught) {
                    failure.set(caught);
                }
            });
            if (failure.get() != null) throw new AssertionError("Input isolation", failure.get());
            verifyQuickTaps(instrumentation, activity);
            verifyQuitDialog(instrumentation, activity, false, KeyEvent.KEYCODE_BUTTON_A);
            verifyQuitDialog(instrumentation, activity, false, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_BUTTON_B);
            verifyQuitDialog(instrumentation, activity, false, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_DPAD_UP, KeyEvent.KEYCODE_BUTTON_A);
            verifyQuitDialog(instrumentation, activity, true, KeyEvent.KEYCODE_DPAD_DOWN,
                    KeyEvent.KEYCODE_BUTTON_A);
        } finally {
            instrumentation.runOnMainSync(activity::finish);
        }
    }

    private static void verifyStreamIme(Activity activity) {
        StreamView view = new StreamView(activity);
        List<String> commits = new ArrayList<>();
        AtomicInteger backspaces = new AtomicInteger();
        view.setInputCallbacks(new StreamView.InputCallbacks() {
            @Override public boolean handleKeyUp(KeyEvent event) { return false; }
            @Override public boolean handleKeyDown(KeyEvent event) { return false; }
            @Override public boolean commitImeText(String text) { return commits.add(text); }
            @Override public boolean sendImeBackspace() { backspaces.incrementAndGet(); return true; }
        });
        check(view.onCreateInputConnection(new EditorInfo()) == null, "keyboard editor is initially disabled");
        view.setImeEnabled(true);
        InputConnection ime = view.onCreateInputConnection(new EditorInfo());
        check(view.onCheckIsTextEditor() && ime != null, "keyboard editor exposes an input connection");
        check(ime.setComposingText("lian", 1) && commits.isEmpty(), "IME composition stays local");
        check(ime.commitText("联测", 1) && commits.equals(List.of("联测")), "IME commits Unicode once");
        check(ime.deleteSurroundingText(1, 0) && backspaces.get() == 1, "IME backspace reaches the stream");
        InputConnection next = view.onCreateInputConnection(new EditorInfo());
        check(!ime.commitText("stale", 1), "replaced input connection cannot type in stream");
        view.setImeEnabled(false);
        check(!next.commitText("stale", 1) && !next.deleteSurroundingText(1, 0), "closed keyboard rejects stale edits");
    }

    private static void verifyKeyboardGesture() throws ReflectiveOperationException {
        AtomicInteger toggles = new AtomicInteger();
        Game game = new Game() {
            @Override public void toggleKeyboard() { toggles.incrementAndGet(); }
        };
        Method gesture = gameMethod("handleKeyboardGesture", MotionEvent.class);
        check(!fingerEvent(gesture, game, MotionEvent.ACTION_DOWN, 1, 1000), "one finger remains available to the stream");
        check(!fingerEvent(gesture, game, MotionEvent.ACTION_POINTER_DOWN, 2, 1020), "two-finger scroll remains available");
        check(fingerEvent(gesture, game, MotionEvent.ACTION_POINTER_DOWN, 3, 1040), "third finger captures the gesture");
        check(fingerEvent(gesture, game, MotionEvent.ACTION_POINTER_UP, 3, 1100), "third-finger release is consumed");
        check(fingerEvent(gesture, game, MotionEvent.ACTION_POINTER_UP, 2, 1120), "second-finger release is consumed");
        check(fingerEvent(gesture, game, MotionEvent.ACTION_UP, 1, 1140) && toggles.get() == 1, "fast three-finger tap toggles keyboard once");

        fingerEvent(gesture, game, MotionEvent.ACTION_POINTER_DOWN, 3, 1200);
        fingerEvent(gesture, game, MotionEvent.ACTION_POINTER_DOWN, 4, 1220);
        fingerEvent(gesture, game, MotionEvent.ACTION_UP, 1, 1260);
        fingerEvent(gesture, game, MotionEvent.ACTION_POINTER_DOWN, 3, 1300);
        fingerEvent(gesture, game, MotionEvent.ACTION_CANCEL, 3, 1320);
        fingerEvent(gesture, game, MotionEvent.ACTION_UP, 1, 1340);
        fingerEvent(gesture, game, MotionEvent.ACTION_POINTER_DOWN, 3, 1400);
        fingerEvent(gesture, game, MotionEvent.ACTION_UP, 1, 1800);
        check(toggles.get() == 1, "four fingers, cancellation, and long holds do not toggle keyboard");
    }

    private static boolean fingerEvent(Method gesture, Game game, int action, int count, long time)
            throws ReflectiveOperationException {
        MotionEvent.PointerProperties[] properties = new MotionEvent.PointerProperties[count];
        MotionEvent.PointerCoords[] coords = new MotionEvent.PointerCoords[count];
        for (int i = 0; i < count; i++) {
            properties[i] = new MotionEvent.PointerProperties();
            properties[i].id = i;
            properties[i].toolType = MotionEvent.TOOL_TYPE_FINGER;
            coords[i] = new MotionEvent.PointerCoords();
            coords[i].x = 32 + 15 * i;
            coords[i].y = 48;
        }
        if (action == MotionEvent.ACTION_POINTER_DOWN || action == MotionEvent.ACTION_POINTER_UP) {
            action |= (count - 1) << MotionEvent.ACTION_POINTER_INDEX_SHIFT;
        }
        MotionEvent event = MotionEvent.obtain(1000, time, action, count, properties, coords,
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_TOUCHSCREEN, 0);
        try {
            return (boolean) gesture.invoke(game, event);
        } finally {
            event.recycle();
        }
    }

    private static void verifyQuitDialog(Instrumentation test, Activity activity, boolean expectYes, int... keys)
            throws InterruptedException {
        AtomicReference<Dialog> window = new AtomicReference<>();
        AtomicInteger yes = new AtomicInteger();
        AtomicInteger no = new AtomicInteger();
        CountDownLatch answered = new CountDownLatch(1);
        test.setInTouchMode(true);
        test.runOnMainSync(() -> {
            Dialog dialog = GlassDialogs.confirmQuit(activity, () -> {
                yes.incrementAndGet();
                answered.countDown();
            }, () -> {
                no.incrementAndGet();
                answered.countDown();
            });
            window.set(dialog);
        });
        Dialog dialog = window.get();
        check(dialog != null, "quit dialog opens");
        try {
            waitForQuitWindow(test, dialog);
            for (int code : keys) {
                long now = SystemClock.uptimeMillis();
                test.sendKeySync(new KeyEvent(now, now, KeyEvent.ACTION_DOWN, code, 0, 0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_GAMEPAD));
                test.sendKeySync(new KeyEvent(now, SystemClock.uptimeMillis(), KeyEvent.ACTION_UP, code, 0, 0,
                        KeyCharacterMap.VIRTUAL_KEYBOARD, 0, 0, InputDevice.SOURCE_GAMEPAD));
            }
            check(answered.await(3, TimeUnit.SECONDS), "quit dialog responds to gamepad input");
            test.waitForIdleSync();
            check(yes.get() == (expectYes ? 1 : 0) && no.get() == (expectYes ? 0 : 1),
                    "gamepad quit dialog calls only the intended action");
            AtomicReference<Boolean> showing = new AtomicReference<>();
            test.runOnMainSync(() -> showing.set(dialog.isShowing()));
            check(!showing.get(), "quit dialog closes");
        } finally {
            test.runOnMainSync(dialog::dismiss);
        }
    }

    private static void waitForQuitWindow(Instrumentation test, Dialog dialog) {
        long deadline = SystemClock.uptimeMillis() + 3000;
        AtomicReference<Boolean> ready = new AtomicReference<>(false);
        do {
            test.waitForIdleSync();
            test.runOnMainSync(() -> {
                View decor = dialog.getWindow().getDecorView();
                View content = dialog.findViewById(android.R.id.content);
                ready.set(decor.hasWindowFocus() && content.isLaidOut() && content.getHeight() > 0);
            });
            if (ready.get()) return;
            SystemClock.sleep(16);
        } while (SystemClock.uptimeMillis() < deadline);
        throw new AssertionError("quit dialog window receives focus after layout");
    }

    private static void verifyQuickTaps(Instrumentation test, Activity activity) throws Exception {
        List<Integer> sequence = new ArrayList<>();
        CountDownLatch sent = new CountDownLatch(6);
        RecordingConnection host = new RecordingConnection(activity) {
            @Override public void sendControllerInput(short id, short mask, int buttons, byte lt, byte rt,
                                                       short lx, short ly, short rx, short ry) {
                sequence.add(buttons);
                sent.countDown();
            }
        };
        AtomicReference<ControllerHandler> pad = new AtomicReference<>();
        try {
            test.runOnMainSync(() -> {
                PreferenceConfiguration prefs = PreferenceConfiguration.readPreferences(activity);
                prefs.flipFaceButtons = false;
                ControllerHandler handler = new ControllerHandler(activity, host, null, prefs);
                pad.set(handler);
                for (int code : new int[]{KeyEvent.KEYCODE_BUTTON_A, KeyEvent.KEYCODE_BUTTON_B, KeyEvent.KEYCODE_BUTTON_B}) {
                    KeyEvent tap = key(KeyEvent.ACTION_DOWN, code, 0);
                    handler.handleButtonDown(tap);
                    handler.handleButtonUp(KeyEvent.changeAction(tap, KeyEvent.ACTION_UP));
                }
            });
            check(sent.await(3, TimeUnit.SECONDS), "queued short taps drained");
            test.runOnMainSync(() -> check(sequence.equals(java.util.Arrays.asList(
                    ControllerPacket.A_FLAG, 0, ControllerPacket.B_FLAG, 0, ControllerPacket.B_FLAG, 0)),
                    "successive taps do not overlap or release the next press"));
        } finally {
            test.runOnMainSync(() -> pad.get().destroy());
        }
    }

    private static void verifyControllerReports(Activity activity) throws ReflectiveOperationException {
        RecordingConnection host = new RecordingConnection(activity);
        PreferenceConfiguration preferences = PreferenceConfiguration.readPreferences(activity);
        preferences.deadzonePercentage = 10;
        preferences.onscreenController = false;
        ControllerHandler handler = new ControllerHandler(activity, host, null, preferences);
        try {
            Field field = ControllerHandler.class.getDeclaredField("defaultContext");
            field.setAccessible(true);
            ControllerHandler.InputDeviceContext androidPad = (ControllerHandler.InputDeviceContext) field.get(handler);
            KeyEvent tap = key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_A, 0);
            check(handler.handleButtonDown(tap) && handler.handleButtonUp(KeyEvent.changeAction(tap, KeyEvent.ACTION_UP)),
                    "synthetic controller tap handled");
            check(host.buttons != 0, "instant release is deferred without blocking the UI thread");
            handler.releaseInputForUi();
            check(host.buttons == 0 && androidPad.pendingButtons.isEmpty() && androidPad.releaseAfter.size() == 0,
                    "opening the overlay cancels the pending tap and releases its button");
            androidPad.triggersIdleNegative = true;
            androidPad.triggerDeadzone = 0.13f;
            axis(handler, 0, 0, false);
            check(host.trigger == 0, "initial Android 0 sample is idle");
            axis(handler, 0.8f, 0.5f, false);
            check(host.x != 0 && host.trigger > 0, "Android analog state reaches the host");
            androidPad.touchpadPointers.begin(3);
            androidPad.touchpadPointers.begin(5);
            handler.releaseInputForUi();
            check(host.x == 0 && host.trigger == 0, "opening UI clears Android inputs with signed triggers");
            check(host.padCancels == 1 && !androidPad.touchpadPointers.contains(3) &&
                    !androidPad.touchpadPointers.contains(5), "opening UI cancels all remote touchpad contacts");
            handler.releaseInputForUi();
            check(host.padCancels == 1, "cancellation occurs once per contact sequence");

            axis(handler, 0, -1, true);
            int reportsBeforeUi = host.reports;
            axis(handler, 0.8f, 0.7f, true);
            check(host.reports == reportsBeforeUi, "Android analog input stays local inside UI");
            axis(handler, 0.8f, 0.7f, false);
            check(host.x == 0 && host.trigger == 0, "held Android input stays local after UI closes");
            axis(handler, 0, 0.7f, false);
            axis(handler, -0.8f, 0.7f, false);
            check(host.x < 0 && host.trigger == 0, "Android stick rearms independently of trigger");
            axis(handler, 0, -1, false);
            axis(handler, 0, 0.7f, false);
            check(host.trigger > 0, "signed Android trigger rearms at its -1 idle");
            axis(handler, 0, -1, false);

            FakeUsbPad usb = new FakeUsbPad(handler);
            handler.deviceAdded(usb);
            handler.reportControllerState(usb.getControllerId(), ControllerPacket.LB_FLAG, 0.7f, 0, 0, 0, 0.7f, 0);
            check(host.x > 0 && host.trigger > 0 && host.buttons == ControllerPacket.LB_FLAG, "USB state reaches host");
            handler.releaseInputForUi();
            check(host.x == 0 && host.trigger == 0 && host.buttons == 0, "opening UI releases USB inputs");
            int usbReportsBeforeUi = host.reports;
            handler.reportControllerState(usb.getControllerId(), 0, 0, 0, 0, 0, 0, 0, true);
            handler.reportControllerState(usb.getControllerId(), 0, 0.9f, 0, 0, 0, 0.9f, 0, true);
            check(host.reports == usbReportsBeforeUi, "USB analog input stays local inside UI");
            handler.reportControllerState(usb.getControllerId(), 0, 0.9f, 0, 0, 0, 0.9f, 0);
            check(host.x == 0 && host.trigger == 0, "held USB axes stay suppressed after UI closes");
            handler.reportControllerState(usb.getControllerId(), 0, 0, 0, 0, 0, 0, 0);
            handler.reportControllerState(usb.getControllerId(), 0, 0.9f, 0, 0, 0, 0.9f, 0);
            check(host.x > 0 && host.trigger > 0, "USB neutral rearms its analog controls");
            preferences.flipFaceButtons = true;
            handler.reportControllerState(usb.getControllerId(), ControllerPacket.A_FLAG | ControllerPacket.Y_FLAG | ControllerPacket.LB_FLAG,
                    0, 0, 0, 0, 0, 0);
            check(host.buttons == (ControllerPacket.B_FLAG | ControllerPacket.X_FLAG | ControllerPacket.LB_FLAG),
                    "USB face buttons use the live swap once and preserve non-face buttons");
            preferences.flipFaceButtons = false;
            handler.reportControllerState(usb.getControllerId(), ControllerPacket.B_FLAG | ControllerPacket.X_FLAG,
                    0, 0, 0, 0, 0, 0);
            check(host.buttons == (ControllerPacket.B_FLAG | ControllerPacket.X_FLAG), "USB face button swap can be disabled");
            handler.reportControllerState(usb.getControllerId(), 0, 0, 0, 0, 0, 0, 0);
            verifyGameBoundary(activity, preferences, handler, host, usb.getControllerId());
        } finally {
            handler.destroy();
        }
    }

    private static void verifyGameBoundary(Activity activity, PreferenceConfiguration preferences,
                                           ControllerHandler handler, RecordingConnection host, int usbId)
            throws ReflectiveOperationException {
        Game game = new Game();
        StreamView view = new StreamView(activity);
        view.layout(0, 0, 100, 100);
        setGameField(game, "streamView", view);
        setGameField(game, "controllerHandler", handler);
        // Panel entry snapshots keyboard capture through the real overlay host.
        setGameField(game, "overlay", StreamOverlayHost.attach((ComponentActivity) activity,
                new android.widget.FrameLayout(activity), new StreamOverlayHost.Callbacks() {
                    @Override public void requestReconnect() {}
                    @Override public void disconnect() {}
                    @Override public void quit() {}
                    @Override public void setPanelOpen(boolean open) {}
                    @Override public void applyLiveSetting(String key) {}
                    @Override public void applySuperScreen(SuperScreenConfig config) {}
                    @Override public void openVirtualControllerEditor() {}
                }));
        setGameField(game, "conn", host);
        setGameField(game, "prefConfig", preferences);
        setGameField(game, "connected", true);

        Method sendPen = gameMethod("trySendPenEvent", View.class, MotionEvent.class);
        Method sendTouch = gameMethod("trySendTouchEvent", View.class, MotionEvent.class);
        Method panel = gameMethod("setPanelOpen", boolean.class);
        Method usb = gameMethod("handleUsbState", int.class, int.class, float.class, float.class,
                float.class, float.class, float.class, float.class);

        pointer(sendPen, game, view, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_STYLUS, InputDevice.SOURCE_STYLUS);
        pointer(sendTouch, game, view, MotionEvent.ACTION_DOWN, MotionEvent.TOOL_TYPE_FINGER, InputDevice.SOURCE_TOUCHSCREEN);
        usb.invoke(game, usbId, ControllerPacket.LB_FLAG, 0f, 0f, 0f, 0f, 0f, 0f);
        check(host.penDowns == 1 && host.touchDowns == 1 && host.buttons == ControllerPacket.LB_FLAG,
                "native contacts and USB button reach the host before opening the UI");
        panel.invoke(game, true);
        check(host.penCancels == 1 && host.touchCancels == 1 && host.buttons == 0,
                "Game releases USB buttons and sends native pen and touch CANCEL_ALL on panel entry");
        usb.invoke(game, usbId, ControllerPacket.LB_FLAG, 0.8f, 0f, 0f, 0f, 0.8f, 0f);
        panel.invoke(game, false);
        usb.invoke(game, usbId, ControllerPacket.LB_FLAG, 0.8f, 0f, 0f, 0f, 0.8f, 0f);
        check(host.buttons == 0 && host.x == 0 && host.trigger == 0, "Game blocks USB controls held when UI closes");
        pointer(sendPen, game, view, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_STYLUS, InputDevice.SOURCE_STYLUS);
        pointer(sendTouch, game, view, MotionEvent.ACTION_MOVE, MotionEvent.TOOL_TYPE_FINGER, InputDevice.SOURCE_TOUCHSCREEN);
        check(host.penAndTouchMoves == 0, "old pen and touch contacts cannot resume after UI closes");
        usb.invoke(game, usbId, 0, 0f, 0f, 0f, 0f, 0f, 0f);
        usb.invoke(game, usbId, ControllerPacket.LB_FLAG, 0f, 0f, 0f, 0f, 0f, 0f);
        check(host.buttons == ControllerPacket.LB_FLAG, "USB button release and fresh press rearm forwarding");
    }

    private static void setGameField(Game game, String name, Object value) throws ReflectiveOperationException {
        Field field = Game.class.getDeclaredField(name);
        field.setAccessible(true);
        field.set(game, value);
    }

    private static Method gameMethod(String name, Class<?>... types) throws ReflectiveOperationException {
        Method method = Game.class.getDeclaredMethod(name, types);
        method.setAccessible(true);
        return method;
    }

    private static void pointer(Method method, Game game, View view, int action, int tool, int source)
            throws ReflectiveOperationException {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties properties = new MotionEvent.PointerProperties();
        properties.id = 0;
        properties.toolType = tool;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = 50;
        coords.y = 50;
        MotionEvent event = MotionEvent.obtain(now, now, action, 1,
                new MotionEvent.PointerProperties[]{properties}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1, 1, 0, 0, source, 0);
        try {
            method.invoke(game, view, event);
        } finally {
            event.recycle();
        }
    }

    private static void verifyEditorReleases(ComponentActivity activity) {
        StreamInputKeyState keys = new StreamInputKeyState();
        int mask = ControllerPacket.LB_FLAG | ControllerPacket.RB_FLAG | ControllerPacket.BACK_FLAG;
        KeyEvent wDown = key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W, 0);
        KeyEvent lbDown = key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_L1, 0);
        KeyEvent rbDown = key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_R1, 0);
        KeyEvent backDown = key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_SELECT, 0);
        keys.suppress(List.of(StreamInputKeyState.identity(wDown), StreamInputKeyState.identity(lbDown)));
        keys.updateChord(lbDown, ControllerPacket.LB_FLAG, mask);

        Dialog dialog = VirtualControllerEditor.show(activity, event -> {
            keys.observeUiKey(event);
            if (event.getKeyCode() == KeyEvent.KEYCODE_BUTTON_L1) {
                keys.updateChord(event, ControllerPacket.LB_FLAG, mask);
            }
        }, event -> {}, () -> {}, () -> {});
        try {
            dialog.dispatchKeyEvent(KeyEvent.changeAction(wDown, KeyEvent.ACTION_UP));
            dialog.dispatchKeyEvent(KeyEvent.changeAction(lbDown, KeyEvent.ACTION_UP));
            check(!keys.consumePreviouslyHeldKey(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_W, 1)),
                    "focused editor reports the physical W release to the suppression state");
            check(!keys.consumePreviouslyHeldKey(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_BUTTON_L1, 1)),
                    "focused editor reports the physical LB release to the suppression state");
            keys.updateChord(rbDown, ControllerPacket.RB_FLAG, mask);
            check(!keys.updateChord(backDown, ControllerPacket.BACK_FLAG, mask),
                    "LB released inside the editor cannot complete a stale chord");
            check(keys.updateChord(lbDown, ControllerPacket.LB_FLAG, mask), "a fresh LB completes the chord");

            KeyEvent upDown = key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP, 0);
            dialog.dispatchKeyEvent(upDown);
            check(keys.consumePreviouslyHeldKey(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DPAD_UP, 1)),
                    "key begun in the editor stays suppressed through its repeat");
            check(keys.consumePreviouslyHeldKey(KeyEvent.changeAction(upDown, KeyEvent.ACTION_UP)),
                    "the release of a UI-owned key stays local");
            check(StreamInputKeyState.isSystemVolumeKey(key(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_VOLUME_UP, 0)),
                    "volume uses platform key routing");
        } finally {
            dialog.dismiss();
        }
    }

    private static KeyEvent key(int action, int code, int repeat) {
        long now = SystemClock.uptimeMillis();
        return new KeyEvent(now, now, action, code, repeat, 0, 0, 0);
    }

    private static void axis(ControllerHandler handler, float x, float trigger, boolean uiOwns) {
        long now = SystemClock.uptimeMillis();
        MotionEvent.PointerProperties properties = new MotionEvent.PointerProperties();
        properties.id = 0;
        MotionEvent.PointerCoords coords = new MotionEvent.PointerCoords();
        coords.x = x;
        coords.setAxisValue(MotionEvent.AXIS_BRAKE, trigger);
        coords.setAxisValue(MotionEvent.AXIS_GAS, -1);
        MotionEvent event = MotionEvent.obtain(now, now, MotionEvent.ACTION_MOVE, 1,
                new MotionEvent.PointerProperties[]{properties}, new MotionEvent.PointerCoords[]{coords},
                0, 0, 1, 1, 0, 0, InputDevice.SOURCE_JOYSTICK, 0);
        try {
            handler.handleMotionEvent(event, uiOwns);
        } finally {
            event.recycle();
        }
    }

    private static void check(boolean condition, String detail) {
        if (!condition) throw new AssertionError(detail);
    }

    private static class RecordingConnection extends NvConnection {
        int reports;
        int buttons;
        int trigger;
        int x;
        int padCancels;
        int penDowns;
        int touchDowns;
        int penCancels;
        int touchCancels;
        int penAndTouchMoves;

        RecordingConnection(Activity activity) {
            super(activity, null, 0, "", null, null, null);
        }

        @Override
        public int sendControllerArrivalEvent(byte controllerNumber, short activeMask, byte type, int flags, short caps) {
            return 0;
        }

        @Override
        public void sendControllerInput(short controllerNumber, short activeMask, int buttons,
                                        byte leftTrigger, byte rightTrigger, short lx, short ly, short rx, short ry) {
            reports++;
            this.buttons = buttons;
            trigger = Byte.toUnsignedInt(leftTrigger);
            x = lx;
        }

        @Override
        public int sendControllerTouchEvent(byte controllerNumber, byte type, int pointer, float x, float y, float pressure) {
            check(type == MoonBridge.LI_TOUCH_EVENT_CANCEL_ALL, "touchpad uses protocol CANCEL_ALL");
            padCancels++;
            return 0;
        }

        @Override
        public int sendPenEvent(byte type, byte tool, byte buttons, float x, float y, float pressure,
                                float major, float minor, short rotation, byte tilt) {
            if (type == MoonBridge.LI_TOUCH_EVENT_DOWN) penDowns++;
            if (type == MoonBridge.LI_TOUCH_EVENT_CANCEL_ALL) penCancels++;
            if (type == MoonBridge.LI_TOUCH_EVENT_MOVE) penAndTouchMoves++;
            return 0;
        }

        @Override
        public int sendTouchEvent(byte type, int pointer, float x, float y, float pressure,
                                  float major, float minor, short rotation) {
            if (type == MoonBridge.LI_TOUCH_EVENT_DOWN) touchDowns++;
            if (type == MoonBridge.LI_TOUCH_EVENT_CANCEL_ALL) touchCancels++;
            if (type == MoonBridge.LI_TOUCH_EVENT_MOVE) penAndTouchMoves++;
            return 0;
        }

        @Override public void sendMouseButtonUp(byte button) {}
    }

    private static final class FakeUsbPad extends AbstractController {
        FakeUsbPad(ControllerHandler listener) {
            super(27, listener, 0, 0);
        }

        @Override public boolean start() { return true; }
        @Override public void stop() {}
        @Override public void rumble(short low, short high) {}
        @Override public void rumbleTriggers(short left, short right) {}
    }
}
