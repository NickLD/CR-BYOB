package com.crbyob.bridge;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Scanner-clock frame times: the PTS field, anchoring, wrap and re-anchoring. */
public class PtsClockTest {
    private static byte[] hex(String s) {
        byte[] b = new byte[s.length() / 2];
        for (int i = 0; i < b.length; i++) b[i] = (byte) Integer.parseInt(s.substring(2 * i, 2 * i + 2), 16);
        return b;
    }

    /** Real S1 left/right pair (issue #57): PTS 180915164 / 180915156, 8 µs apart. */
    @Test
    public void readsPtsAndKeepsAPairTogether() {
        byte[] l = hex("0c0ddc8bc80aa2c600104401"), r = hex("0c0cd48bc80aa3c600704101");
        assertEquals(180915164L, PtsClock.ptsOf(l, l.length));
        assertEquals(180915156L, PtsClock.ptsOf(r, r.length));
        assertEquals(-1, PtsClock.ptsOf(new byte[]{12, (byte) 0x88, 0, 0, 0, 0, 0, 0, 0, 0, 0, 0}, 12));   // no PTS flag
        PtsClock c = new PtsClock();
        long a = c.toUs(180915156L, 1_000_000_000L);                 // right arrives first
        long b = c.toUs(180915164L, 1_000_006_000L);                 // left 6 ms later on the phone
        assertEquals(8, b - a);                                      // scanner time keeps them 8 µs apart
    }

    @Test
    public void unwrapsAndReanchors() {
        PtsClock c = new PtsClock();
        long wrap = 1L << 32;
        long t0 = c.toUs(wrap - 1000, 5_000_000_000L);
        long t1 = c.toUs(24_000, 5_000_025_000L);                    // wrapped 25 ms later
        assertEquals(25_000, t1 - t0);
        long t2 = c.toUs(777, 9_000_000_000L);                       // scanner clock reset: back to phone time
        assertEquals(9_000_000_000L, t2);
    }

    @Test
    public void onlyTheS1UsesScannerTime() throws Exception {
        JSONObject d = new JSONObject(new String(Files.readAllBytes(new File("../../models/scanners.json").toPath()),
                StandardCharsets.UTF_8));
        assertTrue(ScannerModel.forPid(d, 0x0C06).ptsTimestamps);
        assertTrue(!ScannerModel.forPid(d, 0x06DA).ptsTimestamps);   // Otter
        assertTrue(!ScannerModel.forPid(d, 0x06A8).ptsTimestamps);   // Raptor
    }
}
