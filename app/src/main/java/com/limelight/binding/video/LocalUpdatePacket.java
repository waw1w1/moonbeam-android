package com.limelight.binding.video;

import java.nio.ByteBuffer;
import java.util.zip.DataFormatException;
import java.util.zip.Inflater;

/** One independent snapshot. All positions are in visible video pixels. */
final class LocalUpdatePacket {
    static final int TILE = 16;
    private static final int TILE_BYTES = 4 + TILE * TILE * 4;
    private static final int MAX_TILES = 96;
    final int sequence, base;
    final int[] x, y, pixels;

    static boolean newer(int candidate, int previous) {
        return candidate - previous > 0;
    }

    private LocalUpdatePacket(int sequence, int base, int count) {
        this.sequence = sequence;
        this.base = base;
        x = new int[count];
        y = new int[count];
        pixels = new int[count * TILE * TILE];
    }

    static LocalUpdatePacket decode(byte[] packet, int width, int height) throws DataFormatException {
        if (packet.length < 20 || packet.length > 1100) throw new DataFormatException("size");
        ByteBuffer header = ByteBuffer.wrap(packet);
        int version = header.getInt(), sequence = header.getInt(), base = header.getInt();
        int w = header.getChar(), h = header.getChar(), count = header.getChar();
        if (version != 1 || sequence == 0 || base == 0 || w != width || h != height ||
                count > MAX_TILES || header.getChar() != 0) throw new DataFormatException("header");
        LocalUpdatePacket result = new LocalUpdatePacket(sequence, base, count);
        if (count == 0) {
            if (header.hasRemaining()) throw new DataFormatException("clear");
            return result;
        }

        ByteBuffer tiles = inflate(packet, 20, count * TILE_BYTES);
        for (int i = 0; i < count; i++) {
            int x = result.x[i] = tiles.getChar(), y = result.y[i] = tiles.getChar();
            if (((x | y) & 15) != 0 || x >= w || y >= h ||
                    (i > 0 && (y < result.y[i - 1] || (y == result.y[i - 1] && x <= result.x[i - 1]))))
                throw new DataFormatException("position");
            for (int j = 0; j < TILE * TILE; j++) {
                int rgba = tiles.getInt();
                if (rgba == 0) continue;
                if ((rgba & 255) != 255 || x + j % TILE >= w || y + j / TILE >= h)
                    throw new DataFormatException("pixel");
                result.pixels[i * TILE * TILE + j] = Integer.rotateRight(rgba, 8);
            }
        }
        return result;
    }

    // Callers validate the expected size against the format's decoded limit.
    static ByteBuffer inflate(byte[] packet, int offset, int expected) throws DataFormatException {
        byte[] data = new byte[expected + 1]; // Detect excess output too.
        Inflater inflater = new Inflater();
        try {
            inflater.setInput(packet, offset, packet.length - offset);
            int size = 0;
            while (!inflater.finished() && size < data.length) {
                int n = inflater.inflate(data, size, data.length - size);
                if (n == 0) break;
                size += n;
            }
            if (!inflater.finished() || size != expected || inflater.getRemaining() != 0)
                throw new DataFormatException("zlib");
            return ByteBuffer.wrap(data, 0, size);
        } finally {
            inflater.end();
        }
    }
}
