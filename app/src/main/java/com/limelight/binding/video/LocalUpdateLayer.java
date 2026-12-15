package com.limelight.binding.video;

import android.annotation.TargetApi;
import android.graphics.Bitmap;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.view.SurfaceView;
import android.view.View;
import android.widget.FrameLayout;

import java.util.zip.DataFormatException;

import static com.limelight.binding.video.LocalUpdatePacket.TILE;

/** A transparent sibling below input controls. Never reads or replaces the video Surface. */
@TargetApi(29)
final class LocalUpdateLayer extends View {
    private final SurfaceView video;
    private final LocalUpdateSession session;
    private final int width, height;
    private final Paint paint = new Paint();
    private final Rect src = new Rect(), dst = new Rect();
    private HdrUpdateLayer pq;
    private Snapshot snapshot;
    private DrawReceipt pending;

    // Register before traversal so a single static update needs no second
    // draw. A newer snapshot can replace an undrawn one, but cannot cancel
    // confirmation for an earlier frame already submitted to RenderThread.
    private final class DrawReceipt implements Runnable {
        final Runnable callback;
        final long receivedNs, baseWaitNs;
        boolean drawn;

        DrawReceipt(Runnable callback, long baseWaitNs) {
            this.callback = callback;
            this.baseWaitNs = baseWaitNs;
            receivedNs = snapshot == null ? 0 : snapshot.receivedNs;
        }

        @Override public void run() {
            if (!drawn) return;
            if (receivedNs != 0) session.committed(receivedNs, baseWaitNs);
            if (usable()) callback.run();
        }
    }
    private int displayId, rotation;

    static final class Snapshot {
        final int sequence, base;
        final long receivedNs;
        final int[] x, y;
        final Bitmap atlas;
        final AdaptiveImage image, baseImage;
        private final AdaptiveDrawing adaptive, background;

        Snapshot(LocalUpdatePacket packet, long receivedNs) {
            this.receivedNs = receivedNs;
            sequence = packet.sequence;
            base = packet.base;
            image = baseImage = null;
            adaptive = background = null;
            x = packet.x;
            y = packet.y;
            atlas = x.length == 0 ? null : Bitmap.createBitmap(packet.pixels, TILE,
                    TILE * x.length, Bitmap.Config.ARGB_8888);
        }

        Snapshot(AdaptiveUpdate update, Snapshot reference, int width, int height) throws DataFormatException {
            receivedNs = update.firstNs;
            sequence = update.sequence;
            base = update.base;
            // Only the referenced snapshot's own commands are indexable.
            // Flatten the background now: never keep a previous Snapshot or
            // replay its foreground, even when the new foreground is empty.
            AdaptiveImage local = reference == null ? null : reference.image;
            if (update.foreground) {
                if (local == null) throw new DataFormatException("missing background");
                baseImage = reference.baseImage != null ? reference.baseImage : local;
                if (!baseImage.cachePatterns) throw new DataFormatException("background without pattern");
                background = reference.background != null ? reference.background : reference.adaptive;
            } else {
                baseImage = null;
                background = null;
            }
            image = new AdaptiveImage(update, local, width, height);
            // Never turn PQ words into an ARGB_8888 bitmap.
            adaptive = image.hdr ? null : new AdaptiveDrawing(image, reference == null ? null : reference.adaptive);
            atlas = null;
            x = y = null;
        }

        boolean visible() {
            return baseImage != null || (image != null ? image.regions.length != 0 : atlas != null);
        }

        void draw(Canvas canvas, Paint paint, Rect src, Rect dst) {
            if (adaptive != null) {
                if (background != null) {
                    // An atlas translation belongs to its own layer only.
                    int save = canvas.save();
                    background.draw(canvas, paint);
                    canvas.restoreToCount(save);
                }
                adaptive.draw(canvas, paint);
                return;
            }
            for (int i = 0; i < x.length; i++) {
                src.set(0, i * TILE, TILE, (i + 1) * TILE);
                dst.set(x[i], y[i], x[i] + TILE, y[i] + TILE);
                canvas.drawBitmap(atlas, src, dst, paint);
            }
        }
    }

    LocalUpdateLayer(SurfaceView video, int width, int height, LocalUpdateSession session) {
        super(video.getContext());
        this.session = session;
        this.video = video;
        this.width = width;
        this.height = height;
        setImportantForAccessibility(IMPORTANT_FOR_ACCESSIBILITY_NO);
        setFocusable(false);
        setClickable(false);
        paint.setFilterBitmap(false);
        FrameLayout parent = (FrameLayout) video.getParent();
        parent.addView(this, parent.indexOfChild(video) + 1, new FrameLayout.LayoutParams(
                FrameLayout.LayoutParams.MATCH_PARENT, FrameLayout.LayoutParams.MATCH_PARENT));
    }

    boolean bindDisplay(boolean hdr) {
        android.view.Display display = video.getDisplay();
        if (display == null) return false;
        displayId = display.getDisplayId();
        rotation = display.getRotation();
        if (!usable()) return false;
        if (hdr) pq = HdrUpdateLayer.create(video, width, height, session);
        return !hdr || pq != null;
    }

    boolean usable() {
        android.view.Display display = video.getDisplay();
        return (pq == null || pq.usable()) && display != null && display.getDisplayId() == displayId && display.getRotation() == rotation &&
                isShown() && isHardwareAccelerated() && video.isShown() &&
                video.getHolder().getSurface().isValid() && video.getWidth() > 0 && video.getHeight() > 0;
    }

    void replace(Snapshot next, Runnable committed) {
        replace(next, 0, committed);
    }

    void replace(Snapshot next, long baseWaitNs, Runnable committed) {
        if (pq != null) {
            pq.replace(next, baseWaitNs, committed);
            return;
        }
        if (next == null && snapshot == null && committed == null && pending == null) return;
        if (pending != null) {
            getViewTreeObserver().unregisterFrameCommitCallback(pending);
            if (snapshot != null) session.replaced();
        }
        snapshot = next;
        pending = committed == null ? null : new DrawReceipt(committed, baseWaitNs);
        if (pending != null) getViewTreeObserver().registerFrameCommitCallback(pending);
        invalidate();
    }

    void reset() {
        if (pq != null) {
            pq.close();
            pq = null;
        } else replace(null, null);
    }

    void remove() {
        if (getParent() != null) ((FrameLayout) getParent()).removeView(this);
    }

    @Override protected void onDraw(Canvas canvas) {
        if (!canvas.isHardwareAccelerated() || !usable()) return;
        if (snapshot != null && snapshot.visible()) {
            int save = canvas.save();
            canvas.translate(video.getLeft() - getLeft(), video.getTop() - getTop());
            canvas.concat(video.getMatrix());
            canvas.scale((float) video.getWidth() / width, (float) video.getHeight() / height);
            canvas.clipRect(0, 0, width, height);
            snapshot.draw(canvas, paint, src, dst);
            canvas.restoreToCount(save);
        }
        if (pending != null) {
            if (snapshot != null) session.drawn();
            pending.drawn = true;
            pending = null;
        }
    }
}
