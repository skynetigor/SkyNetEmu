package com.skynetemu.app.session

import android.util.Log
import com.skynetemu.app.launch.linux.BeamMpLaunch
import com.winlator.cmod.xenvironment.XEnvironment
import java.io.File

/**
 * BeamMP for a Windows session (BeamNG running in Wine): a shortcut with the switch on gets the BeamMP launcher, an Android program, as a
 * sidecar of the session's environment, started before the game's own component and stopped with the session. The launcher and the planning are
 * the Linux path's (`BeamMpLaunch`); this is only the Windows session's wiring. Nothing is added for a shortcut without the switch.
 */
internal class WindowsBeamMp(private val host: WindowsEnvironmentSetup.Host) {
    /**
     * Adds the launcher's component to [environment] when the shortcut asks for it. [program] is the game's executable and [arguments] the
     * arguments the session starts it with. Returns false when the launch must stop (a dialog has been shown): the game does not start.
     */
    fun attach(environment: XEnvironment, program: File?, arguments: List<String>): Boolean {
        val shortcut = host.shortcut ?: return true
        if (host.container.isLinux) return true
        when (val outcome = BeamMpLaunch.prepareWindows(host.activity, host.imageFs, host.container, shortcut, program, arguments)) {
            BeamMpLaunch.Outcome.Off -> {}
            is BeamMpLaunch.Outcome.Skipped -> {
                // The switch is on but cannot apply now (for example the game was updated): the game starts without the launcher.
                Log.w(TAG, "BeamMP is on but not started: " + outcome.reason)
                host.activity.runOnUiThread {
                    android.widget.Toast.makeText(host.activity, "BeamMP not started: " + outcome.reason, android.widget.Toast.LENGTH_LONG).show()
                }
            }
            is BeamMpLaunch.Outcome.Failed -> {
                failed(outcome.message)
                return false
            }
            is BeamMpLaunch.Outcome.Run -> environment.addComponent(outcome.component)
        }
        return true
    }

    /** The launcher could not be started: the game does not start, one dialog says why, and closing it closes the session. */
    fun failed(message: String) {
        val activity = host.activity
        Log.e(TAG, "BeamMP launcher failed: $message")
        host.preloaderDialog.closeOnUiThread()
        activity.runOnUiThread {
            if (activity.isFinishing || activity.isDestroyed) return@runOnUiThread
            androidx.appcompat.app.AlertDialog.Builder(activity)
                .setTitle("BeamMP did not start")
                .setMessage("The game was not started because the BeamMP launcher could not be started.\n\n$message")
                .setPositiveButton(android.R.string.ok) { _, _ -> host.exit() }
                .setOnCancelListener { host.exit() }
                .show()
        }
    }

    private companion object {
        const val TAG = "BeamMp"
    }
}
