package com.limelight.binding.video;

import java.nio.ByteBuffer;
import java.util.zip.DataFormatException;

/** Decoded rectangles stay in wire order for references. Pixel arrays are
 * immutable and shared directly, never through a chain of previous images. */
final class AdaptiveImage {
    static final class Region {
        final int x, y, w, h, color, patternWidth;
        final int[] pixels;

        Region(int x, int y, int w, int h, int color, int[] pixels) {
            this(x, y, w, h, color, pixels, 0);
        }

        private Region(int x, int y, int w, int h, int color, int[] pixels, int patternWidth) {
            this.patternWidth = patternWidth;
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.color = color;
            this.pixels = pixels;
        }

        boolean isBitmap() {
            return pixels != null && patternWidth == 0;
        }

        int patternHeight() {
            return pixels.length / patternWidth;
        }

        // Delta prediction uses the old image at this desktop coordinate.
        // A repeated tile stops at the old rectangle, even at cropped edges.
        int predict(int screenX, int screenY) {
            int sx = screenX - x, sy = screenY - y;
            if (sx < 0 || sx >= w || sy < 0 || sy >= h) return 0;
            return pixels[(sy % patternHeight()) * patternWidth + sx % patternWidth];
        }
    }

    final Region[] regions;
    final boolean hdr, cachePatterns, reusable;

    AdaptiveImage(AdaptiveUpdate update, AdaptiveImage reference, int width, int height)
            throws DataFormatException {
        hdr = update.hdr;
        if (reference != null && reference.hdr != hdr) throw new DataFormatException("colour mode");
        ByteBuffer body = update.body();
        regions = new Region[update.rectCount];
        int budget = 16384, patterns = 0;
        boolean referenced = update.foreground, bitmaps = false;
        int maxOp = update.patternReferences ? 7 : update.version >= 3 ? 5 : 4;
        for (int i = 0; i < regions.length; i++) {
            if (body.remaining() < 9) throw new DataFormatException("region prefix");
            int x = body.getChar(), y = body.getChar(), w = body.getChar(), h = body.getChar();
            int op = body.get() & 255;
            if (w == 0 || h == 0 || x + w > width || y + h > height ||
                    op < 1 || op > maxOp)
                throw new DataFormatException("region");
            for (int j = 0; j < i; j++) {
                Region other = regions[j];
                if (x < other.x + other.w && other.x < x + w && y < other.y + other.h && other.y < y + h)
                    throw new DataFormatException("overlap");
            }
            if (op == 1) {
                if (body.remaining() < (hdr ? 4 : 3)) throw new DataFormatException("fill");
                int color = hdr ? Integer.reverseBytes(body.getInt()) :
                        0xff000000 | (body.getChar() << 8) | (body.get() & 255);
                if (hdr && color >>> 30 != 3) throw new DataFormatException("fill alpha");
                regions[i] = new Region(x, y, w, h, color, null);
                continue;
            }

            Region previous = null;
            if (op == 3 || op == 4 || op == 6 || op == 7) {
                if (body.remaining() < 2 || reference == null) throw new DataFormatException("reference");
                int index = body.getChar();
                if (index >= reference.regions.length) throw new DataFormatException("index");
                previous = reference.regions[index];
                if (op >= 6) {
                    if (previous.patternWidth == 0) throw new DataFormatException("expected pattern");
                } else if (!previous.isBitmap() || previous.w != w || previous.h != h) {
                    throw new DataFormatException("expected matching bitmap");
                }
                referenced = true;
            }

            if (op < 5) bitmaps = true;
            int sourceW = w, sourceH = h;
            if (op >= 5) {
                if (++patterns > 32) throw new DataFormatException("pattern count");
                if (op == 6) {
                    sourceW = previous.patternWidth;
                    sourceH = previous.patternHeight();
                } else {
                    if (body.remaining() < 4) throw new DataFormatException("pattern size");
                    sourceW = body.getChar();
                    sourceH = body.getChar();
                }
                if (sourceW == 0 || sourceW > Math.min(w, 2048) ||
                        sourceH == 0 || sourceH > Math.min(h, 2048) || (sourceW == w && sourceH == h))
                    throw new DataFormatException("pattern dimensions");
            }
            // Charge the stored texels, never the repeated desktop area.
            if ((long)sourceW * sourceH > budget) throw new DataFormatException("pixel budget");
            int sourcePixels = sourceW * sourceH;
            budget -= sourcePixels;
            int[] pixels;
            if (op == 3 || op == 6) {
                // Already validated when the referenced snapshot was decoded.
                pixels = previous.pixels;
            } else {
                if (body.remaining() < sourcePixels * 4) throw new DataFormatException("bitmap");
                pixels = new int[sourcePixels];
                for (int j = 0; j < pixels.length; j++) {
                    // Keep PQ samples packed as R10G10B10A2. Deltas operate on
                    // four independent bytes, even across a 10-bit channel boundary.
                    int pixel = hdr ? Integer.reverseBytes(body.getInt()) : Integer.rotateRight(body.getInt(), 8);
                    if (op == 4) pixel = addBytes(previous.pixels[j], pixel);
                    if (op == 7) {
                        int prediction = previous.predict(x + j % sourceW, y + j / sourceW);
                        pixel = addBytes(prediction, pixel);
                    }
                    if (pixel != 0 && (hdr ? pixel >>> 30 != 3 : pixel >>> 24 != 255))
                        throw new DataFormatException("alpha");
                    pixels[j] = pixel;
                }
            }
            regions[i] = new Region(x, y, w, h, 0, pixels, op >= 5 ? sourceW : 0);
        }
        cachePatterns = update.patternReferences && patterns != 0;
        reusable = bitmaps || cachePatterns;
        if (body.hasRemaining() || referenced != (update.reference != 0))
            throw new DataFormatException("trailing data or unused reference");
    }

    private static int addBytes(int original, int delta) {
        // Add modulo 256 without leaking carries into neighbouring channels.
        int mask = 0x00ff00ff;
        int low = ((original & mask) + (delta & mask)) & mask;
        int high = ((original & ~mask) + (delta & ~mask)) & ~mask;
        return low | high;
    }
}
