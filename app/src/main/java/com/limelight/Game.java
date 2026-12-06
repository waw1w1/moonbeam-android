package com.limelight;


import com.limelight.binding.PlatformBinding;
import com.limelight.binding.audio.AndroidAudioRenderer;
import com.limelight.binding.input.ControllerHandler;
import com.limelight.binding.input.NativeInputContacts;
import com.limelight.binding.input.StreamInputKeyState;
import com.limelight.binding.input.KeyboardTranslator;
import com.limelight.binding.input.capture.InputCaptureManager;
import com.limelight.binding.input.capture.InputCaptureProvider;
import com.limelight.binding.input.touch.AbsoluteTouchContext;
import com.limelight.binding.input.touch.RelativeTouchContext;
import com.limelight.binding.input.driver.UsbDriverService;
import com.limelight.binding.input.driver.UsbDriverListener;
import com.limelight.binding.input.driver.AbstractController;
import com.limelight.binding.input.evdev.EvdevListener;
import com.limelight.binding.input.touch.TouchContext;
import com.limelight.binding.input.virtual_controller.VirtualController;
import com.limelight.binding.video.CrashListener;
import com.limelight.binding.video.MediaCodecDecoderRenderer;
import com.limelight.binding.video.MediaCodecHelper;
import com.limelight.nvstream.NvConnection;
import com.limelight.nvstream.NvConnectionListener;
import com.limelight.nvstream.StreamConfiguration;
import com.limelight.nvstream.StreamStartPolicy;
import com.limelight.nvstream.http.ComputerDetails;
import com.limelight.nvstream.http.NvApp;
import com.limelight.nvstream.http.NvHTTP;
import com.limelight.nvstream.input.ControllerPacket;
import com.limelight.nvstream.input.KeyboardPacket;
import com.limelight.nvstream.input.MouseButtonPacket;
import com.limelight.nvstream.jni.MoonBridge;
import com.limelight.preferences.SuperScreenSettings;
import com.limelight.nvstream.SuperScreenConfig;
import com.limelight.preferences.GlPreferences;
import com.limelight.preferences.PreferenceConfiguration;
import com.limelight.ui.GameGestures;
import com.limelight.ui.StreamView;
import com.limelight.ui.stream.StreamOverlayHost;
import com.limelight.ui.stream.KeyboardCaptureMode;
import com.limelight.ui.stream.StreamCutoutPolicy;
import com.limelight.ui.stream.StreamTelemetry;
import com.limelight.ui.stream.StreamTelemetryListener;
import com.limelight.ui.stream.VirtualControllerEditor;
import com.limelight.utils.ServerHelper;
import com.limelight.utils.ShortcutHelper;
import com.limelight.utils.UiHelper;

import android.annotation.SuppressLint;
import android.annotation.TargetApi;
import android.app.Dialog;
import android.app.PictureInPictureParams;
import android.app.Service;
import android.content.ComponentName;
import android.content.Context;
import android.content.Intent;
import android.content.ServiceConnection;
import android.content.SharedPreferences;
import android.content.pm.ActivityInfo;
import android.content.pm.PackageManager;
import android.content.res.Configuration;
import android.graphics.Point;
import android.graphics.Rect;
import android.hardware.input.InputManager;
import android.media.AudioManager;
import android.net.ConnectivityManager;
import android.net.wifi.WifiManager;
import android.os.Build;
import android.os.Bundle;
import android.os.Handler;
import android.os.IBinder;
import android.os.Looper;
import android.preference.PreferenceManager;
import android.util.Rational;
import android.view.Display;
import android.view.InputDevice;
import android.view.KeyCharacterMap;
import android.view.KeyEvent;
import android.view.MotionEvent;
import android.view.Surface;
import android.view.SurfaceHolder;
import android.view.View;
import android.view.View.OnGenericMotionListener;
import android.view.View.OnSystemUiVisibilityChangeListener;
import android.view.View.OnTouchListener;
import android.view.Window;
import android.view.WindowManager;
import android.widget.FrameLayout;
import android.view.inputmethod.InputMethodManager;
import android.widget.Toast;

import androidx.activity.ComponentActivity;
import androidx.core.view.ViewCompat;
import androidx.core.view.WindowInsetsCompat;
import androidx.core.view.WindowInsetsControllerCompat;

import java.io.ByteArrayInputStream;
import java.lang.reflect.InvocationTargetException;
import java.lang.reflect.Method;
import java.security.cert.CertificateException;
import java.security.cert.CertificateFactory;
import java.security.cert.X509Certificate;
import java.io.IOException;
import java.util.HashMap;
import java.util.HashSet;
import java.util.Locale;


public class Game extends ComponentActivity implements SurfaceHolder.Callback,
        OnGenericMotionListener, OnTouchListener, EvdevListener,
        OnSystemUiVisibilityChangeListener, GameGestures, StreamView.InputCallbacks,
        UsbDriverService.UsbDriverStateListener, View.OnKeyListener {
    private int lastButtonState = 0;

    // Only 2 touches are supported
    private final TouchContext[] touchContextMap = new TouchContext[2];
    private boolean keyboardGestureActive;
    private long threeFingerDownTime = -1;
    private int touchPointerPeak;

    private static final int REFERENCE_HORIZ_RES = 1280;
    private static final int REFERENCE_VERT_RES = 720;

    private static final int STYLUS_DOWN_DEAD_ZONE_DELAY = 100;
    private static final int STYLUS_DOWN_DEAD_ZONE_RADIUS = 20;

    private static final int STYLUS_UP_DEAD_ZONE_DELAY = 150;
    private static final int STYLUS_UP_DEAD_ZONE_RADIUS = 50;

    private static final int THREE_FINGER_TAP_THRESHOLD = 300;

    private volatile ControllerHandler controllerHandler;
    private KeyboardTranslator keyboardTranslator;
    private VirtualController virtualController;

    private PreferenceConfiguration prefConfig;
    private SharedPreferences tombstonePrefs;

    private volatile NvConnection conn;
    private StreamOverlayHost overlay;
    private volatile StreamAttempt attempt;
    private boolean reconnectPending;
    private StreamStartRequest streamStartRequest;
    private boolean everConnected;
    private boolean leaving;
    private boolean applyingSuperScreen;
    private boolean reconnectAfterSuperScreen;
    private volatile boolean showingStreamError;
    private int streamErrorRevision;
    private volatile boolean connected;
    private String superScreenUuid;
    private SuperScreenConfig launchSuperScreen;
    private int globalStreamFps;
    private boolean autoEnterPip = false;
    private boolean surfaceReady;
    private int suppressPipRefCount = 0;
    private String pcName;
    private String appName;
    private NvApp app;
    private float desiredRefreshRate;
    private int windowModeBeforeHighRefresh = -1;

    private InputCaptureProvider inputCaptureProvider;
    private int modifierFlags = 0;
    private volatile boolean grabbedInput;
    private volatile boolean panelOpen;
    private volatile boolean controllerEditorOpen;
    private Dialog controllerEditor;
    private boolean wantsInputCapture;
    private final Handler mainHandler = new Handler(Looper.getMainLooper());
    private final CapturedTouchpad touchpad = new CapturedTouchpad();
    private final HashMap<Long, KeyEvent> heldGamepadKeys = new HashMap<>();
    private final HashMap<Long, KeyEvent> heldKeyboardKeys = new HashMap<>();
    private final StreamInputKeyState streamKeys = new StreamInputKeyState();
    private final HashMap<Integer, Integer> usbLastButtons = new HashMap<>();
    private final HashMap<Integer, Integer> usbNavigation = new HashMap<>();
    private final HashMap<Integer, Integer> usbButtonsHeldByUi = new HashMap<>();
    private final HashMap<Integer, Integer> usbChordConsumed = new HashMap<>();
    private boolean dispatchingUsbNavigation;
    private final HashMap<Short, Short> heldEvdevKeys = new HashMap<>();
    private String overlayKeyboardBinding;
    private String overlayGamepadBinding;
    private final NativeInputContacts remotePen = new NativeInputContacts();
    private boolean remotePenContact;
    private boolean remotePenUnsupported;
    private final NativeInputContacts remoteTouch = new NativeInputContacts();
    private boolean cursorVisible = false;
    private boolean waitingForAllModifiersUp = false;
    private int specialKeyCode = KeyEvent.KEYCODE_UNKNOWN;
    private StreamView streamView;
    private long lastAbsTouchUpTime = 0;
    private long lastAbsTouchDownTime = 0;
    private float lastAbsTouchUpX, lastAbsTouchUpY;
    private float lastAbsTouchDownX, lastAbsTouchDownY;

    private boolean isHidingOverlays;
    private FrameLayout controllerLayer;
    private StreamCutoutPolicy streamCutoutPolicy;
    private volatile UsbDriverService.UsbDriverBinder usbBinder;

    private MediaCodecDecoderRenderer decoderRenderer;
    private MediaCodecDecoderRenderer lastDecoder;
    private boolean reportedCrash;

    private WifiManager.WifiLock highPerfWifiLock;
    private WifiManager.WifiLock lowLatencyWifiLock;

    private boolean usbServiceBound;
    private final UsbDriverListener usbListener = new UsbDriverListener() {
        @Override
        public void reportControllerState(int controllerId, int buttons, float leftX, float leftY,
                                          float rightX, float rightY, float leftTrigger, float rightTrigger) {
            // The raw USB reader runs off the UI thread. Serialize reports with input ownership changes.
            runOnUiThread(() -> handleUsbState(controllerId, buttons, leftX, leftY, rightX, rightY,
                    leftTrigger, rightTrigger));
        }

        @Override
        public void deviceRemoved(AbstractController device) {
            runOnUiThread(() -> {
                int id = device.getControllerId();
                usbLastButtons.remove(id);
                usbNavigation.remove(id);
                usbButtonsHeldByUi.remove(id);
                usbChordConsumed.remove(id);
                if (controllerHandler != null) controllerHandler.deviceRemoved(device);
            });
        }

        @Override
        public void deviceAdded(AbstractController device) {
            runOnUiThread(() -> {
                if (controllerHandler != null) controllerHandler.deviceAdded(device);
            });
        }
    };
    private ServiceConnection usbDriverServiceConnection = new ServiceConnection() {
        @Override
        public void onServiceConnected(ComponentName componentName, IBinder iBinder) {
            UsbDriverService.UsbDriverBinder binder = (UsbDriverService.UsbDriverBinder) iBinder;
            usbBinder = binder;
            binder.setListener(usbListener);
            binder.setStateListener(Game.this);
            binder.start();
        }

        @Override
        public void onServiceDisconnected(ComponentName componentName) {
            usbBinder = null;
        }
    };

    public static final String EXTRA_HOST = "Host";
    public static final String EXTRA_PORT = "Port";
    public static final String EXTRA_HTTPS_PORT = "HttpsPort";
    public static final String EXTRA_APP_NAME = "AppName";
    public static final String EXTRA_APP_ID = "AppId";
    public static final String EXTRA_UNIQUEID = "UniqueId";
    public static final String EXTRA_PC_UUID = "UUID";
    public static final String EXTRA_PC_NAME = "PcName";
    public static final String EXTRA_APP_HDR = "HDR";
    public static final String EXTRA_SERVER_CERT = "ServerCert";
    public static final String EXTRA_RESUME_ONLY = "ResumeOnly";
    public static final String EXTRA_CONFIRMED_RUNNING_APP_ID = "ConfirmedRunningAppId";

    @Override
    protected void onCreate(Bundle savedInstanceState) {
        super.onCreate(savedInstanceState);
        streamStartRequest = new StreamStartRequest(getIntent(), savedInstanceState != null);

        UiHelper.setLocale(this);

        // We don't want a title bar
        requestWindowFeature(Window.FEATURE_NO_TITLE);

        // Full-screen
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);

        // If we're going to use immersive mode, we want to have
        // the entire screen
        getWindow().getDecorView().setSystemUiVisibility(
                View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                        View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                        View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN);

        getWindow().addFlags(WindowManager.LayoutParams.FLAG_LAYOUT_IN_SCREEN);

        // Listen for UI visibility events
        getWindow().getDecorView().setOnSystemUiVisibilityChangeListener(this);

        // Change volume button behavior
        setVolumeControlStream(AudioManager.STREAM_MUSIC);

        // Inflate the content
        setContentView(R.layout.activity_game);

        superScreenUuid = getIntent().getStringExtra(EXTRA_PC_UUID);
        tombstonePrefs = getSharedPreferences("DecoderTombstone", 0);
        prefConfig = PreferenceConfiguration.readPreferences(this);
        SharedPreferences preferences = PreferenceManager.getDefaultSharedPreferences(this);
        overlayKeyboardBinding = preferences.getString("stream_key_open", "m");
        overlayGamepadBinding = preferences.getString("stream_pad_open", "lb_rb_back");

        // Enter landscape unless we're on a square screen
        setPreferredOrientationForCurrentDisplay();

        // Listen for non-touch events on the game surface
        streamView = findViewById(R.id.surfaceView);
        streamView.setOnGenericMotionListener(this);
        streamView.setOnKeyListener(this);
        streamView.setInputCallbacks(this);

        // Listen for touch events on the background touch view to enable trackpad mode
        // to work on areas outside of the StreamView itself. We use a separate View
        // for this rather than just handling it at the Activity level, because that
        // allows proper touch splitting, which the OSC relies upon.
        View backgroundTouchView = findViewById(R.id.backgroundTouchView);
        backgroundTouchView.setOnTouchListener(this);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            // Request unbuffered input event dispatching for all input classes we handle here.
            // Without this, input events are buffered to be delivered in lock-step with VBlank,
            // artificially increasing input latency while streaming.
            streamView.requestUnbufferedDispatch(
                    InputDevice.SOURCE_CLASS_BUTTON | // Keyboards
                    InputDevice.SOURCE_CLASS_JOYSTICK | // Gamepads
                    InputDevice.SOURCE_CLASS_POINTER | // Touchscreens and mice (w/o pointer capture)
                    InputDevice.SOURCE_CLASS_POSITION | // Touchpads
                    InputDevice.SOURCE_CLASS_TRACKBALL // Mice (pointer capture)
            );
            backgroundTouchView.requestUnbufferedDispatch(
                    InputDevice.SOURCE_CLASS_BUTTON | // Keyboards
                    InputDevice.SOURCE_CLASS_JOYSTICK | // Gamepads
                    InputDevice.SOURCE_CLASS_POINTER | // Touchscreens and mice (w/o pointer capture)
                    InputDevice.SOURCE_CLASS_POSITION | // Touchpads
                    InputDevice.SOURCE_CLASS_TRACKBALL // Mice (pointer capture)
            );
        }

        FrameLayout gameLayer = (FrameLayout) streamView.getParent();
        streamCutoutPolicy = new StreamCutoutPolicy(this, gameLayer);
        controllerLayer = new FrameLayout(this);
        controllerLayer.setMotionEventSplittingEnabled(true);
        gameLayer.addView(controllerLayer, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
        overlay = StreamOverlayHost.attach(this, gameLayer, new StreamOverlayHost.Callbacks() {
            @Override public void requestReconnect() { Game.this.requestReconnect(); }
            @Override public void disconnect() { leaveStream(); }
            @Override public void quit() { quitRemoteApp(); }
            @Override public void setPanelOpen(boolean open) { Game.this.setPanelOpen(open); }
            @Override public void applyLiveSetting(String key) { Game.this.applyLiveSetting(key); }
            @Override public void applySuperScreen(SuperScreenConfig config) { Game.this.applySuperScreen(config); }
            @Override public void openVirtualControllerEditor() { Game.this.openVirtualControllerEditor(); }
        }, this::showStreamKeyboard);

        inputCaptureProvider = InputCaptureManager.getInputCaptureProvider(this, this);
        keyboardTranslator = new KeyboardTranslator();
        ((InputManager) getSystemService(INPUT_SERVICE)).registerInputDeviceListener(keyboardTranslator, null);

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O) {
            streamView.setOnCapturedPointerListener(new View.OnCapturedPointerListener() {
                @Override
                public boolean onCapturedPointer(View view, MotionEvent motionEvent) {
                    return handleMotionEvent(view, motionEvent);
                }
            });
        }

        // Warn the user if they're on a metered connection
        ConnectivityManager connMgr = (ConnectivityManager) getSystemService(Context.CONNECTIVITY_SERVICE);
        if (connMgr.isActiveNetworkMetered()) {
            displayTransientMessage(getResources().getString(R.string.conn_metered));
        }

        // Make sure Wi-Fi is fully powered up
        WifiManager wifiMgr = (WifiManager) getApplicationContext().getSystemService(Context.WIFI_SERVICE);
        try {
            highPerfWifiLock = wifiMgr.createWifiLock(WifiManager.WIFI_MODE_FULL_HIGH_PERF, "Moonlight High Perf Lock");
            highPerfWifiLock.setReferenceCounted(false);
            highPerfWifiLock.acquire();

            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.Q) {
                lowLatencyWifiLock = wifiMgr.createWifiLock(WifiManager.WIFI_MODE_FULL_LOW_LATENCY, "Moonlight Low Latency Lock");
                lowLatencyWifiLock.setReferenceCounted(false);
                lowLatencyWifiLock.acquire();
            }
        } catch (SecurityException e) {
            // Some Samsung Galaxy S10+/S10e devices throw a SecurityException from
            // WifiLock.acquire() even though we have android.permission.WAKE_LOCK in our manifest.
            e.printStackTrace();
        }

        if (!prepareSession(false)) return;

        if (prefConfig.usbDriver) {
            usbServiceBound = bindService(new Intent(this, UsbDriverService.class),
                    usbDriverServiceConnection, Service.BIND_AUTO_CREATE);
        }
        streamView.getHolder().addCallback(this);
    }

    private boolean prepareSession(boolean reconnect) {
        prefConfig = PreferenceConfiguration.readPreferences(this);
        updateStreamCutout();
        launchSuperScreen = SuperScreenSettings.load(this, superScreenUuid);
        globalStreamFps = prefConfig.fps;
        prefConfig.fps = launchSuperScreen.streamFps(globalStreamFps);

        appName = Game.this.getIntent().getStringExtra(EXTRA_APP_NAME);
        pcName = Game.this.getIntent().getStringExtra(EXTRA_PC_NAME);

        String host = Game.this.getIntent().getStringExtra(EXTRA_HOST);
        int port = Game.this.getIntent().getIntExtra(EXTRA_PORT, NvHTTP.DEFAULT_HTTP_PORT);
        int httpsPort = Game.this.getIntent().getIntExtra(EXTRA_HTTPS_PORT, 0); // 0 is treated as unknown
        int appId = Game.this.getIntent().getIntExtra(EXTRA_APP_ID, StreamConfiguration.INVALID_APP_ID);
        String uniqueId = Game.this.getIntent().getStringExtra(EXTRA_UNIQUEID);
        boolean appSupportsHdr = Game.this.getIntent().getBooleanExtra(EXTRA_APP_HDR, false);
        byte[] derCertData = Game.this.getIntent().getByteArrayExtra(EXTRA_SERVER_CERT);

        app = new NvApp(appName != null ? appName : "app", appId, appSupportsHdr);

        X509Certificate serverCert = null;
        try {
            if (derCertData != null) {
                serverCert = (X509Certificate) CertificateFactory.getInstance("X.509")
                        .generateCertificate(new ByteArrayInputStream(derCertData));
            }
        } catch (CertificateException e) {
            e.printStackTrace();
        }

        if (appId == StreamConfiguration.INVALID_APP_ID) {
            finish();
            return false;
        }

        // Initialize the MediaCodec helper before creating the decoder
        GlPreferences glPrefs = GlPreferences.readPreferences(this);
        MediaCodecHelper.initialize(this, glPrefs.glRenderer);

        // Check if the user has enabled HDR
        boolean willStreamHdr = false;
        if (prefConfig.enableHdr) {
            // Start our HDR checklist
            if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N) {
                Display display = getWindowManager().getDefaultDisplay();
                Display.HdrCapabilities hdrCaps = display.getHdrCapabilities();

                // We must now ensure our display is compatible with HDR10
                if (hdrCaps != null) {
                    // getHdrCapabilities() returns null on Lenovo Lenovo Mirage Solo (vega), Android 8.0
                    for (int hdrType : hdrCaps.getSupportedHdrTypes()) {
                        if (hdrType == Display.HdrCapabilities.HDR_TYPE_HDR10) {
                            willStreamHdr = true;
                            break;
                        }
                    }
                }

                if (!willStreamHdr) {
                    // Nope, no HDR for us :(
                    Toast.makeText(this, "Display does not support HDR10", Toast.LENGTH_LONG).show();
                }
            }
            else {
                Toast.makeText(this, "HDR requires Android 7.0 or later", Toast.LENGTH_LONG).show();
            }
        }

        StreamAttempt next = new StreamAttempt(reconnect);
        attempt = next;
        setPreferredOrientationForCurrentDisplay();
        int requested = getRequestedOrientation();
        int expected = requested == ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT ? Configuration.ORIENTATION_PORTRAIT :
                requested == ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE ? Configuration.ORIENTATION_LANDSCAPE :
                        Configuration.ORIENTATION_UNDEFINED;
        if (expected != Configuration.ORIENTATION_UNDEFINED && expected != getResources().getConfiguration().orientation) {
            next.waitingForOrientation = expected;
            // Windowed or large-screen modes can treat the orientation request as a hint.
            mainHandler.postDelayed(() -> {
                if (attempt == next && next.waitingForOrientation != Configuration.ORIENTATION_UNDEFINED) {
                    next.waitingForOrientation = Configuration.ORIENTATION_UNDEFINED;
                    startSessionIfReady();
                }
            }, 800);
        }
        ConnectivityManager connMgr = (ConnectivityManager) getSystemService(CONNECTIVITY_SERVICE);
        next.decoder = decoderRenderer = new MediaCodecDecoderRenderer(
                this,
                prefConfig,
                new CrashListener() {
                    @Override
                    public void notifyCrash(Exception e) {
                        // The MediaCodec instance is going down due to a crash
                        // let's tell the user something when they open the app again

                        // We must use commit because the app will crash when we return from this function
                        tombstonePrefs.edit().putInt("CrashCount", tombstonePrefs.getInt("CrashCount", 0) + 1).commit();
                        reportedCrash = true;
                    }
                },
                tombstonePrefs.getInt("CrashCount", 0),
                connMgr.isActiveNetworkMetered(),
                willStreamHdr,
                glPrefs.glRenderer,
                next);

        if (!decoderRenderer.isAvcSupported()) {
            showStreamError(next, getString(R.string.conn_error_title),
                    getString(R.string.video_decoder_init_failed), 0);
            return false;
        }

        // Don't stream HDR if the decoder can't support it
        if (willStreamHdr && !decoderRenderer.isHevcMain10Hdr10Supported() && !decoderRenderer.isAv1Main10Supported()) {
            willStreamHdr = false;
            Toast.makeText(this, "Decoder does not support HDR10 profile", Toast.LENGTH_LONG).show();
        }

        // Display a message to the user if HEVC was forced on but we still didn't find a decoder
        if (prefConfig.videoFormat == PreferenceConfiguration.FormatOption.FORCE_HEVC && !decoderRenderer.isHevcSupported()) {
            Toast.makeText(this, "No HEVC decoder found", Toast.LENGTH_LONG).show();
        }

        // Display a message to the user if AV1 was forced on but we still didn't find a decoder
        if (prefConfig.videoFormat == PreferenceConfiguration.FormatOption.FORCE_AV1 && !decoderRenderer.isAv1Supported()) {
            Toast.makeText(this, "No AV1 decoder found", Toast.LENGTH_LONG).show();
        }

        // H.264 is always supported
        int supportedVideoFormats = MoonBridge.VIDEO_FORMAT_H264;
        if (decoderRenderer.isHevcSupported()) {
            supportedVideoFormats |= MoonBridge.VIDEO_FORMAT_H265;
            if (willStreamHdr && decoderRenderer.isHevcMain10Hdr10Supported()) {
                supportedVideoFormats |= MoonBridge.VIDEO_FORMAT_H265_MAIN10;
            }
        }
        if (decoderRenderer.isAv1Supported()) {
            supportedVideoFormats |= MoonBridge.VIDEO_FORMAT_AV1_MAIN8;
            if (willStreamHdr && decoderRenderer.isAv1Main10Supported()) {
                supportedVideoFormats |= MoonBridge.VIDEO_FORMAT_AV1_MAIN10;
            }
        }

        int gamepadMask = ControllerHandler.getAttachedControllerMask(this);
        if (!prefConfig.multiController) {
            // Always set gamepad 1 present for when multi-controller is
            // disabled for games that don't properly support detection
            // of gamepads removed and replugged at runtime.
            gamepadMask = 1;
        }
        if (prefConfig.onscreenController) {
            // If we're using OSC, always set at least gamepad 1.
            gamepadMask |= 1;
        }

        // Set to the optimal mode for streaming
        float displayRefreshRate = prepareDisplayForRendering();
        LimeLog.info("Display refresh rate: "+displayRefreshRate);

        // If the user requested frame pacing using a capped FPS, we will need to change our
        // desired FPS setting here in accordance with the active display refresh rate.
        int roundedRefreshRate = Math.round(displayRefreshRate);
        int chosenFrameRate = prefConfig.fps;
        if (prefConfig.framePacing == PreferenceConfiguration.FRAME_PACING_CAP_FPS) {
            if (prefConfig.fps >= roundedRefreshRate) {
                if (prefConfig.fps > roundedRefreshRate + 3) {
                    // Use frame drops when rendering above the screen frame rate
                    prefConfig.framePacing = PreferenceConfiguration.FRAME_PACING_BALANCED;
                    LimeLog.info("Using drop mode for FPS > Hz");
                } else if (roundedRefreshRate <= 49) {
                    // Let's avoid clearly bogus refresh rates and fall back to legacy rendering
                    prefConfig.framePacing = PreferenceConfiguration.FRAME_PACING_BALANCED;
                    LimeLog.info("Bogus refresh rate: " + roundedRefreshRate);
                }
                else {
                    chosenFrameRate = roundedRefreshRate - 1;
                    LimeLog.info("Adjusting FPS target for screen to " + chosenFrameRate);
                }
            }
        }

        StreamConfiguration config = new StreamConfiguration.Builder()
                .setResolution(prefConfig.width, prefConfig.height)
                .setLaunchRefreshRate(prefConfig.fps)
                .setRefreshRate(chosenFrameRate)
                .setApp(app)
                .setBitrate(prefConfig.bitrate)
                .setEnableSops(prefConfig.enableSops)
                .enableLocalAudioPlayback(prefConfig.playHostAudio)
                .setMuteHostAudioOnExit(prefConfig.muteHostAudioOnExit)
                .setMaxPacketSize(1392)
                .setRemoteConfiguration(StreamConfiguration.STREAM_CFG_AUTO) // NvConnection will perform LAN and VPN detection
                .setSupportedVideoFormats(supportedVideoFormats)
                .setAttachedGamepadMask(gamepadMask)
                .setClientRefreshRateX100((int)(displayRefreshRate * 100))
                .setAudioConfiguration(prefConfig.audioConfiguration)
                .setColorSpace(decoderRenderer.getPreferredColorSpace())
                .setColorRange(decoderRenderer.getPreferredColorRange())
                .setPersistGamepadsAfterDisconnect(!prefConfig.multiController)
                .build();
        next.targetFrameRate = config.getRefreshRate();

        // Initialize the connection
        next.connection = conn = new StreamConnection(getApplicationContext(),
                new ComputerDetails.AddressTuple(host, port),
                httpsPort, uniqueId, config,
                serverCert, reconnect ? StreamStartPolicy.RECONNECT : streamStartRequest.nextAttempt());
        next.controllers = controllerHandler = new ControllerHandler(this, conn, this, prefConfig);
        if (usbBinder != null) usbBinder.setListener(usbListener);
        rebuildTouchContexts();
        updateVirtualController();
        if (surfaceReady && next.waitingForOrientation == Configuration.ORIENTATION_UNDEFINED) {
            updateSurfaceFrameRate(streamView.getHolder());
        }
        return true;
    }

    private void rebuildTouchContexts() {
        for (int i = 0; i < touchContextMap.length; i++) {
            if (!prefConfig.touchscreenTrackpad) {
                touchContextMap[i] = new AbsoluteTouchContext(conn, i, streamView);
            }
            else {
                touchContextMap[i] = new RelativeTouchContext(conn, i,
                        REFERENCE_HORIZ_RES, REFERENCE_VERT_RES,
                        streamView, prefConfig);
            }
        }
    }

    private void setPreferredOrientationForCurrentDisplay() {
        Display display = getWindowManager().getDefaultDisplay();

        // For semi-square displays, we use more complex logic to determine which orientation to use (if any)
        if (PreferenceConfiguration.isSquarishScreen(display)) {
            int desiredOrientation = Configuration.ORIENTATION_UNDEFINED;

            // OSC doesn't properly support portrait displays, so don't use it in portrait mode by default
            if (prefConfig.onscreenController) {
                desiredOrientation = Configuration.ORIENTATION_LANDSCAPE;
            }

            // For native resolution, we will lock the orientation to the one that matches the specified resolution
            if (PreferenceConfiguration.isNativeResolution(prefConfig.width, prefConfig.height)) {
                if (prefConfig.width > prefConfig.height) {
                    desiredOrientation = Configuration.ORIENTATION_LANDSCAPE;
                }
                else {
                    desiredOrientation = Configuration.ORIENTATION_PORTRAIT;
                }
            }

            if (desiredOrientation == Configuration.ORIENTATION_LANDSCAPE) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE);
            }
            else if (desiredOrientation == Configuration.ORIENTATION_PORTRAIT) {
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER_PORTRAIT);
            }
            else {
                // If we don't have a reason to lock to portrait or landscape, allow any orientation
                setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_FULL_USER);
            }
        }
        else {
            // For regular displays, we always request landscape
            setRequestedOrientation(ActivityInfo.SCREEN_ORIENTATION_USER_LANDSCAPE);
        }
    }

    @Override
    public void onConfigurationChanged(Configuration newConfig) {
        super.onConfigurationChanged(newConfig);

        // Set requested orientation for possible new screen size
        setPreferredOrientationForCurrentDisplay();
        updateStreamCutout();

        if (virtualController != null) {
            reloadVirtualControllerLayout();
            updateVirtualController();
        }
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && overlay != null) {
            isHidingOverlays = isInPictureInPictureMode();
            if (isHidingOverlays) closeVirtualControllerEditor();
            updateOverlayVisibility();
            updateVirtualController();
            syncInputCapture();
            if (isHidingOverlays) {
                if (controllerHandler != null) controllerHandler.disableSensors();
                UiHelper.notifyStreamEnteringPiP(this);
            } else {
                if (controllerHandler != null && !streamControlsOwnInput()) controllerHandler.enableSensors();
                UiHelper.notifyStreamExitingPiP(this);
            }
        }
    }

    @TargetApi(Build.VERSION_CODES.O)
    private PictureInPictureParams getPictureInPictureParams(boolean autoEnter) {
        PictureInPictureParams.Builder builder =
                new PictureInPictureParams.Builder()
                        .setAspectRatio(new Rational(prefConfig.width, prefConfig.height))
                        .setSourceRectHint(new Rect(
                                streamView.getLeft(), streamView.getTop(),
                                streamView.getRight(), streamView.getBottom()));

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            builder.setAutoEnterEnabled(autoEnter);
            builder.setSeamlessResizeEnabled(true);
        }

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU) {
            if (appName != null) {
                builder.setTitle(appName);
                if (pcName != null) {
                    builder.setSubtitle(pcName);
                }
            }
            else if (pcName != null) {
                builder.setTitle(pcName);
            }
        }

        return builder.build();
    }

    private void updatePipAutoEnter() {
        if (!prefConfig.enablePip) {
            return;
        }

        boolean autoEnter = connected && suppressPipRefCount == 0 && !controllerEditorOpen;

        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            setPictureInPictureParams(getPictureInPictureParams(autoEnter));
        }
        else {
            autoEnterPip = autoEnter;
        }
    }

    private boolean nativeKeyboardCapture;
    private void updateKeyboardCapture() {
        boolean active = streamResumed && grabbedInput && hasWindowFocus() && !isFinishing();
        StreamKeyboardService.capture(this, active && !nativeKeyboardCapture);
    }

    private boolean setMetaKeyCaptureState(boolean enabled) {
        // Android silently ignores the window flag without CAPTURE_KEYBOARD.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.BAKLAVA &&
                Build.VERSION.SDK_INT_FULL >= Build.VERSION_CODES_FULL.BAKLAVA_1 &&
                checkSelfPermission(android.Manifest.permission.CAPTURE_KEYBOARD) == PackageManager.PERMISSION_GRANTED) {
            try {
                WindowManager.LayoutParams params = getWindow().getAttributes();
                params.setKeyboardCaptureEnabled(enabled);
                getWindow().setAttributes(params);
                return enabled && getWindow().getAttributes().hasKeyboardCapture();
            } catch (SecurityException | UnsupportedOperationException | NoSuchMethodError e) {
                LimeLog.warning("Native keyboard capture unavailable: " + e);
            }
        }
        // Samsung's legacy extension handles Meta alone, not full keyboard capture.
        if ("samsung".equalsIgnoreCase(Build.MANUFACTURER)) {
            // This uses custom APIs present on some Samsung devices to allow capture of
            // meta key events while streaming.
            try {
                Class<?> semWindowManager = Class.forName("com.samsung.android.view.SemWindowManager");
                Method getInstanceMethod = semWindowManager.getMethod("getInstance");
                Object manager = getInstanceMethod.invoke(null);

                if (manager != null) {
                    Class<?>[] parameterTypes = new Class<?>[2];
                    parameterTypes[0] = ComponentName.class;
                    parameterTypes[1] = boolean.class;
                    Method requestMetaKeyEventMethod = semWindowManager.getDeclaredMethod("requestMetaKeyEvent", parameterTypes);
                    requestMetaKeyEventMethod.invoke(manager, this.getComponentName(), enabled);
                }
                else {
                    LimeLog.warning("SemWindowManager.getInstance() returned null");
                }
            } catch (ClassNotFoundException ignored) {
            } catch (NoSuchMethodException e) {
                e.printStackTrace();
            } catch (InvocationTargetException e) {
                e.printStackTrace();
            } catch (IllegalAccessException e) {
                e.printStackTrace();
            }
        }
        return false;
    }

    @Override
    public void onUserLeaveHint() {
        super.onUserLeaveHint();

        // PiP is only supported on Oreo and later, and we don't need to manually enter PiP on
        // Android S and later. On Android R, we will use onPictureInPictureRequested() instead.
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.O && Build.VERSION.SDK_INT < Build.VERSION_CODES.R) {
            if (autoEnterPip) {
                try {
                    // This has thrown all sorts of weird exceptions on Samsung devices
                    // running Oreo. Just eat them and close gracefully on leave, rather
                    // than crashing.
                    enterPictureInPictureMode(getPictureInPictureParams(false));
                } catch (Exception e) {
                    e.printStackTrace();
                }
            }
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.R)
    public boolean onPictureInPictureRequested() {
        // Enter PiP when requested unless we're on Android 12 which supports auto-enter.
        if (autoEnterPip && Build.VERSION.SDK_INT < Build.VERSION_CODES.S) {
            enterPictureInPictureMode(getPictureInPictureParams(false));
        }
        return true;
    }

    @Override
    public void onPointerCaptureChanged(boolean hasCapture) {
        if (!hasCapture) touchpad.reset();
    }

    @Override
    public void onWindowFocusChanged(boolean hasFocus) {
        super.onWindowFocusChanged(hasFocus);
        if (!hasFocus) touchpad.reset();
        if (hasFocus) {
            updateKeyboardCapture();
            if (panelOpen && overlay != null) overlay.refreshKeyboardService();
        }
        else StreamKeyboardService.capture(this, false);
        if (!hasFocus && connected) releaseHeldKeyboard();

        // We can't guarantee the state of modifiers keys which may have
        // lifted while focus was not on us. Clear the modifier state.
        this.modifierFlags = 0;

        // With Android native pointer capture, capture is lost when focus is lost,
        // so it must be requested again when focus is regained.
        if (inputCaptureProvider != null) inputCaptureProvider.onWindowFocusChanged(hasFocus);
    }

    private boolean isRefreshRateEqualMatch(float refreshRate) {
        return refreshRate >= prefConfig.fps &&
                refreshRate <= prefConfig.fps + 3;
    }

    private boolean isRefreshRateGoodMatch(float refreshRate) {
        return refreshRate >= prefConfig.fps &&
                Math.round(refreshRate) % prefConfig.fps <= 3;
    }

    private boolean mayReduceRefreshRate() {
        return prefConfig.framePacing == PreferenceConfiguration.FRAME_PACING_CAP_FPS ||
                prefConfig.framePacing == PreferenceConfiguration.FRAME_PACING_MAX_SMOOTHNESS ||
                (prefConfig.framePacing == PreferenceConfiguration.FRAME_PACING_BALANCED && prefConfig.reduceRefreshRate);
    }

    private float prepareDisplayForRendering() {
        Display display = getWindowManager().getDefaultDisplay();
        WindowManager.LayoutParams windowLayoutParams = getWindow().getAttributes();
        boolean television = getPackageManager().hasSystemFeature(PackageManager.FEATURE_TELEVISION) ||
                getPackageManager().hasSystemFeature(PackageManager.FEATURE_LEANBACK);
        float displayRefreshRate;

        // On M, we can explicitly set the optimal display mode
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.M) {
            Display.Mode bestMode = display.getMode();
            boolean isNativeResolutionStream = PreferenceConfiguration.isNativeResolution(prefConfig.width, prefConfig.height);
            boolean refreshRateIsGood = isRefreshRateGoodMatch(bestMode.getRefreshRate());
            boolean refreshRateIsEqual = isRefreshRateEqualMatch(bestMode.getRefreshRate());

            LimeLog.info("Current display mode: "+bestMode.getPhysicalWidth()+"x"+
                    bestMode.getPhysicalHeight()+"x"+bestMode.getRefreshRate());

            for (Display.Mode candidate : display.getSupportedModes()) {
                boolean refreshRateReduced = candidate.getRefreshRate() < bestMode.getRefreshRate();
                boolean resolutionReduced = candidate.getPhysicalWidth() < bestMode.getPhysicalWidth() ||
                        candidate.getPhysicalHeight() < bestMode.getPhysicalHeight();
                boolean resolutionFitsStream = candidate.getPhysicalWidth() >= prefConfig.width &&
                        candidate.getPhysicalHeight() >= prefConfig.height;

                LimeLog.info("Examining display mode: "+candidate.getPhysicalWidth()+"x"+
                        candidate.getPhysicalHeight()+"x"+candidate.getRefreshRate());

                if (candidate.getPhysicalWidth() > 4096 && prefConfig.width <= 4096) {
                    // Avoid resolutions options above 4K to be safe
                    continue;
                }

                // On non-4K streams, we force the resolution to never change unless it's above
                // 60 FPS, which may require a resolution reduction due to HDMI bandwidth limitations,
                // or it's a native resolution stream.
                if (prefConfig.width < 3840 && prefConfig.fps <= 60 && !isNativeResolutionStream) {
                    if (display.getMode().getPhysicalWidth() != candidate.getPhysicalWidth() ||
                            display.getMode().getPhysicalHeight() != candidate.getPhysicalHeight()) {
                        continue;
                    }
                }

                // Make sure the resolution doesn't regress unless if it's over 60 FPS
                // where we may need to reduce resolution to achieve the desired refresh rate.
                if (resolutionReduced && !(prefConfig.fps > 60 && resolutionFitsStream)) {
                    continue;
                }

                if (mayReduceRefreshRate() && refreshRateIsEqual && !isRefreshRateEqualMatch(candidate.getRefreshRate())) {
                    // If we had an equal refresh rate and this one is not, skip it. In min latency
                    // mode, we want to always prefer the highest frame rate even though it may cause
                    // microstuttering.
                    continue;
                }
                else if (refreshRateIsGood) {
                    // We've already got a good match, so if this one isn't also good, it's not
                    // worth considering at all.
                    if (!isRefreshRateGoodMatch(candidate.getRefreshRate())) {
                        continue;
                    }

                    if (mayReduceRefreshRate()) {
                        // User asked for the lowest possible refresh rate, so don't raise it if we
                        // have a good match already
                        if (candidate.getRefreshRate() > bestMode.getRefreshRate()) {
                            continue;
                        }
                    }
                    else {
                        // User asked for the highest possible refresh rate, so don't reduce it if we
                        // have a good match already
                        if (refreshRateReduced) {
                            continue;
                        }
                    }
                }
                else if (!isRefreshRateGoodMatch(candidate.getRefreshRate())) {
                    // We didn't have a good match and this match isn't good either, so just don't
                    // reduce the refresh rate.
                    if (refreshRateReduced) {
                        continue;
                    }
                } else {
                    // We didn't have a good match and this match is good. Prefer this refresh rate
                    // even if it reduces the refresh rate. Lowering the refresh rate can be beneficial
                    // when streaming a 60 FPS stream on a 90 Hz device. We want to select 60 Hz to
                    // match the frame rate even if the active display mode is 90 Hz.
                }

                bestMode = candidate;
                refreshRateIsGood = isRefreshRateGoodMatch(candidate.getRefreshRate());
                refreshRateIsEqual = isRefreshRateEqualMatch(candidate.getRefreshRate());
            }

            LimeLog.info("Best display mode: "+bestMode.getPhysicalWidth()+"x"+
                    bestMode.getPhysicalHeight()+"x"+bestMode.getRefreshRate());

            applyWindowDisplayMode(windowLayoutParams, display.getMode(), bestMode, television);

            displayRefreshRate = bestMode.getRefreshRate();
        }
        // On L, we can at least tell the OS that we want a refresh rate
        else {
            float bestRefreshRate = display.getRefreshRate();
            for (float candidate : display.getSupportedRefreshRates()) {
                LimeLog.info("Examining refresh rate: "+candidate);

                if (candidate > bestRefreshRate) {
                    // Ensure the frame rate stays around 60 Hz for <= 60 FPS streams
                    if (prefConfig.fps <= 60) {
                        if (candidate >= 63) {
                            continue;
                        }
                    }

                    bestRefreshRate = candidate;
                }
            }

            LimeLog.info("Selected refresh rate: "+bestRefreshRate);
            windowLayoutParams.preferredRefreshRate = bestRefreshRate;
            displayRefreshRate = bestRefreshRate;

            // Apply the refresh rate change
            getWindow().setAttributes(windowLayoutParams);
        }

        // Until Marshmallow, we can't ask for a 4K display mode, so we'll
        // need to hint the OS to provide one.
        boolean aspectRatioMatch = false;
        if (Build.VERSION.SDK_INT < Build.VERSION_CODES.M) {
            // We'll calculate whether we need to scale by aspect ratio. If not, we'll use
            // setFixedSize so we can handle 4K properly. The only known devices that have
            // >= 4K screens have exactly 4K screens, so we'll be able to hit this good path
            // on these devices. On Marshmallow, we can start changing to 4K manually but no
            // 4K devices run 6.0 at the moment.
            Point screenSize = new Point(0, 0);
            display.getSize(screenSize);

            double screenAspectRatio = ((double)screenSize.y) / screenSize.x;
            double streamAspectRatio = ((double)prefConfig.height) / prefConfig.width;
            if (Math.abs(screenAspectRatio - streamAspectRatio) < 0.001) {
                LimeLog.info("Stream has compatible aspect ratio with output display");
                aspectRatioMatch = true;
            }
        }

        if (prefConfig.stretchVideo || aspectRatioMatch) {
            // Set the surface to the size of the video
            streamView.getHolder().setFixedSize(prefConfig.width, prefConfig.height);
            streamView.setDesiredAspectRatio(0);
        }
        else {
            // Set the surface to scale based on the aspect ratio of the stream
            streamView.getHolder().setSizeFromLayout();
            streamView.setDesiredAspectRatio((double)prefConfig.width / (double)prefConfig.height);
        }
        streamView.requestLayout();

        // Set the desired refresh rate that will get passed into setFrameRate() later
        desiredRefreshRate = displayRefreshRate;

        if (television) {
            // TVs may take a few moments to switch refresh rates, and we can probably assume
            // it will be eventually activated.
            // TODO: Improve this
            return displayRefreshRate;
        }
        else {
            // Use the lower of the current refresh rate and the selected refresh rate.
            // The preferred refresh rate may not actually be applied (ex: Battery Saver mode).
            return Math.min(getWindowManager().getDefaultDisplay().getRefreshRate(), displayRefreshRate);
        }
    }

    private void applyWindowDisplayMode(WindowManager.LayoutParams params, Display.Mode current, Display.Mode selected,
                                        boolean television) {
        int preferredMode = params.preferredDisplayModeId;
        // A video Surface vote alone may not keep the window in the selected high-refresh mode.
        float refreshRate = selected.getRefreshRate();
        boolean preferHighRefresh = Build.VERSION.SDK_INT >= Build.VERSION_CODES.S && !television &&
                !mayReduceRefreshRate() && prefConfig.fps > 60 && Math.round(refreshRate) >= prefConfig.fps;
        if (preferHighRefresh) {
            if (windowModeBeforeHighRefresh == -1) windowModeBeforeHighRefresh = preferredMode;
            preferredMode = selected.getModeId();
            LimeLog.info("Preferred high-refresh window mode: " + preferredMode + " at " + refreshRate + " Hz");
        } else {
            if (windowModeBeforeHighRefresh != -1) {
                preferredMode = windowModeBeforeHighRefresh;
                windowModeBeforeHighRefresh = -1;
            }
            if (current.getModeId() == selected.getModeId()) {
                LimeLog.info("Current display mode is already the best display mode");
            } else if (Build.VERSION.SDK_INT < Build.VERSION_CODES.S ||
                    current.getPhysicalWidth() != selected.getPhysicalWidth() ||
                    current.getPhysicalHeight() != selected.getPhysicalHeight()) {
                preferredMode = selected.getModeId();
            } else {
                // Preserve the Surface-only request for TV and other refresh-only mode changes.
                LimeLog.info("Using setFrameRate() instead of preferredDisplayModeId due to matching resolution");
            }
        }
        if (params.preferredDisplayModeId != preferredMode) {
            params.preferredDisplayModeId = preferredMode;
            getWindow().setAttributes(params);
        }
    }

    @SuppressLint("InlinedApi")
    private final Runnable hideSystemUi = new Runnable() {
            @Override
            public void run() {
                // TODO: Do we want to use WindowInsetsController here on R+ instead of
                // SYSTEM_UI_FLAG_IMMERSIVE_STICKY? They seem to do the same thing as of S...

                // In multi-window mode on N+, we need to drop our layout flags or we'll
                // be drawing underneath the system UI.
                if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.N && isInMultiWindowMode()) {
                    Game.this.getWindow().getDecorView().setSystemUiVisibility(
                            View.SYSTEM_UI_FLAG_LAYOUT_STABLE);
                }
                else {
                    // Use immersive mode
                    Game.this.getWindow().getDecorView().setSystemUiVisibility(
                            View.SYSTEM_UI_FLAG_LAYOUT_STABLE |
                            View.SYSTEM_UI_FLAG_LAYOUT_HIDE_NAVIGATION |
                            View.SYSTEM_UI_FLAG_LAYOUT_FULLSCREEN |
                            View.SYSTEM_UI_FLAG_HIDE_NAVIGATION |
                            View.SYSTEM_UI_FLAG_FULLSCREEN |
                            View.SYSTEM_UI_FLAG_IMMERSIVE_STICKY);
                }
            }
    };

    private void hideSystemUi(int delay) {
        Handler h = getWindow().getDecorView().getHandler();
        if (h != null) {
            h.removeCallbacks(hideSystemUi);
            h.postDelayed(hideSystemUi, delay);
        }
    }

    @Override
    @TargetApi(Build.VERSION_CODES.N)
    public void onMultiWindowModeChanged(boolean isInMultiWindowMode) {
        super.onMultiWindowModeChanged(isInMultiWindowMode);

        // In multi-window, we don't want to use the full-screen layout
        // flag. It will cause us to collide with the system UI.
        // This function will also be called for PiP so we can cover
        // that case here too.
        if (isInMultiWindowMode) {
            getWindow().clearFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (decoderRenderer != null) decoderRenderer.notifyVideoBackground();
        }
        else {
            getWindow().addFlags(WindowManager.LayoutParams.FLAG_FULLSCREEN);
            if (decoderRenderer != null) decoderRenderer.notifyVideoForeground();
        }

        // Correct the system UI visibility flags
        hideSystemUi(50);
    }

    @Override
    protected void onDestroy() {
        touchpad.reset();
        closeVirtualControllerEditor();
        super.onDestroy();

        if (controllerHandler != null) {
            controllerHandler.destroy();
        }
        if (keyboardTranslator != null) {
            InputManager inputManager = (InputManager) getSystemService(Context.INPUT_SERVICE);
            inputManager.unregisterInputDeviceListener(keyboardTranslator);
        }

        if (lowLatencyWifiLock != null) {
            lowLatencyWifiLock.release();
        }
        if (highPerfWifiLock != null) {
            highPerfWifiLock.release();
        }

        if (usbServiceBound) {
            if (usbBinder != null) {
                usbBinder.setListener(null);
                usbBinder.setStateListener(null);
            }
            unbindService(usbDriverServiceConnection);
        }

        // Destroy the capture provider
        if (inputCaptureProvider != null) inputCaptureProvider.destroy();
    }

    private boolean streamResumed;

    @Override
    protected void onResume() {
        super.onResume();
        streamResumed = true;
        updateKeyboardCapture();
    }

    @Override
    protected void onPause() {
        streamResumed = false;
        StreamKeyboardService.capture(this, false);
        if (connected) releaseHeldKeyboard();
        if (isFinishing()) {
            // Stop any further input device notifications before we lose focus (and pointer capture)
            if (controllerHandler != null) {
                controllerHandler.stop();
            }

            // Ungrab input to prevent further input device notifications
            setInputGrabState(false);
        }

        super.onPause();
    }

    @Override
    protected void onStop() {
        super.onStop();


        if (virtualController != null) {
            virtualController.hide();
        }

        MediaCodecDecoderRenderer finalDecoder = decoderRenderer != null ? decoderRenderer : lastDecoder;
        if (finalDecoder != null) {
            int videoFormat = finalDecoder.getActiveVideoFormat();

            detachSession(null);

            if (prefConfig.enableLatencyToast) {
                int averageEndToEndLat = finalDecoder.getAverageEndToEndLatency();
                int averageDecoderLat = finalDecoder.getAverageDecoderLatency();
                String message = null;
                if (averageEndToEndLat > 0) {
                    message = getResources().getString(R.string.conn_client_latency)+" "+averageEndToEndLat+" ms";
                    if (averageDecoderLat > 0) {
                        message += " ("+getResources().getString(R.string.conn_client_latency_hw)+" "+averageDecoderLat+" ms)";
                    }
                }
                else if (averageDecoderLat > 0) {
                    message = getResources().getString(R.string.conn_hardware_latency)+" "+averageDecoderLat+" ms";
                }

                // Add the video codec to the post-stream toast
                if (message != null) {
                    message += " [";

                    if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H264) != 0) {
                        message += "H.264";
                    }
                    else if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_H265) != 0) {
                        message += "HEVC";
                    }
                    else if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_AV1) != 0) {
                        message += "AV1";
                    }
                    else {
                        message += "UNKNOWN";
                    }

                    if ((videoFormat & MoonBridge.VIDEO_FORMAT_MASK_10BIT) != 0) {
                        message += " HDR";
                    }

                    message += "]";
                }

                if (message != null) {
                    Toast.makeText(this, message, Toast.LENGTH_LONG).show();
                }
            }

            // Clear the tombstone count if we terminated normally
            if (!reportedCrash && tombstonePrefs.getInt("CrashCount", 0) != 0) {
                tombstonePrefs.edit()
                        .putInt("CrashCount", 0)
                        .putInt("LastNotifiedCrashCount", 0)
                        .apply();
            }
        }

        finish();
    }

    private void applyLiveSetting(String key) {
        PreferenceConfiguration saved = PreferenceConfiguration.readPreferences(this);
        switch (key) {
            case "checkbox_stretch_video":
                prefConfig.stretchVideo = saved.stretchVideo;
                updateStreamCutout();
                resizeStreamView();
                break;
            case "checkbox_touchscreen_trackpad":
                cancelTouchContexts();
                prefConfig.touchscreenTrackpad = saved.touchscreenTrackpad;
                if (conn != null) rebuildTouchContexts();
                break;
            case "checkbox_absolute_mouse_mode": prefConfig.absoluteMouseMode = saved.absoluteMouseMode; break;
            case "checkbox_mouse_nav_buttons": prefConfig.mouseNavButtons = saved.mouseNavButtons; break;
            case "checkbox_flip_face_buttons":
                prefConfig.flipFaceButtons = saved.flipFaceButtons;
                if (virtualController != null) {
                    reloadVirtualControllerLayout();
                    updateVirtualController();
                }
                break;
            case "checkbox_mouse_emulation":
                prefConfig.mouseEmulation = saved.mouseEmulation;
                if (!saved.mouseEmulation && controllerHandler != null) {
                    controllerHandler.stopMouseEmulation();
                }
                break;
            case "analog_scrolling": prefConfig.analogStickForScrolling = saved.analogStickForScrolling; break;
            case "checkbox_vibrate_fallback":
            case "seekbar_vibrate_fallback_strength":
            case "checkbox_vibrate_osc":
                if (controllerHandler != null) controllerHandler.applyLocalRumbleSettings(saved);
                break;
            case "checkbox_enable_perf_overlay": prefConfig.enablePerfOverlay = saved.enablePerfOverlay; break;
            case "checkbox_show_onscreen_controls":
                if (controllerHandler != null) controllerHandler.applyLocalRumbleSettings(saved);
                else prefConfig.onscreenController = saved.onscreenController;
                updateVirtualController();
                break;
            case "seekbar_osc_opacity":
                prefConfig.oscOpacity = saved.oscOpacity;
                if (virtualController != null) virtualController.setOpacity(saved.oscOpacity);
                break;
        }
    }

    private void updateStreamCutout() {
        if (streamCutoutPolicy != null) {
            streamCutoutPolicy.apply(prefConfig.stretchVideo, prefConfig.width, prefConfig.height);
        }
    }

    private void resizeStreamView() {
        streamView.setDesiredAspectRatio(prefConfig.stretchVideo ? 0 :
                (double) prefConfig.width / prefConfig.height);
        streamView.requestLayout();
    }

    private void updateVirtualController() {
        if (prefConfig.onscreenController && virtualController == null && controllerHandler != null) {
            virtualController = new VirtualController(controllerHandler, controllerLayer, this);
            reloadVirtualControllerLayout();
        }
        if (virtualController != null) {
            if (!prefConfig.onscreenController || !connected || streamControlsOwnInput() || isHidingOverlays) {
                virtualController.hide();
            } else {
                virtualController.show();
            }
            VirtualControllerEditor.hideLegacyButton(controllerLayer);
        }
    }

    private void reloadVirtualControllerLayout() {
        virtualController.refreshLayout();
        VirtualControllerEditor.alignDefaultGuide(virtualController, this);
    }

    private void openVirtualControllerEditor() {
        if (!connected || attempt == null || !attempt.firstFrameShown || virtualController == null ||
                controllerEditorOpen || isHidingOverlays || isFinishing()) return;
        controllerEditorOpen = true;
        if (!panelOpen) releaseRemoteInput();
        if (controllerHandler != null) controllerHandler.disableSensors();
        updateOverlayVisibility();
        syncInputCapture();
        updateVirtualController();
        updatePipAutoEnter();
        controllerEditor = VirtualControllerEditor.show(this, this::observeEditorKey, this::observeUiMotion, () -> {
            if (virtualController != null && connected) {
                reloadVirtualControllerLayout();
                updateVirtualController();
            }
        }, this::onVirtualControllerEditorClosed);
    }

    private void closeVirtualControllerEditor() {
        if (controllerEditor != null) controllerEditor.dismiss();
    }

    private void onVirtualControllerEditorClosed() {
        controllerEditor = null;
        controllerEditorOpen = false;
        if (!panelOpen) usbNavigation.clear();
        if (isDestroyed()) return;
        updateOverlayVisibility();
        if (connected && !isHidingOverlays && !leaving && controllerHandler != null) {
            controllerHandler.enableSensors();
        }
        syncInputCapture();
        updateVirtualController();
        updatePipAutoEnter();
    }

    private boolean streamControlsOwnInput() {
        return panelOpen || controllerEditorOpen;
    }

    private void updateOverlayVisibility() {
        if (overlay != null) overlay.hideForPip(isHidingOverlays || controllerEditorOpen);
    }

    private void cancelTouchContexts() {
        for (TouchContext touchContext : touchContextMap) {
            if (touchContext != null) {
                touchContext.cancelTouch();
                touchContext.setPointerCount(0);
            }
        }
        keyboardGestureActive = false;
        threeFingerDownTime = -1;
    }

    private KeyboardCaptureMode currentKeyboardCapture() {
        if (!connected || !grabbedInput || !streamResumed || !hasWindowFocus()) {
            return KeyboardCaptureMode.OFF;
        }
        if (nativeKeyboardCapture) return KeyboardCaptureMode.NATIVE;
        return StreamKeyboardService.isFilteringFor(this)
                ? KeyboardCaptureMode.ACCESSIBILITY : KeyboardCaptureMode.BASIC;
    }

    private void setPanelOpen(boolean open) {
        if (panelOpen == open) return;
        if (open) {
            // Opening the island releases both capture paths until the panel closes.
            overlay.setKeyboardCaptureBeforePanel(currentKeyboardCapture());
            overlay.refreshKeyboardService();
            panelOpen = true;
            if (connected) releaseRemoteInput();
            if (controllerHandler != null) controllerHandler.disableSensors();
        } else {
            panelOpen = false;
            usbNavigation.clear();
            if (connected && !isHidingOverlays && !leaving && !controllerEditorOpen && controllerHandler != null) {
                controllerHandler.enableSensors();
            }
        }
        syncInputCapture();
        updateVirtualController();
    }

    private void syncInputCapture() {
        boolean grab = connected && wantsInputCapture && !streamControlsOwnInput() && !isHidingOverlays && !leaving &&
                attempt != null && attempt.firstFrameShown;
        if (inputCaptureProvider == null || grab == grabbedInput) return;
        if (grab) streamView.requestFocus();
        setInputGrabState(grab);
    }

    private void releaseHeldKeyboard() {
        if (conn == null) return;
        for (KeyEvent key : heldKeyboardKeys.values()) {
            short translated = keyboardTranslator.translate(key.getKeyCode(), key.getDeviceId());
            if (translated != 0) {
                conn.sendKeyboardInput(translated, KeyboardPacket.KEY_UP, (byte) 0,
                        keyboardTranslator.hasNormalizedMapping(key.getKeyCode(), key.getDeviceId()) ?
                                0 : MoonBridge.SS_KBE_FLAG_NON_NORMALIZED);
            }
        }
        streamKeys.suppress(heldKeyboardKeys.keySet());
        heldKeyboardKeys.clear();
        modifierFlags = 0;
        waitingForAllModifiersUp = false;
        specialKeyCode = KeyEvent.KEYCODE_UNKNOWN;
    }

    private void releaseRemoteInput() {
        touchpad.reset();
        hideStreamKeyboard();
        if (conn == null || controllerHandler == null) return;
        releaseHeldKeyboard();
        streamKeys.suppress(heldGamepadKeys.keySet());
        heldGamepadKeys.clear();
        usbButtonsHeldByUi.putAll(usbLastButtons);
        if (virtualController != null) {
            long now = android.os.SystemClock.uptimeMillis();
            MotionEvent cancel = MotionEvent.obtain(now, now, MotionEvent.ACTION_CANCEL, 0, 0, 0);
            controllerLayer.dispatchTouchEvent(cancel);
            cancel.recycle();
            // The old controller retransmits its current state shortly after a touch.
            VirtualController.ControllerInputContext oscState = virtualController.getControllerInputContext();
            oscState.inputMap = 0;
            oscState.leftStickX = 0;
            oscState.leftStickY = 0;
            oscState.rightStickX = 0;
            oscState.rightStickY = 0;
            oscState.leftTrigger = 0;
            oscState.rightTrigger = 0;
        }
        controllerHandler.releaseInputForUi();
        for (short key : heldEvdevKeys.values()) {
            conn.sendKeyboardInput(key, KeyboardPacket.KEY_UP, (byte) 0, (byte) 0);
        }
        heldEvdevKeys.clear();
        cancelTouchContexts();
        cancelNativePen();
        cancelNativeTouch();
        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_RIGHT);
        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_MIDDLE);
        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_X1);
        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_X2);
        lastButtonState = 0;
        modifierFlags = 0;
        waitingForAllModifiersUp = false;
        specialKeyCode = KeyEvent.KEYCODE_UNKNOWN;
    }

    private void setInputGrabState(boolean grab) {
        // Grab/ungrab the mouse cursor
        if (grab) {
            inputCaptureProvider.enableCapture();

            // Enabling capture may hide the cursor again, so
            // we will need to show it again.
            if (cursorVisible) {
                inputCaptureProvider.showCursor();
            }
        }
        else {
            touchpad.reset();
            inputCaptureProvider.disableCapture();
        }

        // Grab/ungrab system keyboard shortcuts
        nativeKeyboardCapture = setMetaKeyCaptureState(grab);

        grabbedInput = grab;
        updateKeyboardCapture();
    }

    private final Runnable toggleGrab = new Runnable() {
        @Override
        public void run() {
            if (connected && !streamControlsOwnInput()) {
                wantsInputCapture = !wantsInputCapture;
                syncInputCapture();
            }
        }
    };

    private void toggleRemoteCursor() {
        if (!connected || streamControlsOwnInput()) return;
        wantsInputCapture = true;
        cursorVisible = !cursorVisible;
        syncInputCapture();
        if (grabbedInput) {
            if (cursorVisible) inputCaptureProvider.showCursor();
            else inputCaptureProvider.hideCursor();
        }
    }

    // Returns true if the key stroke was consumed
    private boolean handleSpecialKeys(int androidKeyCode, boolean down) {
        int modifierMask = 0;
        int nonModifierKeyCode = KeyEvent.KEYCODE_UNKNOWN;

        if (androidKeyCode == KeyEvent.KEYCODE_CTRL_LEFT ||
            androidKeyCode == KeyEvent.KEYCODE_CTRL_RIGHT) {
            modifierMask = KeyboardPacket.MODIFIER_CTRL;
        }
        else if (androidKeyCode == KeyEvent.KEYCODE_SHIFT_LEFT ||
                 androidKeyCode == KeyEvent.KEYCODE_SHIFT_RIGHT) {
            modifierMask = KeyboardPacket.MODIFIER_SHIFT;
        }
        else if (androidKeyCode == KeyEvent.KEYCODE_ALT_LEFT ||
                 androidKeyCode == KeyEvent.KEYCODE_ALT_RIGHT) {
            modifierMask = KeyboardPacket.MODIFIER_ALT;
        }
        else if (androidKeyCode == KeyEvent.KEYCODE_META_LEFT ||
                androidKeyCode == KeyEvent.KEYCODE_META_RIGHT) {
            modifierMask = KeyboardPacket.MODIFIER_META;
        }
        else {
            nonModifierKeyCode = androidKeyCode;
        }

        if (down) {
            this.modifierFlags |= modifierMask;
        }
        else {
            this.modifierFlags &= ~modifierMask;
        }

        // Handle the special combos on the key up
        if (waitingForAllModifiersUp || specialKeyCode != KeyEvent.KEYCODE_UNKNOWN) {
            if (specialKeyCode == androidKeyCode) {
                // If this is a key up for the special key itself, eat that because the host never saw the original key down
                return true;
            }
            else if (modifierFlags != 0) {
                // While we're waiting for modifiers to come up, eat all key downs and allow all key ups to pass
                return down;
            }
            else {
                // When all modifiers are up, perform the special action
                switch (specialKeyCode) {
                    // Toggle input grab
                    case KeyEvent.KEYCODE_Z:
                        Handler h = getWindow().getDecorView().getHandler();
                        if (h != null) {
                            h.postDelayed(toggleGrab, 250);
                        }
                        break;

                    // Quit
                    case KeyEvent.KEYCODE_Q:
                        runOnUiThread(Game.this::leaveStream);
                        break;

                    // Toggle cursor visibility
                    case KeyEvent.KEYCODE_C:
                        runOnUiThread(Game.this::toggleRemoteCursor);
                        break;

                    default:
                        break;
                }

                // Reset special key state
                specialKeyCode = KeyEvent.KEYCODE_UNKNOWN;
                waitingForAllModifiersUp = false;
            }
        }
        // Check if Ctrl+Alt+Shift is down when a non-modifier key is pressed
        else if ((modifierFlags & (KeyboardPacket.MODIFIER_CTRL | KeyboardPacket.MODIFIER_ALT | KeyboardPacket.MODIFIER_SHIFT)) ==
                (KeyboardPacket.MODIFIER_CTRL | KeyboardPacket.MODIFIER_ALT | KeyboardPacket.MODIFIER_SHIFT) &&
                (down && nonModifierKeyCode != KeyEvent.KEYCODE_UNKNOWN)) {
            switch (androidKeyCode) {
                case KeyEvent.KEYCODE_Z:
                case KeyEvent.KEYCODE_Q:
                case KeyEvent.KEYCODE_C:
                    // Remember that a special key combo was activated, so we can consume all key
                    // events until the modifiers come up
                    specialKeyCode = androidKeyCode;
                    waitingForAllModifiersUp = true;
                    return true;

                default:
                    // This isn't a special combo that we consume on the client side
                    return false;
            }
        }

        // Not a special combo
        return false;
    }

    // We cannot simply use modifierFlags for all key event processing, because
    // some IMEs will not generate real key events for pressing Shift. Instead
    // they will simply send key events with isShiftPressed() returning true,
    // and we will need to send the modifier flag ourselves.
    private byte getModifierState(KeyEvent event) {
        // Start with the global modifier state to ensure we cover the case
        // detailed in https://github.com/moonlight-stream/moonlight-android/issues/840
        byte modifier = getModifierState();
        if (event.isShiftPressed()) {
            modifier |= KeyboardPacket.MODIFIER_SHIFT;
        }
        if (event.isCtrlPressed()) {
            modifier |= KeyboardPacket.MODIFIER_CTRL;
        }
        if (event.isAltPressed()) {
            modifier |= KeyboardPacket.MODIFIER_ALT;
        }
        if (event.isMetaPressed()) {
            modifier |= KeyboardPacket.MODIFIER_META;
        }
        return applyKeySpecificModifiers(event.getKeyCode(), modifier);
    }

    private byte getModifierState(int keyCode) {
        return applyKeySpecificModifiers(keyCode, getModifierState());
    }

    private byte applyKeySpecificModifiers(int keyCode, byte modifier) {
        if (keyCode == KeyEvent.KEYCODE_PLUS) {
            // The host protocol has a single US =/+ virtual key, so Android's semantic plus key needs Shift.
            modifier |= KeyboardPacket.MODIFIER_SHIFT;
        }
        return modifier;
    }

    private static long keyIdentity(KeyEvent event) {
        return StreamInputKeyState.identity(event);
    }

    private int overlayControllerMask() {
        return ControllerPacket.LB_FLAG | ControllerPacket.RB_FLAG |
                ("lb_rb_start".equals(overlayGamepadBinding) ? ControllerPacket.PLAY_FLAG : ControllerPacket.BACK_FLAG);
    }

    private static int chordButton(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BUTTON_L1: return ControllerPacket.LB_FLAG;
            case KeyEvent.KEYCODE_BUTTON_R1: return ControllerPacket.RB_FLAG;
            case KeyEvent.KEYCODE_BUTTON_SELECT: return ControllerPacket.BACK_FLAG;
            case KeyEvent.KEYCODE_BUTTON_START: return ControllerPacket.PLAY_FLAG;
            default: return 0;
        }
    }

    private void handleUsbState(int id, int buttons, float leftX, float leftY, float rightX, float rightY,
                                float leftTrigger, float rightTrigger) {
        int previousButtons = usbLastButtons.getOrDefault(id, 0);
        if (buttons == 0) usbLastButtons.remove(id);
        else usbLastButtons.put(id, buttons);
        int mask = overlayControllerMask();
        boolean chordPressed = canToggleOverlay() && (buttons & mask) == mask &&
                (previousButtons & mask) != mask;
        boolean uiOwns = streamControlsOwnInput() || showingStreamError || chordPressed;

        int consumedChord = usbChordConsumed.getOrDefault(id, 0);
        if ((buttons & consumedChord) == 0) {
            usbChordConsumed.remove(id);
            consumedChord = 0;
        }
        if (chordPressed) {
            consumedChord = mask;
            usbChordConsumed.put(id, mask);
            toggleOverlay();
        }

        int heldByUi = uiOwns ? buttons : usbButtonsHeldByUi.getOrDefault(id, 0) & buttons;
        if (heldByUi == 0) usbButtonsHeldByUi.remove(id);
        else usbButtonsHeldByUi.put(id, heldByUi);

        if (connected && controllerHandler != null) {
            controllerHandler.reportControllerState(id, buttons & ~(consumedChord | heldByUi),
                    leftX, leftY, rightX, rightY, leftTrigger, rightTrigger, uiOwns);
        }
        if (uiOwns && !chordPressed) {
            int navigation = buttons & ~consumedChord;
            if (leftX < -.55f) navigation |= ControllerPacket.LEFT_FLAG;
            if (leftX > .55f) navigation |= ControllerPacket.RIGHT_FLAG;
            if (leftY < -.55f) navigation |= ControllerPacket.UP_FLAG;
            if (leftY > .55f) navigation |= ControllerPacket.DOWN_FLAG;
            int prior = usbNavigation.getOrDefault(id, 0);
            usbNavigation.put(id, navigation);
            if (prior != navigation) dispatchUsbNavigation(prior, navigation);
        }
    }

    private void dispatchUsbNavigation(int previous, int current) {
        if (!streamControlsOwnInput() && !showingStreamError) return;
        dispatchUsbKey(previous, current, ControllerPacket.UP_FLAG, KeyEvent.KEYCODE_DPAD_UP);
        dispatchUsbKey(previous, current, ControllerPacket.DOWN_FLAG, KeyEvent.KEYCODE_DPAD_DOWN);
        dispatchUsbKey(previous, current, ControllerPacket.LEFT_FLAG, KeyEvent.KEYCODE_DPAD_LEFT);
        dispatchUsbKey(previous, current, ControllerPacket.RIGHT_FLAG, KeyEvent.KEYCODE_DPAD_RIGHT);
        dispatchUsbKey(previous, current, ControllerPacket.A_FLAG, KeyEvent.KEYCODE_BUTTON_A);
        dispatchUsbKey(previous, current, ControllerPacket.B_FLAG, KeyEvent.KEYCODE_BUTTON_B);
        dispatchUsbKey(previous, current, ControllerPacket.LB_FLAG, KeyEvent.KEYCODE_BUTTON_L1);
        dispatchUsbKey(previous, current, ControllerPacket.RB_FLAG, KeyEvent.KEYCODE_BUTTON_R1);
    }

    private void dispatchUsbKey(int previous, int current, int button, int keyCode) {
        if ((!streamControlsOwnInput() && !showingStreamError) || ((previous ^ current) & button) == 0) return;
        KeyEvent event = new KeyEvent((current & button) != 0 ? KeyEvent.ACTION_DOWN : KeyEvent.ACTION_UP, keyCode);
        if (controllerEditorOpen) {
            dispatchingUsbNavigation = true;
            try {
                dispatchEditorKey(event);
            } finally {
                dispatchingUsbNavigation = false;
            }
        } else if (overlay != null) overlay.dispatchKeyEvent(event);
    }

    private boolean isOverlayKeyboardShortcut(int keyCode, boolean modifiersHeld) {
        return "f8".equals(overlayKeyboardBinding) ? keyCode == KeyEvent.KEYCODE_F8 :
                keyCode == KeyEvent.KEYCODE_M && modifiersHeld;
    }

    private boolean canToggleOverlay() {
        return overlay != null && connected && attempt != null && attempt.firstFrameShown &&
                !isHidingOverlays && !leaving && !controllerEditorOpen;
    }

    private void toggleOverlay() {
        if (canToggleOverlay()) overlay.togglePanel();
    }

    private boolean routeOverlayKey(KeyEvent event) {
        if (StreamInputKeyState.isSystemVolumeKey(event)) return false;
        if (controllerEditorOpen) {
            dispatchEditorKey(event);
            return true;
        }
        if (overlay == null) return false;
        boolean down = event.getAction() == KeyEvent.ACTION_DOWN;
        int code = event.getKeyCode();
        int chordButton = chordButton(code);
        boolean opening = false;
        if (connected && chordButton != 0 && ControllerHandler.isGameControllerDevice(event.getDevice())) {
            opening = streamKeys.updateChord(event, chordButton, overlayControllerMask()) && down;
        } else if (connected && down && event.getRepeatCount() == 0) {
            int modifiers = KeyboardPacket.MODIFIER_CTRL | KeyboardPacket.MODIFIER_ALT | KeyboardPacket.MODIFIER_SHIFT;
            boolean modifiersHeld = (event.isCtrlPressed() && event.isAltPressed() && event.isShiftPressed()) ||
                    (modifierFlags & modifiers) == modifiers;
            opening = isOverlayKeyboardShortcut(code, modifiersHeld);
        }
        if (opening && canToggleOverlay()) {
            streamKeys.observeUiKey(event);
            toggleOverlay();
            return true;
        }
        if (overlay.isPanelOpen()) {
            streamKeys.observeUiKey(event);
            overlay.dispatchKeyEvent(event);
            return true;
        }
        return streamKeys.consumePreviouslyHeldKey(event);
    }

    private void observeEditorKey(KeyEvent event) {
        if (dispatchingUsbNavigation || StreamInputKeyState.isSystemVolumeKey(event)) return;
        if (ControllerHandler.isGameControllerDevice(event.getDevice())) {
            streamKeys.updateChord(event, chordButton(event.getKeyCode()), overlayControllerMask());
        }
        streamKeys.observeUiKey(event);
    }

    private void observeUiMotion(MotionEvent event) {
        if ((event.getSource() & InputDevice.SOURCE_CLASS_JOYSTICK) != 0 && controllerHandler != null) {
            controllerHandler.handleMotionEvent(event, true);
        }
    }

    // Lint flags AndroidX's internal bridge annotation here. This overrides the public
    // Android Activity callback and delegates unhandled keys through its normal dispatcher.
    @SuppressLint("RestrictedApi")
    private static boolean physicalKeyboard(KeyEvent event) {
        InputDevice device = event.getDevice();
        return event.isFromSource(InputDevice.SOURCE_KEYBOARD) && device != null && !device.isVirtual()
                && device.getKeyboardType() == InputDevice.KEYBOARD_TYPE_ALPHABETIC
                && (event.getFlags() & KeyEvent.FLAG_VIRTUAL_HARD_KEY) == 0;
    }

    private static boolean isLocalSystemKey(KeyEvent event) {
        switch (event.getKeyCode()) {
            case KeyEvent.KEYCODE_MEDIA_NEXT:
            case KeyEvent.KEYCODE_MEDIA_PREVIOUS:
            case KeyEvent.KEYCODE_MEDIA_STOP:
            case KeyEvent.KEYCODE_MEDIA_PLAY_PAUSE:
            case KeyEvent.KEYCODE_VOLUME_MUTE:
            case KeyEvent.KEYCODE_VOLUME_DOWN:
            case KeyEvent.KEYCODE_VOLUME_UP:
            case KeyEvent.KEYCODE_FORWARD:
                return !physicalKeyboard(event);
            default: return false;
        }
    }

    boolean dispatchPhysicalKeyboard(KeyEvent event) {
        if (!streamResumed || !hasWindowFocus() || !connected || !grabbedInput ||
                streamControlsOwnInput() || showingStreamError || leaving || !physicalKeyboard(event)) return false;
        if (event.getAction() == KeyEvent.ACTION_DOWN) return handleKeyDown(event);
        if (event.getAction() == KeyEvent.ACTION_UP) return handleKeyUp(event);
        return false;
    }

    // Some keyboard docks label Escape as Android Back and the logo key as Assistant.
    private KeyEvent normalizeKeyboardKey(KeyEvent event) {
        if (!grabbedInput || streamControlsOwnInput() || !physicalKeyboard(event)) return event;
        int code;
        // Linux input codes survive many vendor key-layout overrides.
        switch (event.getScanCode()) {
            case 1: code = KeyEvent.KEYCODE_ESCAPE; break;
            case 125: code = KeyEvent.KEYCODE_META_LEFT; break;
            case 126: code = KeyEvent.KEYCODE_META_RIGHT; break;
            default: code = keyboardAlias(event.getKeyCode());
        }
        if (code == event.getKeyCode()) return event;
        return new KeyEvent(event.getDownTime(), event.getEventTime(), event.getAction(), code,
                event.getRepeatCount(), event.getMetaState(), event.getDeviceId(), event.getScanCode(),
                event.getFlags(), event.getSource());
    }

    private static int keyboardAlias(int keyCode) {
        switch (keyCode) {
            case KeyEvent.KEYCODE_BACK: return KeyEvent.KEYCODE_ESCAPE;
            case KeyEvent.KEYCODE_HOME: return KeyEvent.KEYCODE_MOVE_HOME;
            case KeyEvent.KEYCODE_ASSIST:
            case KeyEvent.KEYCODE_VOICE_ASSIST:
            case KeyEvent.KEYCODE_SEARCH:
                return KeyEvent.KEYCODE_META_LEFT;
            default: return keyCode;
        }
    }

    @Override
    public boolean dispatchKeyEvent(KeyEvent event) {
        if (dispatchPhysicalKeyboard(event)) return true;
        if ((controllerEditorOpen || (overlay != null && overlay.isPanelOpen())) && routeOverlayKey(event)) return true;
        return super.dispatchKeyEvent(event);
    }

    private void dispatchEditorKey(KeyEvent event) {
        if (controllerEditor != null) controllerEditor.dispatchKeyEvent(event);
    }

    @Override
    public boolean dispatchGenericMotionEvent(MotionEvent event) {
        if (controllerEditorOpen) {
            if (controllerEditor != null) controllerEditor.dispatchGenericMotionEvent(event);
            else observeUiMotion(event);
            return true;
        }
        if (overlay != null && overlay.isPanelOpen()) {
            observeUiMotion(event);
            if (overlay.dispatchGenericMotionEvent(event)) return true;
        }
        return super.dispatchGenericMotionEvent(event);
    }

    @Override
    public boolean dispatchTouchEvent(MotionEvent event) {
        if (BuildConfig.DEBUG && connected && !streamControlsOwnInput() &&
                event.isFromSource(InputDevice.SOURCE_TOUCHSCREEN)) {
            int action = event.getActionMasked();
            if (action == MotionEvent.ACTION_DOWN) touchPointerPeak = 0;
            touchPointerPeak = Math.max(touchPointerPeak, event.getPointerCount());
            if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
                if (touchPointerPeak > 1 || action == MotionEvent.ACTION_CANCEL) {
                    LimeLog.info("Stream touch delivery: maxPointers=" + touchPointerPeak +
                            " end=" + MotionEvent.actionToString(action));
                }
                touchPointerPeak = 0;
            }
        }
        return super.dispatchTouchEvent(event);
    }

    @Override
    public void onBackPressed() {
        if (controllerEditorOpen) {
            closeVirtualControllerEditor();
        } else if (overlay == null) {
            super.onBackPressed();
        } else if (panelOpen) {
            overlay.backFromPanel();
        } else {
            leaveStream();
        }
    }

    private byte getModifierState() {
        return (byte) modifierFlags;
    }

    @Override
    public boolean onKeyDown(int keyCode, KeyEvent event) {
        return handleKeyDown(event) || super.onKeyDown(keyCode, event);
    }

    @Override
    public boolean handleKeyDown(KeyEvent event) {
        touchpad.stopFling();
        if (isLocalSystemKey(event)) return false;
        event = normalizeKeyboardKey(event);
        if (StreamInputKeyState.isSystemVolumeKey(event) && (streamControlsOwnInput() || showingStreamError)) return false;
        if (routeOverlayKey(event)) return true;
        if (conn == null || !connected) return false;
        // Pass-through virtual navigation keys
        if ((event.getFlags() & KeyEvent.FLAG_VIRTUAL_HARD_KEY) != 0) {
            return false;
        }

        // Handle a synthetic back button event that some Android OS versions
        // create as a result of a right-click. This event WILL repeat if
        // the right mouse button is held down, so we ignore those.
        int eventSource = event.getSource();
        if ((eventSource == InputDevice.SOURCE_MOUSE ||
                eventSource == InputDevice.SOURCE_MOUSE_RELATIVE) &&
                event.getKeyCode() == KeyEvent.KEYCODE_BACK) {

            // Send the right mouse button event if mouse back and forward
            // are disabled. If they are enabled, handleMotionEvent() will take
            // care of this.
            if (!prefConfig.mouseNavButtons) {
                conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_RIGHT);
            }

            // Always return true, otherwise the back press will be propagated
            // up to the parent and finish the activity.
            return true;
        }

        boolean handled = false;

        if (ControllerHandler.isGameControllerDevice(event.getDevice())) {
            // Always try the controller handler first, unless it's an alphanumeric keyboard device.
            // Otherwise, controller handler will eat keyboard d-pad events.
            handled = controllerHandler.handleButtonDown(event);
            if (handled && event.getRepeatCount() == 0) heldGamepadKeys.put(keyIdentity(event), event);
        }

        // Try the keyboard handler if it wasn't handled as a game controller
        if (!handled) {
            // Let this method take duplicate key down events
            if (handleSpecialKeys(event.getKeyCode(), true)) {
                return true;
            }

            // Pass through keyboard input if we're not grabbing
            if (!grabbedInput) {
                return false;
            }

            // We'll send it as a raw key event if we have a key mapping, otherwise we'll send it
            // as UTF-8 text (if it's a printable character).
            short translated = keyboardTranslator.translate(event.getKeyCode(), event.getDeviceId());
            if (translated == 0) {
                // Make sure it has a valid Unicode representation and it's not a dead character
                // (which we don't support). If those are true, we can send it as UTF-8 text.
                //
                // NB: We need to be sure this happens before the getRepeatCount() check because
                // UTF-8 events don't auto-repeat on the host side.
                int unicodeChar = event.getUnicodeChar();
                if ((unicodeChar & KeyCharacterMap.COMBINING_ACCENT) == 0 && (unicodeChar & KeyCharacterMap.COMBINING_ACCENT_MASK) != 0) {
                    conn.sendUtf8Text(""+(char)unicodeChar);
                    return true;
                }

                return false;
            }

            // Eat repeat down events
            if (event.getRepeatCount() > 0) {
                return true;
            }

            conn.sendKeyboardInput(translated, KeyboardPacket.KEY_DOWN, getModifierState(event),
                    keyboardTranslator.hasNormalizedMapping(event.getKeyCode(), event.getDeviceId()) ? 0 : MoonBridge.SS_KBE_FLAG_NON_NORMALIZED);
            // AccessibilityService recycles its event after the callback.
            heldKeyboardKeys.put(keyIdentity(event), new KeyEvent(event));
        }

        return true;
    }

    @Override
    public boolean onKeyUp(int keyCode, KeyEvent event) {
        return handleKeyUp(event) || super.onKeyUp(keyCode, event);
    }

    @Override
    public boolean handleKeyUp(KeyEvent event) {
        if (isLocalSystemKey(event)) return false;
        event = normalizeKeyboardKey(event);
        if (StreamInputKeyState.isSystemVolumeKey(event) && (streamControlsOwnInput() || showingStreamError)) return false;
        if (routeOverlayKey(event)) return true;
        if (conn == null || !connected) return false;
        heldGamepadKeys.remove(keyIdentity(event));
        heldKeyboardKeys.remove(keyIdentity(event));
        // Pass-through virtual navigation keys
        if ((event.getFlags() & KeyEvent.FLAG_VIRTUAL_HARD_KEY) != 0) {
            return false;
        }

        // Handle a synthetic back button event that some Android OS versions
        // create as a result of a right-click.
        int eventSource = event.getSource();
        if ((eventSource == InputDevice.SOURCE_MOUSE ||
                eventSource == InputDevice.SOURCE_MOUSE_RELATIVE) &&
                event.getKeyCode() == KeyEvent.KEYCODE_BACK) {

            // Send the right mouse button event if mouse back and forward
            // are disabled. If they are enabled, handleMotionEvent() will take
            // care of this.
            if (!prefConfig.mouseNavButtons) {
                conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_RIGHT);
            }

            // Always return true, otherwise the back press will be propagated
            // up to the parent and finish the activity.
            return true;
        }

        boolean handled = false;
        if (ControllerHandler.isGameControllerDevice(event.getDevice())) {
            // Always try the controller handler first, unless it's an alphanumeric keyboard device.
            // Otherwise, controller handler will eat keyboard d-pad events.
            handled = controllerHandler.handleButtonUp(event);
        }

        // Try the keyboard handler if it wasn't handled as a game controller
        if (!handled) {
            if (handleSpecialKeys(event.getKeyCode(), false)) {
                return true;
            }

            // Pass through keyboard input if we're not grabbing
            if (!grabbedInput) {
                return false;
            }

            short translated = keyboardTranslator.translate(event.getKeyCode(), event.getDeviceId());
            if (translated == 0) {
                // If we sent this event as UTF-8 on key down, also report that it was handled
                // when we get the key up event for it.
                int unicodeChar = event.getUnicodeChar();
                return (unicodeChar & KeyCharacterMap.COMBINING_ACCENT) == 0 && (unicodeChar & KeyCharacterMap.COMBINING_ACCENT_MASK) != 0;
            }

            conn.sendKeyboardInput(translated, KeyboardPacket.KEY_UP, getModifierState(event),
                    keyboardTranslator.hasNormalizedMapping(event.getKeyCode(), event.getDeviceId()) ? 0 : MoonBridge.SS_KBE_FLAG_NON_NORMALIZED);
        }

        return true;
    }

    @Override
    public boolean onKeyMultiple(int keyCode, int repeatCount, KeyEvent event) {
        return handleKeyMultiple(event) || super.onKeyMultiple(keyCode, repeatCount, event);
    }

    private boolean handleKeyMultiple(KeyEvent event) {
        if (streamControlsOwnInput()) return true;
        if (conn == null || !grabbedInput) return false;
        // We can receive keys from a software keyboard that don't correspond to any existing
        // KEYCODE value. Android will give those to us as an ACTION_MULTIPLE KeyEvent.
        //
        // Despite the fact that the Android docs say this is unused since API level 29, these
        // events are still sent as of Android 13 for the above case.
        //
        // For other cases of ACTION_MULTIPLE, we will not report those as handled so hopefully
        // they will be passed to us again as regular singular key events.
        if (event.getKeyCode() != KeyEvent.KEYCODE_UNKNOWN || event.getCharacters() == null) {
            return false;
        }

        conn.sendUtf8Text(event.getCharacters());
        return true;
    }

    private TouchContext getTouchContext(int actionIndex)
    {
        if (actionIndex < touchContextMap.length) {
            return touchContextMap[actionIndex];
        }
        else {
            return null;
        }
    }

    @Override
    public void toggleKeyboard() {
        if (!canSendImeInput()) return;
        WindowInsetsCompat insets = ViewCompat.getRootWindowInsets(streamView);
        if (insets != null && insets.isVisible(WindowInsetsCompat.Type.ime())) {
            hideStreamKeyboard();
            return;
        }
        showStreamKeyboard();
    }

    private void showStreamKeyboard() {
        if (!canSendImeInput() || !streamView.requestFocus()) return;
        streamView.setImeEnabled(true);
        InputMethodManager inputManager = (InputMethodManager) getSystemService(Context.INPUT_METHOD_SERVICE);
        inputManager.restartInput(streamView);
        new WindowInsetsControllerCompat(getWindow(), streamView).show(WindowInsetsCompat.Type.ime());
        LimeLog.info("Requested stream keyboard");
    }

    private void hideStreamKeyboard() {
        if (streamView == null || !streamView.onCheckIsTextEditor()) return;
        streamView.setImeEnabled(false);
        new WindowInsetsControllerCompat(getWindow(), streamView).hide(WindowInsetsCompat.Type.ime());
    }

    private boolean canSendImeInput() {
        return connected && conn != null && grabbedInput && !streamControlsOwnInput() &&
                !isHidingOverlays && !leaving && !isFinishing() && streamView.hasWindowFocus();
    }

    @Override
    public boolean commitImeText(String text) {
        if (!canSendImeInput()) return false;
        conn.sendUtf8Text(text);
        return true;
    }

    @Override
    public boolean sendImeBackspace() {
        if (!canSendImeInput()) return false;
        boolean handled = handleKeyDown(new KeyEvent(KeyEvent.ACTION_DOWN, KeyEvent.KEYCODE_DEL));
        handleKeyUp(new KeyEvent(KeyEvent.ACTION_UP, KeyEvent.KEYCODE_DEL));
        return handled;
    }

    private boolean handleKeyboardGesture(MotionEvent event) {
        int action = event.getActionMasked();
        if (action == MotionEvent.ACTION_DOWN) {
            keyboardGestureActive = false;
            threeFingerDownTime = -1;
        }
        if (!keyboardGestureActive) {
            if (action != MotionEvent.ACTION_POINTER_DOWN || event.getPointerCount() != 3) return false;
            cancelTouchContexts();
            keyboardGestureActive = true;
            threeFingerDownTime = event.getEventTime();
        }

        // Once a third finger arrives, consume the whole gesture, including every pointer-up.
        if (event.getPointerCount() > 3 || (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU &&
                (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0)) {
            threeFingerDownTime = -1;
        }
        if (action == MotionEvent.ACTION_UP || action == MotionEvent.ACTION_CANCEL) {
            boolean tap = action == MotionEvent.ACTION_UP && threeFingerDownTime >= 0 &&
                    event.getEventTime() - threeFingerDownTime < THREE_FINGER_TAP_THRESHOLD;
            cancelTouchContexts();
            if (tap) {
                LimeLog.info("Recognized three-finger keyboard tap");
                toggleKeyboard();
            }
        }
        return true;
    }

    private byte getLiTouchTypeFromEvent(MotionEvent event) {
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_DOWN:
            case MotionEvent.ACTION_POINTER_DOWN:
                return MoonBridge.LI_TOUCH_EVENT_DOWN;

            case MotionEvent.ACTION_UP:
            case MotionEvent.ACTION_POINTER_UP:
                if ((event.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
                    return MoonBridge.LI_TOUCH_EVENT_CANCEL;
                }
                else {
                    return MoonBridge.LI_TOUCH_EVENT_UP;
                }

            case MotionEvent.ACTION_MOVE:
                return MoonBridge.LI_TOUCH_EVENT_MOVE;

            case MotionEvent.ACTION_CANCEL:
                // ACTION_CANCEL applies to *all* pointers in the gesture, so it maps to CANCEL_ALL
                // rather than CANCEL. For a single pointer cancellation, that's indicated via
                // FLAG_CANCELED on a ACTION_POINTER_UP.
                // https://developer.android.com/develop/ui/views/touch-and-input/gestures/multi
                return MoonBridge.LI_TOUCH_EVENT_CANCEL_ALL;

            case MotionEvent.ACTION_HOVER_ENTER:
            case MotionEvent.ACTION_HOVER_MOVE:
                return MoonBridge.LI_TOUCH_EVENT_HOVER;

            case MotionEvent.ACTION_HOVER_EXIT:
                return MoonBridge.LI_TOUCH_EVENT_HOVER_LEAVE;

            case MotionEvent.ACTION_BUTTON_PRESS:
            case MotionEvent.ACTION_BUTTON_RELEASE:
                return MoonBridge.LI_TOUCH_EVENT_BUTTON_ONLY;

            default:
               return -1;
        }
    }

    private float[] getStreamViewRelativeNormalizedXY(View view, MotionEvent event, int pointerIndex) {
        float normalizedX = event.getX(pointerIndex);
        float normalizedY = event.getY(pointerIndex);

        // Convert the event from its view into the stream's coordinate space.
        if (view != streamView) {
            normalizedX += (view == null ? 0 : view.getX()) - streamView.getX();
            normalizedY += (view == null ? 0 : view.getY()) - streamView.getY();
        }

        normalizedX = Math.max(normalizedX, 0.0f);
        normalizedY = Math.max(normalizedY, 0.0f);

        normalizedX = Math.min(normalizedX, streamView.getWidth());
        normalizedY = Math.min(normalizedY, streamView.getHeight());

        normalizedX /= streamView.getWidth();
        normalizedY /= streamView.getHeight();

        return new float[] { normalizedX, normalizedY };
    }

    private static float normalizeValueInRange(float value, InputDevice.MotionRange range) {
        return (value - range.getMin()) / range.getRange();
    }

    private static float getPressureOrDistance(MotionEvent event, int pointerIndex) {
        InputDevice dev = event.getDevice();
        switch (event.getActionMasked()) {
            case MotionEvent.ACTION_HOVER_ENTER:
            case MotionEvent.ACTION_HOVER_MOVE:
            case MotionEvent.ACTION_HOVER_EXIT:
                // Hover events report distance
                if (dev != null) {
                    InputDevice.MotionRange distanceRange = dev.getMotionRange(MotionEvent.AXIS_DISTANCE, event.getSource());
                    if (distanceRange != null) {
                        return normalizeValueInRange(event.getAxisValue(MotionEvent.AXIS_DISTANCE, pointerIndex), distanceRange);
                    }
                }
                return 0.0f;

            default:
                // Other events report pressure
                return event.getPressure(pointerIndex);
        }
    }

    private static short getRotationDegrees(MotionEvent event, int pointerIndex) {
        InputDevice dev = event.getDevice();
        if (dev != null) {
            if (dev.getMotionRange(MotionEvent.AXIS_ORIENTATION, event.getSource()) != null) {
                short rotationDegrees = (short) Math.toDegrees(event.getOrientation(pointerIndex));
                if (rotationDegrees < 0) {
                    rotationDegrees += 360;
                }
                return rotationDegrees;
            }
        }
        return MoonBridge.LI_ROT_UNKNOWN;
    }

    private static float[] polarToCartesian(float r, float theta) {
        return new float[] { (float)(r * Math.cos(theta)), (float)(r * Math.sin(theta)) };
    }

    private static float cartesianToR(float[] point) {
        return (float)Math.sqrt(Math.pow(point[0], 2) + Math.pow(point[1], 2));
    }

    private float[] getStreamViewNormalizedContactArea(MotionEvent event, int pointerIndex) {
        float orientation;

        // If the orientation is unknown, we'll just assume it's at a 45 degree angle and scale it by
        // X and Y scaling factors evenly.
        if (event.getDevice() == null || event.getDevice().getMotionRange(MotionEvent.AXIS_ORIENTATION, event.getSource()) == null) {
            orientation = (float)(Math.PI / 4);
        }
        else {
            orientation = event.getOrientation(pointerIndex);
        }

        float contactAreaMajor, contactAreaMinor;
        switch (event.getActionMasked()) {
            // Hover events report the tool size
            case MotionEvent.ACTION_HOVER_ENTER:
            case MotionEvent.ACTION_HOVER_MOVE:
            case MotionEvent.ACTION_HOVER_EXIT:
                contactAreaMajor = event.getToolMajor(pointerIndex);
                contactAreaMinor = event.getToolMinor(pointerIndex);
                break;

            // Other events report contact area
            default:
                contactAreaMajor = event.getTouchMajor(pointerIndex);
                contactAreaMinor = event.getTouchMinor(pointerIndex);
                break;
        }

        // The contact area major axis is parallel to the orientation, so we simply convert
        // polar to cartesian coordinates using the orientation as theta.
        float[] contactAreaMajorCartesian = polarToCartesian(contactAreaMajor, orientation);

        // The contact area minor axis is perpendicular to the contact area major axis (and thus
        // the orientation), so rotate the orientation angle by 90 degrees.
        float[] contactAreaMinorCartesian = polarToCartesian(contactAreaMinor, (float)(orientation + (Math.PI / 2)));

        // Normalize the contact area to the stream view size
        contactAreaMajorCartesian[0] = Math.min(Math.abs(contactAreaMajorCartesian[0]), streamView.getWidth()) / streamView.getWidth();
        contactAreaMinorCartesian[0] = Math.min(Math.abs(contactAreaMinorCartesian[0]), streamView.getWidth()) / streamView.getWidth();
        contactAreaMajorCartesian[1] = Math.min(Math.abs(contactAreaMajorCartesian[1]), streamView.getHeight()) / streamView.getHeight();
        contactAreaMinorCartesian[1] = Math.min(Math.abs(contactAreaMinorCartesian[1]), streamView.getHeight()) / streamView.getHeight();

        // Convert the normalized values back into polar coordinates
        return new float[] { cartesianToR(contactAreaMajorCartesian), cartesianToR(contactAreaMinorCartesian) };
    }

    private boolean sendPenEventForPointer(View view, MotionEvent event, byte eventType, byte toolType, int pointerIndex) {
        byte penButtons = 0;
        if ((event.getButtonState() & MotionEvent.BUTTON_STYLUS_PRIMARY) != 0) {
            penButtons |= MoonBridge.LI_PEN_BUTTON_PRIMARY;
        }
        if ((event.getButtonState() & MotionEvent.BUTTON_STYLUS_SECONDARY) != 0) {
            penButtons |= MoonBridge.LI_PEN_BUTTON_SECONDARY;
        }

        byte tiltDegrees = MoonBridge.LI_TILT_UNKNOWN;
        InputDevice dev = event.getDevice();
        if (dev != null) {
            if (dev.getMotionRange(MotionEvent.AXIS_TILT, event.getSource()) != null) {
                tiltDegrees = (byte)Math.toDegrees(event.getAxisValue(MotionEvent.AXIS_TILT, pointerIndex));
            }
        }

        float[] normalizedCoords = getStreamViewRelativeNormalizedXY(view, event, pointerIndex);
        float[] normalizedContactArea = getStreamViewNormalizedContactArea(event, pointerIndex);
        return conn.sendPenEvent(eventType, toolType, penButtons,
                normalizedCoords[0], normalizedCoords[1],
                getPressureOrDistance(event, pointerIndex),
                normalizedContactArea[0], normalizedContactArea[1],
                getRotationDegrees(event, pointerIndex), tiltDegrees) != MoonBridge.LI_ERR_UNSUPPORTED;
    }

    private static byte convertToolTypeToStylusToolType(MotionEvent event, int pointerIndex) {
        switch (event.getToolType(pointerIndex)) {
            case MotionEvent.TOOL_TYPE_ERASER:
                return MoonBridge.LI_TOOL_TYPE_ERASER;
            case MotionEvent.TOOL_TYPE_STYLUS:
                return MoonBridge.LI_TOOL_TYPE_PEN;
            default:
                return MoonBridge.LI_TOOL_TYPE_UNKNOWN;
        }
    }

    private boolean trySendPenEvent(View view, MotionEvent event) {
        if (remotePenUnsupported) return false;
        byte eventType = getLiTouchTypeFromEvent(event);
        if (eventType < 0) {
            return false;
        }

        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            // Move events may impact all active pointers
            boolean handledStylusEvent = false;
            for (int i = 0; i < event.getPointerCount(); i++) {
                byte toolType = convertToolTypeToStylusToolType(event, i);
                if (toolType == MoonBridge.LI_TOOL_TYPE_UNKNOWN) {
                    // Not a stylus pointer, so skip it
                    continue;
                }
                else {
                    // This pointer is a stylus, so we'll report that we handled this event
                    handledStylusEvent = true;
                }

                if (remotePenContact && !sendPenEventForPointer(view, event, eventType, toolType, i)) {
                    // Pen events aren't supported by the host
                    return false;
                }
            }
            return handledStylusEvent;
        }
        else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            if (!remotePen.contains(0)) return false;
            cancelNativePen();
            return true;
        }
        else {
            // Up, Down, and Hover events are specific to the action index
            byte toolType = convertToolTypeToStylusToolType(event, event.getActionIndex());
            if (toolType == MoonBridge.LI_TOOL_TYPE_UNKNOWN) {
                // Not a stylus event
                return false;
            }
            if ((eventType == MoonBridge.LI_TOUCH_EVENT_UP || eventType == MoonBridge.LI_TOUCH_EVENT_CANCEL) &&
                    !remotePenContact) return true;
            if (!sendPenEventForPointer(view, event, eventType, toolType, event.getActionIndex())) {
                remotePenUnsupported = true;
                return false;
            }
            switch (eventType) {
                case MoonBridge.LI_TOUCH_EVENT_DOWN:
                    remotePenContact = true;
                    remotePen.begin(0);
                    break;
                case MoonBridge.LI_TOUCH_EVENT_HOVER:
                    remotePen.begin(0);
                    break;
                case MoonBridge.LI_TOUCH_EVENT_UP:
                case MoonBridge.LI_TOUCH_EVENT_CANCEL:
                case MoonBridge.LI_TOUCH_EVENT_HOVER_LEAVE:
                    remotePenContact = false;
                    if (event.getButtonState() == 0) remotePen.end(0);
                    break;
                case MoonBridge.LI_TOUCH_EVENT_BUTTON_ONLY:
                    if (event.getButtonState() != 0) remotePen.begin(0);
                    break;
            }
            return true;
        }
    }

    private void cancelNativePen() {
        remotePenContact = false;
        remotePen.cancelAll(() -> conn.sendPenEvent(MoonBridge.LI_TOUCH_EVENT_CANCEL_ALL,
                MoonBridge.LI_TOOL_TYPE_UNKNOWN, (byte) 0, 0, 0, 0, 0, 0,
                MoonBridge.LI_ROT_UNKNOWN, MoonBridge.LI_TILT_UNKNOWN));
    }

    private boolean sendTouchEventForPointer(View view, MotionEvent event, byte eventType, int pointerIndex) {
        float[] normalizedCoords = getStreamViewRelativeNormalizedXY(view, event, pointerIndex);
        float[] normalizedContactArea = getStreamViewNormalizedContactArea(event, pointerIndex);
        return conn.sendTouchEvent(eventType, event.getPointerId(pointerIndex),
                normalizedCoords[0], normalizedCoords[1],
                getPressureOrDistance(event, pointerIndex),
                normalizedContactArea[0], normalizedContactArea[1],
                getRotationDegrees(event, pointerIndex)) != MoonBridge.LI_ERR_UNSUPPORTED;
    }

    private boolean trySendTouchEvent(View view, MotionEvent event) {
        byte eventType = getLiTouchTypeFromEvent(event);
        if (eventType < 0) {
            return false;
        }

        if (event.getActionMasked() == MotionEvent.ACTION_MOVE) {
            // Move events may impact all active pointers
            for (int i = 0; i < event.getPointerCount(); i++) {
                if (remoteTouch.contains(event.getPointerId(i)) && !sendTouchEventForPointer(view, event, eventType, i)) {
                    return false;
                }
            }
            return true;
        }
        else if (event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
            cancelNativeTouch();
            return true;
        }
        else {
            // Up, Down, and Hover events are specific to the action index
            int index = event.getActionIndex();
            int pointer = event.getPointerId(index);
            if (eventType == MoonBridge.LI_TOUCH_EVENT_DOWN) {
                if (!sendTouchEventForPointer(view, event, eventType, index)) return false;
                remoteTouch.begin(pointer);
            } else if (remoteTouch.end(pointer)) {
                return sendTouchEventForPointer(view, event, eventType, index);
            }
            return true;
        }
    }

    private void cancelNativeTouch() {
        remoteTouch.cancelAll(() -> conn.sendTouchEvent(MoonBridge.LI_TOUCH_EVENT_CANCEL_ALL, 0,
                0, 0, 0, 0, 0, MoonBridge.LI_ROT_UNKNOWN));
    }

    // Returns true if the event was consumed
    // NB: View is only present if called from a view callback
    private boolean handleMotionEvent(View view, MotionEvent event) {
        if (streamControlsOwnInput()) {
            observeUiMotion(event);
            return true;
        }
        if (!connected || conn == null) return false;
        // Pass through mouse/touch/joystick input if we're not grabbing
        if (!grabbedInput) {
            return false;
        }

        int eventSource = event.getSource();
        int deviceSources = event.getDevice() != null ? event.getDevice().getSources() : 0;
        if (event.getActionMasked() == MotionEvent.ACTION_DOWN) touchpad.stopFling();
        if ((eventSource & InputDevice.SOURCE_CLASS_JOYSTICK) != 0) {
            if (controllerHandler.handleMotionEvent(event)) return true;
        }
        else if ((deviceSources & InputDevice.SOURCE_CLASS_JOYSTICK) != 0 && controllerHandler.tryHandleTouchpadEvent(event)) {
            return true;
        }
        else if ((eventSource & InputDevice.SOURCE_CLASS_POINTER) != 0 ||
                 (eventSource & InputDevice.SOURCE_CLASS_POSITION) != 0 ||
                 eventSource == InputDevice.SOURCE_MOUSE_RELATIVE)
        {
            // This case is for mice and non-finger touch devices
            if (eventSource == InputDevice.SOURCE_MOUSE ||
                    (eventSource & InputDevice.SOURCE_CLASS_POSITION) != 0 || // SOURCE_TOUCHPAD
                    eventSource == InputDevice.SOURCE_MOUSE_RELATIVE ||
                    (event.getPointerCount() >= 1 &&
                            (event.getToolType(0) == MotionEvent.TOOL_TYPE_MOUSE ||
                                    event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS ||
                                    event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER)) ||
                    eventSource == 12290) // 12290 = Samsung DeX mode desktop mouse
            {
                int buttonState = event.getButtonState();
                int changedButtons = buttonState ^ lastButtonState;

                // The DeX touchpad on the Fold 4 sends proper right click events using BUTTON_SECONDARY,
                // but doesn't send BUTTON_PRIMARY for a regular click. Instead it sends ACTION_DOWN/UP,
                // so we need to fix that up to look like a sane input event to process it correctly.
                if (eventSource == 12290) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        buttonState |= MotionEvent.BUTTON_PRIMARY;
                    }
                    else if (event.getAction() == MotionEvent.ACTION_UP) {
                        buttonState &= ~MotionEvent.BUTTON_PRIMARY;
                    }
                    else {
                        // We may be faking the primary button down from a previous event,
                        // so be sure to add that bit back into the button state.
                        buttonState |= (lastButtonState & MotionEvent.BUTTON_PRIMARY);
                    }

                    changedButtons = buttonState ^ lastButtonState;
                }

                // Ignore mouse input if we're not capturing from our input source
                if (!inputCaptureProvider.isCapturingActive()) {
                    // We return true here because otherwise the events may end up causing
                    // Android to synthesize d-pad events.
                    return true;
                }

                boolean suppressMotion = false;
                if (eventSource == InputDevice.SOURCE_TOUCHPAD &&
                        inputCaptureProvider.eventHasRelativeMouseAxes(event)) {
                    suppressMotion = touchpad.handle(event, conn, lastButtonState, modifierFlags);
                }
                else if (event.isFromSource(InputDevice.SOURCE_MOUSE) ||
                        eventSource == InputDevice.SOURCE_MOUSE_RELATIVE) {
                    touchpad.observeMouse(event);
                }

                // Always update the position before sending any button events. If we're
                // dealing with a stylus without hover support, our position might be
                // significantly different than before.
                if (suppressMotion) {
                    // Raw gesture or native wheel event. Only buttons and wheel axes apply.
                }
                else if (inputCaptureProvider.eventHasRelativeMouseAxes(event)) {
                    // Send the deltas straight from the motion event
                    short deltaX = (short)inputCaptureProvider.getRelativeAxisX(event);
                    short deltaY = (short)inputCaptureProvider.getRelativeAxisY(event);

                    if (deltaX != 0 || deltaY != 0) {
                        if (prefConfig.absoluteMouseMode) {
                            // NB: view may be null, but we can unconditionally use streamView because we don't need to adjust
                            // relative axis deltas for the position of the streamView within the parent's coordinate system.
                            conn.sendMouseMoveAsMousePosition(deltaX, deltaY, (short)streamView.getWidth(), (short)streamView.getHeight());
                        }
                        else {
                            conn.sendMouseMove(deltaX, deltaY);
                        }
                    }
                }
                else if ((eventSource & InputDevice.SOURCE_CLASS_POSITION) != 0) {
                    // If this input device is not associated with the view itself (like a trackpad),
                    // we'll convert the device-specific coordinates to use to send the cursor position.
                    // This really isn't ideal but it's probably better than nothing.
                    //
                    // Trackpad on newer versions of Android (Oreo and later) should be caught by the
                    // relative axes case above. If we get here, we're on an older version that doesn't
                    // support pointer capture.
                    InputDevice device = event.getDevice();
                    if (device != null) {
                        InputDevice.MotionRange xRange = device.getMotionRange(MotionEvent.AXIS_X, eventSource);
                        InputDevice.MotionRange yRange = device.getMotionRange(MotionEvent.AXIS_Y, eventSource);

                        // All touchpads coordinate planes should start at (0, 0)
                        if (xRange != null && yRange != null && xRange.getMin() == 0 && yRange.getMin() == 0) {
                            int xMax = (int)xRange.getMax();
                            int yMax = (int)yRange.getMax();

                            // Touchpads must be smaller than (65535, 65535)
                            if (xMax <= Short.MAX_VALUE && yMax <= Short.MAX_VALUE) {
                                conn.sendMousePosition((short)event.getX(), (short)event.getY(),
                                                       (short)xMax, (short)yMax);
                            }
                        }
                    }
                }
                else if (view != null && trySendPenEvent(view, event)) {
                    // If our host supports pen events, send it directly
                    return true;
                }
                else if (view != null) {
                    // Otherwise send absolute position based on the view for SOURCE_CLASS_POINTER
                    updateMousePosition(view, event);
                }

                if (event.getActionMasked() == MotionEvent.ACTION_SCROLL) {
                    // Send the vertical scroll packet
                    conn.sendMouseHighResScroll((short)(event.getAxisValue(MotionEvent.AXIS_VSCROLL) * 120));
                    conn.sendMouseHighResHScroll((short)(event.getAxisValue(MotionEvent.AXIS_HSCROLL) * 120));
                }

                if ((changedButtons & MotionEvent.BUTTON_PRIMARY) != 0) {
                    if ((buttonState & MotionEvent.BUTTON_PRIMARY) != 0) {
                        conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_LEFT);
                    }
                    else {
                        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
                    }
                }

                // Mouse secondary or stylus primary is right click (stylus down is left click)
                if ((changedButtons & (MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_STYLUS_PRIMARY)) != 0) {
                    if ((buttonState & (MotionEvent.BUTTON_SECONDARY | MotionEvent.BUTTON_STYLUS_PRIMARY)) != 0) {
                        conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_RIGHT);
                    }
                    else {
                        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_RIGHT);
                    }
                }

                // Mouse tertiary or stylus secondary is middle click
                if ((changedButtons & (MotionEvent.BUTTON_TERTIARY | MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0) {
                    if ((buttonState & (MotionEvent.BUTTON_TERTIARY | MotionEvent.BUTTON_STYLUS_SECONDARY)) != 0) {
                        conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_MIDDLE);
                    }
                    else {
                        conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_MIDDLE);
                    }
                }

                if (prefConfig.mouseNavButtons) {
                    if ((changedButtons & MotionEvent.BUTTON_BACK) != 0) {
                        if ((buttonState & MotionEvent.BUTTON_BACK) != 0) {
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_X1);
                        }
                        else {
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_X1);
                        }
                    }

                    if ((changedButtons & MotionEvent.BUTTON_FORWARD) != 0) {
                        if ((buttonState & MotionEvent.BUTTON_FORWARD) != 0) {
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_X2);
                        }
                        else {
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_X2);
                        }
                    }
                }

                // Handle stylus presses
                if (event.getPointerCount() == 1 && event.getActionIndex() == 0) {
                    if (event.getActionMasked() == MotionEvent.ACTION_DOWN) {
                        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) {
                            lastAbsTouchDownTime = event.getEventTime();
                            lastAbsTouchDownX = event.getX(0);
                            lastAbsTouchDownY = event.getY(0);

                            // Stylus is left click
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_LEFT);
                        } else if (event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER) {
                            lastAbsTouchDownTime = event.getEventTime();
                            lastAbsTouchDownX = event.getX(0);
                            lastAbsTouchDownY = event.getY(0);

                            // Eraser is right click
                            conn.sendMouseButtonDown(MouseButtonPacket.BUTTON_RIGHT);
                        }
                    }
                    else if (event.getActionMasked() == MotionEvent.ACTION_UP || event.getActionMasked() == MotionEvent.ACTION_CANCEL) {
                        if (event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS) {
                            lastAbsTouchUpTime = event.getEventTime();
                            lastAbsTouchUpX = event.getX(0);
                            lastAbsTouchUpY = event.getY(0);

                            // Stylus is left click
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_LEFT);
                        } else if (event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER) {
                            lastAbsTouchUpTime = event.getEventTime();
                            lastAbsTouchUpX = event.getX(0);
                            lastAbsTouchUpY = event.getY(0);

                            // Eraser is right click
                            conn.sendMouseButtonUp(MouseButtonPacket.BUTTON_RIGHT);
                        }
                    }
                }

                lastButtonState = buttonState;
            }
            // This case is for fingers
            else
            {
                if (virtualController != null &&
                        (virtualController.getControllerMode() == VirtualController.ControllerMode.MoveButtons ||
                         virtualController.getControllerMode() == VirtualController.ControllerMode.ResizeButtons)) {
                    // Ignore presses when the virtual controller is being configured
                    return true;
                }

                if (handleKeyboardGesture(event)) return true;

                // If this is the parent view, we'll offset our coordinates to appear as if they
                // are relative to the StreamView like our StreamView touch events are.
                float xOffset, yOffset;
                if (view != streamView && !prefConfig.touchscreenTrackpad) {
                    xOffset = (view == null ? 0 : view.getX()) - streamView.getX();
                    yOffset = (view == null ? 0 : view.getY()) - streamView.getY();
                }
                else {
                    xOffset = 0.f;
                    yOffset = 0.f;
                }

                int actionIndex = event.getActionIndex();

                int eventX = (int)(event.getX(actionIndex) + xOffset);
                int eventY = (int)(event.getY(actionIndex) + yOffset);

                // TODO: Re-enable native touch when have a better solution for handling
                // cancelled touches from Android gestures and 3 finger taps to activate
                // the software keyboard.
                /*if (!prefConfig.touchscreenTrackpad && trySendTouchEvent(view, event)) {
                    // If this host supports touch events and absolute touch is enabled,
                    // send it directly as a touch event.
                    return true;
                }*/

                TouchContext context = getTouchContext(actionIndex);
                if (context == null) {
                    return false;
                }

                switch (event.getActionMasked())
                {
                case MotionEvent.ACTION_POINTER_DOWN:
                case MotionEvent.ACTION_DOWN:
                    for (TouchContext touchContext : touchContextMap) {
                        touchContext.setPointerCount(event.getPointerCount());
                    }
                    context.touchDownEvent(eventX, eventY, event.getEventTime(), true);
                    break;
                case MotionEvent.ACTION_POINTER_UP:
                case MotionEvent.ACTION_UP:
                    if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.TIRAMISU && (event.getFlags() & MotionEvent.FLAG_CANCELED) != 0) {
                        context.cancelTouch();
                    }
                    else {
                        context.touchUpEvent(eventX, eventY, event.getEventTime());
                    }

                    for (TouchContext touchContext : touchContextMap) {
                        touchContext.setPointerCount(event.getPointerCount() - 1);
                    }
                    if (actionIndex == 0 && event.getPointerCount() > 1 && !context.isCancelled()) {
                        // The original secondary touch now becomes primary
                        context.touchDownEvent(
                                (int)(event.getX(1) + xOffset),
                                (int)(event.getY(1) + yOffset),
                                event.getEventTime(), false);
                    }
                    break;
                case MotionEvent.ACTION_MOVE:
                    // ACTION_MOVE is special because it always has actionIndex == 0
                    // We'll call the move handlers for all indexes manually

                    // First process the historical events
                    for (int i = 0; i < event.getHistorySize(); i++) {
                        for (TouchContext aTouchContextMap : touchContextMap) {
                            if (aTouchContextMap.getActionIndex() < event.getPointerCount())
                            {
                                aTouchContextMap.touchMoveEvent(
                                        (int)(event.getHistoricalX(aTouchContextMap.getActionIndex(), i) + xOffset),
                                        (int)(event.getHistoricalY(aTouchContextMap.getActionIndex(), i) + yOffset),
                                        event.getHistoricalEventTime(i));
                            }
                        }
                    }

                    // Now process the current values
                    for (TouchContext aTouchContextMap : touchContextMap) {
                        if (aTouchContextMap.getActionIndex() < event.getPointerCount())
                        {
                            aTouchContextMap.touchMoveEvent(
                                    (int)(event.getX(aTouchContextMap.getActionIndex()) + xOffset),
                                    (int)(event.getY(aTouchContextMap.getActionIndex()) + yOffset),
                                    event.getEventTime());
                        }
                    }
                    break;
                case MotionEvent.ACTION_CANCEL:
                    for (TouchContext aTouchContext : touchContextMap) {
                        aTouchContext.cancelTouch();
                        aTouchContext.setPointerCount(0);
                    }
                    break;
                default:
                    return false;
                }
            }

            // Handled a known source
            return true;
        }

        // Unknown class
        return false;
    }

    @Override
    public boolean onGenericMotionEvent(MotionEvent event) {
        return handleMotionEvent(null, event) || super.onGenericMotionEvent(event);

    }

    private void updateMousePosition(View touchedView, MotionEvent event) {
        // X and Y are already relative to the provided view object
        float eventX, eventY;

        // For our StreamView itself, we can use the coordinates unmodified.
        if (touchedView == streamView) {
            eventX = event.getX(0);
            eventY = event.getY(0);
        }
        else {
            eventX = event.getX(0) + (touchedView == null ? 0 : touchedView.getX()) - streamView.getX();
            eventY = event.getY(0) + (touchedView == null ? 0 : touchedView.getY()) - streamView.getY();
        }

        if (event.getPointerCount() == 1 && event.getActionIndex() == 0 &&
                (event.getToolType(0) == MotionEvent.TOOL_TYPE_ERASER ||
                event.getToolType(0) == MotionEvent.TOOL_TYPE_STYLUS))
        {
            switch (event.getActionMasked()) {
                case MotionEvent.ACTION_DOWN:
                case MotionEvent.ACTION_HOVER_ENTER:
                case MotionEvent.ACTION_HOVER_EXIT:
                case MotionEvent.ACTION_HOVER_MOVE:
                    if (event.getEventTime() - lastAbsTouchUpTime <= STYLUS_UP_DEAD_ZONE_DELAY &&
                            Math.sqrt(Math.pow(eventX - lastAbsTouchUpX, 2) + Math.pow(eventY - lastAbsTouchUpY, 2)) <= STYLUS_UP_DEAD_ZONE_RADIUS) {
                        // Enforce a small deadzone between touch up and hover or touch down to allow more precise double-clicking
                        return;
                    }
                    break;

                case MotionEvent.ACTION_MOVE:
                case MotionEvent.ACTION_UP:
                    if (event.getEventTime() - lastAbsTouchDownTime <= STYLUS_DOWN_DEAD_ZONE_DELAY &&
                            Math.sqrt(Math.pow(eventX - lastAbsTouchDownX, 2) + Math.pow(eventY - lastAbsTouchDownY, 2)) <= STYLUS_DOWN_DEAD_ZONE_RADIUS) {
                        // Enforce a small deadzone between touch down and move or touch up to allow more precise double-clicking
                        return;
                    }
                    break;
            }
        }

        // We may get values slightly outside our view region on ACTION_HOVER_ENTER and ACTION_HOVER_EXIT.
        // Normalize these to the view size. We can't just drop them because we won't always get an event
        // right at the boundary of the view, so dropping them would result in our cursor never really
        // reaching the sides of the screen.
        eventX = Math.min(Math.max(eventX, 0), streamView.getWidth());
        eventY = Math.min(Math.max(eventY, 0), streamView.getHeight());

        conn.sendMousePosition((short)eventX, (short)eventY, (short)streamView.getWidth(), (short)streamView.getHeight());
    }

    @Override
    public boolean onGenericMotion(View view, MotionEvent event) {
        return handleMotionEvent(view, event);
    }

    @SuppressLint("ClickableViewAccessibility")
    @Override
    public boolean onTouch(View view, MotionEvent event) {
        if (event.getAction() == MotionEvent.ACTION_DOWN) {
            // Tell the OS not to buffer input events for us
            //
            // NB: This is still needed even when we call the newer requestUnbufferedDispatch()!
            view.requestUnbufferedDispatch(event);
        }

        return handleMotionEvent(view, event);
    }

    private StreamAttempt stoppingSession;
    private Runnable afterStop;

    private void requestReconnect() {
        if (reconnectPending || leaving || isFinishing() || (attempt != null && attempt.quitPending)) return;
        if (applyingSuperScreen) {
            reconnectAfterSuperScreen = true;
            return;
        }
        reconnectPending = true;
        showingStreamError = false;
        overlay.closePanel();
        overlay.setConnecting(0, everConnected);
        Runnable start = () -> {
            reconnectPending = false;
            if (!leaving && !isFinishing() && prepareSession(everConnected)) {
                startSessionIfReady();
            }
        };
        if (stoppingSession != null) {
            afterStop = start;
        } else {
            detachSession(start);
        }
    }

    private void detachSession(Runnable completion) {
        StreamAttempt old = attempt;
        if (old == null) {
            if (completion != null) completion.run();
            return;
        }
        boolean wasConnected = connected;
        connected = false;
        if (wasConnected) {
            releaseRemoteInput();
            lastDecoder = old.decoder;
        }
        old.retired = true;
        closeVirtualControllerEditor();
        updatePipAutoEnter();
        UiHelper.notifyStreamEnded(this);
        getWindow().clearFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        if (overlay != null) {
            overlay.setSuperScreenAvailable(false);
            overlay.closePanel();
        }
        syncInputCapture();
        if (virtualController != null) {
            virtualController.removeElements();
            virtualController = null;
        }
        if (old.controllers != null) old.controllers.destroy();
        controllerHandler = null;
        remotePenUnsupported = false;
        conn = null;
        decoderRenderer = null;
        attempt = null;
        if (old.nativeStartIssued && !old.startupFailed) {
            stoppingSession = old;
            afterStop = completion;
            if (old.nativeStarted) {
                stopSession(old);
            } else {
                old.cancelStartup();
            }
        } else if (completion != null) {
            completion.run();
        }
    }

    private void stopSession(StreamAttempt retired) {
        if (retired.stopping) return;
        retired.stopping = true;
        stoppingSession = retired;
        new Thread(() -> {
            try {
                retired.connection.stop();
            } finally {
                runOnUiThread(() -> completeStop(retired));
            }
        }, "Stop stream").start();
    }

    private void completeStop(StreamAttempt retired) {
        if (stoppingSession != retired) return;
        stoppingSession = null;
        Runnable next = afterStop;
        afterStop = null;
        if (next != null && !leaving && !isFinishing()) next.run();
    }

    private void leaveStream() {
        if (leaving || isFinishing()) return;
        leaving = true;
        showingStreamError = false;
        detachSession(null);
        overlay.finishTransition(this::finish);
    }

    private void quitRemoteApp() {
        StreamAttempt current = attempt;
        if (!connected || current == null || current.quitPending || leaving) return;
        current.quitPending = true;
        StreamConnection connection = (StreamConnection) current.connection;
        int appId = app.getAppId();
        new Thread(() -> {
            String error = null;
            try {
                switch (connection.host().quitAppIfRunning(appId, 30_000)) {
                    case APP_CHANGED: error = getString(R.string.ui_running_app_changed); break;
                    case FAILED: error = getString(R.string.applist_quit_fail); break;
                    case QUIT: break;
                }
            } catch (IOException | org.xmlpull.v1.XmlPullParserException e) {
                error = e.getLocalizedMessage();
                if (error == null) error = getString(R.string.applist_quit_fail);
            }
            String result = error;
            current.dispatch(() -> finishRemoteQuit(current, result));
        }, "Quit host game").start();
    }

    private void finishRemoteQuit(StreamAttempt session, String error) {
        session.quitPending = false;
        Integer termination = session.terminationDuringQuit;
        session.terminationDuringQuit = null;
        if (error == null) {
            leaveStream();
        } else if (termination != null) {
            showConnectionTermination(session, termination, error);
        } else {
            overlay.showMessage(error);
        }
    }

    private void onStageFailed(StreamAttempt session, String stage, int portFlags, int errorCode) {
        // The backend performs its own cleanup and releases the connection semaphore on failure.
        // Only an established connection needs an explicit stop.
        LimeLog.severe(stage + " failed: " + errorCode);
        String message = session.lastMessage != null ? session.lastMessage :
                getString(R.string.conn_error_msg) + " " + stage + " (error " + errorCode + ")";
        if (stage.contains("video") && streamView.getHolder().getSurface().isValid()) {
            message += "\n\n" + getString(R.string.video_decoder_init_failed);
        }
        showStreamError(session, getString(R.string.conn_error_title), message, portFlags);
    }

    private void onConnectionTerminated(StreamAttempt session, int errorCode) {
        LimeLog.severe("Connection terminated: " + errorCode);
        // The host can stop the native stream before it answers the explicit quit request.
        if (session.quitPending) {
            if (session.terminationDuringQuit == null) session.terminationDuringQuit = errorCode;
            return;
        }
        showConnectionTermination(session, errorCode, null);
    }

    private void showConnectionTermination(StreamAttempt session, int errorCode, String quitError) {
        if (errorCode == MoonBridge.ML_ERROR_GRACEFUL_TERMINATION) {
            if (quitError == null) leaveStream();
            else showStreamError(session, getString(R.string.conn_terminated_title), quitError, 0);
            return;
        }

        String message;
        switch (errorCode) {
            case MoonBridge.ML_ERROR_NO_VIDEO_TRAFFIC:
                message = getString(R.string.no_video_received_error);
                break;
            case MoonBridge.ML_ERROR_NO_VIDEO_FRAME:
                message = getString(R.string.no_frame_received_error);
                break;
            case MoonBridge.ML_ERROR_UNEXPECTED_EARLY_TERMINATION:
            case MoonBridge.ML_ERROR_PROTECTED_CONTENT:
                message = getString(R.string.early_termination_error);
                break;
            case MoonBridge.ML_ERROR_FRAME_CONVERSION:
                message = getString(R.string.frame_conversion_error);
                break;
            default:
                String code = Math.abs(errorCode) > 1000 ?
                        Integer.toHexString(errorCode) : Integer.toString(errorCode);
                message = getString(R.string.conn_terminated_msg) + "\n\n" +
                        getString(R.string.error_code_prefix) + " " + code;
        }
        if (quitError != null) message = quitError + "\n\n" + message;
        showStreamError(session, getString(R.string.conn_terminated_title), message,
                MoonBridge.getPortFlagsFromTerminationErrorCode(errorCode));
    }

    private void showStreamError(StreamAttempt session, String title, String message, int portFlags) {
        if (session != attempt) return;
        detachSession(null);
        showingStreamError = true;
        int revision = ++streamErrorRevision;
        if (portFlags != 0) {
            message += "\n\n" + getString(R.string.check_ports_msg) + "\n" +
                    MoonBridge.stringifyPortFlags(portFlags, "\n");
            String portMessage = message;
            new Thread(() -> {
                int result = MoonBridge.testClientConnectivity(ServerHelper.CONNECTION_TEST_SERVER, 443, portFlags);
                if (result != MoonBridge.ML_TEST_RESULT_INCONCLUSIVE && result != 0) {
                    runOnUiThread(() -> {
                        if (showingStreamError && revision == streamErrorRevision && !isFinishing()) {
                            overlay.showError(title, portMessage + "\n\n" + getString(R.string.nettest_text_blocked));
                        }
                    });
                }
            }, "Check stream ports").start();
        }
        overlay.showError(title, message);
    }

    private Point getClientDesktopSize() {
        Point size = new Point();
        getWindowManager().getDefaultDisplay().getRealSize(size);
        return size;
    }

    private void applySuperScreen(SuperScreenConfig config) {
        if (!connected || conn == null || !conn.supportsSuperScreen()) {
            overlay.refreshSettings();
            return;
        }
        if (applyingSuperScreen) return;
        applyingSuperScreen = true;
        NvConnection connection = conn;
        Point size = getClientDesktopSize();
        new Thread(() -> {
            String result;
            try {
                connection.updateSuperScreen(config, size.x, size.y);
                SuperScreenSettings.save(this, superScreenUuid, config);
                int nextFps = config.streamFps(globalStreamFps);
                result = nextFps == prefConfig.fps ? getString(R.string.super_screen_applied) :
                        getString(R.string.super_screen_reconnect_fps, nextFps);
            } catch (IOException | org.xmlpull.v1.XmlPullParserException | IllegalArgumentException e) {
                result = getString(R.string.super_screen_failure, e.getLocalizedMessage());
            }
            String message = result;
            runOnUiThread(() -> {
                applyingSuperScreen = false;
                overlay.refreshSettings();
                if (!isFinishing() && !isDestroyed() && connected && conn == connection) {
                    overlay.showMessage(message);
                }
                if (reconnectAfterSuperScreen) {
                    reconnectAfterSuperScreen = false;
                    requestReconnect();
                }
            });
        }, "Super Screen").start();
    }

    private void onConnectionStarted(StreamAttempt session) {
        connected = true;
        streamStartRequest.markConnected();
        if (!everConnected) wantsInputCapture = true;
        everConnected = true;
        overlay.setConnecting(15, session.reconnect);
        overlay.setActualTargetFps(session.targetFrameRate);
        overlay.setSuperScreenAvailable(session.connection.supportsSuperScreen());
        updatePipAutoEnter();
        updateVirtualController();
        showFirstFrameIfReady(session);
        getWindow().addFlags(WindowManager.LayoutParams.FLAG_KEEP_SCREEN_ON);
        UiHelper.notifyStreamConnected(this);
        hideSystemUi(1000);
    }

    private void showFirstFrameIfReady(StreamAttempt session) {
        if (session.firstFrame && connected && !session.firstFrameShown) {
            session.firstFrameShown = true;
            overlay.onFirstFrame();
            syncInputCapture();
        }
    }

    private void reportShortcuts() {
        ComputerDetails computer = new ComputerDetails();
        computer.name = pcName;
        computer.uuid = getIntent().getStringExtra(EXTRA_PC_UUID);
        ShortcutHelper shortcutHelper = new ShortcutHelper(this);
        shortcutHelper.reportComputerShortcutUsed(computer);
        if (appName != null) shortcutHelper.reportGameLaunched(computer, app);
    }

    private void displayTransientMessage(String message) {
        if (overlay != null && prefConfig != null && !prefConfig.disableWarnings) {
            overlay.showMessage(message);
        }
    }

    private void startSessionIfReady() {
        StreamAttempt session = attempt;
        if (!surfaceReady || session == null || session.connection == null || session.startRequested) return;
        if (session.waitingForOrientation != Configuration.ORIENTATION_UNDEFINED) return;
        session.startRequested = true;
        overlay.setConnecting(0, session.reconnect);
        UiHelper.notifyStreamConnecting(this);
        startSession(session);
    }

    private void startSession(StreamAttempt session) {
        SurfaceHolder holder = streamView.getHolder();
        if (!surfaceReady || !holder.getSurface().isValid()) {
            session.startRequested = false;
            return;
        }
        session.decoder.setRenderTarget(holder);
        Point desktopSize = getClientDesktopSize();
        try {
            session.connection.setSuperScreenLaunchConfig(launchSuperScreen, desktopSize.x, desktopSize.y);
        } catch (IllegalArgumentException e) {
            showStreamError(session, getString(R.string.conn_error_title),
                    getString(R.string.super_screen_failure, e.getMessage()), 0);
            return;
        }
        session.nativeStartIssued = true;
        streamStartRequest.markStartIssued();
        session.connection.start(new AndroidAudioRenderer(this, prefConfig.enableAudioFx), session.decoder, session);
    }

    private final class StreamAttempt implements NvConnectionListener, StreamTelemetryListener {
        final boolean reconnect;
        volatile boolean retired;
        volatile Thread launchThread;
        boolean stopping, startRequested, nativeStartIssued, nativeStarted, startupFailed, firstFrame, firstFrameShown;
        boolean quitPending;
        Integer terminationDuringQuit;
        boolean nextStageIsNative;
        int completedStages, waitingForOrientation, targetFrameRate;
        String lastMessage;
        NvConnection connection;
        MediaCodecDecoderRenderer decoder;
        ControllerHandler controllers;

        StreamAttempt(boolean reconnect) {
            this.reconnect = reconnect;
        }

        void dispatch(Runnable action) {
            runOnUiThread(() -> {
                if (this == attempt && !isFinishing() && !leaving) action.run();
            });
        }

        void cancelStartup() {
            ((StreamConnection) connection).cancelStartup();
            if (launchThread != null) launchThread.interrupt();
        }

        @Override public void stageStarting(String stage) {
            if (launchThread == null) launchThread = Thread.currentThread();
            if (retired) {
                if (nextStageIsNative) MoonBridge.interruptConnection();
                else Thread.currentThread().interrupt();
            }
        }

        @Override public void stageComplete(String stage) {
            // The Java launch/resume callback always precedes the native stages.
            if (!nextStageIsNative) {
                nextStageIsNative = true;
                if (retired) Thread.currentThread().interrupt();
                return;
            }
            int step;
            switch (stage) {
                case "RTSP handshake": step = 1; break;
                case "video stream establishment": step = 2; break;
                case "audio stream establishment": step = 4; break;
                case "input stream establishment": step = 8; break;
                default: return;
            }
            dispatch(() -> {
                completedStages |= step;
                overlay.setConnecting(completedStages, reconnect);
            });
        }

        @Override public void stageFailed(String stage, int portFlags, int errorCode) {
            runOnUiThread(() -> {
                startupFailed = true;
                if (retired || this != attempt) completeStop(this);
                else if (!leaving && !isFinishing()) onStageFailed(this, stage, portFlags, errorCode);
            });
        }

        @Override public void connectionStarted() {
            runOnUiThread(() -> {
                nativeStarted = true;
                if (retired || this != attempt || isFinishing() || leaving) {
                    stopSession(this);
                } else {
                    onConnectionStarted(this);
                }
            });
            if (!reconnect && !retired) reportShortcuts();
        }

        @Override public void connectionTerminated(int errorCode) {
            dispatch(() -> onConnectionTerminated(this, errorCode));
        }

        @Override public void connectionStatusUpdate(int connectionStatus) {
            dispatch(() -> overlay.updateConnectionPoor(!prefConfig.disableWarnings &&
                    connectionStatus == MoonBridge.CONN_STATUS_POOR));
        }

        @Override public void displayMessage(String message) {
            dispatch(() -> lastMessage = message);
        }

        @Override public void displayTransientMessage(String message) {
            dispatch(() -> Game.this.displayTransientMessage(message));
        }

        @Override public void rumble(short controllerNumber, short lowMotor, short highMotor) {
            if (!retired && controllers != null) controllers.handleRumble(controllerNumber, lowMotor, highMotor);
        }

        @Override public void rumbleTriggers(short controllerNumber, short leftTrigger, short rightTrigger) {
            if (!retired && controllers != null) controllers.handleRumbleTriggers(controllerNumber, leftTrigger, rightTrigger);
        }

        @Override public void setHdrMode(boolean enabled, byte[] hdrMetadata) {
            if (!retired) decoder.setHdrMode(enabled, hdrMetadata);
        }

        @Override public void setMotionEventState(short controllerNumber, byte motionType, short reportRateHz) {
            if (!retired && controllers != null) controllers.handleSetMotionEventState(controllerNumber, motionType, reportRateHz);
        }

        @Override public void setControllerLED(short controllerNumber, byte r, byte g, byte b) {
            if (!retired && controllers != null) controllers.handleSetControllerLED(controllerNumber, r, g, b);
        }

        @Override public void onPerfUpdate(String text) {}

        @Override public void onStreamTelemetry(StreamTelemetry telemetry) {
            dispatch(() -> overlay.updateStats(telemetry));
        }

        @Override public void onFirstFrameRendered() {
            dispatch(() -> {
                firstFrame = true;
                showFirstFrameIfReady(this);
            });
        }
    }

    private static final class StreamConnection extends NvConnection {
        private final Context context;
        private final ComputerDetails.AddressTuple address;
        private final int httpsPort;
        private final String uniqueId;
        private final X509Certificate certificate;
        private volatile boolean cancelled;

        StreamConnection(Context context, ComputerDetails.AddressTuple address, int httpsPort,
                         String uniqueId, StreamConfiguration config, X509Certificate certificate,
                         StreamStartPolicy startPolicy) {
            super(context, address, httpsPort, uniqueId, config, PlatformBinding.getCryptoProvider(context), certificate, startPolicy);
            this.context = context;
            this.address = address;
            this.httpsPort = httpsPort;
            this.uniqueId = uniqueId;
            this.certificate = certificate;
        }

        NvHTTP host() throws IOException {
            return new NvHTTP(address, httpsPort, uniqueId, certificate, PlatformBinding.getCryptoProvider(context));
        }

        void cancelStartup() {
            cancelled = true;
            cancelStartupRequests();
        }

        @Override protected boolean isStartCancelled() {
            return cancelled || super.isStartCancelled();
        }
    }

    @Override
    public void surfaceChanged(SurfaceHolder holder, int format, int width, int height) {
        surfaceReady = holder.getSurface().isValid();
        StreamAttempt session = attempt;
        if (session != null && session.waitingForOrientation == getResources().getConfiguration().orientation) {
            session.waitingForOrientation = Configuration.ORIENTATION_UNDEFINED;
            if (surfaceReady) updateSurfaceFrameRate(holder);
        }
        startSessionIfReady();
    }

    @Override
    public void surfaceCreated(SurfaceHolder holder) {
        updateSurfaceFrameRate(holder);
    }

    private void updateSurfaceFrameRate(SurfaceHolder holder) {
        float desiredFrameRate;

        // Android will pick the lowest matching refresh rate for a given frame rate value, so we want
        // to report the true FPS value if refresh rate reduction is enabled. We also report the true
        // FPS value if there's no suitable matching refresh rate. In that case, Android could try to
        // select a lower refresh rate that avoids uneven pull-down (ex: 30 Hz for a 60 FPS stream on
        // a display that maxes out at 50 Hz).
        if (mayReduceRefreshRate() || desiredRefreshRate < prefConfig.fps) {
            desiredFrameRate = prefConfig.fps;
        }
        else {
            // Otherwise, we will pretend that our frame rate matches the refresh rate we picked in
            // prepareDisplayForRendering(). This will usually be the highest refresh rate that our
            // frame rate evenly divides into, which ensures the lowest possible display latency.
            desiredFrameRate = desiredRefreshRate;
        }

        // Tell the OS about our frame rate to allow it to adapt the display refresh rate appropriately
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.S) {
            // We want to change frame rate even if it's not seamless, since prepareDisplayForRendering()
            // will not set the display mode on S+ if it only differs by the refresh rate. It depends
            // on us to trigger the frame rate switch here.
            holder.getSurface().setFrameRate(desiredFrameRate,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE,
                    Surface.CHANGE_FRAME_RATE_ALWAYS);
        }
        else if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.R) {
            holder.getSurface().setFrameRate(desiredFrameRate,
                    Surface.FRAME_RATE_COMPATIBILITY_FIXED_SOURCE);
        }

        // Disable producer throttling on the underlying surface for reduced latency
        if (Build.VERSION.SDK_INT >= Build.VERSION_CODES.CINNAMON_BUN) {
            holder.getSurface().setProducerThrottlingEnabled(false);
        }
    }

    @Override
    public void surfaceDestroyed(SurfaceHolder holder) {
        surfaceReady = false;
        StreamAttempt session = attempt;
        if (session != null && session.startRequested) {
            session.decoder.prepareForStop();
            showStreamError(session, getString(R.string.conn_terminated_title),
                    getString(R.string.conn_terminated_msg), 0);
        }
    }

    @Override
    public void mouseMove(int deltaX, int deltaY) {
        NvConnection target = conn;
        if (target != null && connected && grabbedInput && !streamControlsOwnInput()) target.sendMouseMove((short) deltaX, (short) deltaY);
    }

    @Override
    public void mouseButtonEvent(int buttonId, boolean down) {
        NvConnection target = conn;
        if (target == null || !connected || !grabbedInput || streamControlsOwnInput()) return;
        byte buttonIndex;

        switch (buttonId)
        {
        case EvdevListener.BUTTON_LEFT:
            buttonIndex = MouseButtonPacket.BUTTON_LEFT;
            break;
        case EvdevListener.BUTTON_MIDDLE:
            buttonIndex = MouseButtonPacket.BUTTON_MIDDLE;
            break;
        case EvdevListener.BUTTON_RIGHT:
            buttonIndex = MouseButtonPacket.BUTTON_RIGHT;
            break;
        case EvdevListener.BUTTON_X1:
            buttonIndex = MouseButtonPacket.BUTTON_X1;
            break;
        case EvdevListener.BUTTON_X2:
            buttonIndex = MouseButtonPacket.BUTTON_X2;
            break;
        default:
            LimeLog.warning("Unhandled button: "+buttonId);
            return;
        }

        if (down) {
            target.sendMouseButtonDown(buttonIndex);
        }
        else {
            target.sendMouseButtonUp(buttonIndex);
        }
    }

    @Override
    public void mouseVScroll(byte amount) {
        NvConnection target = conn;
        if (target != null && connected && grabbedInput && !streamControlsOwnInput()) target.sendMouseScroll(amount);
    }

    @Override
    public void mouseHScroll(byte amount) {
        NvConnection target = conn;
        if (target != null && connected && grabbedInput && !streamControlsOwnInput()) target.sendMouseHScroll(amount);
    }

    @Override
    public void keyboardEvent(boolean buttonDown, short keyCode) {
        runOnUiThread(() -> handleEvdevKey(buttonDown, keyCode));
    }

    private void handleEvdevKey(boolean buttonDown, short keyCode) {
        NvConnection target = conn;
        if (target == null || !connected) return;
        if (streamControlsOwnInput() || !grabbedInput) return;
        boolean alreadyDown = heldEvdevKeys.containsKey(keyCode);
        int modifiers = KeyboardPacket.MODIFIER_CTRL | KeyboardPacket.MODIFIER_ALT | KeyboardPacket.MODIFIER_SHIFT;
        if (buttonDown && !alreadyDown && canToggleOverlay() &&
                isOverlayKeyboardShortcut(keyCode, (modifierFlags & modifiers) == modifiers)) {
            toggleOverlay();
            return;
        }
        short keyMap = keyboardTranslator.translate(keyCode, -1);
        if (keyMap != 0) {
            // handleSpecialKeys() takes the Android keycode
            if (handleSpecialKeys(keyCode, buttonDown)) {
                return;
            }

            if (buttonDown && !alreadyDown) {
                heldEvdevKeys.put(keyCode, keyMap);
                target.sendKeyboardInput(keyMap, KeyboardPacket.KEY_DOWN, getModifierState(keyCode), (byte)0);
            }
            else if (!buttonDown && heldEvdevKeys.remove(keyCode) != null) {
                target.sendKeyboardInput(keyMap, KeyboardPacket.KEY_UP, getModifierState(keyCode), (byte)0);
            }
        }
    }

    @Override
    public void onSystemUiVisibilityChange(int visibility) {
        // Don't do anything if we're not connected
        if (!connected) {
            return;
        }

        // This flag is set for all devices
        if ((visibility & View.SYSTEM_UI_FLAG_FULLSCREEN) == 0) {
            hideSystemUi(2000);
        }
        else if ((visibility & View.SYSTEM_UI_FLAG_HIDE_NAVIGATION) == 0) {
            hideSystemUi(2000);
        }
    }

    @Override
    public void onUsbPermissionPromptStarting() {
        // Disable PiP auto-enter while the USB permission prompt is on-screen. This prevents
        // us from entering PiP while the user is interacting with the OS permission dialog.
        suppressPipRefCount++;
        updatePipAutoEnter();
    }

    @Override
    public void onUsbPermissionPromptCompleted() {
        suppressPipRefCount--;
        updatePipAutoEnter();
    }

    @Override
    public boolean onKey(View view, int keyCode, KeyEvent keyEvent) {
        switch (keyEvent.getAction()) {
            case KeyEvent.ACTION_DOWN:
                return handleKeyDown(keyEvent);
            case KeyEvent.ACTION_UP:
                return handleKeyUp(keyEvent);
            case KeyEvent.ACTION_MULTIPLE:
                return handleKeyMultiple(keyEvent);
            default:
                return false;
        }
    }
}
