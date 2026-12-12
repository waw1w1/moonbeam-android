package com.limelight.binding.video;

import java.nio.ByteBuffer;
import java.util.zip.DataFormatException;

/** Decoded rectangles stay in wire order for references. Pixel arrays are
 * immutable and shared directly, never through a chain of previous images. */
final class AdaptiveImage {
    static final class Region {
        final int x, y, w, h, color;
        final int[] pixels;

        Region(int x, int y, int w, int h, int color, int[] pixels) {
            this.x = x;
            this.y = y;
            this.w = w;
            this.h = h;
            this.color = color;
            this.pixels = pixels;
        }
    }

    final Region[] regions;

    AdaptiveImage(AdaptiveUpdate update, AdaptiveImage reference, int width, int height)
            throws DataFormatException {
        ByteBuffer body = update.body();
        regions = new Region[update.rectCount];
        int budget = 16384;
        boolean referenced = false;
        for (int i = 0; i < regions.length; i++) {
            if (body.remaining() < 9) throw new DataFormatException("region prefix");
            int x = body.getChar(), y = body.getChar(), w = body.getChar(), h = body.getChar();
            int op = body.get() & 255;
            if (w == 0 || h == 0 || x + w > width || y + h > height || op < 1 || op > 4)
                throw new DataFormatException("region");
            for (int j = 0; j < i; j++) {
                Region other = regions[j];
                if (x < other.x + other.w && other.x < x + w && y < other.y + other.h && other.y < y + h)
                    throw new DataFormatException("overlap");
            }
            if (op == 1) {
                if (body.remaining() < 3) throw new DataFormatException("fill");
                int color = 0xff000000 | (body.getChar() << 8) | (body.get() & 255);
                regions[i] = new Region(x, y, w, h, color, null);
                continue;
            }

            if ((long)w * h > budget) throw new DataFormatException("pixel budget");
            budget -= w * h;
            int[] previous = null;
            if (op == 3 || op == 4) {
                if (body.remaining() < 2 || reference == null) throw new DataFormatException("reference");
                int index = body.getChar();
                if (index >= reference.regions.length) throw new DataFormatException("index");
                Region source = reference.regions[index];
                if (source.pixels == null || source.w != w || source.h != h)
                    throw new DataFormatException("reference size");
                previous = source.pixels;
                referenced = true;
            }
            int[] pixels = previous;
            if (op != 3) {
                if (body.remaining() < w * h * 4) throw new DataFormatException("bitmap");
                pixels = new int[w * h];
                for (int j = 0; j < pixels.length; j++) {
                    int argb = Integer.rotateRight(body.getInt(), 8);
                    if (previous != null) argb = addBytes(previous[j], argb);
                    if (argb != 0 && (argb >>> 24) != 255) throw new DataFormatException("alpha");
                    pixels[j] = argb;
                }
            }
            regions[i] = new Region(x, y, w, h, 0, pixels);
        }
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
