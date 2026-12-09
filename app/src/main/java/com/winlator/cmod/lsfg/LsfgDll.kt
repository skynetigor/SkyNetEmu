package com.winlator.cmod.lsfg

import android.content.Context
import android.net.Uri
import android.util.Log
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.core.FileUtils
import java.io.File
import java.io.FileInputStream
import java.io.IOException

/**
 * The user's Lossless.dll: one app-wide file under the app's files dir (not the imagefs, so it survives imagefs reinstalls). The DLL
 * is proprietary to Lossless Scaling and never bundled. Also moves the per-container copies of earlier versions into the shared place.
 */
internal object LsfgDll {
    private const val TAG = "LsfgManager"

    /** Relative to the container root. */
    private const val LEGACY_DLL_FILE = ".local/share/lsfg-vk/Lossless.dll"
    private const val GLOBAL_DLL_FILE = "lsfg-vk/Lossless.dll"
    private const val MODE_0644 = 420

    /** The single Lossless.dll shared by every container. */
    fun file(context: Context): File = File(context.filesDir, GLOBAL_DLL_FILE)

    fun has(context: Context): Boolean {
        val dll = file(context)
        // ZeroFG spike: the marker file makes the host path start without a Lossless.dll.
        if (File(dll.parentFile, "zerofg-engine").isFile) return true
        return dll.isFile && dll.length() > 0
    }

    /** Copies the user's Lossless.dll into the app. Returns null on success, otherwise a message describing why it was rejected. */
    fun importFile(context: Context, uri: Uri): String? {
        val target = file(context)
        val parent = target.parentFile
        if (parent == null || (!parent.isDirectory && !parent.mkdirs())) return "Unable to create $parent"

        val tmp = File(parent, target.name + ".tmp")
        if (!FileUtils.copy(context, uri, tmp)) {
            tmp.delete()
            return "Unable to read the selected file"
        }
        if (!isPortableExecutable(tmp)) {
            tmp.delete()
            return "Not a Windows DLL — select Lossless.dll from your Lossless Scaling install"
        }
        if (!tmp.renameTo(target)) {
            tmp.delete()
            return "Unable to save Lossless.dll"
        }
        FileUtils.chmod(target, MODE_0644)
        Log.i(TAG, "Imported Lossless.dll (" + target.length() + " bytes) into " + target)
        return null
    }

    fun remove(context: Context) {
        val dll = file(context)
        if (dll.exists() && !dll.delete()) Log.w(TAG, "Unable to delete $dll")
    }

    /**
     * Earlier versions kept one Lossless.dll per container. Moves the first one found into the shared location (when none is
     * imported yet) and deletes the per-container copies. Blocking; call off the main thread.
     */
    fun migrateLegacy(context: Context) {
        try {
            for (container in ContainerManager(context).containers) {
                val legacy = File(container.rootDir, LEGACY_DLL_FILE)
                if (!legacy.isFile) continue
                if (!has(context)) {
                    val target = file(context)
                    val parent = target.parentFile
                    if (parent != null && (parent.isDirectory || parent.mkdirs())) {
                        FileUtils.copy(legacy, target)
                        if (target.length() == legacy.length()) {
                            FileUtils.chmod(target, MODE_0644)
                            Log.i(TAG, "Moved Lossless.dll from $legacy to $target")
                        } else target.delete()
                    }
                }
                if (has(context)) legacy.delete()
            }
        } catch (e: RuntimeException) {
            Log.w(TAG, "Unable to migrate per-container Lossless.dll files", e)
        }
    }

    private fun isPortableExecutable(file: File): Boolean =
        try {
            FileInputStream(file).use { input ->
                val header = ByteArray(2)
                input.read(header) == 2 && header[0] == 'M'.code.toByte() && header[1] == 'Z'.code.toByte()
            }
        } catch (e: IOException) {
            false
        }
}
