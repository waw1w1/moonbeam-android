package com.limelight.binding.video;

import java.nio.ByteBuffer;


/** Non-overlapping windows using the same events as the performance overlay. */
final class TelemetryWindow {
    interface Clock { long now(); }
    private final Clock clock;
    private long start, lastReceive = -1, lastRender = -1, decodeMs, maxGap;
    private int sequence, received, rendered, lost, maxLoss, decoded;

    TelemetryWindow(Clock clock) { this.clock = clock; }

    synchronized void begin(long now) { start = now; }

    synchronized void received() {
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

    synchronized byte[] snapshot(long rtt) {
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
        start = now;
        received = rendered = lost = maxLoss = decoded = 0;
        decodeMs = maxGap = 0;
        return packet;
    }
}
