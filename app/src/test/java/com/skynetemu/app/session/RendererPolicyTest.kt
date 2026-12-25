package com.skynetemu.app.session

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

class RendererPolicyTest {
    @Test
    fun aLinuxSessionNeverUsesDisplayX() {
        assertFalse(RendererPolicy.displayX(linuxSession = true, stored = true))
        assertFalse(RendererPolicy.displayX(linuxSession = true, stored = false))
    }

    @Test
    fun aWindowsSessionUsesDisplayXAsStored() {
        assertTrue(RendererPolicy.displayX(linuxSession = false, stored = true))
        assertFalse(RendererPolicy.displayX(linuxSession = false, stored = false))
    }

    @Test
    fun aLinuxSessionUsesEglOnlyForTheSoftwareOutput() {
        assertFalse("native output stays on the Vulkan renderer whatever rendererNative says", RendererPolicy.egl(true, true, false, true))
        assertTrue(RendererPolicy.egl(true, false, false, false))
        assertFalse(RendererPolicy.egl(true, false, true, false))
    }

    @Test
    fun aWindowsSessionUsesEglAsStoredUnlessDisplayX() {
        assertTrue(RendererPolicy.egl(false, false, false, true))
        assertFalse(RendererPolicy.egl(false, false, false, false))
        assertFalse(RendererPolicy.egl(false, false, true, true))
    }
}
