package com.skynetemu.app.platform

import com.skynetemu.core.api.LaunchHost

/**
 * What the two platforms call back into: the activity that owns the screen and the X server. Each method is the existing launch
 * code of that platform, moved behind the platform without change.
 */
interface PlatformLaunchHost : LaunchHost {
    /** Starts the X server, audio and the Linux program (the old `setupLinuxEnvironment`). */
    fun startLinuxEnvironment()

    /** Prepares and starts Wine and the Windows program (the old Windows branch of the startup worker). */
    fun startWindowsEnvironment()
}
