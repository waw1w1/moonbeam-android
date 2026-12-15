package com.limelight.binding.video;

import android.annotation.SuppressLint;
import android.graphics.Rect;
import android.hardware.HardwareBuffer;
import android.view.Display;
import android.view.Surface;
import android.view.SurfaceControl;
import android.view.SurfaceView;

import androidx.annotation.RequiresApi;

import com.limelight.LimeLog;
import com.limelight.binding.video.AdaptiveImage.Region;
import com.limelight.binding.video.LocalUpdateLayer.Snapshot;

/** Two independent PQ planes below the controls, anchored to the video surface.
 * The worker paints new buffers. Only the main thread owns the surface handles. */
@RequiresApi(29)
final class HdrUpdateLayer {
    private final SurfaceView video;
    private final LocalUpdateSession session;
    private final Rect frame;
    private final SurfaceControl parent;
    private SurfaceControl anchor;
    private Surface surface;
    private long planes;
    private AdaptiveImage shown;
    private Frame queued, painting, submitted;
    private final Runnable stalled;

    private static native long createPlanes(Surface surface);
    private static native void releasePlanes(long planes);
    private static native boolean writePixels(HardwareBuffer buffer, int[] commands, int[][] sources);
    private static native boolean present(long planes, HardwareBuffer root, HardwareBuffer front,
                                          int[] positions, boolean keepRoot, Runnable receipt);

    private HdrUpdateLayer(SurfaceView video, LocalUpdateSession session) {
        this.video = video;
        this.session = session;
        stalled = session::hdrFailed;
        parent = video.getSurfaceControl();
        frame = new Rect(video.getHolder().getSurfaceFrame());
    }

    static HdrUpdateLayer create(SurfaceView video, int width, int height, LocalUpdateSession session) {
        Display display = video.getDisplay();
        if (display == null || !supportsHdr10(display)) return null;
        HdrUpdateLayer layer = new HdrUpdateLayer(video, session);
        try {
            if (layer.open(width, height)) return layer;
        } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
            LimeLog.warning("Cannot create PQ overlay: " + e);
        }
        layer.close();
        return null;
    }

    private static boolean supportsHdr10(Display display) {
        Display.HdrCapabilities caps = display.getHdrCapabilities();
        if (caps != null) for (int type : caps.getSupportedHdrTypes()) {
            if (type == Display.HdrCapabilities.HDR_TYPE_HDR10) return true;
        }
        return false;
    }

    @SuppressWarnings("deprecation")
    private boolean open(int width, int height) {
        if (parent == null || !parent.isValid() || frame.isEmpty()) return false;
        // A separate parent gives both planes video coordinates regardless of
        // decoder padding or rotation. It inherits SurfaceView's scale, position,
        // crop and visibility, including the stream's keyboard translation.
        anchor = new SurfaceControl.Builder().setName("Moonbeam PQ")
                .setParent(parent).setBufferSize(width, height).setOpaque(false).build();
        surface = new Surface(anchor);
        planes = createPlanes(surface);
        if (planes == 0) return false;
        try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
            t.setLayer(anchor, 1).setGeometry(anchor, new Rect(0, 0, width, height), frame, Surface.ROTATION_0)
                    .setVisibility(anchor, true).apply();
        }
        return usable();
    }

    boolean usable() {
        return planes != 0 && anchor.isValid() && surface.isValid() && parent.isValid() &&
                video.getSurfaceControl() == parent && frame.equals(video.getHolder().getSurfaceFrame());
    }

    // A single transparent probe must travel through the same allocation,
    // lock, PQ dataspace and transaction callback path as a real patch.
    // USAGE_COMPOSER_OVERLAY was named in Java in 33. The same NDK usage
    // bit is required by ASurfaceTransaction_setBuffer from API 29 onward.
    @SuppressLint("InlinedApi")
    private static HardwareBuffer paint(AdaptiveImage image, int[] bounds, int offset) {
        int left = 0, top = 0, right = 16, bottom = 16;
        int count = image == null ? 0 : image.regions.length;
        if (image != null) {
            if (count == 0) return null;
            left = top = Integer.MAX_VALUE;
            right = bottom = 0;
            for (Region r : image.regions) {
                left = Math.min(left, r.x);
                top = Math.min(top, r.y);
                right = Math.max(right, r.x + r.w);
                bottom = Math.max(bottom, r.y + r.h);
            }
        }
        bounds[offset] = left;
        bounds[offset + 1] = top;
        bounds[offset + 2] = right;
        bounds[offset + 3] = bottom;
        // A flat colour can cover the entire desktop with a single texel.
        boolean solid = count == 1 && image.regions[0].pixels == null;
        int[] commands = new int[count * 6];
        int[][] sources = new int[count][];
        for (int i = 0, j = 0; i < count; i++) {
            Region r = image.regions[i];
            commands[j++] = r.x - left;
            commands[j++] = r.y - top;
            commands[j++] = solid ? 1 : r.w;
            commands[j++] = solid ? 1 : r.h;
            commands[j++] = r.color;
            commands[j++] = r.isBitmap() ? r.w : r.patternWidth;
            sources[i] = r.pixels;
        }
        long usage = HardwareBuffer.USAGE_CPU_WRITE_OFTEN | HardwareBuffer.USAGE_GPU_SAMPLED_IMAGE |
                HardwareBuffer.USAGE_COMPOSER_OVERLAY;
        if (image == null) usage |= HardwareBuffer.USAGE_CPU_READ_OFTEN;
        HardwareBuffer buffer = HardwareBuffer.create(solid ? 1 : right - left, solid ? 1 : bottom - top,
                HardwareBuffer.RGBA_1010102, 1, usage);
        try {
            if (!writePixels(buffer, commands, sources)) throw new IllegalStateException("PQ buffer write");
            return buffer;
        } catch (Throwable t) {
            buffer.close();
            throw t;
        }
    }

    private final class Frame implements Runnable {
        final Snapshot snapshot;
        final long baseWaitNs;
        final Runnable committed;
        final int[] bounds = new int[8];
        final AdaptiveImage root;
        HardwareBuffer bottom, top;
        boolean keepRoot, prepared;

        Frame(Snapshot snapshot, long baseWaitNs, Runnable committed) {
            this.snapshot = snapshot;
            this.baseWaitNs = baseWaitNs;
            this.committed = committed;
            root = snapshot == null ? null : snapshot.baseImage != null ? snapshot.baseImage : snapshot.image;
        }

        void prepare() {
            try {
                if (!keepRoot) bottom = paint(root, bounds, 0);
                if (snapshot != null && snapshot.baseImage != null) top = paint(snapshot.image, bounds, 4);
            } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
                release();
                LimeLog.warning("Cannot prepare PQ overlay: " + e);
                session.main.post(() -> {
                    if (painting == this) session.hdrFailed();
                });
                return;
            }
            session.main.post(() -> {
                if (painting != this) release();
                else {
                    prepared = true;
                    pump();
                }
            });
        }

        void release() {
            if (bottom != null) bottom.close();
            if (top != null) top.close();
            bottom = top = null;
        }

        // Called on a compositor thread, possibly after the stream has ended.
        @Override public void run() {
            session.main.post(() -> {
                if (submitted != this) return;
                submitted = null;
                session.main.removeCallbacks(stalled);
                if (!session.canDrawHdr()) return;
                if (!usable()) {
                    session.reset();
                    return;
                }
                if (snapshot != null) {
                    session.drawn();
                    session.committed(snapshot.receivedNs, baseWaitNs);
                }
                committed.run();
                pump();
            });
        }
    }

    // Never overwrite a submitted buffer before its commit. While waiting,
    // prepare at most one successor and coalesce further moves without drawing.
    private void pump() {
        if (!session.canDrawHdr()) {
            discard();
            return;
        }
        if (submitted == null && painting != null && painting.prepared) {
            Frame f = painting;
            painting = null;
            submitted = f;
            try {
                if (!usable() || !present(planes, f.bottom, f.top, f.bounds, f.keepRoot, f)) {
                    session.hdrFailed();
                    return;
                }
                shown = f.root;
                session.main.postDelayed(stalled, LocalUpdateSession.WAIT_MS);
            } catch (RuntimeException | LinkageError | OutOfMemoryError e) {
                session.hdrFailed();
                return;
            } finally {
                // The applied transaction holds its own buffer references.
                f.release();
            }
        }
        if (painting == null && queued != null) {
            painting = queued;
            queued = null;
            painting.keepRoot = shown != null && painting.root == shown;
            session.worker.post(painting::prepare);
        }
    }

    void replace(Snapshot next, long baseWaitNs, Runnable committed) {
        if (next == null && committed == null) {
            discard();
            if (!present(planes, null, null, null, false, null)) session.hdrFailed();
            return;
        }
        if (queued != null) session.replaced();
        queued = new Frame(next, baseWaitNs, committed);
        pump();
    }

    private void discard() {
        session.main.removeCallbacks(stalled);
        shown = null;
        if (painting != null && painting.prepared) painting.release();
        painting = submitted = queued = null;
    }

    void close() {
        discard();
        if (anchor != null) {
            try (SurfaceControl.Transaction t = new SurfaceControl.Transaction()) {
                t.reparent(anchor, null).apply();
            } catch (RuntimeException ignored) {
                // The parent SurfaceView may have already been destroyed.
            }
            anchor.release();
        }
        if (planes != 0) releasePlanes(planes);
        planes = 0;
        if (surface != null) surface.release();
    }
}
