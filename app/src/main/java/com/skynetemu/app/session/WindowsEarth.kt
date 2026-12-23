package com.skynetemu.app.session

import android.util.Log
import com.skynetemu.app.earth.EarthLaunch
import com.winlator.cmod.xenvironment.XEnvironment
import java.io.File

/**
 * BeamNG.Earth for a Windows session (BeamNG running in Wine): a shortcut with the switch on gets the world server, a Linux program run through
 * FEX, as a sidecar of the session's environment, started before the game's own component and stopped with the session. The server and the
 * planning are the Linux path's ([EarthLaunch]); this is only the Windows session's wiring. Nothing is added for a shortcut without the switch.
 */
internal class WindowsEarth(private val host: WindowsEnvironmentSetup.Host) {
    /**
     * Adds the server's component to [environment] when the shortcut asks for it. [program] is the game's executable and [arguments] the
     * arguments the session starts it with. Returns false when the launch must stop (a dialog has been shown): the game does not start.
     */
    fun attach(environment: XEnvironment, program: File?, arguments: List<String>): Boolean {
        val shortcut = host.shortcut ?: return true
        if (host.container.isLinux) return true
        when (val outcome = EarthLaunch.prepareWindows(host.activity, host.imageFs, host.container, shortcut, program, arguments)) {
            EarthLaunch.Outcome.Off -> {}
            is EarthLaunch.Outcome.Skipped -> {
                // The switch is on but cannot apply now (for example the game was updated): the game starts without the server.
                Log.w(TAG, "BeamNG.Earth is on but not started: " + outcome.reason)
                host.activity.runOnUiThread {
                    android.widget.Toast.makeText(host.activity, "BeamNG.Earth not started: " + outcome.reason, android.widget.Toast.LENGTH_LONG).show()
                }
            }
            is EarthLaunch.Outcome.Failed -> {
                failed(EarthLaunch.LABELS.failureTitle, EarthLaunch.LABELS.failureLead, outcome.message)
                return false
            }
            is EarthLaunch.Outcome.Run -> environment.addComponent(outcome.component)
        }
        return true
    }

    /** A sidecar (BeamMP's launcher, BeamNG.Earth's server) could not be started: the game does not start, one dialog says why, and closing it closes the session. */
    fun failed(title: String, lead: String, message: String) {
        val activity = host.activity
        Log.e(TAG, "$title: $message")
        host.preloaderDialog.closeOnUiThread()
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle(title)
                .setMessage("$lead\n\n$message")
                .setPositiveButton(android.R.string.ok) { _, _ -> host.exit() }
                .setOnCancelListener { host.exit() }
                .show()
        }
    }

    private companion object {
        const val TAG = "BeamNGEarth"
    }
}
