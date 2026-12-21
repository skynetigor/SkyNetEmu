package com.winlator.cmod.linux;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The size of a download as the Steam client's content log states it (used when the client's app data does not list the manifest). */
public class SteamConsoleLogStageTest {
    private static final String LOG =
        "[2026-12-20 23:20:35] AppID 284160 update started : download 0/15154475728, store 0/0, reuse 0/0, delta 0/0, stage 0/46709547745 \n"
        + "[2026-12-21 13:38:28] AppID 750920 update started : download 0/111, store 0/0, reuse 0/0, delta 0/0, stage 0/222 \n"
        + "[2026-12-21 13:38:28] AppID 284160 update started : download 0/16520146112, store 0/0, reuse 0/0, delta 0/0, stage 0/52402383524 \n";

    @Test public void takesTheLastLineOfTheApp() {
        assertEquals(52402383524L, SteamConsoleLog.stageBytes(LOG, 284160));
    }

    @Test public void ignoresOtherApps() {
        assertEquals(222L, SteamConsoleLog.stageBytes(LOG, 750920));
        assertEquals(0L, SteamConsoleLog.stageBytes(LOG, 730));
    }

    @Test public void nothingWithoutALine() {
        assertEquals(0L, SteamConsoleLog.stageBytes("", 284160));
        assertEquals(0L, SteamConsoleLog.stageBytes("AppID 284160 state changed : Fully Installed,\n", 284160));
    }
}
