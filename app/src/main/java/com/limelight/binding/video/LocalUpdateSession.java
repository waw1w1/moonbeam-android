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
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.atomic.AtomicReference;
import java.util.concurrent.atomic.AtomicReferenceArray;
import java.util.zip.DataFormatException;

import static com.limelight.binding.video.LocalUpdatePacket.newer;

/** Per-connection lifetime. UI owns presentation, worker owns zlib and ENet. */
@TargetApi(29)
final class LocalUpdateSession {
    private static final int READY = 1, APPLIED = 2, RESET = 3, MISSING = 4;
    private static final long REORDER_NS = 6_000_000L;
    static final int WAIT_MS = 180;
    final Handler main = new Handler(Looper.getMainLooper());
    private final HandlerThread thread = new HandlerThread("LocalUpdates");
    final Handler worker;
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
    private static final int BLOCKED = 0, SDR = 1, PQ = 2;
    private final boolean tenBit;
    private final int[] outputColors; // V4 only. Stamp a frame before releasing it to the surface.
    private boolean hostHdr, disabled;
    private int videoColor, targetColor, decodedColor;
    private volatile boolean closed, ready, hdr, switching;
    private volatile int colorEpoch;
    private volatile int generation;
    private volatile long lastOutput;
    // Guarded by timingLock. Replacing a patch must not extend the video deadline.
    private long submittedPts, renderedPts, awaitedPts;
    private boolean overlayVisible;
    private long lastRender;
    private LocalUpdateLayer layer;
    private volatile int displayed, applied;
    private int latest;
    private int decodedSequence; // Worker only.
    private Snapshot future, current;
    private long futureSinceNs; // Main looper only, valid for the current future snapshot.
    private boolean probing;
    private byte[] queued;
    private final AdaptiveUpdate.Assembler assembler;
    private AdaptiveUpdate assembled;
    private boolean checkingFragments;
    private final AtomicBoolean failurePosted = new AtomicBoolean();
    private final AtomicReferenceArray<Snapshot> committedImages = new AtomicReferenceArray<>(8);
    private int cacheCursor;
    private final Object timingLock = new Object();
    private final View.OnLayoutChangeListener layout = (v, l, t, r, b, ol, ot, or, ob) -> {
        if (l != ol || t != ot || r != or || b != ob) reset();
    };

    LocalUpdateSession(SurfaceView video, int width, int height, int patternVersion, boolean tenBit) {
        this.video = video;
        this.width = width;
        this.height = height;
        this.tenBit = tenBit;
        int version = MoonBridge.localUpdateVersion();
        outputColors = version == 4 ? new int[timestamps.length] : null;
        disabled = outputColors != null && tenBit;
        videoColor = targetColor = disabled ? BLOCKED : SDR;
        assembler = version >= 2 ? new AdaptiveUpdate.Assembler(version, patternVersion) : null;
        int statsVersion = MoonBridge.localUpdateStatsVersion();
        stats = statsVersion == 0 ? null : new LocalUpdateStats(statsVersion);
        recordedNs = stats == null ? null : new long[timestamps.length];
        thread.start();
        worker = new Handler(thread.getLooper());
    }

    void drawn() { drawn.incrementAndGet(); }

    void committed(long receivedNs, long baseWaitNs) {
        if (stats != null) stats.patches.add(System.nanoTime() - receivedNs, baseWaitNs);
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
    void record(long pts, int frame) {
        synchronized (timingLock) {
            int slot = cursor++ & 127;
            timestamps[slot] = pts;
            frames[slot] = frame;
            if (outputColors != null) outputColors[slot] = -1;
            if (stats != null) recordedNs[slot] = System.nanoTime();
        }
    }

    void decoded(long pts) {
        if (outputColors == null) return;
        synchronized (timingLock) {
            int slot = lookupSlot(pts);
            if (slot >= 0) outputColors[slot] = colorEpoch;
        }
    }

    private int lookupSlot(long pts) {
        for (int i = 1; i <= frames.length; i++) {
            int slot = (cursor - i) & 127;
            if (timestamps[slot] == pts) return slot;
            if (timestamps[slot] < pts) break;
        }
        return -1;
    }

    void output(long pts) {
        lastOutput = SystemClock.uptimeMillis();
        synchronized (timingLock) {
            submittedPts = pts;
            checkOutputDeadline();
        }
    }

    private void checkOutputDeadline() {
        if (overlayVisible && submittedPts > renderedPts && awaitedPts == 0) {
            awaitedPts = submittedPts;
            main.postDelayed(outputTimeout, 80);
        }
    }

    void rendered(long pts, long renderNs, long callbackNs) {
        if (closed || switching || disabled || (hdr && outputColors == null)) return;
        int frame;
        long inputNs;
        synchronized (timingLock) {
            int slot = lookupSlot(pts);
            if (slot >= 0 && outputColors != null && outputColors[slot] != colorEpoch) return;
            frame = slot < 0 ? 0 : frames[slot];
            inputNs = slot < 0 || stats == null ? 0 : recordedNs[slot];
        }
        if (frame == 0) {
            if (ready) reset();
            return;
        }
        if (displayed != 0 && !newer(frame, displayed)) return;
        if (stats != null) stats.video.add(renderNs - inputNs);
        lastRender = SystemClock.uptimeMillis();
        synchronized (timingLock) {
            renderedPts = pts;
            overlayVisible = false;
            if (awaitedPts != 0 && pts >= awaitedPts) {
                main.removeCallbacks(outputTimeout);
                awaitedPts = 0;
            }
        }
        displayed = frame;
        clearReferences();
        if (layer == null) {
            if (!video.isAttachedToWindow() || !video.isHardwareAccelerated()) return;
            layer = new LocalUpdateLayer(video, width, height, this);
            video.addOnLayoutChangeListener(layout);
        }
        if (current != null) {
            layer.replace(null, null);
            current = null;
            applied = 0;
            main.removeCallbacks(commitTimeout);
        }
        if (!ready && !probing && !disabled) {
            if (!layer.bindDisplay(hdr)) {
                if (hdr) hdrFailed();
                return;
            }
            probing = true;
            int epoch = generation;
            layer.replace(null, () -> {
                if (closed || switching || epoch != generation || !probing || !layer.usable()) return;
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
            if (next.base == frame) {
                // Deduct only the interval after staging and before MediaCodec's
                // render timestamp. Keep callback and UI queue delays.
                long waitNs = pts > 0 && futureSinceNs > 0 && futureSinceNs >= next.receivedNs &&
                        inputNs > 0 && renderNs >= inputNs && renderNs > futureSinceNs &&
                        renderNs <= callbackNs ? renderNs - futureSinceNs : 0;
                show(next, waitNs);
            } else replaced();
            futureSinceNs = 0;
        }
    }

    private final Runnable heartbeat = new Runnable() {
        @Override public void run() {
            if (!ready || closed || switching) return;
            if (!layer.usable() || (lastOutput > lastRender + 10 &&
                    SystemClock.uptimeMillis() - lastRender > WAIT_MS)) {
                reset();
                return;
            }
            send(READY, hdr ? 1 : 0, displayed);
            main.postDelayed(this, 1000);
        }
    };

    private void clearReferences() {
        if (cacheCursor == 0) return;
        for (int i = 0; i < committedImages.length(); i++) committedImages.set(i, null);
        cacheCursor = 0;
    }

    private Snapshot reference(AdaptiveUpdate update) throws DataFormatException {
        if (update.reference == 0) return null;
        for (int i = 0; i < committedImages.length(); i++) {
            Snapshot saved = committedImages.get(i);
            if (saved != null && saved.sequence == update.reference && saved.base == update.base)
                return saved;
        }
        throw new DataFormatException("uncommitted reference");
    }

    private final Runnable checkFragments = this::requestMissing;

    private void requestMissing() {
        int sequence, base, mask, epoch;
        synchronized (this) {
            checkingFragments = false;
            if (!ready || closed) return;
            long now = System.nanoTime();
            AdaptiveUpdate update = assembler.pending(displayed, now);
            if (update == null) return;
            if (now - update.firstNs < REORDER_NS) {
                scheduleCheck(update, now);
                return;
            }
            assembler.markRequested(update);
            sequence = update.sequence;
            base = update.base;
            mask = update.missing;
            epoch = generation;
        }
        if (ready && !closed && !switching && generation == epoch && !newer(displayed, base))
            MoonBridge.sendLocalUpdateStatus(MISSING, sequence, base, mask, 0);
    }

    private void scheduleCheck(AdaptiveUpdate update, long now) {
        if (checkingFragments || update == null) return;
        checkingFragments = true;
        long delayNs = Math.max(0, REORDER_NS - (now - update.firstNs));
        worker.postDelayed(checkFragments, (delayNs + 999_999L) / 1_000_000L);
    }

    // Coalesce before decompression and again before delivery to the UI.
    synchronized void receive(byte[] data) {
        long receivedNs = stats == null && assembler == null ? 0 : System.nanoTime();
        if (assembler != null) {
            if (closed || switching || !ready) return;
            AdaptiveUpdate complete;
            try {
                complete = assembler.receive(data, width, height, displayed, receivedNs, hdr);
            } catch (DataFormatException badPacket) {
                failUpdate(generation, data.length >= 12 ? ByteBuffer.wrap(data).getInt(8) : 0,
                        data.length >= 8 ? sequence(data) : 0);
                return;
            }
            if (complete == null) {
                if (!checkingFragments) scheduleCheck(assembler.pending(displayed, receivedNs), receivedNs);
                return;
            }
            if (stats != null) stats.received.incrementAndGet();
            if (assembled == null) worker.post(decode);
            else if (assembled.sequence != complete.sequence) replaced();
            else return;
            assembled = complete;
            return;
        }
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
        AdaptiveUpdate complete;
        long receivedNs;
        int epoch;
        synchronized (this) {
            packet = queued;
            complete = assembled;
            receivedNs = queuedNs;
            queued = null;
            assembled = null;
            epoch = generation;
        }
        if ((packet == null && complete == null) || closed || switching || !ready) return;
        if (decodedColor != colorEpoch) {
            decodedSequence = 0;
            decodedColor = colorEpoch;
        }
        int base = 0, sequence = 0;
        try {
            LocalUpdatePacket v1 = complete == null ? LocalUpdatePacket.decode(packet, width, height) : null;
            base = complete == null ? v1.base : complete.base;
            sequence = complete == null ? v1.sequence : complete.sequence;
            if (newer(displayed, base)) {
                replaced();
                return;
            }
            if (sequence == applied && base == displayed) {
                if (epoch == generation && ready && !closed && !switching) sendNow(APPLIED, sequence, base);
                return;
            }
            if (decodedSequence != 0 && !newer(sequence, decodedSequence)) {
                if (sequence != decodedSequence) replaced();
                return;
            }
            Snapshot update;
            if (complete != null) {
                update = new Snapshot(complete, reference(complete), width, height);
            } else {
                update = new Snapshot(v1, receivedNs);
            }
            if (epoch != generation || !ready || closed || switching) return;
            decodedSequence = sequence;
            Snapshot previous = pendingUi.getAndSet(update);
            if (previous != null && previous.sequence != update.sequence) replaced();
            main.removeCallbacksAndMessages(decode);
            main.postAtTime(() -> {
                if (pendingUi.compareAndSet(update, null) && epoch == generation && ready && !closed && !switching)
                    accept(update);
            }, decode, SystemClock.uptimeMillis());
        } catch (DataFormatException | RuntimeException | OutOfMemoryError error) {
            failUpdate(epoch, base, sequence);
        }
    }

    private void failUpdate(int epoch, int base, int sequence) {
        if (!failurePosted.compareAndSet(false, true)) return;
        main.post(() -> {
            failurePosted.set(false);
            if (epoch != generation || !ready || closed ||
                    (base != 0 && newer(displayed, base)) ||
                    (sequence != 0 && latest != 0 && !newer(sequence, latest))) return;
            reset(sequence, base, false);
        });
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
            futureSinceNs = 0;
            main.removeCallbacks(baseTimeout);
            show(update, 0);
        } else if (newer(update.base, displayed)) {
            if (future == null) main.postDelayed(baseTimeout, WAIT_MS);
            future = update;
            futureSinceNs = stats != null && stats.timing ? System.nanoTime() : 0;
        }
    }

    private void show(Snapshot update, long baseWaitNs) {
        if (!layer.usable()) {
            reset();
            return;
        }
        current = update;
        synchronized (timingLock) {
            overlayVisible = update.visible();
            checkOutputDeadline();
        }
        int epoch = generation;
        int sequence = update.sequence, base = update.base;
        layer.replace(update, baseWaitNs, () -> {
            if (closed || !ready || switching || generation != epoch || displayed != base ||
                    (applied != 0 && !newer(sequence, applied))) return;
            if (current != null && current.sequence == sequence) main.removeCallbacks(commitTimeout);
            // Publish a reference only after this exact draw has committed.
            if (update.image != null) {
                // Advance even for an unreferenceable update, so only the
                // last eight committed snapshots can remain addressable.
                boolean reusable = update.baseImage != null || update.image.reusable;
                committedImages.set(cacheCursor++ & 7, reusable ? update : null);
            }
            applied = sequence;
            send(APPLIED, sequence, base);
        });
        main.removeCallbacks(commitTimeout);
        main.postDelayed(commitTimeout, WAIT_MS);
    }

    private final Runnable outputTimeout = () -> {
        synchronized (timingLock) {
            awaitedPts = 0;
            if (!overlayVisible || submittedPts <= renderedPts) return;
        }
        reset();
    };
    private final Runnable baseTimeout = this::reset;
    private final Runnable commitTimeout = () -> {
        if (hdr) hdrFailed();
        else reset();
    };

    private void send(int status, int sequence, int frame) {
        int epoch = generation;
        worker.post(() -> {
            if (status == RESET || (!closed && !switching && epoch == generation))
                sendNow(status, sequence, frame);
        });
    }

    private void sendNow(int status, int sequence, int frame) {
        if (stats != null) {
            if (status == RESET) stats.resets.incrementAndGet();
            else if (!stats.timing) {
                if (status == APPLIED) stats.applied.incrementAndGet();
                else if (status == READY) stats.ready.incrementAndGet();
            }
        }
        MoonBridge.sendLocalUpdateStatus(status, sequence, frame, width, height);
    }

    synchronized void setHdr(boolean enabled) {
        if (outputColors == null) {
            hdr = enabled;
            if (enabled) reset();
        } else {
            hostHdr = enabled;
            selectColor();
        }
    }

    // Control and codec callbacks arrive on different threads and in either
    // order. Stop accepting and acknowledging packets as soon as they disagree.
    private void selectColor() {
        int next = hostHdr == (videoColor == PQ) ? videoColor : BLOCKED;
        if (next == targetColor) return;
        targetColor = next;
        switching = true;
        int revision = ++colorEpoch;
        main.post(() -> {
            if (closed || revision != colorEpoch) return;
            // The first frame of the new format may already have been queued.
            // Keep its PTS, but reject every output tagged with the old colour.
            reset(0, 0, true);
            latest = 0;
            hdr = next == PQ;
            disabled = next == BLOCKED;
            synchronized (this) {
                if (revision == colorEpoch) switching = false;
            }
        });
    }

    boolean canDrawHdr() {
        return hdr && !closed && !switching && !disabled;
    }

    void hdrFailed() {
        disabled = true;
        reset();
    }

    void format(MediaFormat format) {
        int w = format.getInteger("crop-right", format.getInteger(MediaFormat.KEY_WIDTH, width) - 1)
                - format.getInteger("crop-left", 0) + 1;
        int h = format.getInteger("crop-bottom", format.getInteger(MediaFormat.KEY_HEIGHT, height) - 1)
                - format.getInteger("crop-top", 0) + 1;
        int transfer = format.getInteger(MediaFormat.KEY_COLOR_TRANSFER, 0);
        if (w != width || h != height || format.getInteger(MediaFormat.KEY_ROTATION, 0) != 0) {
            close();
            return;
        }
        boolean pq = transfer == MediaFormat.COLOR_TRANSFER_ST2084;
        boolean hlg = transfer == MediaFormat.COLOR_TRANSFER_HLG;
        if (outputColors == null) {
            if (pq || hlg) close();
            return;
        }
        int standard = format.getInteger(MediaFormat.KEY_COLOR_STANDARD, 0);
        synchronized (this) {
            if (pq) videoColor = tenBit && standard == MediaFormat.COLOR_STANDARD_BT2020 ? PQ : BLOCKED;
            else videoColor = hlg || (transfer == 0 && standard == MediaFormat.COLOR_STANDARD_BT2020)
                    ? BLOCKED : SDR;
            selectColor();
        }
    }

    void reset() {
        if (Looper.myLooper() != Looper.getMainLooper()) {
            main.post(this::reset);
            return;
        }
        reset(0, 0, false);
    }

    private void discardInput() {
        queued = null;
        assembled = null;
        if (assembler != null) assembler.clear();
        checkingFragments = false;
        worker.removeCallbacks(checkFragments);
    }

    private void reset(int sequence, int base, boolean colorChange) {
        if (closed) return;
        boolean active = ready || probing;
        ready = probing = false;
        synchronized (this) {
            generation++;
            discardInput();
        }
        if (!colorChange) {
            synchronized (timingLock) {
                Arrays.fill(timestamps, 0);
            }
        }
        Snapshot failed = future != null ? future : current;
        if (active) {
            if (sequence != 0 && base != 0) send(RESET, sequence, base);
            else send(RESET, failed != null ? failed.sequence : 0, failed != null ? failed.base : displayed);
        }
        clear();
    }

    private void clear() {
        synchronized (timingLock) {
            submittedPts = renderedPts = awaitedPts = 0;
            overlayVisible = false;
            main.removeCallbacks(outputTimeout);
        }
        main.removeCallbacks(heartbeat);
        main.removeCallbacks(baseTimeout);
        main.removeCallbacks(commitTimeout);
        future = current = null;
        futureSinceNs = 0;
        pendingUi.set(null);
        clearReferences();
        displayed = applied = 0;
        if (layer != null) layer.reset();
    }

    boolean isClosed() { return closed; }

    void close() {
        synchronized (this) {
            if (closed) return;
            closed = true;
            discardInput();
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
