package com.winlator.cmod.core

import org.junit.Assert.assertEquals
import org.junit.Assert.assertNotNull
import org.junit.Assert.assertNull
import org.junit.Test

/** The drivers a new Windows container starts with, and which old containers move off the fixed bundled build. */
class GameDriverDefaultsTest {
    private val old = "vulkanVersion=1.3;version=turnip26.2.0;blacklistedExtensions=;maxDeviceMemory=0;presentMode=mailbox;gpuName=Device"

    @Test fun newContainersMatchTheGpu() {
        assertEquals("auto", GameDriverDefaults.gameDriver(false))
        assertEquals("auto", GameDriverDefaults.rendererDriver(false))
    }

    @Test fun aGpuWithoutATurnipBuildUsesThePhonesDriver() {
        assertEquals("System", GameDriverDefaults.gameDriver(true))
        assertEquals("system", GameDriverDefaults.rendererDriver(true))
    }

    @Test fun anAppCreatedContainerOnTheOldDefaultMovesToAuto() {
        val m = GameDriverDefaults.migrated(true, false, false, old, "system")!!
        assertEquals("vulkanVersion=1.3;version=auto;blacklistedExtensions=;maxDeviceMemory=0;presentMode=mailbox;gpuName=Device", m.graphicsDriverConfig)
        assertEquals("auto", m.rendererDriverId)
    }

    @Test fun aBlankRendererBecomesAutoToo() {
        assertEquals("auto", GameDriverDefaults.migrated(true, false, false, old, "")!!.rendererDriverId)
    }

    @Test fun anExplicitRendererChoiceIsKept() {
        assertEquals("Turnip Gen8 V37 patched", GameDriverDefaults.migrated(true, false, false, old, "Turnip Gen8 V37 patched")!!.rendererDriverId)
    }

    @Test fun nothingChangesForAContainerTheUserMadeOrChose() {
        assertNull("not app-created", GameDriverDefaults.migrated(false, false, false, old, "system"))
        assertNull("linux", GameDriverDefaults.migrated(true, true, false, old, "system"))
        assertNull("no turnip on this gpu", GameDriverDefaults.migrated(true, false, true, old, "system"))
        for (version in listOf("auto", "System", "Turnip Gen8 V37 patched", "DD-Turnip v0.1.1", "")) {
            assertNull(version, GameDriverDefaults.migrated(true, false, false, old.replace("turnip26.2.0", version), "system"))
        }
        assertNull("no version key", GameDriverDefaults.migrated(true, false, false, "vulkanVersion=1.3;presentMode=mailbox", "system"))
    }

    @Test fun theMigrationIsIdempotent() {
        val once = GameDriverDefaults.migrated(true, false, false, old, "system")!!
        assertNull(GameDriverDefaults.migrated(true, false, false, once.graphicsDriverConfig, once.rendererDriverId))
        assertNotNull(once)
    }
}
