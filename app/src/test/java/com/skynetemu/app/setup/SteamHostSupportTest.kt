package com.skynetemu.app.setup

import com.skynetemu.app.setup.SteamHostSupport.Status
import org.junit.Assert.assertEquals
import org.junit.Test

class SteamHostSupportTest {
    @Test fun whatWasSeenOnTheDeviceIsWhatTheRuleSays() {
        assertEquals(Status.WORKS, SteamHostSupport.status("proton-9.0-arm64ec", EnvironmentKind.WINDOWS_ARM64EC))
        assertEquals(Status.FAILS, SteamHostSupport.status("proton-10.0-5-arm64ec", EnvironmentKind.WINDOWS_ARM64EC))
        assertEquals(Status.WORKS, SteamHostSupport.status("proton-9.0-x86_64", EnvironmentKind.WINDOWS_X86_64))
        assertEquals(Status.UNTESTED, SteamHostSupport.status("anything-x86_64", EnvironmentKind.WINDOWS_X86_64))
        assertEquals(Status.UNTESTED, SteamHostSupport.status("proton-11.0-1-arm64ec", EnvironmentKind.WINDOWS_ARM64EC))
        assertEquals(Status.UNTESTED, SteamHostSupport.status("some-native", EnvironmentKind.WINDOWS_NATIVE_ARM64))
    }

    @Test fun theNoteIsEmptyOnlyForABuildThatWorks() {
        assertEquals("", SteamHostSupport.note(Status.WORKS))
        assertEquals(" \u00b7 Steam does not work", SteamHostSupport.note(Status.FAILS))
        assertEquals(" \u00b7 Steam untested", SteamHostSupport.note(Status.UNTESTED))
    }
}
