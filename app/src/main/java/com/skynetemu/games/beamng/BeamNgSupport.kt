package com.skynetemu.games.beamng

import java.io.File

/**
 * What BeamNG's adapter says about a feature that runs beside the game (BeamMP's launcher, BeamNG.Earth's world server) for one program,
 * from the program and the game's files as they are.
 */
sealed interface BeamNgSupport {
    /** The program is not one the feature applies to: the editor shows nothing for it. */
    object NotOffered : BeamNgSupport

    /** The feature cannot run for this program or version; [reason] is the one line the editor shows beside the disabled switch. */
    data class Unavailable(val reason: String) : BeamNgSupport

    /** The feature can run; [gameRoot] is the game's folder (what the companion is pointed at). */
    data class Available(val gameRoot: File) : BeamNgSupport
}
