package com.limelight.ui.stream;

/** One window of measurements for the current stream. Unavailable values are NaN. */
public final class StreamTelemetry {
    public final float hostMs, networkMs, jitterMs, decodeMs;
    public final float receivedFps, renderedFps, lossPercent, frameTimeMs, localUpdatesPerSecond;
    public final int width, height;
    public final String decoder;

    public StreamTelemetry(float hostMs, float networkMs, float jitterMs, float decodeMs,
                           float receivedFps, float renderedFps, float lossPercent, float frameTimeMs,
                           int width, int height, String decoder, float localUpdatesPerSecond) {
        this.localUpdatesPerSecond = localUpdatesPerSecond;
        this.hostMs = hostMs;
        this.networkMs = networkMs;
        this.jitterMs = jitterMs;
        this.decodeMs = decodeMs;
        this.receivedFps = receivedFps;
        this.renderedFps = renderedFps;
        this.lossPercent = lossPercent;
        this.frameTimeMs = frameTimeMs;
        this.width = width;
        this.height = height;
        this.decoder = decoder;
    }
}
