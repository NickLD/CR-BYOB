package com.crbyob.bridge;

/**
 * Frame times from the scanner's own clock: the 32-bit, 1 µs PTS in each frame's first UVC payload header, which
 * the Sermoon S1 shares across its IR and colour cameras (issue #57). Creality Scan's OrbbecSDK pairs frames into
 * framesets by the header timestamp within round(500/fps) ms, and phone arrival times put the S1's colour about
 * 22 ms behind its IR pair. One clock per USB device, anchored to phone time at its first frame.
 */
final class PtsClock {
    private static final long WRAP = 1L << 32;
    /** Re-anchor if the scanner time strays this far from phone time (scanner reset, long stall). */
    private static final long MAX_SKEW_US = 2_000_000;
    private long off;
    private boolean anchored;

    /** The u32 PTS of a payload header (h[0] = length, h[1] = info), or -1 if it has none. */
    static long ptsOf(byte[] h, int n) {
        if (n < 6 || (h[1] & 0x04) == 0 || (h[0] & 0xFF) < 6) return -1;
        return (h[2] & 0xFFL) | (h[3] & 0xFFL) << 8 | (h[4] & 0xFFL) << 16 | (h[5] & 0xFFL) << 24;
    }

    /** Phone-time µs for a frame with this PTS that arrived at phone time nowUs. */
    synchronized long toUs(long pts, long nowUs) {
        if (!anchored) {
            off = nowUs - pts;
            anchored = true;
        }
        long k = Math.round((nowUs - off - pts) / (double) WRAP);   // unwrap: the wrap count nearest phone time
        long t = pts + k * WRAP + off;
        if (Math.abs(t - nowUs) > MAX_SKEW_US) {
            off = nowUs - pts;
            t = nowUs;
        }
        return t;
    }
}
