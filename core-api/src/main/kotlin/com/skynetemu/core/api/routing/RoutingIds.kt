package com.skynetemu.core.api.routing

import com.skynetemu.core.api.IdSyntax

/** Id of a runtime backend (open set, same syntax as the other ids). [AUTO] leaves the choice to the platform. */
@JvmInline
value class RuntimeId(val value: String) {
    init {
        require(IdSyntax.isValid(value)) { "invalid runtime id '$value': ${IdSyntax.RULE}" }
    }

    override fun toString(): String = value

    companion object {
        /** The rule does not decide; the platform picks from the container and the device (decided at launch today). */
        val AUTO = RuntimeId("auto")
    }
}

/** Id of a CPU emulator (open set; the category is [com.skynetemu.core.api.EmulatorKind]). */
@JvmInline
value class EmulatorId(val value: String) {
    init {
        require(IdSyntax.isValid(value)) { "invalid emulator id '$value': ${IdSyntax.RULE}" }
    }

    override fun toString(): String = value

    companion object {
        /** No emulator: the program runs natively. */
        val NONE = EmulatorId("none")

        /** The rule does not decide; the container or the runtime build picks. */
        val AUTO = EmulatorId("auto")
    }
}

/** Id of a display server (open set). */
@JvmInline
value class DisplayServerId(val value: String) {
    init {
        require(IdSyntax.isValid(value)) { "invalid display server id '$value': ${IdSyntax.RULE}" }
    }

    override fun toString(): String = value
}

/** Id of a per-game adapter (open set). */
@JvmInline
value class AdapterId(val value: String) {
    init {
        require(IdSyntax.isValid(value)) { "invalid adapter id '$value': ${IdSyntax.RULE}" }
    }

    override fun toString(): String = value
}

/** Id of a game as the registry names it (open set; the registry's file ids are valid). */
@JvmInline
value class GameId(val value: String) {
    init {
        require(IdSyntax.isValid(value)) { "invalid game id '$value': ${IdSyntax.RULE}" }
    }

    override fun toString(): String = value
}

/** Name of a routing rule, shown to the user and in logs; any non-blank text without line breaks. */
@JvmInline
value class RuleName(val value: String) : Comparable<RuleName> {
    init {
        require(value.isNotBlank() && '\n' !in value) { "invalid rule name '$value'" }
    }

    override fun compareTo(other: RuleName): Int = value.compareTo(other.value)

    override fun toString(): String = value
}
