package com.winlator.cmod.xserver;

import android.util.Log;

import com.winlator.cmod.xserver.events.Event;

import java.nio.ByteBuffer;
import java.nio.ByteOrder;

/**
 * "Make my window full screen". A program does not do it itself: it sends the root window a _NET_WM_STATE message and a window manager
 * resizes the window. A game's session has no window manager, so the X server answers; without it an SDL game (Tomb Raider 2013) that
 * asked for full screen kept the smaller window it had started with, in the corner of the screen.
 */
public final class FullScreenRequest {
    private static final int CLIENT_MESSAGE = 33;
    static final int REMOVE = 0, ADD = 1, TOGGLE = 2;

    final int window;
    final int action;

    private FullScreenRequest(int window, int action) {
        this.window = window;
        this.action = action;
    }

    /** The request in a 32-byte event sent to the root window, or null when it is something else. */
    static FullScreenRequest parse(byte[] event, int stateAtom, int fullScreenAtom) {
        if ((event[0] & 0x7f) != CLIENT_MESSAGE || event[1] != 32 || stateAtom <= 0 || fullScreenAtom <= 0) return null;
        ByteBuffer data = ByteBuffer.wrap(event).order(ByteOrder.LITTLE_ENDIAN);
        if (data.getInt(8) != stateAtom) return null;
        int action = data.getInt(12);
        if (action < REMOVE || action > TOGGLE || (data.getInt(16) != fullScreenAtom && data.getInt(20) != fullScreenAtom)) return null;
        return new FullScreenRequest(data.getInt(4), action);
    }

    /** Carries the request out; false when the event is none, or is for a window manager that runs, and has to be delivered. */
    public static boolean handle(WindowManager manager, byte[] event) {
        int stateAtom = Atom.getId("_NET_WM_STATE"), fullScreenAtom = Atom.getId("_NET_WM_STATE_FULLSCREEN");
        FullScreenRequest request = parse(event, stateAtom, fullScreenAtom);
        Window root = manager.rootWindow;
        if (request == null || root.hasEventListenerFor(Event.SUBSTRUCTURE_REDIRECT)) return false;
        Window window = manager.getWindow(request.window);
        // Wine sizes its full-screen windows itself.
        if (window == null || window.getParent() != root || window.getHandle() != 0) return false;

        boolean full = request.action == ADD || (request.action == TOGGLE && window.beforeFullScreen == null);
        if (full == (window.beforeFullScreen != null)) return true;
        if (full) {
            window.beforeFullScreen = new short[]{window.getX(), window.getY(), window.getWidth(), window.getHeight()};
            manager.placeWindow(window, (short) 0, (short) 0, root.getWidth(), root.getHeight());
        }
        else {
            short[] before = window.beforeFullScreen;
            window.beforeFullScreen = null;
            manager.placeWindow(window, before[0], before[1], before[2], before[3]);
        }
        byte[] state = full ? ByteBuffer.allocate(4).order(ByteOrder.LITTLE_ENDIAN).putInt(fullScreenAtom).array() : new byte[0];
        window.modifyProperty(stateAtom, Atom.getId("ATOM"), Property.Format.INT_ARRAY, Property.Mode.REPLACE, state);
        Log.i("XServer", "window " + Integer.toHexString(window.id) + " full screen: " + full);
        return true;
    }
}
