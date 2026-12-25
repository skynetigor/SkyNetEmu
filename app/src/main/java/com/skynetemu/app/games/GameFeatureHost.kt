package com.skynetemu.app.games

import android.content.Context
import com.skynetemu.app.launch.linux.GameLaunchCommand
import com.skynetemu.app.launch.sidecar.SidecarComponent
import com.skynetemu.app.routing.ProgramRoutes
import com.skynetemu.core.api.PlatformId
import com.skynetemu.core.api.PluginId
import com.skynetemu.core.api.features.FeatureDeclaration
import com.skynetemu.core.api.games.GameAdapter
import com.skynetemu.core.api.games.GameFeature
import com.skynetemu.core.api.games.GameRef
import com.skynetemu.core.features.FeatureRegistry
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.gameprofile.GameProfiles
import com.winlator.cmod.linux.LinuxRuntime
import com.winlator.cmod.linux.LinuxSession
import com.winlator.cmod.xenvironment.ImageFs
import java.io.File
import java.util.concurrent.ConcurrentHashMap

/** A game feature with the integration of one platform. */
class DeclaredGameFeature(val feature: GameFeature, val integration: CompanionIntegration)

/** A declared feature after the editor read the game: [read] is null when the game does not offer it for this program. */
class LoadedGameFeature(val declared: DeclaredGameFeature, val read: Any?, val steamBlocked: Boolean) {
    val feature: GameFeature get() = declared.feature
    val integration: CompanionIntegration get() = declared.integration
}

/** What the launch gets back from the game features: what to start before the game, what could not apply, and why a launch must stop. */
class CompanionsResult(
    val components: List<SidecarComponent> = emptyList(),
    /** Features that are on but did not start: the feature's name and the reason (shown to the user, the game starts without them). */
    val skipped: List<Skip> = emptyList(),
    val failure: Failure? = null,
    /** Features whose components were removed from the game because they do not run in this launch (or could not be). */
    val retired: List<Retired> = emptyList(),
) {
    class Skip(val name: String, val reason: String)

    /** The result of retiring one feature's components: the names of what was removed and of what could not be. */
    class Retired(val name: String, val removed: List<String>, val failed: List<String>)

    /** The messages to log and show for the retired features (one per feature that had something to remove or could not remove it). */
    fun retireNotices(): List<String> = retired.map {
        if (it.failed.isNotEmpty()) "${it.name} mod could not be removed from the game: ${it.failed.first()}"
        else "${it.name} mod removed from the game: ${it.name} is not used in this session."
    }

    /** A companion that cannot start: the dialog's title and first sentence, and the message. */
    class Failure(val title: String, val lead: String, val message: String)
}

/**
 * The one place shared code meets the features of a game. A game's adapter declares its features ([GameAdapter.featureDeclarations]); this host
 * finds the adapter of a program, orders and starts the companions of a launch, and reads what the shortcut editor shows. It never names a
 * game or a feature: everything it knows comes from the declarations.
 */
object GameFeatureHost {
    /** The setting name of a feature's on/off switch in [GameFeature.legacyExtras]. */
    const val ENABLED = "enabled"

    private const val NO_PROGRAM_REASON = "This shortcut does not start the game as a program (a Steam game must be started without Steam)."
    private const val PROGRAM_NOT_FOUND = "The game's program could not be found."

    /** Each adapter's declarations are checked once by the feature registry (duplicate ids, missing dependencies). */
    private val checked = ConcurrentHashMap<String, Boolean>()

    // ---- finding the features of a game ---------------------------------------------------------------------------------------

    private fun declarationsOf(adapter: GameAdapter, platform: PlatformId): List<DeclaredGameFeature> {
        checked.getOrPut(adapter.id.value) {
            FeatureRegistry(mapOf(ProgramRoutes.LINUX to adapter.featureDeclarations(ProgramRoutes.LINUX),
                ProgramRoutes.WINDOWS to adapter.featureDeclarations(ProgramRoutes.WINDOWS)))
            true
        }
        return adapter.featureDeclarations(platform).mapNotNull(::declared)
    }

    private fun declared(declaration: FeatureDeclaration): DeclaredGameFeature? {
        val feature = declaration.feature as? GameFeature ?: return null
        val integration = declaration.integration as? CompanionIntegration ?: return null
        return DeclaredGameFeature(feature, integration)
    }

    /** The adapter of the program a shortcut starts on [platform], or null when it is no known game. Pure. */
    @JvmStatic
    fun adapterFor(platform: PlatformId, program: String?): GameAdapter? =
        if (program.isNullOrEmpty()) null else GameAdapters.registry.find(GameRef(platform, program = program))

    /** The features the game of [program] declares on [platform], in launch order. Pure: reads no files. */
    @JvmStatic
    fun declared(platform: PlatformId, program: String?): List<DeclaredGameFeature> =
        adapterFor(platform, program)?.let { declarationsOf(it, platform) }.orEmpty()

    /** The program a Linux shortcut starts as a host file: its own path, or for a Steam game started without Steam the profile's executable. */
    @JvmStatic
    fun linuxProgramOf(context: Context, container: Container, shortcut: Shortcut, profile: GameProfiles.Effective?): File? {
        val guest = if (shortcut.isSteamGame) profile?.executableGuest else shortcut.path
        if (guest.isNullOrEmpty() || !guest.startsWith("/")) return null
        return LinuxSession.hostFile(context, container, guest)
    }

    /** A Windows shortcut's program as the registry sees it: the path after `wine`, which may keep a leading space and quotes. */
    @JvmStatic
    fun windowsProgramPath(path: String?): String? = path?.trim()?.trim('"', '\'')?.takeIf { it.isNotEmpty() }

    // ---- the switch of a feature -----------------------------------------------------------------------------------------------

    @JvmStatic
    fun enabledExtra(feature: GameFeature): String = feature.legacyExtras.getValue(ENABLED)

    /** The switch of a shortcut: "1" in its extra. Reading changes nothing. */
    @JvmStatic
    fun isEnabled(feature: GameFeature, shortcut: Shortcut?): Boolean = shortcut?.getExtra(enabledExtra(feature)) == "1"

    private fun enabledFeatures(shortcut: Shortcut): List<GameFeature> =
        GameAdapters.registry.all().flatMap { adapter ->
            listOf(ProgramRoutes.LINUX, ProgramRoutes.WINDOWS).flatMap { declarationsOf(adapter, it) }
        }.map { it.feature }.distinctBy { it.id }.filter { isEnabled(it, shortcut) }

    // ---- the launch ---------------------------------------------------------------------------------------------------------------

    /**
     * A Linux session: starts the companions of the game the session's [command] runs, and removes the components of the game's features that do
     * not run in it. [container] is the container the session is built for. A program that is no known game, or a shortcut with no game feature
     * switched on, costs only the lookup of its adapter.
     */
    @JvmStatic
    fun prepareLinux(
        context: Context, imageFs: ImageFs, container: Container, runtime: LinuxRuntime.Installed?, shortcut: Shortcut, command: Array<String>,
    ): CompanionsResult {
        val direct = GameLaunchCommand.directProgram(command) ?: return skippedAll(shortcut, NO_PROGRAM_REASON)
        val program = LinuxSession.hostFile(context, container, direct.first) ?: return skippedAll(shortcut, PROGRAM_NOT_FOUND)
        val adapter = adapterFor(ProgramRoutes.LINUX, program.path)
            ?: return skippedAll(shortcut) { "This program is not a game ${it.name} supports." }
        return run(declarationsOf(adapter, ProgramRoutes.LINUX), GameLaunchFacts(context, imageFs, container, shortcut, program, direct.second, runtime))
    }

    /** A Wine session: starts the companions of the game whose executable is [program], started with [arguments]. */
    @JvmStatic
    fun prepareWindows(
        context: Context, imageFs: ImageFs, container: Container, shortcut: Shortcut, program: File?, arguments: List<String>,
    ): CompanionsResult {
        if (program == null) return skippedAll(shortcut, PROGRAM_NOT_FOUND)
        val adapter = adapterFor(ProgramRoutes.WINDOWS, program.path)
            ?: return skippedAll(shortcut) { "This program is not a game ${it.name} supports." }
        return run(declarationsOf(adapter, ProgramRoutes.WINDOWS), GameLaunchFacts(context, imageFs, container, shortcut, program, arguments, null))
    }

    private fun skippedAll(shortcut: Shortcut, reason: String): CompanionsResult = skippedAll(shortcut) { reason }

    private fun skippedAll(shortcut: Shortcut, reason: (GameFeature) -> String): CompanionsResult =
        CompanionsResult(skipped = enabledFeatures(shortcut).map { CompanionsResult.Skip(it.name, reason(it)) })

    /** Runs the features in declaration order: a feature that an earlier one excludes is skipped, a failure stops the launch. */
    private fun run(declarations: List<DeclaredGameFeature>, facts: GameLaunchFacts): CompanionsResult {
        val components = ArrayList<SidecarComponent>()
        val skipped = ArrayList<CompanionsResult.Skip>()
        val running = HashSet<PluginId>()
        for ((index, entry) in declarations.withIndex()) {
            val feature = entry.feature
            if (!isEnabled(feature, facts.shortcut)) continue
            val blocker = GameFeatureRules.blockerOf(declarations.map { it.feature }, index) { isEnabled(it, facts.shortcut) }
            if (blocker != null) {
                skipped.add(CompanionsResult.Skip(feature.name, GameFeatureRules.exclusionReason(feature, blocker)))
                continue
            }
            when (val outcome = entry.integration.prepare(facts)) {
                CompanionOutcome.Off -> {}
                is CompanionOutcome.Skipped -> skipped.add(CompanionsResult.Skip(feature.name, outcome.reason))
                is CompanionOutcome.Run -> { components.add(outcome.component); running.add(feature.id) }
                is CompanionOutcome.Failed -> return CompanionsResult(
                    components, skipped, CompanionsResult.Failure(entry.integration.labels.failureTitle, entry.integration.labels.failureLead, outcome.message))
            }
        }
        return CompanionsResult(components, skipped, retired = retire(declarations, running, facts))
    }

    /** Removes the components of every declared feature that does not run in this launch, so the game never loads them. Never throws. */
    private fun retire(declarations: List<DeclaredGameFeature>, running: Set<PluginId>, facts: GameLaunchFacts): List<CompanionsResult.Retired> {
        val notRunning = GameFeatureRules.toRetire(declarations.map { it.feature }, running).map { it.id }.toSet()
        return declarations.filter { it.feature.id in notRunning }.mapNotNull { entry ->
            val outcome = try {
                entry.integration.retire(facts)
            } catch (e: RuntimeException) {
                RetireOutcome(failed = listOf(e.message ?: e.javaClass.simpleName))
            }
            if (outcome.removed.isEmpty() && outcome.failed.isEmpty()) null
            else CompanionsResult.Retired(entry.feature.name, outcome.removed, outcome.failed)
        }
    }

    // ---- the shortcut editor --------------------------------------------------------------------------------------------------

    /** Reads the game's files for each feature the game declares (blocking: off the UI thread). */
    @JvmStatic
    fun read(declared: List<DeclaredGameFeature>, base: GameEditorBase, linux: Boolean): List<LoadedGameFeature> {
        val steamBlocked = linux && base.shortcut.isSteamGame && base.profile?.runsWithoutSteam() != true
        return declared.map { LoadedGameFeature(it, it.integration.read(base), steamBlocked) }
    }

    /** What the editor shows for a loaded feature: its own answer, except that a Steam game started through the client has no program to pair with. */
    @JvmStatic
    fun supportOf(
        item: LoadedGameFeature, live: GameEditorLive, values: GameFeatureValues,
    ): com.skynetemu.core.api.features.Support {
        val support = item.integration.support(item.read!!, live, values)
        if (support is com.skynetemu.core.api.features.Support.Supported && item.steamBlocked)
            return com.skynetemu.core.api.features.Support.Unsupported("${item.feature.name} needs \"Launch without Steam\" to be on in the game profile.")
        return support
    }
}
