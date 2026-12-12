package com.limelight.ui.stream;

/** The stream UI also receives a first-frame notification for its transition. */
public interface StreamTelemetryListener {
    void onStreamTelemetry(StreamTelemetry telemetry);

    void onReceiveRate(float mbps);

    void onFirstFrameRendered();
}
