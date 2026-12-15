package com.crbyob.bridge;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertTrue;

import org.json.JSONObject;
import org.junit.Test;

import java.io.File;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.util.Arrays;

/** S1 IR frames turned as the official bridge's SDK does: left upside down (mirror + 180), right mirrored. */
public class IrOrientTest {
    private static byte[] img() {      // 3 x 2: rows {1,2,3} {4,5,6}, plus one spare byte left alone
        return new byte[]{1, 2, 3, 4, 5, 6, 9};
    }

    @Test
    public void mirrorReversesEachRow() {
        byte[] d = img();
        IrOrient.apply(d, 3, 2, true, false);
        assertArrayEquals(new byte[]{3, 2, 1, 6, 5, 4, 9}, d);
    }

    @Test
    public void rotateReversesTheImage() {
        byte[] d = img();
        IrOrient.apply(d, 3, 2, false, true);
        assertArrayEquals(new byte[]{6, 5, 4, 3, 2, 1, 9}, d);
    }

    @Test
    public void mirrorPlusRotateIsUpsideDown() {
        byte[] d = img();
        IrOrient.apply(d, 3, 2, true, true);
        assertArrayEquals(new byte[]{4, 5, 6, 1, 2, 3, 9}, d);
        byte[] odd = {1, 2, 3, 4, 5, 6};                       // odd height: the middle row stays
        IrOrient.apply(odd, 2, 3, true, true);
        assertArrayEquals(new byte[]{5, 6, 3, 4, 1, 2}, odd);
        byte[] small = {1, 2};                                  // too short for w*h: untouched
        IrOrient.apply(small, 3, 2, true, true);
        assertArrayEquals(new byte[]{1, 2}, small);
    }

    @Test
    public void onlyTheS1TurnsItsFrames() throws Exception {
        JSONObject doc = new JSONObject(new String(Files.readAllBytes(new File("../../models/scanners.json").toPath()),
                StandardCharsets.UTF_8));
        ScannerModel s1 = ScannerModel.forPid(doc, 0x0C06);
        assertTrue(s1.irMirror.isEmpty());                      // Creality Scan sets both mirrors off
        assertEquals(Arrays.asList("ir_l"), s1.irRotate180);
        assertTrue(s1.irNoRotateModes.contains("Speckle Large Range Scan"));
        assertEquals(1, s1.irPreStreamProps.size());           // 0x12 = 0: the scanner keeps its own default
        assertArrayEquals(new int[]{0x12, 0}, s1.irPreStreamProps.get(0));
        for (int pid : new int[]{0x0C05, 0x06A8, 0x0C00}) {
            ScannerModel m = ScannerModel.forPid(doc, pid);
            assertTrue(m.irMirror.isEmpty() && m.irRotate180.isEmpty());
        }
    }
}
