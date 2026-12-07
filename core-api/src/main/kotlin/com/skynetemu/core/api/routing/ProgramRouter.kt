package com.skynetemu.core.api.routing

import com.skynetemu.core.api.PlatformFlavor
import com.skynetemu.core.api.PlatformId

/** The target of a program: the five axes of section 5 of the plan plus the per-game adapter (null for none). */
data class Route(
    val platform: PlatformId,
    val flavor: PlatformFlavor,
    val runtime: RuntimeId,
    val emulator: EmulatorId,
    val displayServer: DisplayServerId,
    val adapter: AdapterId? = null,
) {
    override fun toString(): String =
        "($platform, $flavor, $runtime, $emulator, $displayServer, ${adapter ?: "-"})"
}

/** Device facts a rule may look at, as open flags (for example a GPU class); empty by default. */
data class DeviceFacts(val flags: Set<String> = emptySet())

/** A probed program and what the identifier made of it. */
data class ProgramRef(val info: ExecutableInfo, val identification: Identification = Identification.Unknown) {
    /** The identified game, or null when unknown or ambiguous. */
    val identity: GameIdentity?
        get() = (identification as? Identification.Identified)?.identity
}

/** What a rule returns when it applies: the route and the reasons, in words. */
data class RuleMatch(val route: Route, val reasons: List<String>)

/**
 * One routing rule. Rules are pure: the same input gives the same answer. [priority] orders rules (higher first); names are
 * unique within one router and break ties deterministically.
 *
 * [evaluate] receives the program with a specific game identity (or none), never an ambiguous identification: the router
 * resolves ambiguity by evaluating each candidate.
 */
interface RouteRule {
    val name: RuleName
    val priority: Int
    fun evaluate(info: ExecutableInfo, identity: GameIdentity?, device: DeviceFacts): RuleMatch?
}

/**
 * Declarative conditions of a [DataRouteRule]. An empty set means "any"; every non-empty condition must hold.
 *
 * @param requiresGame the program must be identified as a game (any game)
 * @param games identified as one of these games (implies [requiresGame])
 * @param groups identified through an executable entry of one of these groups
 * @param extensions the file extension (lower case, no dot) is one of these
 * @param insideManagedLibrary when set, must equal the location fact
 * @param onSharedStorage when set, must equal the location fact
 * @param deviceFlags all of these must be among the device's flags
 * @param withoutDeviceFlags none of these may be among the device's flags
 */
data class RouteConditions(
    val formats: Set<ExecutableFormat> = emptySet(),
    val architectures: Set<CpuArchitecture> = emptySet(),
    val libcs: Set<LibcFlavor> = emptySet(),
    val bits: Set<Int> = emptySet(),
    val extensions: Set<String> = emptySet(),
    val requiresGame: Boolean = false,
    val games: Set<GameId> = emptySet(),
    val groups: Set<String> = emptySet(),
    val insideManagedLibrary: Boolean? = null,
    val onSharedStorage: Boolean? = null,
    val deviceFlags: Set<String> = emptySet(),
    val withoutDeviceFlags: Set<String> = emptySet(),
) {
    /** The reasons for a match, or null when a condition fails. */
    fun check(info: ExecutableInfo, identity: GameIdentity?, device: DeviceFacts): List<String>? {
        val reasons = ArrayList<String>()
        if (formats.isNotEmpty()) { if (info.format !in formats) return null; reasons += "format ${info.format}" }
        if (architectures.isNotEmpty()) { if (info.architecture !in architectures) return null; reasons += "architecture ${info.architecture}" }
        if (libcs.isNotEmpty()) { if (info.libc !in libcs) return null; reasons += "libc ${info.libc}" }
        if (bits.isNotEmpty()) { if (info.bits !in bits) return null; reasons += "${info.bits}-bit" }
        if (extensions.isNotEmpty()) { if (info.extension !in extensions) return null; reasons += "extension .${info.extension}" }
        if (requiresGame || games.isNotEmpty() || groups.isNotEmpty()) {
            if (identity == null) return null
            if (games.isNotEmpty()) { if (identity.game !in games) return null }
            if (groups.isNotEmpty()) { if (identity.group !in groups) return null }
            reasons += "game ${identity.game}" + (identity.version?.let { " $it" } ?: "") + " (${identity.group})"
        }
        if (insideManagedLibrary != null) {
            if (info.location.insideManagedLibrary != insideManagedLibrary) return null
            reasons += if (insideManagedLibrary) "inside the managed library" else "outside the managed library"
        }
        if (onSharedStorage != null) {
            if (info.location.onSharedStorage != onSharedStorage) return null
            reasons += if (onSharedStorage) "on shared storage" else "not on shared storage"
        }
        if (deviceFlags.isNotEmpty()) { if (!device.flags.containsAll(deviceFlags)) return null; reasons += "device has $deviceFlags" }
        if (withoutDeviceFlags.isNotEmpty()) {
            if (withoutDeviceFlags.any { it in device.flags }) return null
            reasons += "device has none of $withoutDeviceFlags"
        }
        return reasons
    }
}

/**
 * A rule that is data: [conditions] and a [route]. With [adapterFromGame] the identified game's id becomes the route's
 * adapter id (when a game is identified); otherwise the route is used as given.
 */
data class DataRouteRule(
    override val name: RuleName,
    override val priority: Int,
    val conditions: RouteConditions,
    val route: Route,
    val adapterFromGame: Boolean = false,
) : RouteRule {
    override fun evaluate(info: ExecutableInfo, identity: GameIdentity?, device: DeviceFacts): RuleMatch? {
        val reasons = conditions.check(info, identity, device) ?: return null
        val routed = if (adapterFromGame && identity != null) route.copy(adapter = AdapterId(identity.game.value)) else route
        return RuleMatch(routed, reasons)
    }
}

/** The user's explicit choice among the routes the router offered (kept on the shortcut later). */
data class RouteHint(val route: Route)

/** What [ProgramRouter] concluded. */
sealed interface RouteDecision {
    /**
     * @param byRule the rule that chose
     * @param reasons why it applied, in words
     * @param alternatives other routes that lower-priority rules also offered, distinct from [route], best first
     */
    data class Chosen(val route: Route, val byRule: RuleName, val reasons: List<String>, val alternatives: List<Route>) : RouteDecision

    /** Several different routes tie; the caller must ask the user, never guess. [rules] are the rules behind the candidates. */
    data class Ambiguous(val candidates: List<Route>, val rules: List<RuleName>, val reasons: List<String>) : RouteDecision

    data class Unsupported(val reasons: List<String>) : RouteDecision
}

/** Lets a platform refuse a program: returns the reason, or null to accept. Refused routes are never offered. */
fun interface RouteFilter {
    fun reject(route: Route, info: ExecutableInfo): String?
}

/**
 * Runs the rules in order (highest priority first, then by name) and returns a [RouteDecision]. Deterministic: the result does
 * not depend on the order rules were given in.
 *
 * - The best matching priority level decides. When all of its matches give the same route, that route is [RouteDecision.Chosen]
 *   (the rule with the smallest name is credited); when they give different routes the decision is [RouteDecision.Ambiguous].
 * - Routes from lower levels, and from other routes at the winning level for [RouteDecision.Chosen], are listed as alternatives.
 * - An ambiguous identification is resolved by evaluating every candidate; if they all yield the same chosen route that route
 *   wins (with a reason that says so), otherwise the decision is ambiguous.
 * - No match at all, a missing file or a refusal by [filter] is [RouteDecision.Unsupported] with the reasons.
 */
class ProgramRouter(rules: List<RouteRule>, private val filter: RouteFilter? = null) {
    private val ordered: List<RouteRule> = rules.sortedWith(compareByDescending<RouteRule> { it.priority }.thenBy { it.name })

    init {
        val names = ordered.map { it.name }
        require(names.size == names.toSet().size) { "duplicate rule names: ${names.groupBy { it }.filter { it.value.size > 1 }.keys}" }
    }

    /** The rules in evaluation order. */
    val rules: List<RouteRule> get() = ordered

    fun route(program: ProgramRef, device: DeviceFacts = DeviceFacts(), hint: RouteHint? = null): RouteDecision {
        val info = program.info
        if (info.format == ExecutableFormat.MISSING) return RouteDecision.Unsupported(listOf("the file is missing: ${info.notes.joinToString()}"))
        val identification = program.identification
        val decision = if (identification is Identification.Ambiguous) {
            routeAmbiguous(info, identification, device)
        } else {
            decide(info, program.identity, device)
        }
        return applyHint(decision, hint)
    }

    private fun applyHint(decision: RouteDecision, hint: RouteHint?): RouteDecision {
        if (hint == null) return decision
        val offered = when (decision) {
            is RouteDecision.Chosen -> listOf(decision.route) + decision.alternatives
            is RouteDecision.Ambiguous -> decision.candidates
            is RouteDecision.Unsupported -> emptyList()
        }
        if (hint.route !in offered) {
            val note = "the user's choice ${hint.route} is not among the offered routes; ignored"
            return when (decision) {
                is RouteDecision.Chosen -> decision.copy(reasons = decision.reasons + note)
                is RouteDecision.Ambiguous -> decision.copy(reasons = decision.reasons + note)
                is RouteDecision.Unsupported -> RouteDecision.Unsupported(decision.reasons + note)
            }
        }
        val alternatives = offered.filter { it != hint.route }
        return RouteDecision.Chosen(hint.route, USER_HINT, listOf("chosen by the user among the offered routes"), alternatives)
    }

    private fun routeAmbiguous(info: ExecutableInfo, identification: Identification.Ambiguous, device: DeviceFacts): RouteDecision {
        val decisions = identification.candidates.map { decide(info, it, device) }
        val chosen = decisions.filterIsInstance<RouteDecision.Chosen>()
        val note = "identification is ambiguous between " + identification.candidates.joinToString { "${it.game} (${it.group})" }
        if (chosen.size == decisions.size && chosen.map { it.route }.toSet().size == 1) {
            val first = chosen.minBy { it.byRule }
            return first.copy(reasons = first.reasons + "$note, but every candidate routes the same")
        }
        val routes = chosen.map { it.route }.distinct()
        val rules = chosen.map { it.byRule }.distinct().sorted()
        return if (routes.size > 1) {
            RouteDecision.Ambiguous(routes, rules, listOf(note))
        } else {
            val reasons = decisions.filterIsInstance<RouteDecision.Unsupported>().flatMap { it.reasons }
            RouteDecision.Unsupported(listOf(note) + reasons)
        }
    }

    private fun decide(info: ExecutableInfo, identity: GameIdentity?, device: DeviceFacts): RouteDecision {
        val refused = ArrayList<String>()
        // Matches in rule order, with refused routes dropped.
        val matches = ArrayList<Pair<RouteRule, RuleMatch>>()
        for (rule in ordered) {
            val match = rule.evaluate(info, identity, device) ?: continue
            val why = filter?.reject(match.route, info)
            if (why != null) {
                refused += "rule '${rule.name}' route ${match.route} refused: $why"
                continue
            }
            matches += rule to match
        }
        if (matches.isEmpty()) {
            return RouteDecision.Unsupported(listOf("no routing rule matches ${describe(info)}") + refused)
        }
        val top = matches.first().first.priority
        val winners = matches.filter { it.first.priority == top }
        val winningRoutes = winners.map { it.second.route }.distinct()
        val lowerRoutes = matches.filter { it.first.priority != top }.map { it.second.route }
        if (winningRoutes.size > 1) {
            return RouteDecision.Ambiguous(
                winningRoutes,
                winners.map { it.first.name }.sorted(),
                listOf("rules of priority $top disagree: " + winners.joinToString { "'${it.first.name}' -> ${it.second.route}" }),
            )
        }
        val (rule, match) = winners.first()
        // A lower route that differs from the chosen one only by its adapter is the same target seen without the game: not an alternative.
        val lower = lowerRoutes.filter { it.copy(adapter = match.route.adapter) != match.route }.distinct()
        // Likewise an alternative without an adapter that another alternative repeats with one.
        val alternatives = lower.filter { r -> r.adapter != null || lower.none { it.adapter != null && it.copy(adapter = null) == r } }
        return RouteDecision.Chosen(match.route, rule.name, match.reasons, alternatives)
    }

    private fun describe(info: ExecutableInfo): String =
        "${info.fileName} (${info.format}${if (info.architecture != CpuArchitecture.UNKNOWN) " ${info.architecture}" else ""})"

    companion object {
        /** The rule name credited when the user's choice decided. */
        val USER_HINT = RuleName("user-hint")
    }
}
