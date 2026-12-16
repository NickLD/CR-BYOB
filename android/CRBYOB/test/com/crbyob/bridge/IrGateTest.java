package com.crbyob.bridge;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;

/** Paired IR decimation keeps every light type when frames alternate them (issue #57). */
public class IrGateTest {
    private static int[] run(int k, int[] lights, int frames) throws Exception {
        File dir = Files.createTempDirectory("irgate").toFile();
        Files.write(new File(dir, "stream_map.json").toPath(),
                ("{\"ir_decimation\": " + k + "}").getBytes(StandardCharsets.UTF_8));
        IrGate g = new IrGate(dir);
        int[] kept = new int[9];                                          // per light type, [8] = all
        for (int i = 0; i < frames; i++) {
            int light = lights[i % lights.length];
            long ts = 1_000_000L + i * 11_111L;                           // 90 fps
            if (g.admit(ts, 90, light)) {
                if (light >= 0) kept[light]++;
                kept[8]++;
            }
        }
        return kept;
    }

    @Test
    public void halfRateKeepsBothLaserPatterns() throws Exception {
        int[] kept = run(2, new int[]{3, 4}, 900);
        assertEquals(225, kept[3]);                  // was 450 of type 3 and none of type 4
        assertEquals(225, kept[4]);
    }

    @Test
    public void thirdRateKeepsBothLaserPatterns() throws Exception {
        int[] kept = run(3, new int[]{3, 4}, 900);
        assertEquals(150, kept[3]);
        assertEquals(150, kept[4]);
    }

    @Test
    public void untaggedFramesStillDecimateEvenly() throws Exception {
        assertEquals(450, run(2, new int[]{-1}, 900)[8]);
        assertEquals(300, run(3, new int[]{-1}, 900)[8]);
    }
}
