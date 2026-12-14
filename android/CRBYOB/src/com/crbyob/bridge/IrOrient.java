package com.crbyob.bridge;

/**
 * In-place orientation of a Y8 IR image, as libOrbbecSDK's FrameMirror and FrameRotate do on the official bridge
 * before cameraServer sends a frame (the Sermoon S1, issue #57). Over a network the client skips these by design,
 * so the bridge must send frames already turned.
 */
final class IrOrient {
    private IrOrient() { }

    /** Mirror (left-right) and/or rotate 180 degrees the first w*h bytes of d. Mirror + 180 = upside down. */
    static void apply(byte[] d, int w, int h, boolean mirror, boolean rot180) {
        if (w <= 0 || h <= 0 || d.length < w * h) return;
        if (mirror && rot180) {
            byte[] row = new byte[w];
            for (int top = 0, bot = (h - 1) * w; top < bot; top += w, bot -= w) {
                System.arraycopy(d, top, row, 0, w);
                System.arraycopy(d, bot, d, top, w);
                System.arraycopy(row, 0, d, bot, w);
            }
        } else if (mirror) {
            for (int y = 0; y < h; y++) reverse(d, y * w, w);
        } else if (rot180) {
            reverse(d, 0, w * h);
        }
    }

    private static void reverse(byte[] d, int off, int n) {
        for (int i = off, j = off + n - 1; i < j; i++, j--) {
            byte t = d[i];
            d[i] = d[j];
            d[j] = t;
        }
    }
}
