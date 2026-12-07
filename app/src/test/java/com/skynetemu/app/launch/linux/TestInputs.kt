package com.skynetemu.app.launch.linux

/** Variations of planner inputs for Java tests (a Kotlin data class `copy` with named arguments is not callable by name from Java). */
object TestInputs {
    @JvmStatic
    fun forSteamGame(i: FexBionicInputs, appId: String, steamThunksJson: String?): FexBionicInputs =
        i.copy(appId = appId, steamThunksJson = steamThunksJson)
}
