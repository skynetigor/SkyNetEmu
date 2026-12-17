package com.skynetemu.core.api

/**
 * Open set of platform ids (not an enum): a platform is a value declared by its own module, `:core-api` and `:core`
 * never list them (dependency rule 2 of the plan). Persisted as a string (decision D4).
 */
@JvmInline
value class PlatformId(val value: String) {
    init {
        require(IdSyntax.isValid(value)) { "invalid platform id '$value': ${IdSyntax.RULE}" }
    }

    override fun toString(): String = value
}

/**
 * Variant of a platform that brings its own services (for example a managed-library flavor of one platform). Open set for
 * the same reason as [PlatformId]; [DEFAULT] is the plain platform.
 */
@JvmInline
value class PlatformFlavor(val value: String) {
    init {
        require(IdSyntax.isValid(value)) { "invalid platform flavor '$value': ${IdSyntax.RULE}" }
    }

    override fun toString(): String = value

    companion object {
        val DEFAULT = PlatformFlavor("default")
    }
}

/** Platform id plus flavor: the key of the platform map that `:core` builds from the injected bindings. */
data class PlatformKey(val id: PlatformId, val flavor: PlatformFlavor = PlatformFlavor.DEFAULT) {
    /**
     * The one-member string that DI map bindings use as their key (Dagger cannot key a multibinding by a data class under
     * KSP): the id for the default flavor, otherwise `id:flavor`.
     */
    val bindingKey: String
        get() = if (flavor == PlatformFlavor.DEFAULT) id.value else "${id.value}:${flavor.value}"

    override fun toString(): String = bindingKey
}

/**
 * A platform (a family of related services: containers, shortcuts, launching). Only the identity and the declared
 * capabilities live here for now; the services are added by later phases when the types they return exist.
 */
interface GamePlatform {
    val id: PlatformId
    val flavor: PlatformFlavor get() = PlatformFlavor.DEFAULT
    val key: PlatformKey get() = PlatformKey(id, flavor)

    /** CPU emulator categories this platform declares explicitly (6b of the plan). Empty means none declared. */
    val emulatorKinds: Set<EmulatorKind> get() = emptySet()

    /** Display protocols this platform declares explicitly (6f of the plan). Empty means none declared. */
    val displayProtocols: Set<DisplayProtocol> get() = emptySet()

    /** Starts programs of this platform. The default refuses, so a platform that only declares identity still compiles. */
    fun launcher(): GameLauncher = GameLauncher.UNSUPPORTED
}

/**
 * What a launcher needs from its caller: the screen, the X server state and the lifecycle live in the app's activity, which
 * implements the platform-specific sub-interface its platforms expect. Marker only; platform modules declare what they call.
 */
interface LaunchHost

/** Starts the program of one platform in [LaunchHost]. Called off the main thread by the caller that owns the host. */
fun interface GameLauncher {
    fun start(host: LaunchHost)

    companion object {
        val UNSUPPORTED = GameLauncher { throw UnsupportedOperationException("this platform has no launcher") }
    }
}

/** Category of a CPU emulator; the concrete emulator is an open set of ids (decision D15). */
enum class EmulatorKind { NONE, BOX64, FEX, CROSS86, OTHER }

/** Display protocol a display server speaks; [HEADLESS] is the test double (6f). */
enum class DisplayProtocol { X11, WAYLAND, HEADLESS }

/** Shared syntax of persisted ids: lower-case ASCII letters, digits and '-', starting with a letter. */
internal object IdSyntax {
    const val RULE = "must match [a-z][a-z0-9-]*"
    private val pattern = Regex("[a-z][a-z0-9-]*")

    fun isValid(value: String): Boolean = pattern.matches(value)
}
