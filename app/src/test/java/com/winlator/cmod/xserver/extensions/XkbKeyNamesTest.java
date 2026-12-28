package com.winlator.cmod.xserver.extensions;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

public class XkbKeyNamesTest {
    @Test
    public void keysHaveTheirEvdevNames() {
        assertEquals("ESC", XkbExtension.keyName(9));
        assertEquals("AE01", XkbExtension.keyName(10));
        assertEquals("AE12", XkbExtension.keyName(21));
        assertEquals("AD01", XkbExtension.keyName(24)); // Q
        assertEquals("AC01", XkbExtension.keyName(38)); // A
        assertEquals("AB01", XkbExtension.keyName(52)); // Z
        assertEquals("TLDE", XkbExtension.keyName(49));
        assertEquals("SPCE", XkbExtension.keyName(65));
        assertEquals("FK01", XkbExtension.keyName(67));
        assertEquals("FK10", XkbExtension.keyName(76));
        assertEquals("FK11", XkbExtension.keyName(95));
        assertEquals("KP0", XkbExtension.keyName(90));
        assertEquals("UP", XkbExtension.keyName(111));
    }

    @Test
    public void aKeyWithoutAnEvdevNameHasAnEmptyOne() {
        assertEquals("", XkbExtension.keyName(8));
        assertEquals("", XkbExtension.keyName(255));
        assertEquals("", XkbExtension.keyName(300));
    }
}
