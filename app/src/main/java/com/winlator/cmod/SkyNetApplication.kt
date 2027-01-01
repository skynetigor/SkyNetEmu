package com.winlator.cmod

import android.app.Application
import com.winlator.cmod.telemetry.Telemetry
import dagger.hilt.android.HiltAndroidApp

/**
 * The application class. `@HiltAndroidApp` generates the application component, which Hilt creates per process. The component is built lazily: nothing is injected here, so no binding is created until code asks for it
 * (see `AppPlatforms`, which goes through an entry point). Nothing in this `onCreate` touches the graph.
 */
@HiltAndroidApp
class SkyNetApplication : Application() {
    override fun onCreate() {
        super.onCreate()
        instance = this
        com.winlator.cmod.linux.LinuxRuntimeCatalog.init(this)
        // Only the main process reports; any other process has nothing to report.
        val process = getProcessName()
        if (process == null || process == packageName) {
            com.winlator.cmod.perf.PerformanceSession.recoverGpu(this)
            com.skynetemu.app.downloads.DownloadProviders.register(com.skynetemu.app.steamlibrary.SteamDownloadProvider)
            com.skynetemu.app.downloads.DownloadCenter.init(this)
            com.skynetemu.app.downloads.DownloadCenter.watchEnded(com.skynetemu.app.steam.SteamErrors::downloadEnded)
            Thread({
                // An update that was cut off while it was put in place comes first: the game is neither build until then.
                com.skynetemu.app.steamlibrary.SteamUpdates.load(this)
                com.skynetemu.app.steamlibrary.SteamUpdates.swapWaiting(this)
                com.skynetemu.app.steamlibrary.SteamDownloads.restore()
            }, "steam-downloads-restore").start()
            Telemetry.init(this)
            // The registry (game profiles, defaults) is asked of the network at every start; the saved copies are for when it cannot be reached.
            com.winlator.cmod.contents.RegistryCache.refreshInBackground(this)
        }
    }

    companion object {
        /** Set in `onCreate`; for code that cannot be injected and needs an entry point. */
        @JvmStatic
        var instance: SkyNetApplication? = null
            private set
    }
}
