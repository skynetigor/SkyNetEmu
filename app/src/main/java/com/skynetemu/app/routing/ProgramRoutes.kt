package com.skynetemu.app.routing

import com.skynetemu.core.api.PlatformFlavor
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.routing.AdapterId
import com.skynetemu.core.api.routing.CpuArchitecture
import com.skynetemu.core.api.routing.DataRouteRule
import com.skynetemu.core.api.routing.DisplayServerId
import com.skynetemu.core.api.routing.EmulatorId
import com.skynetemu.core.api.routing.ExecutableFormat
import com.skynetemu.core.api.routing.GameId
import com.skynetemu.core.api.routing.LibcFlavor
import com.skynetemu.core.api.routing.ProgramRouter
import com.skynetemu.core.api.routing.Route
import com.skynetemu.core.api.routing.RouteConditions
import com.skynetemu.core.api.routing.RouteRule
import com.skynetemu.core.api.routing.RuleName
import com.skynetemu.core.api.routing.RuntimeId

/**
 * The candidate rule set of section 5a, as data, built from today's inventory (what the picked program is decides the route; the
 * container still decides at launch). Not used by any launch path yet. When the platform modules exist, each platform declares its own
 * ids and rules and this file goes away; the ids below are the ones the platforms use today.
 *
 * Priority levels: 10 generic by format, 50 the same with the identified game's adapter, 80 programs inside the managed library,
 * 100 rules of one game (stand-in for `GameAdapter.routes()`).
 */
object ProgramRoutes {
    val WINDOWS = PlatformId("windows")
    val LINUX = PlatformId("linux")
    val FLAVOR_MANAGED = PlatformFlavor("steam")
    val X11 = DisplayServerId("x11")

    val WINE = RuntimeId("wine")
    val WINE_ARM64 = RuntimeId("wine-arm64")
    val BIONIC = RuntimeId("bionic")
    val LIFTED = RuntimeId("lifted")

    val BOX64 = EmulatorId("box64")
    val FEX = EmulatorId("fex")

    const val PRIORITY_GENERIC = 10
    const val PRIORITY_GAME_ADAPTER = 50
    const val PRIORITY_MANAGED_LIBRARY = 80
    const val PRIORITY_GAME_RULE = 100

    private fun route(platform: PlatformId, runtime: RuntimeId, emulator: EmulatorId, flavor: PlatformFlavor = PlatformFlavor.DEFAULT, adapter: AdapterId? = null) =
        Route(platform, flavor, runtime, emulator, X11, adapter)

    /** A generic rule and its twin that adds the identified game's adapter id and ranks above it. */
    private fun withGameTwin(name: String, conditions: RouteConditions, route: Route): List<RouteRule> = listOf(
        DataRouteRule(RuleName("generic: $name"), PRIORITY_GENERIC, conditions, route),
        DataRouteRule(RuleName("game: $name"), PRIORITY_GAME_ADAPTER, conditions.copy(requiresGame = true), route, adapterFromGame = true),
    )

    private val windowsArches = setOf(
        CpuArchitecture.X86, CpuArchitecture.X86_64, CpuArchitecture.ARM64EC, CpuArchitecture.ARM64X, CpuArchitecture.UNKNOWN,
    )
    private val nativeLibcs = setOf(LibcFlavor.GLIBC, LibcFlavor.STATIC, LibcFlavor.MUSL, LibcFlavor.UNKNOWN)
    private val pe = setOf(ExecutableFormat.PE)
    private val elf = setOf(ExecutableFormat.ELF)

    fun defaultRules(): List<RouteRule> {
        val rules = ArrayList<RouteRule>()
        rules += withGameTwin("pe-arm64", RouteConditions(formats = pe, architectures = setOf(CpuArchitecture.ARM64)), route(WINDOWS, WINE_ARM64, EmulatorId.NONE))
        rules += withGameTwin("pe", RouteConditions(formats = pe, architectures = windowsArches), route(WINDOWS, WINE, EmulatorId.AUTO))
        rules += withGameTwin("elf-x86-64", RouteConditions(formats = elf, architectures = setOf(CpuArchitecture.X86_64)), route(LINUX, RuntimeId.AUTO, EmulatorId.AUTO))
        rules += withGameTwin("elf-x86", RouteConditions(formats = elf, architectures = setOf(CpuArchitecture.X86)), route(LINUX, RuntimeId.AUTO, FEX))
        rules += withGameTwin("elf-arm64-bionic", RouteConditions(formats = elf, architectures = setOf(CpuArchitecture.ARM64), libcs = setOf(LibcFlavor.BIONIC)), route(LINUX, LIFTED, EmulatorId.NONE))
        rules += withGameTwin("elf-arm64-native", RouteConditions(formats = elf, architectures = setOf(CpuArchitecture.ARM64), libcs = nativeLibcs), route(LINUX, RuntimeId.AUTO, EmulatorId.NONE))
        rules += withGameTwin("script", RouteConditions(formats = setOf(ExecutableFormat.SCRIPT)), route(LINUX, RuntimeId.AUTO, EmulatorId.AUTO))
        rules += withGameTwin("script-by-extension", RouteConditions(formats = setOf(ExecutableFormat.OTHER), extensions = setOf("sh")), route(LINUX, RuntimeId.AUTO, EmulatorId.AUTO))
        rules += withGameTwin("installer-by-extension", RouteConditions(formats = setOf(ExecutableFormat.OTHER), extensions = setOf("msi", "bat")), route(WINDOWS, WINE, EmulatorId.AUTO))
        rules += DataRouteRule(
            RuleName("managed-library: elf-x86-64"), PRIORITY_MANAGED_LIBRARY,
            RouteConditions(formats = elf, architectures = setOf(CpuArchitecture.X86_64), insideManagedLibrary = true),
            route(LINUX, BIONIC, FEX, FLAVOR_MANAGED), adapterFromGame = true,
        )
        rules += gameRules()
        return rules
    }

    /** Rules that belong to one game; they stand in for what a game module will contribute. Today: the Linux x86-64 program of the game that ships one. */
    private fun gameRules(): List<RouteRule> = listOf(
        DataRouteRule(
            RuleName("game beamng-drive: linux x86-64 program"), PRIORITY_GAME_RULE,
            RouteConditions(
                formats = elf, architectures = setOf(CpuArchitecture.X86_64),
                games = setOf(GameId("beamng-drive")), groups = setOf(RegistryProfiles.LINUX_GROUP),
            ),
            route(LINUX, BIONIC, FEX), adapterFromGame = true,
        ),
    )

    fun router(): ProgramRouter = ProgramRouter(defaultRules())
}
