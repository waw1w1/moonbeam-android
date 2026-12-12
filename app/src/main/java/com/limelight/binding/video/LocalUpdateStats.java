package com.limelight.binding.video;

import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;

/** Per-session 0x5516 counters. Only the reporter drains and sorts samples. */
final class LocalUpdateStats {
    final AtomicInteger received = new AtomicInteger();
    final AtomicInteger replaced = new AtomicInteger();
    final AtomicInteger applied = new AtomicInteger();
    final AtomicInteger ready = new AtomicInteger();
    final AtomicInteger resets = new AtomicInteger();
    final Latency patches = new Latency();
    final Latency video = new Latency();
    private int sequence;

    // One producer (main looper), one consumer (reporter). Keep a bounded
    // sample set even if the background reporter is suspended for seconds.
    static final class Latency {
        private final int[] ring = new int[1024];
        private final int[] scratch = new int[ring.length];
        private volatile int read, write;
        private final AtomicInteger unsampled = new AtomicInteger();

        void add(long nanos) {
            int end = write;
            if (nanos < 0 || end - read >= ring.length) {
                // A delayed reporter or an invalid device timestamp must not
                // reduce the number of real commits reported to the host.
                unsampled.incrementAndGet();
                return;
            }
            ring[end & (ring.length - 1)] = (int)Math.min(Integer.MAX_VALUE, nanos / 1000);
            write = end + 1;
        }

        void drain(int[] fields, int countIndex, int meanIndex) {
            int start = read, end = write;
            int count = end - start;
            fields[countIndex] = count + unsampled.getAndSet(0);
            if (count == 0) return;
            long sum = 0;
            for (int i = 0; i < count; i++) {
                scratch[i] = ring[(start + i) & (ring.length - 1)];
                sum += scratch[i];
            }
            read = end;
            Arrays.sort(scratch, 0, count);
            fields[meanIndex] = (int)((sum + count / 2) / count);
            fields[meanIndex + 1] = scratch[(95 * count - 1) / 100];
        }
    }

    int[] snapshot(int windowMs, int drawn) {
        int[] fields = { 1, ++sequence, windowMs, received.getAndSet(0), drawn, 0,
                applied.getAndSet(0), ready.getAndSet(0), resets.getAndSet(0),
                -1, 0, 0, 0, 0, 0, replaced.getAndSet(0) };
        patches.drain(fields, 5, 10);
        video.drain(fields, 12, 13);
        return fields;
    }
}
