package com.winlator.cmod.xserver;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertNull;

import org.junit.Test;

public class FullScreenRequestTest {
    private static final int STATE = 74, FULL_SCREEN = 75;

    /** What Tomb Raider (2013) sent on the tablet, with the fields under test replaced. */
    private static byte[] event(int type, int message, int action, int first, int second) {
        return new byte[]{(byte) type, 32, 0, 0, 39, 0, -64, 0, (byte) message, 0, 0, 0, (byte) action, 0, 0, 0, (byte) first, 0, 0, 0, (byte) second, 0, 0, 0,
                0, 0, 0, 0, 0, 0, 0, 0};
    }

    @Test
    public void readsTheWindowAndTheAction() {
        FullScreenRequest request = FullScreenRequest.parse(event(33, STATE, 1, FULL_SCREEN, 0), STATE, FULL_SCREEN);
        assertEquals(0xc00027, request.window);
        assertEquals(FullScreenRequest.ADD, request.action);
        assertEquals(FullScreenRequest.REMOVE, FullScreenRequest.parse(event(33, STATE, 0, 9, FULL_SCREEN), STATE, FULL_SCREEN).action);
    }

    @Test
    public void leavesOtherMessagesAlone() {
        assertNull("another message", FullScreenRequest.parse(event(33, 110, 1, FULL_SCREEN, 0), STATE, FULL_SCREEN));
        assertNull("another state", FullScreenRequest.parse(event(33, STATE, 1, 76, 77), STATE, FULL_SCREEN));
        assertNull("another event", FullScreenRequest.parse(event(22, STATE, 1, FULL_SCREEN, 0), STATE, FULL_SCREEN));
        assertNull("atoms nobody made", FullScreenRequest.parse(event(33, -1, 1, 0, 0), -1, -1));
    }
}
