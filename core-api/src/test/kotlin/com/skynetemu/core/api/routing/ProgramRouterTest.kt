package com.skynetemu.core.api.routing

import com.skynetemu.core.api.PlatformFlavor
import com.skynetemu.core.api.PlatformId
import org.junit.Assert.assertEquals
import org.junit.Assert.assertThrows
import org.junit.Assert.assertTrue
import org.junit.Test

class ProgramRouterTest {
    private fun route(platform: String, runtime: String, emulator: String = "none", adapter: String? = null, flavor: PlatformFlavor = PlatformFlavor.DEFAULT) =
        Route(PlatformId(platform), flavor, RuntimeId(runtime), EmulatorId(emulator), DisplayServerId("disp"), adapter?.let { AdapterId(it) })

    private fun rule(name: String, priority: Int, conditions: RouteConditions, route: Route, adapterFromGame: Boolean = false) =
        DataRouteRule(RuleName(name), priority, conditions, route, adapterFromGame)

    private val peRoute = route("p1", "r1")
    private val elfRoute = route("p2", "r2")
    private val specific = route("p2", "r3", "e1", adapter = "x")

    private val rules = listOf(
        rule("generic-pe", 10, RouteConditions(formats = setOf(ExecutableFormat.PE)), peRoute),
        rule("generic-elf", 10, RouteConditions(formats = setOf(ExecutableFormat.ELF)), elfRoute),
        rule("game-elf", 100, RouteConditions(formats = setOf(ExecutableFormat.ELF), games = setOf(GameId("g"))), specific),
    )

    private fun elfInfo(path: String = "/a/b") = ExecutableInfo("b", ExecutableFormat.ELF, CpuArchitecture.X86_64, 64, libc = LibcFlavor.GLIBC, location = LocationFacts(path = path))
    private val identity = GameIdentity(GameId("g"), "G", "1", "default", "n", "/a")

    @Test
    fun genericRuleWhenGameUnknown() {
        val decision = ProgramRouter(rules).route(ProgramRef(elfInfo())) as RouteDecision.Chosen
        assertEquals(elfRoute, decision.route)
        assertEquals("generic-elf", decision.byRule.value)
        assertEquals(listOf("format ELF"), decision.reasons)
        assertTrue(decision.alternatives.isEmpty())
    }

    @Test
    fun specificRuleWinsAndLowerRulesAreAlternatives() {
        val decision = ProgramRouter(rules).route(ProgramRef(elfInfo(), Identification.Identified(identity))) as RouteDecision.Chosen
        assertEquals(specific, decision.route)
        assertEquals("game-elf", decision.byRule.value)
        assertEquals(listOf(elfRoute), decision.alternatives)
    }

    @Test
    fun resultDoesNotDependOnRuleOrder() {
        val program = ProgramRef(elfInfo(), Identification.Identified(identity))
        val expected = ProgramRouter(rules).route(program)
        repeat(10) { seed ->
            assertEquals(expected, ProgramRouter(rules.shuffled(java.util.Random(seed.toLong()))).route(program))
        }
    }

    @Test
    fun equalPriorityWithDifferentRoutesIsAmbiguous() {
        val tie = rules + rule("also-elf", 10, RouteConditions(formats = setOf(ExecutableFormat.ELF)), specific)
        val decision = ProgramRouter(tie).route(ProgramRef(elfInfo())) as RouteDecision.Ambiguous
        assertEquals(setOf(elfRoute, specific), decision.candidates.toSet())
        assertEquals(listOf("also-elf", "generic-elf"), decision.rules.map { it.value })
    }

    @Test
    fun equalPriorityWithTheSameRouteIsNotAmbiguous() {
        val twin = rules + rule("another-elf", 10, RouteConditions(formats = setOf(ExecutableFormat.ELF)), elfRoute)
        val decision = ProgramRouter(twin).route(ProgramRef(elfInfo())) as RouteDecision.Chosen
        assertEquals("another-elf", decision.byRule.value) // smallest name is credited
    }

    @Test
    fun ambiguousIdentificationIsResolvedPerCandidate() {
        val other = identity.copy(game = GameId("h"))
        val sameRoute = ProgramRef(elfInfo(), Identification.Ambiguous(listOf(identity, other)))
        // game g gets the specific route, game h the generic one: the candidates disagree, so the router asks.
        val decision = ProgramRouter(rules).route(sameRoute) as RouteDecision.Ambiguous
        assertEquals(setOf(specific, elfRoute), decision.candidates.toSet())
        // Both candidates falling to the same generic rule is not ambiguous.
        val generic = ProgramRef(elfInfo(), Identification.Ambiguous(listOf(identity.copy(game = GameId("h")), identity.copy(game = GameId("i")))))
        val chosen = ProgramRouter(rules).route(generic) as RouteDecision.Chosen
        assertEquals(elfRoute, chosen.route)
        assertTrue(chosen.reasons.last().contains("ambiguous"))
    }

    @Test
    fun adapterIsTakenFromTheGameWhenAsked() {
        val rules = listOf(rule("r", 1, RouteConditions(requiresGame = true), elfRoute, adapterFromGame = true))
        val decision = ProgramRouter(rules).route(ProgramRef(elfInfo(), Identification.Identified(identity))) as RouteDecision.Chosen
        assertEquals(AdapterId("g"), decision.route.adapter)
        assertTrue(ProgramRouter(rules).route(ProgramRef(elfInfo())) is RouteDecision.Unsupported)
    }

    @Test
    fun unsupportedWithReasons() {
        val missing = ProgramRouter(rules).route(ProgramRef(ExecutableProbe.missing("x"))) as RouteDecision.Unsupported
        assertTrue(missing.reasons.single().contains("missing"))
        val other = ProgramRouter(rules).route(ProgramRef(ExecutableInfo("x", ExecutableFormat.OTHER))) as RouteDecision.Unsupported
        assertTrue(other.reasons.single().contains("no routing rule matches"))
    }

    @Test
    fun platformFilterRemovesImpossibleRoutes() {
        val filter = RouteFilter { r, _ -> if (r.runtime == RuntimeId("r3")) "backend r3 cannot run this" else null }
        val decision = ProgramRouter(rules, filter).route(ProgramRef(elfInfo(), Identification.Identified(identity))) as RouteDecision.Chosen
        assertEquals(elfRoute, decision.route)
        val refuseAll = RouteFilter { _, _ -> "no" }
        val none = ProgramRouter(rules, refuseAll).route(ProgramRef(elfInfo())) as RouteDecision.Unsupported
        assertTrue(none.reasons.any { it.contains("refused: no") })
    }

    @Test
    fun hintChoosesAmongOfferedRoutesOnly() {
        val program = ProgramRef(elfInfo(), Identification.Identified(identity))
        val router = ProgramRouter(rules)
        val picked = router.route(program, hint = RouteHint(elfRoute)) as RouteDecision.Chosen
        assertEquals(elfRoute, picked.route)
        assertEquals(ProgramRouter.USER_HINT, picked.byRule)
        assertEquals(listOf(specific), picked.alternatives)
        val bogus = router.route(program, hint = RouteHint(peRoute)) as RouteDecision.Chosen
        assertEquals(specific, bogus.route)
        assertTrue(bogus.reasons.last().contains("ignored"))
    }

    @Test
    fun conditionsAreAllRequired() {
        val c = RouteConditions(
            formats = setOf(ExecutableFormat.ELF), architectures = setOf(CpuArchitecture.ARM64), libcs = setOf(LibcFlavor.BIONIC),
            bits = setOf(64), extensions = setOf("x64"), insideManagedLibrary = true, onSharedStorage = false,
            deviceFlags = setOf("f"), withoutDeviceFlags = setOf("g"),
        )
        val ok = ExecutableInfo("a.x64", ExecutableFormat.ELF, CpuArchitecture.ARM64, 64, libc = LibcFlavor.BIONIC, location = LocationFacts("/a.x64", false, true))
        val device = DeviceFacts(setOf("f"))
        assertTrue(c.check(ok, null, device)!!.isNotEmpty())
        assertEquals(null, c.check(ok.copy(libc = LibcFlavor.GLIBC), null, device))
        assertEquals(null, c.check(ok.copy(location = LocationFacts("/a.x64", true, true)), null, device))
        assertEquals(null, c.check(ok, null, DeviceFacts(setOf("f", "g"))))
        assertEquals(null, c.check(ok, null, DeviceFacts()))
    }

    @Test
    fun duplicateRuleNamesAreRejected() {
        assertThrows(IllegalArgumentException::class.java) { ProgramRouter(rules + rules.first()) }
    }

    @Test
    fun routeDisplayForm() {
        assertEquals("(p2, default, r3, e1, disp, x)", specific.toString())
    }
}
