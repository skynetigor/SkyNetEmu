package com.skynetemu.app.platform

import android.content.Context
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import org.json.JSONObject

/**
 * What the Steam flavor does with containers: finding, creating and marking the managed one. Exposed by [SteamLinuxPlatform].
 *
 * The flavor of a container is DERIVED, never stored (decision of phase 5b, see D9c): today every Linux container is the one managed
 * Steam container, so "is it Steam's" is "is it a Linux container". Containers made by 0.2.x keep working unchanged and nothing is
 * written on load. The existing `linuxManaged=steam` extra stays what it was (a marker that only [find] prefers).
 */
interface SteamContainers {
    /** Whether the container is the app's managed Steam container (the shared Linux container: every Linux container but the user's desktops). Null is not managed. */
    fun isManaged(container: Container?): Boolean

    /** The managed Steam container (the one carrying the marker, else the Linux container with the lowest id that is not a user's desktop), or null. */
    fun find(manager: ContainerManager): Container?

    /** Writes the managed marker into the container's extras (the caller saves). */
    fun mark(container: Container)

    /** Removes the Steam keys from a container profile that is being imported: the app makes its own Steam container. */
    fun stripSteamKeys(extra: JSONObject)

    /**
     * Brings the Steam container and its client shortcut in line with what is installed: creates the container when every component is
     * installed and there is none; the client shortcut exists only while the container's runtime does. Null while it cannot exist.
     * Do not call while iterating the manager's containers.
     */
    fun ensure(context: Context, manager: ContainerManager): Container?

    /** The shared Linux container cannot be reset or deleted: this is [ensure]. */
    fun reset(context: Context, manager: ContainerManager): Container?
}

/** What the Steam flavor does with shortcuts: the games installed in Steam (the shortcut of the old Steam client is no longer made). */
interface SteamShortcuts {
    /** Removes the shortcut of the old Steam client (the SteamOS one) from the container, if it is still there. The app signs in to Steam itself now. */
    fun removeClient(context: Context, container: Container)

    /** Makes the container's Steam game shortcuts match what Steam has installed. */
    fun syncGames(context: Context, container: Container?)
}
