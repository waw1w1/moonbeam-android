package com.limelight.preferences;

import android.content.Context;
import android.content.SharedPreferences;
import android.content.pm.PackageManager;
import android.os.Build;
import android.preference.PreferenceManager;
import android.view.Display;

import com.limelight.nvstream.jni.MoonBridge;

public class PreferenceConfiguration {
    public enum FormatOption {
        AUTO,
        FORCE_AV1,
        FORCE_HEVC,
        FORCE_H264,
    };

    public enum AnalogStickForScrolling {
        NONE,
        RIGHT,
        LEFT
    }

    private static final String LEGACY_RES_FPS_PREF_STRING = "list_resolution_fps";
    private static final String LEGACY_ENABLE_51_SURROUND_PREF_STRING = "checkbox_51_surround";

    static final String RESOLUTION_PREF_STRING = "list_resolution";
    static final String FPS_PREF_STRING = "list_fps";
    static final String BITRATE_PREF_STRING = "seekbar_bitrate_kbps";
    private static final String LANGUAGE_PREF_STRING = "list_languages";
    private static final String SMALL_ICONS_PREF_STRING = "checkbox_small_icon_mode";
    static final String AUDIO_CONFIG_PREF_STRING = "list_audio_config";
    private static final String VIDEO_FORMAT_PREF_STRING = "video_format";
    private static final String LEGACY_DISABLE_FRAME_DROP_PREF_STRING = "checkbox_disable_frame_drop";
    private static final String ENABLE_HDR_PREF_STRING = "checkbox_enable_hdr";
    static final String UNLOCK_FPS_STRING = "checkbox_unlock_fps";
    private static final String FRAME_PACING_PREF_STRING = "frame_pacing";
    private static final String FULL_RANGE_PREF_STRING = "checkbox_full_range";
    private static final String GAMEPAD_MOTION_SENSORS_PREF_STRING = "checkbox_gamepad_motion_sensors";

    static final String DEFAULT_RESOLUTION = "1280x720";
    static final String DEFAULT_FPS = "60";
    public static final String DEFAULT_LANGUAGE = "default";

    private static final String DEFAULT_AUDIO_CONFIG = "2"; // Stereo

    public static final int FRAME_PACING_MIN_LATENCY = 0;
    public static final int FRAME_PACING_BALANCED = 1;
    public static final int FRAME_PACING_CAP_FPS = 2;
    public static final int FRAME_PACING_MAX_SMOOTHNESS = 3;

    public static final String RES_360P = "640x360";
    public static final String RES_480P = "854x480";
    public static final String RES_720P = "1280x720";
    public static final String RES_1080P = "1920x1080";
    public static final String RES_1440P = "2560x1440";
    public static final String RES_4K = "3840x2160";

    public int width, height, fps;
    public int bitrate;
    public FormatOption videoFormat;
    public int deadzonePercentage;
    public int oscOpacity;
    public boolean stretchVideo, enableSops, playHostAudio, disableWarnings;
    public boolean muteHostAudioOnExit;
    public String language;
    public boolean smallIconMode, multiController, usbDriver, flipFaceButtons;
    public boolean onscreenController;
    public boolean onlyL3R3;
    public boolean showGuideButton;
    public boolean enableHdr;
    public boolean enablePip;
    public boolean enablePerfOverlay;
    public boolean enableLatencyToast;
    public boolean bindAllUsb;
    public boolean mouseEmulation;
    public AnalogStickForScrolling analogStickForScrolling;
    public boolean keyboardVolumeToHost;
    public boolean mouseNavButtons;
    public boolean unlockFps;
    public boolean vibrateOsc;
    public boolean vibrateFallbackToDevice;
    public int vibrateFallbackToDeviceStrength;
    public boolean touchscreenTrackpad;
    public static final String TRACKPAD_SPEED = "seekbar_touchscreen_trackpad_speed";
    public int trackpadSpeed = 100;
    public MoonBridge.AudioConfiguration audioConfiguration;
    public int framePacing;
    public boolean absoluteMouseMode;
    public boolean enableAudioFx;
    public boolean reduceRefreshRate;
    public boolean fullRange;
    public boolean gamepadMotionSensors;
    public boolean gamepadTouchpadAsMouse;
    public boolean gamepadMotionSensorsFallbackToDevice;

    public static boolean isNativeResolution(int width, int height) {
        // The built-in landscape presets don't need native-resolution handling.
        return switch (height) {
            case 360 -> width != 640;
            case 480 -> width != 854;
            case 720 -> width != 1280;
            case 1080 -> width != 1920;
            case 1440 -> width != 2560;
            case 2160 -> width != 3840;
            default -> true;
        };
    }

    // If we have a screen that has semi-square dimensions, we may want to change our behavior
    // to allow any orientation and vertical+horizontal resolutions.
    public static boolean isSquarishScreen(int width, int height) {
        float longDim = Math.max(width, height);
        float shortDim = Math.min(width, height);

        // We just put the arbitrary cutoff for a square-ish screen at 1.3
        return longDim / shortDim < 1.3f;
    }

    public static boolean isSquarishScreen(Display display) {
        Display.Mode mode = display.getMode();
        return isSquarishScreen(mode.getPhysicalWidth(), mode.getPhysicalHeight());
    }

    private static String convertFromLegacyResolutionString(String value) {
        if (value.equalsIgnoreCase("360p")) return RES_360P;
        if (value.equalsIgnoreCase("480p")) return RES_480P;
        if (value.equalsIgnoreCase("1080p")) return RES_1080P;
        if (value.equalsIgnoreCase("1440p")) return RES_1440P;
        if (value.equalsIgnoreCase("4K")) return RES_4K;
        return RES_720P;
    }

    private static final int[] PIXELS = {640 * 360, 854 * 480, 1280 * 720, 1920 * 1080, 2560 * 1440, 3840 * 2160};
    private static final int[] BITRATE_FACTORS = {1, 2, 5, 10, 20, 40};

    // Interpolate between the original Shield presets, clamping at either end.
    private static float resolutionFactor(int pixels) {
        if (pixels <= PIXELS[0]) return BITRATE_FACTORS[0];
        for (int i = 1; i < PIXELS.length; i++) {
            if (pixels <= PIXELS[i]) {
                float fraction = (float) (pixels - PIXELS[i - 1]) / (PIXELS[i] - PIXELS[i - 1]);
                return fraction * (BITRATE_FACTORS[i] - BITRATE_FACTORS[i - 1]) + BITRATE_FACTORS[i - 1];
            }
        }
        return BITRATE_FACTORS[BITRATE_FACTORS.length - 1];
    }

    public static int getDefaultBitrate(String resString, String fpsString) {
        String[] size = resString.split("x");
        int pixels = Integer.parseInt(size[0]) * Integer.parseInt(size[1]);
        int fps = Integer.parseInt(fpsString);

        // Moonlight Qt scales non-linearly above 60 FPS.
        // https://github.com/moonlight-stream/moonlight-qt/blob/master/app/settings/streamingpreferences.cpp
        double frameRateFactor = (fps <= 60 ? fps : (Math.sqrt(fps / 60.f) * 60.f)) / 30.f;
        return (int) Math.round(resolutionFactor(pixels) * frameRateFactor) * 1000;
    }

    public static boolean getSmallIconMode(Context context) {
        return PreferenceManager.getDefaultSharedPreferences(context)
                .getBoolean(SMALL_ICONS_PREF_STRING, getDefaultSmallMode(context));
    }

    public static boolean getDefaultSmallMode(Context context) {
        PackageManager manager = context.getPackageManager();
        if (manager != null) {
            // TVs shouldn't use small mode by default
            if (manager.hasSystemFeature(PackageManager.FEATURE_TELEVISION)) {
                return false;
            }

            if (manager.hasSystemFeature(PackageManager.FEATURE_LEANBACK)) {
                return false;
            }
        }

        // Use small mode on anything smaller than a 7" tablet
        return context.getResources().getConfiguration().smallestScreenWidthDp < 500;
    }

    static int getConfiguredBitrate(SharedPreferences prefs) {
        int bitrate = prefs.getInt(BITRATE_PREF_STRING, prefs.getInt("seekbar_bitrate", 0) * 1000);
        if (bitrate > 0) {
            return bitrate;
        }
        return getDefaultBitrate(
                prefs.getString(RESOLUTION_PREF_STRING, DEFAULT_RESOLUTION),
                prefs.getString(FPS_PREF_STRING, DEFAULT_FPS));
    }

    private static int getFramePacingValue(SharedPreferences prefs) {
        // Migrate legacy never drop frames option to the new location
        if (prefs.contains(LEGACY_DISABLE_FRAME_DROP_PREF_STRING)) {
            boolean legacyNeverDropFrames = prefs.getBoolean(LEGACY_DISABLE_FRAME_DROP_PREF_STRING, false);
            prefs.edit()
                    .remove(LEGACY_DISABLE_FRAME_DROP_PREF_STRING)
                    .putString(FRAME_PACING_PREF_STRING, legacyNeverDropFrames ? "balanced" : "latency")
                    .apply();
        }

        return switch (prefs.getString(FRAME_PACING_PREF_STRING, "latency")) {
            case "balanced" -> FRAME_PACING_BALANCED;
            case "cap-fps" -> FRAME_PACING_CAP_FPS;
            case "smoothness" -> FRAME_PACING_MAX_SMOOTHNESS;
            default -> FRAME_PACING_MIN_LATENCY;
        };
    }

    public static void resetStreamingSettings(Context context) {
        // Reset decoder settings after repeated crashes. Preserve the user-selected bitrate.
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit()
                .remove(LEGACY_RES_FPS_PREF_STRING)
                .remove(RESOLUTION_PREF_STRING)
                .remove(FPS_PREF_STRING)
                .remove(VIDEO_FORMAT_PREF_STRING)
                .remove(ENABLE_HDR_PREF_STRING)
                .remove(UNLOCK_FPS_STRING)
                .remove(FULL_RANGE_PREF_STRING)
                .apply();
    }

    public static void completeLanguagePreferenceMigration(Context context) {
        // Put our language option back to default which tells us that we've already migrated it
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        prefs.edit().putString(LANGUAGE_PREF_STRING, DEFAULT_LANGUAGE).apply();
    }

    public static boolean isShieldAtvFirmwareWithBrokenHdr() {
        // This particular Shield TV firmware crashes when using HDR
        // https://www.nvidia.com/en-us/geforce/forums/notifications/comment/155192/
        return Build.MANUFACTURER.equalsIgnoreCase("NVIDIA") &&
                Build.FINGERPRINT.contains("PPR1.180610.011/4079208_2235.1395");
    }

    public static PreferenceConfiguration readPreferences(Context context) {
        SharedPreferences prefs = PreferenceManager.getDefaultSharedPreferences(context);
        PreferenceConfiguration config = new PreferenceConfiguration();

        // Migrate legacy preferences to the new locations
        if (prefs.contains(LEGACY_ENABLE_51_SURROUND_PREF_STRING)) {
            if (prefs.getBoolean(LEGACY_ENABLE_51_SURROUND_PREF_STRING, false)) {
                prefs.edit()
                        .remove(LEGACY_ENABLE_51_SURROUND_PREF_STRING)
                        .putString(AUDIO_CONFIG_PREF_STRING, "51")
                        .apply();
            }
        }

        String legacy = prefs.getString(LEGACY_RES_FPS_PREF_STRING, null);
        String resolution;
        String fps;
        if (legacy != null) {
            // This old combined setting accepted only eight exact strings.
            // Unknown values must still migrate to 720p60.
            resolution = switch (legacy) {
                case "360p30", "360p60" -> RES_360P;
                case "1080p30", "1080p60" -> RES_1080P;
                case "4K30", "4K60" -> RES_4K;
                default -> RES_720P;
            };
            fps = switch (legacy) {
                case "360p30", "720p30", "1080p30", "4K30" -> "30";
                default -> "60";
            };
            prefs.edit().remove(LEGACY_RES_FPS_PREF_STRING)
                    .putString(RESOLUTION_PREF_STRING, resolution)
                    .putString(FPS_PREF_STRING, fps)
                    .apply();
        } else {
            resolution = prefs.getString(RESOLUTION_PREF_STRING, DEFAULT_RESOLUTION);
            if (!resolution.contains("x")) {
                resolution = convertFromLegacyResolutionString(resolution);
                prefs.edit().putString(RESOLUTION_PREF_STRING, resolution).apply();
            }
            fps = prefs.getString(FPS_PREF_STRING, DEFAULT_FPS);
        }
        String[] size = resolution.split("x");
        config.width = Integer.parseInt(size[0]);
        config.height = Integer.parseInt(size[1]);
        config.fps = Integer.parseInt(fps);

        if (!prefs.contains(SMALL_ICONS_PREF_STRING)) {
            // We need to write small icon mode's default to disk for the settings page to display
            // the current state of the option properly
            prefs.edit().putBoolean(SMALL_ICONS_PREF_STRING, getDefaultSmallMode(context)).apply();
        }

        if (!prefs.contains(GAMEPAD_MOTION_SENSORS_PREF_STRING) && Build.VERSION.SDK_INT == Build.VERSION_CODES.S) {
            // Android 12 has a nasty bug that causes crashes when the app touches the InputDevice's
            // associated InputDeviceSensorManager (just calling getSensorManager() is enough).
            // As a workaround, we will override the default value for the gamepad motion sensor
            // option to disabled on Android 12 to reduce the impact of this bug.
            // https://cs.android.com/android/_/android/platform/frameworks/base/+/8970010a5e9f3dc5c069f56b4147552accfcbbeb
            prefs.edit().putBoolean(GAMEPAD_MOTION_SENSORS_PREF_STRING, false).apply();
        }

        // This must happen after the preferences migration to ensure the preferences are populated
        config.bitrate = getConfiguredBitrate(prefs);

        config.audioConfiguration = switch (prefs.getString(AUDIO_CONFIG_PREF_STRING, DEFAULT_AUDIO_CONFIG)) {
            case "71" -> MoonBridge.AUDIO_CONFIGURATION_71_SURROUND;
            case "51" -> MoonBridge.AUDIO_CONFIGURATION_51_SURROUND;
            default -> MoonBridge.AUDIO_CONFIGURATION_STEREO;
        };
        config.videoFormat = switch (prefs.getString(VIDEO_FORMAT_PREF_STRING, "auto")) {
            case "forceav1" -> FormatOption.FORCE_AV1;
            case "forceh265" -> FormatOption.FORCE_HEVC;
            case "neverh265" -> FormatOption.FORCE_H264;
            default -> FormatOption.AUTO;
        };
        config.framePacing = getFramePacingValue(prefs);
        config.analogStickForScrolling = switch (prefs.getString("analog_scrolling", "right")) {
            case "right" -> AnalogStickForScrolling.RIGHT;
            case "left" -> AnalogStickForScrolling.LEFT;
            default -> AnalogStickForScrolling.NONE;
        };

        config.deadzonePercentage = prefs.getInt("seekbar_deadzone", 7);

        config.oscOpacity = prefs.getInt("seekbar_osc_opacity", 90);

        config.language = prefs.getString(LANGUAGE_PREF_STRING, DEFAULT_LANGUAGE);

        // Checkbox preferences
        config.disableWarnings = prefs.getBoolean("checkbox_disable_warnings", false);
        config.enableSops = prefs.getBoolean("checkbox_enable_sops", true);
        config.stretchVideo = prefs.getBoolean("checkbox_stretch_video", false);
        config.playHostAudio = prefs.getBoolean("checkbox_host_audio", false);
        config.muteHostAudioOnExit = prefs.getBoolean("checkbox_mute_host_audio_on_exit", false);
        config.smallIconMode = getSmallIconMode(context);
        config.multiController = prefs.getBoolean("checkbox_multi_controller", true);
        config.usbDriver = prefs.getBoolean("checkbox_usb_driver", true);
        config.onscreenController = prefs.getBoolean("checkbox_show_onscreen_controls", false);
        config.onlyL3R3 = prefs.getBoolean("checkbox_only_show_L3R3", false);
        config.showGuideButton = prefs.getBoolean("checkbox_show_guide_button", true);
        config.enableHdr = prefs.getBoolean(ENABLE_HDR_PREF_STRING, false) && !isShieldAtvFirmwareWithBrokenHdr();
        config.enablePip = prefs.getBoolean("checkbox_enable_pip", false);
        config.enablePerfOverlay = prefs.getBoolean("checkbox_enable_perf_overlay", true);
        config.bindAllUsb = prefs.getBoolean("checkbox_usb_bind_all", false);
        config.mouseEmulation = prefs.getBoolean("checkbox_mouse_emulation", true);
        config.keyboardVolumeToHost = prefs.getBoolean("checkbox_keyboard_volume_to_host", false);
        config.mouseNavButtons = prefs.getBoolean("checkbox_mouse_nav_buttons", false);
        config.unlockFps = prefs.getBoolean(UNLOCK_FPS_STRING, false);
        config.vibrateOsc = prefs.getBoolean("checkbox_vibrate_osc", true);
        config.vibrateFallbackToDevice = prefs.getBoolean("checkbox_vibrate_fallback", false);
        config.vibrateFallbackToDeviceStrength = prefs.getInt("seekbar_vibrate_fallback_strength", 100);
        config.flipFaceButtons = prefs.getBoolean("checkbox_flip_face_buttons", false);
        config.touchscreenTrackpad = prefs.getBoolean("checkbox_touchscreen_trackpad", true);
        config.trackpadSpeed = prefs.getInt(TRACKPAD_SPEED, 100);
        config.enableLatencyToast = prefs.getBoolean("checkbox_enable_post_stream_toast", false);
        config.absoluteMouseMode = prefs.getBoolean("checkbox_absolute_mouse_mode", false);
        config.enableAudioFx = prefs.getBoolean("checkbox_enable_audiofx", false);
        config.reduceRefreshRate = prefs.getBoolean("checkbox_reduce_refresh_rate", false);
        config.fullRange = prefs.getBoolean(FULL_RANGE_PREF_STRING, false);
        config.gamepadTouchpadAsMouse = prefs.getBoolean("checkbox_gamepad_touchpad_as_mouse", false);
        config.gamepadMotionSensors = prefs.getBoolean(GAMEPAD_MOTION_SENSORS_PREF_STRING, true);
        config.gamepadMotionSensorsFallbackToDevice = prefs.getBoolean("checkbox_gamepad_motion_fallback", false);

        return config;
    }
}
