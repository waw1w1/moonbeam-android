package com.limelight.binding.video;

import java.nio.ByteBuffer;
import java.util.Arrays;
import java.util.zip.DataFormatException;

import static com.limelight.binding.video.LocalUpdatePacket.newer;

/** One V2–V4 update. The control receiver only retains the authenticated slices.
 * The worker owns a complete set exclusively and performs XOR and inflation. */
final class AdaptiveUpdate {
    private static final int HEADER = 32, MAX_BODY = 12800;
    final int version, sequence, base, reference, rectCount;
    private static final int ZLIB = 1, FOREGROUND = 2, HDR = 4;
    final boolean patternReferences, foreground, hdr;
    final long firstNs;
    private final int flags, rawSize, packedSize, stride, count;
    private final byte[][] parts;
    private boolean requested;
    int missing;

    private AdaptiveUpdate(ByteBuffer h, long now, int patternVersion) throws DataFormatException {
        patternReferences = patternVersion >= 2;
        version = h.getInt(0);
        sequence = h.getInt(4);
        base = h.getInt(8);
        rectCount = h.getChar(16);
        flags = h.getChar(18);
        foreground = (flags & FOREGROUND) != 0;
        hdr = (flags & HDR) != 0;
        reference = h.getInt(20);
        int rawMinusOne = h.getChar(24);
        packedSize = h.getChar(26);
        count = h.getChar(30);
        firstNs = now;
        if (count < 1 || count > 16 || rectCount > 256 || (flags & ~(ZLIB | FOREGROUND | HDR)) != 0 ||
                (hdr && version != 4) || packedSize > MAX_BODY) throw new DataFormatException("limits");
        if (foreground && (patternVersion != 3 || reference == 0))
            throw new DataFormatException("foreground capability or reference");
        if (reference != 0 && (!newer(sequence, reference) || sequence - reference > 8))
            throw new DataFormatException("reference age");
        stride = (packedSize + count - 1) / count;
        if (rectCount == 0) {
            if (packedSize != 0 || rawMinusOne != 0 || (flags & ZLIB) != 0 || (!foreground && reference != 0) ||
                    count != 1 || h.getChar(28) != 0) throw new DataFormatException("clear");
            rawSize = 0;
        } else {
            rawSize = rawMinusOne + 1;
            if (stride > 800 || stride * (count - 1) >= packedSize || rawSize < rectCount * 11 ||
                    ((flags & ZLIB) == 0 && packedSize != rawSize))
                throw new DataFormatException("layout");
        }
        missing = (1 << count) - 1;
        parts = new byte[count + 1][];
    }

    private boolean add(ByteBuffer h) throws DataFormatException {
        int index = h.getChar(28);
        if (base != h.getInt(8) || rectCount != h.getChar(16) || flags != h.getChar(18) ||
                reference != h.getInt(20) || Math.max(0, rawSize - 1) != h.getChar(24) ||
                packedSize != h.getChar(26) || count != h.getChar(30) || index > count ||
                (rectCount == 0 && index != 0)) throw new DataFormatException("fragment header");
        int length = index == count - 1 ? packedSize - index * stride : stride;
        if (h.capacity() != HEADER + length) throw new DataFormatException("fragment length");
        if (parts[index] != null && !Arrays.equals(parts[index], h.array()))
            throw new DataFormatException("conflicting fragment");
        parts[index] = h.array();
        missing &= ~(1 << index);
        return missing == 0 || (parts[count] != null && Integer.bitCount(missing) == 1);
    }

    ByteBuffer body() throws DataFormatException {
        if (count == 1 && missing == 0) {
            return (flags & ZLIB) != 0 ? LocalUpdatePacket.inflate(parts[0], HEADER, rawSize) :
                    ByteBuffer.wrap(parts[0], HEADER, rawSize).slice();
        }
        byte[] packed = new byte[packedSize];
        int absent = Integer.numberOfTrailingZeros(missing);
        for (int i = 0; i < count; i++) {
            if (i != absent) System.arraycopy(parts[i], HEADER, packed, i * stride, parts[i].length - HEADER);
        }
        if (missing != 0) {
            for (int j = 0; j < stride; j++) {
                byte value = parts[count][HEADER + j];
                for (int i = 0; i < count; i++) {
                    if (i != absent && HEADER + j < parts[i].length) value ^= parts[i][HEADER + j];
                }
                int offset = absent * stride + j;
                if (offset < packedSize) packed[offset] = value;
                else if (value != 0) throw new DataFormatException("padding");
            }
        }
        return (flags & ZLIB) != 0 ? LocalUpdatePacket.inflate(packed, 0, rawSize) : ByteBuffer.wrap(packed);
    }

    // Keep a few overlapping updates for reordering. An incomplete higher
    // sequence never invalidates an older, otherwise usable complete image.
    static final class Assembler {
        private final AdaptiveUpdate[] slots = new AdaptiveUpdate[4];
        private final int version, patternVersion;
        private int newestComplete, lastRequest;

        Assembler(int version, int patternVersion) {
            if (version < 2 || version > 4 || (version == 4 && patternVersion != 3))
                throw new IllegalArgumentException("local update version");
            this.version = version;
            this.patternVersion = version >= 3 ? patternVersion : 0;
        }

        void clear() {
            Arrays.fill(slots, null);
            newestComplete = lastRequest = 0;
        }

        AdaptiveUpdate receive(byte[] data, int width, int height, int displayed, long now, boolean hdr)
                throws DataFormatException {
            if (data.length < HEADER || data.length > 832) throw new DataFormatException("fragment size");
            ByteBuffer h = ByteBuffer.wrap(data);
            int sequence = h.getInt(4), base = h.getInt(8);
            if (h.getInt(0) != version || sequence == 0 || base == 0 || h.getChar(12) != width ||
                    h.getChar(14) != height) throw new DataFormatException("canvas");
            // A delayed fragment from the previous transfer mode must not
            // displace an in-flight image or reset the new colour session.
            if (version == 4 && ((h.getChar(18) & HDR) != 0) != hdr) return null;
            if ((displayed != 0 && newer(displayed, base)) ||
                    (newestComplete != 0 && newer(newestComplete, sequence))) return null;
            // Parity arriving after the final data slice is not a retransmission.
            if (sequence == newestComplete && h.getChar(28) == h.getChar(30)) return null;

            int free = -1, oldest = -1, slot = -1;
            for (int i = 0; i < slots.length; i++) {
                AdaptiveUpdate u = slots[i];
                if (u != null && (now - u.firstNs > 100_000_000L ||
                        (displayed != 0 && newer(displayed, u.base)))) slots[i] = u = null;
                if (u == null) free = i;
                else if (u.sequence == sequence) slot = i;
                else if (oldest < 0 || newer(slots[oldest].sequence, u.sequence)) oldest = i;
            }
            if (slot < 0) {
                if (free < 0 && !newer(sequence, slots[oldest].sequence)) return null;
                slot = free >= 0 ? free : oldest;
                slots[slot] = new AdaptiveUpdate(h, now, patternVersion);
            }
            AdaptiveUpdate update = slots[slot];
            if (!update.add(h)) return null;
            newestComplete = sequence;
            for (int i = 0; i < slots.length; i++) {
                if (slots[i] != null && !newer(slots[i].sequence, sequence)) slots[i] = null;
            }
            return update;
        }

        AdaptiveUpdate pending(int displayed, long now) {
            AdaptiveUpdate best = null;
            for (AdaptiveUpdate u : slots) {
                if (u == null || u.count == 1 || u.requested || u.sequence == newestComplete ||
                        (lastRequest != 0 && !newer(u.sequence, lastRequest)) ||
                        (displayed != 0 && newer(displayed, u.base)) || now - u.firstNs > 40_000_000L) continue;
                if (best == null || newer(u.sequence, best.sequence)) best = u;
            }
            return best;
        }

        void markRequested(AdaptiveUpdate update) {
            update.requested = true;
            lastRequest = update.sequence;
        }
    }
}
