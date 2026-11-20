package com.limelight.ui.stream;

import com.limelight.binding.video.PerfOverlayListener;

/** The stream UI also receives a first-frame notification for its transition. */
public interface StreamTelemetryListener extends PerfOverlayListener {
    void onStreamTelemetry(StreamTelemetry telemetry);

    void onFirstFrameRendered();
}
