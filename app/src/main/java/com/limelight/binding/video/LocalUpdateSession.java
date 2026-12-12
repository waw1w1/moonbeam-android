package com.limelight.binding.video;

import android.annotation.TargetApi;
import android.media.MediaFormat;
import android.os.Handler;
import android.os.HandlerThread;
import android.os.Looper;
import android.os.SystemClock;
import android.view.SurfaceView;
import android.view.View;

import com.limelight.binding.video.LocalUpdateLayer.Snapshot;
import com.limelight.nvstream.jni.MoonBridge;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.zip.DataFormatException;

import static com.limelight.binding.video.LocalUpdatePacket.newer;

/** Per-connection lifetime. UI owns presentation, worker owns zlib and ENet. */
@TargetApi(29)
final class LocalUpdateSession {
    private static final int READY = 1, APPLIED = 2, RESET = 3;
    private static final int WAIT_MS = 180;
    private final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("LocalUpdates");
    private final Handler worker;
    private final SurfaceView video;
    private final int width, height;
    private final long[] timestamps = new long[128];
    private final int[] frames = new int[128];
    private final AtomicInteger drawn = new AtomicInteger();
    private final AtomicReference<Snapshot> pendingUi = new AtomicReference<>();
    private final LocalUpdateStats stats;
    private final long[] recordedNs;
    private long queuedNs;
    private int cursor;
    private volatile boolean closed, ready, hdr;
    private volatile int generation;
    private volatile long lastOutput;
    private volatile boolean watchOutput;
    private long lastRender;
    private LocalUpdateLayer layer;
    private volatile int displayed, applied;
    private int latest;
    private int decodedSequence; // Worker only.
    private Snapshot future, current;
    private boolean probing;
    private byte[] queued;
    private final View.OnLayoutChangeListener layout = (v, l, t, r, b, ol, ot, or, ob) -> {
        if (l != ol || t != ot || r != or || b != ob) reset();
    };

    LocalUpdateSession(SurfaceView video, int width, int height) {
        this.video = video;
        this.width = width;
        this.height = height;
        stats = MoonBridge.canSendLocalUpdateStats() ? new LocalUpdateStats() : null;
        recordedNs = stats == null ? null : new long[timestamps.length];
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    void drawn() { drawn.incrementAndGet(); }

    void committed(long receivedNs) {
        if (stats != null) stats.patches.add(System.nanoTime() - receivedNs);
    }

    void replaced() {
        if (stats != null) stats.replaced.incrementAndGet();
    }

    // Keep the local UI independent of the host's diagnostic capability.
    int takeDrawn() {
        int count = drawn.getAndSet(0);
        return count > 0 || (ready && !closed) ? count : -1;
    }

    void reportStats(int windowMs, int count) {
        if (stats != null) MoonBridge.sendLocalUpdateStats(stats.snapshot(windowMs, Math.max(0, count)));
    }

    // Record the same unique timestamp handed to MediaCodec. Decoder drops
    // and frame pacing make a FIFO of frame numbers incorrect.
    synchronized void record(long pts, int frame) {
        int slot = cursor++ & 127;
        timestamps[slot] = pts;
        frames[slot] = frame;
        if (stats != null) recordedNs[slot] = System.nanoTime();
    }

    private synchronized int lookup(long pts, long renderNs) {
        for (int i = 1; i <= frames.length; i++) {
            int slot = (cursor - i) & 127;
            if (timestamps[slot] == pts) {
                int frame = frames[slot];
                if (stats != null && frame != 0 && (displayed == 0 || newer(frame, displayed)))
                    stats.video.add(renderNs - recordedNs[slot]);
                return frame;
            }
            if (timestamps[slot] < pts) break;
        }
        return 0;
    }

    void output() {
        lastOutput = SystemClock.uptimeMillis();
        if (watchOutput) {
            watchOutput = false;
            main.postDelayed(outputTimeout, 80);
        }
    }

    void rendered(long pts, long renderNs) {
        if (closed || hdr) return;
        int frame = lookup(pts, renderNs);
        if (frame == 0) {
            if (ready) reset();
            return;
        }
        if (displayed != 0 && !newer(frame, displayed)) return;
        lastRender = SystemClock.uptimeMillis();
        displayed = frame;
        if (layer == null) {
            if (!video.isAttachedToWindow() || !video.isHardwareAccelerated()) return;
            layer = new LocalUpdateLayer(video, width, height, this);
            video.addOnLayoutChangeListener(layout);
        }
        if (current != null) {
            layer.replace(null, null);
            watchOutput = false;
            main.removeCallbacks(outputTimeout);
            current = null;
            applied = 0;
            main.removeCallbacks(commitTimeout);
        }
        if (!ready && !probing && layer.bindDisplay()) {
            probing = true;
            int epoch = generation;
            layer.replace(null, () -> {
                if (closed || epoch != generation || !probing || hdr) return;
                probing = false;
                ready = true;
                main.removeCallbacks(commitTimeout);
                heartbeat.run();
            });
            main.postDelayed(commitTimeout, WAIT_MS);
        }
        if (future != null && !newer(future.base, frame)) {
            Snapshot next = future;
            future = null;
            main.removeCallbacks(baseTimeout);
            if (next.base == frame) show(next);
            else replaced();
        }
    }

    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            if (!ready || closed) return;
            if (!layer.usable() || (lastOutput > lastRender + 10 &&
                    SystemClock.uptimeMillis() - lastRender > WAIT_MS)) {
                reset();
                return;
            }
            send(READY, 0, displayed);
            main.postDelayed(this, 1000);
        }
    };

    // Coalesce before decompression and again before delivery to the UI.
    synchronized void receive(byte[] data) {
        long receivedNs = stats == null ? 0 : System.nanoTime();
        if (stats != null) stats.received.incrementAndGet();
        if (closed || !ready) return;
        int base = data.length >= 12 ? ByteBuffer.wrap(data).getInt(8) : 0;
        if (base != 0 && newer(displayed, base)) {
            replaced();
            return;
        }
        if (queued != null && data.length >= 8 && queued.length >= 8 &&
                !newer(sequence(data), sequence(queued))) {
            if (sequence(data) != sequence(queued)) replaced();
            return;
        }
        if (queued == null) worker.post(decode);
        else replaced();
        queued = data;
        queuedNs = receivedNs;
    }

    private static int sequence(byte[] data) {
        return ByteBuffer.wrap(data).getInt(4);
    }

    private final Runnable decode = this::decodeNext;
    private void decodeNext() {
        byte[] packet;
        long receivedNs;
        int epoch;
        synchronized (this) {
            packet = queued;
            receivedNs = queuedNs;
            queued = null;
            epoch = generation;
        }
        if (packet == null || closed || !ready) return;
        try {
            LocalUpdatePacket parsed = LocalUpdatePacket.decode(packet, width, height);
            if (newer(displayed, parsed.base)) {
                replaced();
                return;
            }
            if (parsed.sequence == applied && parsed.base == displayed) {
                int sequence = parsed.sequence, base = parsed.base;
                if (epoch == generation && ready && !closed)
                    sendNow(APPLIED, sequence, base);
                return;
            }
            // An older datagram may have arrived while the newer one was
            // inflating. Never evict its pending UI delivery in that case.
            if (decodedSequence != 0 && parsed.sequence != decodedSequence &&
                    !newer(parsed.sequence, decodedSequence)) {
                replaced();
                return;
            }
            decodedSequence = parsed.sequence;
            Snapshot update = new Snapshot(parsed, receivedNs);
            Snapshot previous = pendingUi.getAndSet(update);
            if (previous != null && previous.sequence != update.sequence) replaced();
            main.removeCallbacksAndMessages(decode);
            main.postAtTime(() -> {
                if (pendingUi.compareAndSet(update, null) && epoch == generation && ready && !closed)
                    accept(update);
            }, decode, SystemClock.uptimeMillis());
        } catch (DataFormatException | RuntimeException | OutOfMemoryError error) {
            main.post(() -> {
                if (epoch == generation && ready) reset();
            });
        }
    }

    private void accept(Snapshot update) {
        if (newer(displayed, update.base)) {
            replaced();
            return;
        }
        if (update.sequence == applied && update.base == displayed) {
            send(APPLIED, applied, displayed);
            return;
        }
        if (latest != 0 && !newer(update.sequence, latest)) return;
        latest = update.sequence;
        if (future != null) replaced();
        if (update.base == displayed) {
            future = null;
            main.removeCallbacks(baseTimeout);
            show(update);
        } else if (newer(update.base, displayed)) {
            if (future == null) main.postDelayed(baseTimeout, WAIT_MS);
            future = update;
        }
    }

    private void show(Snapshot update) {
        if (!layer.usable()) {
            reset();
            return;
        }
        current = update;
        watchOutput = update.atlas != null;
        int epoch = generation;
        int sequence = update.sequence, base = update.base;
        layer.replace(update, () -> {
            if (closed || !ready || generation != epoch || displayed != base ||
                    (applied != 0 && !newer(sequence, applied))) return;
            if (current != null && current.sequence == sequence) main.removeCallbacks(commitTimeout);
            applied = sequence;
            send(APPLIED, sequence, base);
        });
        main.removeCallbacks(commitTimeout);
        main.postDelayed(commitTimeout, WAIT_MS);
    }

    private final Runnable outputTimeout = () -> {
        if (current != null && current.atlas != null && !watchOutput) reset();
    };
    private final Runnable baseTimeout = this::reset;
    private final Runnable commitTimeout = this::reset;

    private void send(int status, int sequence, int frame) {
        int epoch = generation;
        worker.post(() -> {
            if (status == RESET || (!closed && epoch == generation))
                sendNow(status, sequence, frame);
        });
    }

    private void sendNow(int status, int sequence, int frame) {
        if (stats != null) {
            if (status == APPLIED) stats.applied.incrementAndGet();
            else if (status == READY) stats.ready.incrementAndGet();
            else stats.resets.incrementAndGet();
        }
        MoonBridge.sendLocalUpdateStatus(status, sequence, frame, width, height);
    }

    void setHdr(boolean enabled) {
        hdr = enabled;
        if (enabled) reset();
    }

    void format(MediaFormat format) {
        int w = format.getInteger("crop-right", format.getInteger(MediaFormat.KEY_WIDTH, width) - 1)
                - format.getInteger("crop-left", 0) + 1;
        int h = format.getInteger("crop-bottom", format.getInteger(MediaFormat.KEY_HEIGHT, height) - 1)
                - format.getInteger("crop-top", 0) + 1;
        int transfer = format.getInteger(MediaFormat.KEY_COLOR_TRANSFER, 0);
        if (w != width || h != height || format.getInteger(MediaFormat.KEY_ROTATION, 0) != 0 ||
                transfer == MediaFormat.COLOR_TRANSFER_ST2084 || transfer == MediaFormat.COLOR_TRANSFER_HLG)
            close();
    }

    void reset() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(this::reset);
            return;
        }
        if (closed) return;
        boolean active = ready || probing;
        ready = probing = false;
        synchronized (this) {
            generation++;
            queued = null;
            Arrays.fill(timestamps, 0);
        }
        Snapshot failed = future != null ? future : current;
        if (active) send(RESET, failed != null ? failed.sequence : 0,
                failed != null ? failed.base : displayed);
        clear();
    }

    private void clear() {
        watchOutput = false;
        main.removeCallbacks(outputTimeout);
        main.removeCallbacks(heartbeat);
        main.removeCallbacks(baseTimeout);
        main.removeCallbacks(commitTimeout);
        future = current = null;
        displayed = applied = 0;
        if (layer != null) layer.replace(null, null);
    }

    boolean isClosed() { return closed; }

    void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
        }
        if (ready) send(RESET, 0, 0);
        thread.quitSafely();
        if (Looper.myLooper() == Looper.getMainLooper()) detach();
        else main.post(this::detach);
    }

    private void detach() {
        clear();
        video.removeOnLayoutChangeListener(layout);
        if (layer != null) layer.remove();
    }

    // Control stream teardown follows video stop. No JNI sender may outlive it.
    void join() {
        close();
        boolean interrupted = false;
        while (thread.isAlive()) {
            try { thread.join(); }
            catch (InterruptedException e) { interrupted = true; }
        }
        if (interrupted) Thread.currentThread().interrupt();
    }
}
