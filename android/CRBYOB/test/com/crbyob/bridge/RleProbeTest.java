package com.crbyob.bridge;

import static org.junit.Assert.assertArrayEquals;

import org.junit.Test;

import java.util.Random;

/** rle_probe sizes equal what RleCodec.encode produces at each threshold. */
public class RleProbeTest {
    @Test
    public void probeMatchesEncoder() {
        int w = 160, h = 120;
        byte[] y = new byte[w * h];
        Random rnd = new Random(57);
        for (int i = 0; i < y.length; i++) y[i] = (byte) (10 + rnd.nextInt(5));        // dark, noisy background
        for (int x = 0; x < w; x++) y[60 * w + x] = (byte) 22;                           // a faint line
        for (int x = 0; x < w; x++) y[90 * w + x] = (byte) 120;                          // a bright line
        int[] thr = {20, 10, 5, 2, 0, -1};
        int[] want = new int[thr.length];
        for (int i = 0; i < thr.length; i++) want[i] = new RleCodec(w, h, thr[i], 0).encode(y);
        assertArrayEquals(want, RleCodec.sizesAt(y, w, h, thr));
    }
}
