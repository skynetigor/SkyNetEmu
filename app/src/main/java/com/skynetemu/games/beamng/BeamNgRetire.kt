package com.skynetemu.games.beamng

import android.util.Log
import com.skynetemu.app.games.GameLaunchFacts
import com.skynetemu.app.games.RetireOutcome

/**
 * Retiring a BeamNG feature: removes its [ModFootprint] from the game's user folder, for a Linux or a Windows launch alike. The only difference
 * between the two is how the user folder is found ([BeamNgUserFolder]); a launch whose folder is not known has nothing installed and nothing to remove.
 */
object BeamNgRetire {
    private const val TAG = "BeamNgRetire"

    @JvmStatic
    fun linux(facts: GameLaunchFacts, footprint: ModFootprint): RetireOutcome =
        remove(BeamNgUserFolder.linux(facts), footprint)

    @JvmStatic
    fun windows(facts: GameLaunchFacts, footprint: ModFootprint): RetireOutcome {
        val userPath = BeamNgUserFolder.windows(facts) ?: return RetireOutcome.NONE
        return remove(userPath, footprint)
    }

    private fun remove(userPath: java.io.File, footprint: ModFootprint): RetireOutcome {
        val current = BeamNgUserFolder.current(userPath)
        if (!current.isDirectory) return RetireOutcome.NONE
        val report = ModRemoval.apply(current, footprint)
        if (!report.nothingHappened) Log.i(TAG, "removed " + report.removed + (if (report.failed.isEmpty()) "" else ", could not remove " + report.failed) + " in " + current.path)
        return RetireOutcome(report.removed, report.failed)
    }
}
