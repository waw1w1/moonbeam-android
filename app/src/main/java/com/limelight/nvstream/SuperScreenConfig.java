package com.limelight.nvstream;

public final class SuperScreenConfig {
    public enum Mode { host, client, custom }
    public static final int MAX_DIMENSION = 16384;
    public static final int MAX_HZ = 1000;

    public final boolean enabled;
    public final Mode mode;
    public final int width;
    public final int height;
    public final int hz;

    public SuperScreenConfig(boolean enabled, Mode mode, int width, int height, int hz) {
        if (mode == null || width <= 0 || width > MAX_DIMENSION || height <= 0 ||
                height > MAX_DIMENSION || hz <= 0 || hz > MAX_HZ) {
            throw new IllegalArgumentException("Invalid Super Screen configuration");
        }
        this.enabled = enabled;
        this.mode = mode;
        this.width = width;
        this.height = height;
        this.hz = hz;
    }

    public int streamFps(int globalFps) {
        return enabled ? hz : globalFps;
    }

    public String query(int clientWidth, int clientHeight) {
        if (!enabled) {
            return "sunshineSuperScreen=0";
        }
        if (mode == Mode.client && (clientWidth <= 0 || clientWidth > MAX_DIMENSION ||
                clientHeight <= 0 || clientHeight > MAX_DIMENSION)) {
            throw new IllegalArgumentException("Client display dimensions must be between 1 and " + MAX_DIMENSION);
        }
        return "sunshineSuperScreen=1&superScreenMode=" + mode.name() +
                "&superScreenWidth=" + (mode == Mode.client ? clientWidth : width) +
                "&superScreenHeight=" + (mode == Mode.client ? clientHeight : height) +
                "&superScreenHz=" + hz;
    }
}
