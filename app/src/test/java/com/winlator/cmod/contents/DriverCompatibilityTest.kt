package com.winlator.cmod.contents

import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

class DriverCompatibilityTest {
    private fun gpu(renderer: String) = DriverCompatibility.gpuClass(renderer)

    @Test
    fun aRendererStringNamesItsGpu() {
        assertEquals(GpuClass(GpuFamily.ADRENO, "840"), gpu("Adreno (TM) 840"))
        assertEquals(GpuClass(GpuFamily.ADRENO, "750"), gpu("Adreno (TM) 750"))
        assertEquals(GpuClass(GpuFamily.ADRENO, "650"), gpu("Qualcomm Adreno 650"))
        assertEquals(8, gpu("Adreno (TM) 830").generation)
        assertEquals(GpuFamily.MALI, gpu("Mali-G720-Immortalis MC12").family)
        assertEquals(GpuFamily.MALI, gpu("Mali-G78").family)
        assertEquals(GpuFamily.POWERVR, gpu("PowerVR Rogue GE8320").family)
        assertEquals(GpuFamily.XCLIPSE, gpu("Samsung Xclipse 940").family)
        assertEquals(GpuFamily.OTHER, gpu("Apple M2").family)
        assertEquals(GpuFamily.UNKNOWN, gpu("").family)
        assertEquals(GpuFamily.UNKNOWN, DriverCompatibility.gpuClass(null).family)
        assertEquals(GpuFamily.UNKNOWN, gpu("unknown").family)
    }

    @Test
    fun aTaggedDriverFitsItsModelsAndGenerationsOnly() {
        val gen8 = DriverTags(listOf("8xx"))
        val a840 = DriverTags(listOf("840"))
        assertEquals(DriverFit.FITS, DriverCompatibility.fit(gpu("Adreno (TM) 840"), gen8, "x"))
        assertEquals(DriverFit.FITS, DriverCompatibility.fit(gpu("Adreno (TM) 830"), gen8, "x"))
        assertEquals(DriverFit.NO, DriverCompatibility.fit(gpu("Adreno (TM) 750"), gen8, "x"))
        assertEquals(DriverFit.FITS, DriverCompatibility.fit(gpu("Adreno (TM) 840"), a840, "x"))
        assertEquals(DriverFit.NO, DriverCompatibility.fit(gpu("Adreno (TM) 830"), a840, "x"))
        // the tags win over the name
        assertEquals(DriverFit.FITS, DriverCompatibility.fit(gpu("Adreno (TM) 750"), DriverTags(listOf("750")), "Turnip_Gen8_V30"))
    }

    @Test
    fun aGpuThatIsNotAnAdrenoFitsOnlyADriverTaggedForItsFamily() {
        val mali = gpu("Mali-G720-Immortalis MC12")
        assertEquals(DriverFit.NO, DriverCompatibility.fit(mali, null, "Turnip_v26.3.0-R6"))
        assertEquals(DriverFit.NO, DriverCompatibility.fit(mali, DriverTags(listOf("840")), "x"))
        assertEquals(DriverFit.FITS, DriverCompatibility.fit(mali, DriverTags(listOf("g720"), "mali"), "Panfrost"))
        assertEquals(DriverFit.NO, DriverCompatibility.fit(gpu("Adreno (TM) 840"), DriverTags(listOf("g720"), "mali"), "Panfrost"))
    }

    @Test
    fun anAdrenoWithoutTurnipSupportFitsNoTurnip() {
        assertEquals(DriverFit.NO, DriverCompatibility.fit(gpu("Adreno (TM) 540"), DriverTags(listOf("5xx")), "x"))
        assertEquals(DriverFit.NO, DriverCompatibility.fit(gpu("Adreno (TM) 540"), null, "Turnip_v26.3.0-R6"))
    }

    @Test
    fun anUntaggedDriverIsJudgedByAnExplicitGenerationInItsNameOnly() {
        val a840 = gpu("Adreno (TM) 840"); val a750 = gpu("Adreno (TM) 750"); val a650 = gpu("Adreno (TM) 650")
        assertEquals(DriverFit.UNTESTED, DriverCompatibility.fit(a840, null, "Turnip_Gen8_V37"))
        assertEquals(DriverFit.NO, DriverCompatibility.fit(a750, null, "Turnip_Gen8_V37"))
        assertEquals(DriverFit.NO, DriverCompatibility.fit(a650, null, "Turnip_Gen8_V37"))
        assertEquals("a6xx fix is not an a6xx-only build", DriverFit.UNTESTED, DriverCompatibility.fit(a840, null, "Turnip_v26.1.0_a6xx_fix"))
        assertEquals(DriverFit.NO, DriverCompatibility.fit(a840, null, "v849_a6xx"))
        assertEquals(DriverFit.NO, DriverCompatibility.fit(a840, null, "v863.1_a7xx"))
        assertEquals(DriverFit.UNTESTED, DriverCompatibility.fit(a750, null, "v863.1_a7xx"))
        assertEquals(DriverFit.UNTESTED, DriverCompatibility.fit(a840, null, "Turnip_v26.3.0-R6"))
        assertEquals(DriverFit.UNTESTED, DriverCompatibility.fit(a840, null, "turnip_20251101_2e8b89e"))
        assertEquals(DriverFit.UNTESTED, DriverCompatibility.fit(a840, null, "v891.7"))
    }

    @Test
    fun anUnknownGpuOrAnUnreadableModelRulesNothingOut() {
        assertEquals(DriverFit.UNTESTED, DriverCompatibility.fit(gpu(""), null, "Turnip_Gen8_V37"))
        assertEquals(DriverFit.UNTESTED, DriverCompatibility.fit(GpuClass(GpuFamily.ADRENO, ""), DriverTags(listOf("840")), "x"))
        assertEquals(DriverFit.UNTESTED, DriverCompatibility.fit(GpuClass(GpuFamily.ADRENO, ""), null, "Turnip_Gen8_V37"))
    }

    @Test
    fun theNoteSaysWhatIsKnown() {
        assertEquals("", DriverCompatibility.note(DriverFit.FITS, false))
        assertEquals("tested on your GPU", DriverCompatibility.note(DriverFit.FITS, true))
        assertEquals("not tested on your GPU", DriverCompatibility.note(DriverFit.UNTESTED, false))
    }

    /** The 112 names of the registry on 2026-12-25, judged for three GPUs: a record to review, not a promise about any build. */
    @Test
    fun theRealRegistryNamesOnThreeGpus() {
        val names = javaClass.getResourceAsStream("/registry/renderer-driver-names.txt")!!.bufferedReader().readLines().filter { it.isNotBlank() }
        assertEquals(112, names.size)
        fun hidden(renderer: String) = names.count { DriverCompatibility.fit(gpu(renderer), null, it) == DriverFit.NO }
        // on an 840 only the two a6xx / a7xx proprietary packages are ruled out by name; a 750 and a 650 lose the Gen8 builds (and the a6xx one on the 750)
        assertEquals(2, hidden("Adreno (TM) 840") - 0)
        assertTrue("hidden on a 750: ${hidden("Adreno (TM) 750")}", hidden("Adreno (TM) 750") in 30..45)
        assertTrue("hidden on a 650: ${hidden("Adreno (TM) 650")}", hidden("Adreno (TM) 650") in 30..45)
    }
}
