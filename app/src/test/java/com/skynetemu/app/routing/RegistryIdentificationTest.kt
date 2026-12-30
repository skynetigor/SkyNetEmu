package com.skynetemu.app.routing

import com.skynetemu.core.api.fixtures.HeaderFixtures as H
import com.skynetemu.core.api.routing.Identification
import com.skynetemu.core.api.routing.RouteDecision
import com.winlator.cmod.gameprofile.GameProfile
import org.junit.Assert.assertEquals
import org.junit.Assert.assertTrue
import org.junit.Test

/** Identification with the real registry JSON files under app/src/main/assets/registry/games. */
class RegistryIdentificationTest {
    private val profiles = RoutingTestSupport.registry()

    private fun bytesFor(profile: GameProfile, group: String, exe: String): ByteArray = when {
        group == RegistryProfiles.WINDOWS_GROUP -> H.pe(H.PE_X64)
        exe.endsWith(".sh") -> H.script()
        else -> H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64)
    }

    @Test
    fun theRegistryHasTheGamesWeExpect() {
        assertEquals(
            listOf(
                "alien-isolation", "beamng-drive-arm64", "beamng-drive", "counter-strike-2", "counter-strike-source", "dead-island-definitive-edition", "euro-truck-simulator-2", "metro-exodus",
                "rise-of-the-tomb-raider", "shadow-of-the-tomb-raider", "tomb-raider-2013",
            ).sorted(),
            profiles.map { it.id }.sorted(),
        )
    }

    @Test
    fun everyListedExecutableIdentifiesItsGameAndNothingIsAmbiguous() {
        RoutingTestSupport().use { env ->
            var checked = 0
            for (profile in profiles) {
                val listed = profile.windowsExecutables.map { RegistryProfiles.WINDOWS_GROUP to it } +
                    profile.linuxExecutables.map { RegistryProfiles.LINUX_GROUP to it }
                for ((group, exe) in listed) {
                    val file = env.put("${profile.id}-$group/$exe", bytesFor(profile, group, exe))
                    val identification = env.inspect(file, profiles).identification
                    val hit = identification as? Identification.Identified
                        ?: throw AssertionError("${profile.id} $group $exe: $identification")
                    assertEquals("${profile.id} $exe", profile.id, hit.identity.game.value)
                    assertEquals("${profile.id} $exe group", group, hit.identity.group)
                    assertEquals(profile.name, hit.identity.displayName)
                    checked++
                }
            }
            assertTrue("checked $checked executables", checked >= 12)
        }
    }

    @Test
    fun theSameFileNameInTwoFoldersIsToldApartByFolder() {
        RoutingTestSupport().use { env ->
            val x64 = env.put("g/BinLinux/BeamNG.drive.x64", H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64))
            val lifted = env.put("g/BinLinuxArm64/BeamNG.drive.x64", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER))
            val stray = env.put("downloads/BeamNG.drive.x64", H.elf(H.ELF_AARCH64, 64, H.BIONIC_LOADER))
            assertEquals("beamng-drive", (env.inspect(x64).identification as Identification.Identified).identity.game.value)
            assertEquals("beamng-drive-arm64", (env.inspect(lifted).identification as Identification.Identified).identity.game.value)
            assertEquals(Identification.Unknown, env.inspect(stray).identification)
        }
    }

    @Test
    fun versionComesFromTheIntegrityFile() {
        RoutingTestSupport().use { env ->
            val expected = listOf("0.40.4.0" to "0.40", "0.39.4.0" to "0.39", "0.34.2.0" to "0.34")
            for ((found, version) in expected) {
                env.put("v$found/${RoutingTestSupport.INTEGRITY}", RoutingTestSupport.integrity(found))
                val exe = env.put("v$found/BinLinux/BeamNG.drive.x64", H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64))
                val identity = (env.inspect(exe).identification as Identification.Identified).identity
                assertEquals(found, version, identity.version)
                assertEquals("version-file $found", identity.versionHow)
            }
            // No integrity file: the profile's default version, said as such.
            val bare = env.put("bare/BinLinux/BeamNG.drive.x64", H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64))
            val identity = (env.inspect(bare).identification as Identification.Identified).identity
            assertEquals("default", identity.versionHow)
            assertEquals("0.40", identity.version)
        }
    }

    @Test
    fun aCopiedGameThatTheRegistryListsTwiceIsAmbiguousAndTheRouterAsks() {
        // A modded or copied install that two profiles claim: build the second claim from the real BeamNG profile by id only.
        val twin = GameProfile.parse(
            java.io.File(RoutingTestSupport.GAMES, "beamng-drive.json").readText().replace("\"id\": \"beamng-drive\"", "\"id\": \"beamng-drive-copy\""),
        )!!
        RoutingTestSupport().use { env ->
            val exe = env.put("g/BinLinux/BeamNG.drive.x64", H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64))
            val ref = env.inspect(exe, profiles + twin)
            val ambiguous = ref.identification as Identification.Ambiguous
            assertEquals(listOf("beamng-drive", "beamng-drive-copy"), ambiguous.candidates.map { it.game.value })
            val decision = ProgramRoutes.router().route(ref)
            assertTrue(decision.toString(), decision is RouteDecision.Ambiguous)
        }
    }

    @Test
    fun noRegistryProfileMeansUnknownNotAGuess() {
        RoutingTestSupport().use { env ->
            val exe = env.put("anywhere/Other.x64", H.elf(H.ELF_X86_64, 64, H.GLIBC_LOADER_X64))
            assertEquals(Identification.Unknown, env.inspect(exe).identification)
        }
    }
}
