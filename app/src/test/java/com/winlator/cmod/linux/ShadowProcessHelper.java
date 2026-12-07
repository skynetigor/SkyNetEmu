package com.winlator.cmod.linux;

import com.winlator.cmod.core.ProcessHelper;

import org.robolectric.annotation.Implementation;
import org.robolectric.annotation.Implements;

/** ProcessHelper loads the native library "winlator" when the class initialises, which a JVM cannot; its pure methods (the affinity mask) run as they are. */
@Implements(ProcessHelper.class)
public class ShadowProcessHelper {
    @Implementation
    protected static void __staticInitializer__() {
    }
}
