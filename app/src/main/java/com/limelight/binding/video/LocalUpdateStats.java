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
    final boolean timing;
    final Latency patches;
    final Latency video = new Latency(false);
    private int sequence;

    LocalUpdateStats(int version) {
        timing = version == 2;
        patches = new Latency(timing);
    }

    // One producer (main looper), one consumer (reporter). Keep a bounded
    // sample set even if the background reporter is suspended for seconds.
    static final class Latency {
        private final int[] ring = new int[1024];
        private final int[] scratch = new int[ring.length];
        private final int[] adjusted;
        private volatile int read, write;
        private final AtomicInteger unsampled = new AtomicInteger();

        Latency(boolean timing) {
            adjusted = timing ? new int[ring.length] : null;
        }

        void add(long nanos) {
            add(nanos, 0);
        }

        void add(long nanos, long baseWaitNs) {
            int end = write;
            if (nanos < 0 || end - read >= ring.length) {
                // A delayed reporter or an invalid device timestamp must not
                // reduce the number of real commits reported to the host.
                unsampled.incrementAndGet();
                return;
            }
            int slot = end & (ring.length - 1);
            ring[slot] = (int)Math.min(Integer.MAX_VALUE, nanos / 1000);
            if (adjusted != null) {
                long net = baseWaitNs > 0 && baseWaitNs <= nanos ? nanos - baseWaitNs : nanos;
                adjusted[slot] = (int)Math.min(Integer.MAX_VALUE, net / 1000);
            }
            // One publication for both values; no independent window cuts.
            write = end + 1;
        }

        void drain(int[] fields, int countIndex, int meanIndex) {
            int start = read, end = write;
            int count = end - start;
            fields[countIndex] = count + unsampled.getAndSet(0);
            if (count == 0) return;
            // Reuse the reporter's scratch space. Don't release the slots
            // until both distributions have consumed the same range.
            if (adjusted != null) summarize(adjusted, start, count, fields, 6);
            summarize(ring, start, count, fields, meanIndex);
            read = end;
        }

        private void summarize(int[] samples, int start, int count, int[] fields, int meanIndex) {
            long sum = 0;
            for (int i = 0; i < count; i++) {
                scratch[i] = samples[(start + i) & (ring.length - 1)];
                sum += scratch[i];
            }
            Arrays.sort(scratch, 0, count);
            fields[meanIndex] = (int)((sum + count / 2) / count);
            fields[meanIndex + 1] = scratch[(95 * count - 1) / 100];
        }
    }

    int[] snapshot(int windowMs, int drawn) {
        int[] fields = { timing ? 2 : 1, ++sequence, windowMs, received.getAndSet(0), drawn, 0,
                timing ? 0 : applied.getAndSet(0), timing ? 0 : ready.getAndSet(0), resets.getAndSet(0),
                -1, 0, 0, 0, 0, 0, replaced.getAndSet(0) };
        patches.drain(fields, 5, 10);
        video.drain(fields, 12, 13);
        return fields;
    }
}
