package com.crbyob.bridge;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;

import java.io.ByteArrayOutputStream;
import java.nio.ByteBuffer;
import java.util.ArrayList;
import java.util.List;

import org.junit.Test;

/** Larger USB transfers (issue #66): several whole payloads per transfer decode to the same frames. */
public class BigXferTest {
    static final int W = 64, H = 4, M = 128, HDR = 12;   // M: dwMaxPayloadTransferSize

    /** Payloads of frames of W*H bytes, each frame split into payloads of at most M bytes with a 12-byte header. */
    static List<byte[]> payloads(int frames) {
        List<byte[]> out = new ArrayList<>();
        for (int f = 0; f < frames; f++) {
            byte[] img = new byte[W * H];
            for (int i = 0; i < img.length; i++) img[i] = (byte) (f * 31 + i);
            for (int at = 0; at < img.length; at += M - HDR) {
                int n = Math.min(M - HDR, img.length - at);
                byte[] p = new byte[HDR + n];
                p[0] = HDR;
                p[1] = (byte) (0x80 | 0x0C | (f & 1) | (at + n == img.length ? 0x02 : 0));   // EOH, PTS, SCR, FID, EOF
                System.arraycopy(img, at, p, HDR, n);
                out.add(p);
            }
        }
        return out;
    }

    /** Transfers as the host sees them: a transfer ends at xfer bytes or after a short payload. */
    static List<byte[]> transfers(List<byte[]> payloads, int xfer) {
        List<byte[]> out = new ArrayList<>();
        ByteArrayOutputStream cur = new ByteArrayOutputStream();
        for (byte[] p : payloads) {
            cur.write(p, 0, p.length);
            if (p.length < M || cur.size() >= xfer) {
                out.add(cur.toByteArray());
                cur.reset();
            }
        }
        return out;
    }

    static List<byte[]> decode(List<byte[]> xfers, int xferSize, int chunk) {
        UsbDesc.Vs vs = new UsbDesc.Vs();
        UsbDesc.Profile p = new UsbDesc.Profile();
        p.fourcc = "GREY";
        p.width = W;
        p.height = H;
        p.fps = 30;
        UvcCapture c = new UvcCapture(null, vs, p, 50, false);
        c.maxPayload = M;
        c.xferSize = xferSize;
        c.chunk = chunk;
        c.frameCap = W * H + 64;
        ByteBuffer b = ByteBuffer.allocate(xferSize);
        List<byte[]> frames = new ArrayList<>();
        for (byte[] x : xfers) {
            b.clear();
            b.put(x);
            c.feed(b, x.length);
            while (frames.size() < c.framesCaptured()) {     // take each frame before the next one needs a buffer
                try {
                    UvcCapture.Frame f = c.take(0);
                    frames.add(java.util.Arrays.copyOf(f.data, f.len));
                    c.release(f);
                } catch (InterruptedException e) {
                    throw new AssertionError(e);
                }
            }
        }
        return frames;
    }

    @Test
    public void batchedPayloadsDecodeLikeSingleOnes() {
        List<byte[]> pl = payloads(6);
        List<byte[]> one = decode(transfers(pl, M), M, M);
        List<byte[]> big = decode(transfers(pl, 4 * M), 4 * M, M);
        assertEquals(6, one.size());
        assertEquals(one.size(), big.size());
        for (int i = 0; i < one.size(); i++) assertArrayEquals(one.get(i), big.get(i));
        assertEquals((byte) (5 * 31 + 7), big.get(5)[7]);
    }
}
