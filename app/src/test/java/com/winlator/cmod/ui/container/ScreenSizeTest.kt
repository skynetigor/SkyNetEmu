package com.winlator.cmod.ui.container

import org.junit.Assert.assertFalse
import org.junit.Assert.assertTrue
import org.junit.Test

/** The screen size rule the Linux and the Windows editors share: "native" or WxH. */
class ScreenSizeTest {
    @Test fun nativeIsAValidSizeForEveryEditor() = assertTrue(isValidScreenSize(NATIVE_RESOLUTION))

    @Test fun sizesAreWidthByHeight() {
        assertTrue(isValidScreenSize("1920x1080"))
        assertTrue(isValidScreenSize("640x360"))
    }

    @Test fun halfTypedOrOtherTextIsRejected() {
        assertFalse(isValidScreenSize("12x"))
        assertFalse(isValidScreenSize("1280"))
        assertFalse(isValidScreenSize("Native"))
        assertFalse(isValidScreenSize(""))
    }

    @Test fun everyPresetIsValid() = RESOLUTION_PRESETS.forEach { assertTrue(it.first, isValidScreenSize(it.first)) }
}
