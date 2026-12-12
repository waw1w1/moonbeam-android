package com.limelight.binding.video;

import android.graphics.Bitmap;
import android.graphics.BitmapShader;
import android.graphics.Canvas;
import android.graphics.Paint;
import android.graphics.Rect;
import android.graphics.Shader;
import android.os.Build;

import com.limelight.binding.video.AdaptiveImage.Region;

import java.util.ArrayList;

/** Built off the UI thread. Solid areas never allocate a screen-sized bitmap.
 * Small nearby patches share a draw, even when separated by transparent gaps. */
final class AdaptiveDrawing {
    private static final int SIDE = 256;
    final AdaptiveImage image;
    private final ArrayList<Region> fills = new ArrayList<>();
    private ArrayList<Pattern> patterns;
    private final Bitmap atlas;
    private final Rect[] sources, destinations;
    private final int dx, dy;

    AdaptiveDrawing(AdaptiveImage image, AdaptiveDrawing reference) {
        this.image = image;
        int bitmaps = 0;
        for (Region r : image.regions) {
            if (r.pixels == null) addFill(r);
            else if (r.isBitmap()) bitmaps++;
            else {
                if (patterns == null) patterns = new ArrayList<>();
                patterns.add(new Pattern(r, reference));
            }
        }
        if (bitmaps == 0) {
            atlas = null;
            sources = destinations = null;
            dx = dy = 0;
            return;
        }
        // Moving the same cursor (or group of patches) needs no new upload.
        if (reference != null && reference.atlas != null) {
            Region first = firstBitmap(image), old = firstBitmap(reference.image);
            int x = first.x - old.x, y = first.y - old.y;
            if (isTranslation(reference.image, x, y)) {
                atlas = reference.atlas;
                sources = reference.sources;
                destinations = reference.destinations;
                dx = reference.dx + x;
                dy = reference.dy + y;
                return;
            }
        }
        dx = dy = 0;

        ArrayList<Group> groups = new ArrayList<>();
        for (Region r : image.regions) {
            if (!r.isBitmap()) continue;
            for (int y = r.y; y < r.y + r.h; y += SIDE) {
                for (int x = r.x; x < r.x + r.w; x += SIDE) {
                    Piece piece = new Piece(r, x, y);
                    int i = groups.size() - 1;
                    while (i >= 0 && !groups.get(i).append(piece)) i--;
                    if (i < 0) groups.add(new Group(piece));
                }
            }
        }

        // Pack groups into power-of-two-height shelves. Bounded by the
        // 16K-pixel protocol budget, independent of desktop resolution.
        int[] nextX = new int[9], rowY = new int[9];
        int width = 0, height = 0;
        sources = new Rect[groups.size()];
        destinations = new Rect[groups.size()];
        for (int i = 0; i < groups.size(); i++) {
            Group g = groups.get(i);
            int w = g.right - g.left, h = g.bottom - g.top;
            int shelf = 32 - Integer.numberOfLeadingZeros(h - 1);
            if (nextX[shelf] == 0 || nextX[shelf] + w > SIDE) {
                nextX[shelf] = 0;
                rowY[shelf] = height;
                height += 1 << shelf;
            }
            int x = nextX[shelf], y = rowY[shelf];
            nextX[shelf] += w;
            width = Math.max(width, x + w);
            sources[i] = new Rect(x, y, x + w, y + h);
            destinations[i] = new Rect(g.left, g.top, g.right, g.bottom);
        }
        int[] pixels = new int[width * height];
        for (int i = 0; i < groups.size(); i++) {
            Group g = groups.get(i);
            for (Piece p = g.head; p != null; p = p.next) {
                int src = (p.y - p.region.y) * p.region.w + p.x - p.region.x;
                int dst = (sources[i].top + p.y - g.top) * width + sources[i].left + p.x - g.left;
                for (int row = 0; row < p.h; row++) {
                    System.arraycopy(p.region.pixels, src, pixels, dst, p.w);
                    src += p.region.w;
                    dst += width;
                }
            }
        }
        atlas = Bitmap.createBitmap(pixels, width, height, Bitmap.Config.ARGB_8888);
    }

    boolean hasReferences() {
        return atlas != null || image.cachePatterns;
    }

    // Construct both texture and paint on the update worker. A private paint
    // prevents the repeating shader from affecting solid fills or the atlas.
    private static final class Pattern {
        final Region region;
        final Paint paint = new Paint();

        final BitmapShader shader;

        Pattern(Region region, AdaptiveDrawing reference) {
            this.region = region;
            shader = texture(region, reference);
            paint.setFilterBitmap(false);
            paint.setAntiAlias(false);
            paint.setShader(shader);
        }

        private static BitmapShader texture(Region region, AdaptiveDrawing reference) {
            // Only op 6 shares the decoded pixel array. The shader's matrix
            // never changes: draw() translates the canvas for each rectangle.
            if (reference != null && reference.patterns != null) {
                for (Pattern old : reference.patterns) {
                    if (old.region.pixels == region.pixels) return old.shader;
                }
            }
            Bitmap tile = Bitmap.createBitmap(region.pixels, region.patternWidth,
                    region.patternHeight(), Bitmap.Config.ARGB_8888);
            BitmapShader shader = new BitmapShader(tile, Shader.TileMode.REPEAT, Shader.TileMode.REPEAT);
            if (Build.VERSION.SDK_INT >= 33) shader.setFilterMode(BitmapShader.FILTER_MODE_NEAREST);
            return shader;
        }

        void draw(Canvas canvas) {
            // The tile starts at the region's top left, before the existing
            // video-to-view transform. drawRect clips the partial final tile.
            int save = canvas.save();
            canvas.translate(region.x, region.y);
            canvas.drawRect(0, 0, region.w, region.h, paint);
            canvas.restoreToCount(save);
        }
    }

    private static Region firstBitmap(AdaptiveImage image) {
        for (Region r : image.regions) if (r.isBitmap()) return r;
        throw new IllegalStateException("Missing bitmap");
    }

    private boolean isTranslation(AdaptiveImage old, int x, int y) {
        int j = 0;
        for (Region r : image.regions) {
            if (!r.isBitmap()) continue;
            while (j < old.regions.length && !old.regions[j].isBitmap()) j++;
            if (j == old.regions.length) return false;
            Region source = old.regions[j++];
            if (r.pixels != source.pixels || r.x != source.x + x || r.y != source.y + y) return false;
        }
        while (j < old.regions.length) if (old.regions[j++].isBitmap()) return false;
        return true;
    }

    private void addFill(Region r) {
        for (int i = fills.size() - 1; i >= 0; i--) {
            Region f = fills.get(i);
            if (f.color != r.color) continue;
            if (f.y == r.y && f.h == r.h && (f.x + f.w == r.x || r.x + r.w == f.x))
                r = new Region(Math.min(f.x, r.x), r.y, f.w + r.w, r.h, r.color, null);
            else if (f.x == r.x && f.w == r.w && (f.y + f.h == r.y || r.y + r.h == f.y))
                r = new Region(r.x, Math.min(f.y, r.y), r.w, f.h + r.h, r.color, null);
            else continue;
            fills.remove(i);
        }
        fills.add(r);
    }

    void draw(Canvas canvas, Paint paint) {
        for (int i = 0; i < fills.size(); i++) {
            Region r = fills.get(i);
            paint.setColor(r.color);
            canvas.drawRect(r.x, r.y, r.x + r.w, r.y + r.h, paint);
        }
        if (patterns != null) {
            for (int i = 0; i < patterns.size(); i++) patterns.get(i).draw(canvas);
        }
        if (atlas != null) {
            canvas.translate(dx, dy);
            for (int i = 0; i < sources.length; i++)
                canvas.drawBitmap(atlas, sources[i], destinations[i], paint);
        }
    }

    private static final class Piece {
        final Region region;
        final int x, y, w, h;
        Piece next;
        Piece(Region region, int x, int y) {
            this.region = region;
            this.x = x;
            this.y = y;
            w = Math.min(SIDE, region.x + region.w - x);
            h = Math.min(SIDE, region.y + region.h - y);
        }
    }

    private static final class Group {
        int left, top, right, bottom, budget;
        Piece head;
        Group(Piece p) {
            left = right = p.x;
            top = bottom = p.y;
            append(p);
        }

        boolean append(Piece p) {
            int l = Math.min(left, p.x), t = Math.min(top, p.y);
            int r = Math.max(right, p.x + p.w), b = Math.max(bottom, p.y + p.h);
            int limit = budget + 2 * p.w * p.h + 64;
            if (r - l > SIDE || b - t > SIDE || (r - l) * (b - t) > limit) return false;
            left = l;
            top = t;
            right = r;
            bottom = b;
            budget = limit;
            p.next = head;
            head = p;
            return true;
        }
    }
}
