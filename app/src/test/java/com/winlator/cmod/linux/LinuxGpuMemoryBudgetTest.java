package com.winlator.cmod.linux;

import static org.junit.Assert.assertEquals;

import org.junit.Test;

/** The Linux GPU memory budget follows the Windows editor's Max Device Memory when a shortcut has it, and keeps the older key working. */
public class LinuxGpuMemoryBudgetTest {
    private static final String CONFIG = "vulkanVersion=1.3;version=System;blacklistedExtensions=;maxDeviceMemory=2048;presentMode=mailbox";

    @Test public void theWindowsKeyWinsWhenItIsAboveZero() {
        assertEquals("2048", LinuxGpuMemory.resolve(CONFIG, "4096"));
        assertEquals("2048", LinuxGpuMemory.resolve(CONFIG, ""));
    }

    @Test public void theOlderKeyIsKeptForAShortcutThatOnlyHasIt() {
        assertEquals("4096", LinuxGpuMemory.resolve("", "4096"));
        assertEquals("4096", LinuxGpuMemory.resolve(null, "4096"));
        assertEquals("8192", LinuxGpuMemory.resolve("vulkanVersion=1.3;version=System", "8192"));
    }

    @Test public void zeroInTheConfigFallsBackToTheOlderKey() {
        assertEquals("4096", LinuxGpuMemory.resolve("maxDeviceMemory=0;presentMode=fifo", "4096"));
    }

    @Test public void aValueThatIsNotAChoiceIsTheDriversOwn() {
        assertEquals("0", LinuxGpuMemory.resolve("maxDeviceMemory=3000", "5"));
        assertEquals("0", LinuxGpuMemory.resolve("", "junk"));
    }

    @Test public void theConfigIsUpdatedOnlyWhenTheShortcutAlreadyHasOne() {
        assertEquals("", LinuxGpuMemory.withMaxDeviceMemory("", "4096"));
        assertEquals("x=1;maxDeviceMemory=4096", LinuxGpuMemory.withMaxDeviceMemory("x=1", "4096"));
        assertEquals("x=1", LinuxGpuMemory.withMaxDeviceMemory("x=1", "0"));
        assertEquals("a=1;maxDeviceMemory=8192;b=2", LinuxGpuMemory.withMaxDeviceMemory("a=1;maxDeviceMemory=2048;b=2", "8192"));
        assertEquals("a=1;maxDeviceMemory=0;b=2", LinuxGpuMemory.withMaxDeviceMemory("a=1;maxDeviceMemory=2048;b=2", "0"));
    }
}
