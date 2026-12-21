package com.winlator.cmod.xserver;

import static org.junit.Assert.assertEquals;

import com.winlator.cmod.xserver.requests.DrawRequests;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;
import org.junit.Test;

/** GetImage in XYPixmap format: one bitmap per plane, most significant plane first, LSB-first bits, rows padded to 4 bytes. */
public class XYPixmapTest {
    private static ByteBuffer pixels(int width, int height, int... values) {
        ByteBuffer buffer = ByteBuffer.allocateDirect(width * height * 4).order(ByteOrder.LITTLE_ENDIAN);
        for (int value : values) buffer.putInt(value);
        buffer.rewind();
        return buffer;
    }

    @Test public void singlePlaneOfDepth24() {
        // 3x2 pixels: bit 0 set in (0,0), (2,0) and (1,1).
        ByteBuffer out = DrawRequests.toXYPixmap(pixels(3, 2, 1, 0, 1, 0, 1, 0), 3, 2, 24, 1);
        assertEquals(8, out.limit());
        assertEquals(0b101, out.get(0));
        assertEquals(0b010, out.get(4));
    }

    @Test public void planesGoMostSignificantFirstAndMaskSelects() {
        // One pixel 0x00800001: plane 23 and plane 0 set; mask asks for planes 23, 22 and 0.
        ByteBuffer out = DrawRequests.toXYPixmap(pixels(1, 1, 0x00800001), 1, 1, 24, (1 << 23) | (1 << 22) | 1);
        assertEquals(12, out.limit());
        assertEquals(1, out.get(0));   // plane 23
        assertEquals(0, out.get(4));   // plane 22
        assertEquals(1, out.get(8));   // plane 0
    }

    @Test public void maskBeyondDepthIsIgnoredAndWideRowsPad() {
        int width = 33;
        int[] values = new int[width];
        values[32] = 1;
        ByteBuffer out = DrawRequests.toXYPixmap(pixels(width, 1, values), width, 1, 24, 0xff000001);
        assertEquals(8, out.limit());      // only plane 0 survives, a 33-pixel row takes 8 bytes
        assertEquals(1, out.get(4));       // pixel 32 is bit 0 of the second 32-bit unit
        assertEquals(0, out.get(0));
    }
}
