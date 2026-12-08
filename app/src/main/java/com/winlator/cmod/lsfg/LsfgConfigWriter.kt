package com.winlator.cmod.lsfg

import android.content.Context
import com.winlator.cmod.container.Container
import com.winlator.cmod.core.FileUtils
import java.io.File

/**
 * Where the layer's `conf.toml` lives and how it is written: the paths, the atomic write (the layer rereads the file when its mtime
 * changes, so it must never see a partial write) and the base frame cap `fps_limit`. The text itself comes from `LsfgHostRenderer.toml`.
 */
internal object LsfgConfigWriter {
    /** Relative to the container's home. */
    private const val CONFIG_FILE = ".config/lsfg-vk/conf.toml"

    /** Under Wine /proc/self/exe is the Wine loader, so the [[game]] profile matches this instead. */
    const val PROCESS_ID = "winlator-lsfg"

    /**
     * Where conf.toml (and vsync.txt, which the layer looks for beside it) live. The layer reads them by this absolute path
     * (LSFG_CONFIG). A Linux container's home is its linux-home folder, not the container root.
     */
    fun configFile(container: Container): File {
        val home = if (container.isLinux) container.linuxHomeDir else container.rootDir
        return File(home, CONFIG_FILE)
    }

    /** The display's vsync phase and period for the layer's pacing; no longer written (see [baseFrameLimit]). */
    fun vsyncFile(container: Container): File = File(configFile(container).parentFile, "vsync.txt")

    fun writeAtomic(file: File, text: String): Boolean {
        val parent = file.parentFile
        if (parent == null || (!parent.isDirectory && !parent.mkdirs())) return false
        val tmp = File(parent, file.name + ".tmp")
        if (!FileUtils.writeString(tmp, text)) return false
        FileUtils.chmod(tmp, 420) // 0644
        if (!tmp.renameTo(file)) {
            tmp.delete()
            return false
        }
        return true
    }

    /**
     * The layer's base frame cap (fps_limit): the display refresh divided by the multiplier, 0 (none) when frames pass through.
     * Without a cap the layer presents a generated frame and the real one right after each other, and only a display already
     * filled by them (base rate = refresh / multiplier) spaces them out: a game at 30 FPS with 2x on a 120 Hz screen showed each pair
     * on adjacent refreshes (8 ms, then 25 ms), so the counter said 60 and motion looked like 30. With a cap the layer holds the real
     * frame back by its share of the frame time. The output cannot exceed the refresh rate anyway, so the cap costs nothing.
     * vsync.txt must not exist alongside: the layer then snaps the real frame to its vsync grid, and a game slower than the cap was
     * uneven again (8 to 33 ms).
     */
    fun baseFrameLimit(context: Context, multiplier: Int): Int {
        if (multiplier < 2) return 0
        var refreshRate = 60f
        try {
            val display = (context.getSystemService(Context.DISPLAY_SERVICE) as android.hardware.display.DisplayManager)
                .getDisplay(android.view.Display.DEFAULT_DISPLAY)
            // getRefreshRate() stays at 60 on a 120 Hz panel (RedMagic Astra 2). The mode is the rate the layer must divide, or
            // fps_limit is 30 and the real frame is held to the wrong slot.
            if (display != null) {
                val modeRate = display.mode?.refreshRate ?: 0f
                if (modeRate > 1f) refreshRate = modeRate
                else if (display.refreshRate > 1f) refreshRate = display.refreshRate
            }
        } catch (ignored: RuntimeException) {
        }
        return maxOf(1, Math.round(refreshRate) / minOf(4, multiplier))
    }
}
