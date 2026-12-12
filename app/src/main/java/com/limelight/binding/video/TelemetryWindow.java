package com.limelight.binding.video;

import com.limelight.ui.stream.StreamTelemetry;

import java.nio.ByteBuffer;


/** Non-overlapping windows using the same events as the performance overlay. */
final class TelemetryWindow {
    interface Clock { long now(); }
    private final Clock clock;
    private long start, lastReceive = -1, lastRender = -1, decodeMs, maxGap;
    private int sequence, received, rendered, lost, maxLoss, decoded;
    private int hostTenths, hostSamples;

    static final class Sample {
        final StreamTelemetry ui;
        final byte[] payload;

        Sample(StreamTelemetry ui, byte[] payload) {
            this.ui = ui;
            this.payload = payload;
        }
    }

    TelemetryWindow(Clock clock) { this.clock = clock; }

    synchronized void begin(long now) { start = now; }

    synchronized void received(int hostLatency) {
        if (hostLatency > 0) {
            hostTenths += hostLatency;
            hostSamples++;
        }
        received++;
        lastReceive = clock.now();
    }

    synchronized void lost(int count) {
        if (count <= 0) return;
        lost += count;
        maxLoss = Math.max(maxLoss, count);
    }

    synchronized void decoded(long ms) {
        decodeMs += ms;
        decoded++;
    }

    // Renderer output event, not physical panel presentation.
    synchronized void rendered() {
        long now = clock.now();
        if (lastRender >= 0) maxGap = Math.max(maxGap, now - lastRender);
        lastRender = now;
        rendered++;
    }

    private static int scaled(long value, long divisor) {
        return divisor == 0 ? -1 : (int)Math.round(value * 100.0 / divisor);
    }

    synchronized Sample snapshot(long rtt, int drawn, int width, int height, String decoder) {
        long now = clock.now();
        long window = Math.max(1, now - start);
        int total = received + lost;
        // Include an unfinished gap so a frozen stream remains observable.
        long gap = lastRender < 0 ? -1 : Math.max(maxGap, now - lastRender);
        byte[] packet = ByteBuffer.allocate(56)
                .putInt(1).putInt(sequence++).putInt((int)window)
                .putInt(lost).putInt(total)
                .putInt(scaled(received * 1000L, window)).putInt(scaled(rendered * 1000L, window))
                .putInt(scaled(decodeMs, decoded))
                .putInt(rtt == -1 ? -1 : (int)(rtt >>> 32) * 100)
                .putInt(rtt == -1 ? -1 : (int)rtt * 100)
                .putInt(maxLoss).putInt((int)gap).putInt(scaled(lost * 100L, total))
                .putInt(lastReceive < 0 ? -1 : (int)(now - lastReceive)).array();
        float scale = 1000f / window;
        StreamTelemetry ui = new StreamTelemetry(
                hostSamples == 0 ? Float.NaN : hostTenths / (10f * hostSamples),
                rtt == -1 ? Float.NaN : (int)(rtt >>> 32),
                rtt == -1 ? Float.NaN : (int)rtt,
                decoded == 0 ? Float.NaN : (float)decodeMs / decoded,
                received * scale, rendered * scale, total == 0 ? 0f : 100f * lost / total,
                rendered == 0 ? Float.NaN : (float)window / rendered,
                width, height, decoder, drawn < 0 ? Float.NaN : drawn * scale);
        start = now;
        hostTenths = hostSamples = 0;
        received = rendered = lost = maxLoss = decoded = 0;
        decodeMs = maxGap = 0;
        return new Sample(ui, packet);
    }
}
