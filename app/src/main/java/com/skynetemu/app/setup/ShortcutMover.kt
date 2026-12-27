package com.skynetemu.app.setup

import android.content.Context
import android.util.Log
import com.winlator.cmod.container.Container
import com.winlator.cmod.container.ContainerManager
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.container.ShortcutWriter
import com.winlator.cmod.contents.ContentsManager
import com.winlator.cmod.core.GameFolder
import com.winlator.cmod.core.WindowsExecutable
import com.winlator.cmod.core.WineInfo
import com.winlator.cmod.xenvironment.ImageFs
import org.json.JSONArray
import org.json.JSONObject
import java.io.File

/**
 * Moves a Windows shortcut to another Windows container, as one transaction: the new shortcut is written and checked first and the original is deleted only then, so a failure
 * at any step leaves the shortcut where it was. Every move is journalled with the original file backed up, and [undo] puts it back. Programs that live inside a container's
 * own files are not moved (the shortcut belongs to that container).
 */
object ShortcutMover {
    private const val TAG = "ShortcutMover"

    class Outcome(val ok: Boolean, val message: String, val newFile: File? = null, val journalId: String? = null)

    class Entry(val id: String, val time: Long, val name: String, val oldFile: String, val newFile: String, val oldContainerId: Int, val newContainerId: Int, val backup: String)

    private fun root(context: Context) = File(context.filesDir, "shortcut-moves").apply { mkdirs() }
    private fun journalFile(context: Context) = File(root(context), "journal.json")

    /** The shortcut's program as a host path, or null. */
    private fun program(context: Context, shortcut: Shortcut): String? =
        GameFolder.unixExePath(ImageFs.find(context), shortcut.container, shortcut.path) ?: shortcut.path

    /** Why [shortcut] cannot move to [target], or null when it can. */
    @JvmStatic
    fun reasonNot(context: Context, shortcut: Shortcut, target: Container): String? {
        if (shortcut.container.isLinux || target.isLinux) return "Only Windows shortcuts move between environments."
        if (shortcut.container.id == target.id) return "The shortcut is already there."
        val exe = program(context, shortcut) ?: return "The shortcut's program is not known."
        if (ShortcutMove.isInsideContainer(exe, shortcut.container.rootDir.absolutePath)) return "This program is installed inside its environment: the shortcut stays there."
        val contents = ContentsManager(context).apply { syncContents() }
        val kind = WindowsRuntime.kindOf(target, WineInfo.fromIdentifier(context, contents, target.wineVersion))
        val architecture = WindowsExecutable.fromId(shortcut.getExtra(WindowsExecutable.SHORTCUT_ARCHITECTURE_KEY))
        val program = ProgramKind.of(com.winlator.cmod.core.ExecutableKind.WINDOWS, architecture)
        if (!ProgramSetup.canRun(program, kind)) return "That environment cannot run this program."
        if (!File(exe).exists()) return "The program's file is not there any more."
        return null
    }

    @JvmStatic
    fun move(context: Context, shortcut: Shortcut, target: Container): Outcome {
        reasonNot(context, shortcut, target)?.let { return Outcome(false, it) }
        val manager = ContainerManager(context)
        val contents = ContentsManager(context).apply { syncContents() }
        val sourceKind = WindowsRuntime.kindOf(shortcut.container, WineInfo.fromIdentifier(context, contents, shortcut.container.wineVersion))
        val targetKind = WindowsRuntime.kindOf(target, WineInfo.fromIdentifier(context, contents, target.wineVersion))
        val exe = File(program(context, shortcut)!!)
        val id = System.currentTimeMillis().toString()
        val backup = File(root(context), id).apply { mkdirs() }
        var written: File? = null
        var writtenIcon: File? = null
        try {
            // 1. The program must be reachable from the new container (a removable volume needs a drive letter there).
            if (!ShortcutWriter.ensureExternalStorageMapped(target, exe)) return Outcome(false, "No free drive letter in that environment for the storage the game is on.")
            // 2. The original is backed up whole before anything is written.
            val original = shortcut.file
            original.copyTo(File(backup, original.name), overwrite = true)
            shortcut.iconFile?.takeIf { it.isFile }?.let { it.copyTo(File(backup, "icon-" + it.name), overwrite = true) }
            // 3. The new shortcut: the same game, the new prefix and id; the runner-bound settings are dropped when the kind changes.
            val name = ShortcutWriter.freeName(target, shortcut.name)
            val text = ShortcutMove.rewrite(original.readText(), ShortcutWriter.wineHome(context, target) + "/.wine", target.id, sourceKind != targetKind)
                .let { if (name == shortcut.name) it else it.replaceFirst("Name=${shortcut.name}\n", "Name=$name\n").replaceFirst("Icon=${shortcut.name}\n", "Icon=$name\n") }
            val dir = target.desktopDir.apply { mkdirs() }
            val newFile = File(dir, "$name.desktop")
            newFile.writeText(text)
            written = newFile
            shortcut.iconFile?.takeIf { it.isFile }?.let { icon ->
                val newIcon = File(target.getIconsDir(64), "$name.png")
                icon.copyTo(newIcon, overwrite = true)
                writtenIcon = newIcon
            }
            // 4. Checked: the new shortcut reads back in the new container with the same program.
            val back = Shortcut(target, newFile)
            if (back.container.id != target.id || program(context, back).isNullOrEmpty()) throw IllegalStateException("The new shortcut did not read back")
            // 5. Only now the original goes.
            original.delete()
            shortcut.iconFile?.takeIf { it.isFile && it != writtenIcon }?.delete()
            append(context, Entry(id, System.currentTimeMillis(), name, original.absolutePath, newFile.absolutePath, shortcut.container.id, target.id, backup.absolutePath))
            Log.i(TAG, "Moved \"${shortcut.name}\" from container ${shortcut.container.id} to ${target.id}")
            return Outcome(true, "Moved to ${target.name}.", newFile, id)
        } catch (e: Exception) {
            // Whatever was written is removed; the original was not touched.
            written?.delete(); writtenIcon?.delete()
            backup.deleteRecursively()
            Log.w(TAG, "Move failed: $e")
            return Outcome(false, "The shortcut was not moved: ${e.message ?: e.javaClass.simpleName}")
        }
    }

    /** Puts a moved shortcut back where it was, from the journal's backup. */
    @JvmStatic
    fun undo(context: Context, journalId: String): Outcome {
        val entry = entries(context).firstOrNull { it.id == journalId } ?: return Outcome(false, "That move is not in the journal.")
        val backup = File(entry.backup)
        val old = File(entry.oldFile)
        val saved = File(backup, old.name)
        if (!saved.isFile) return Outcome(false, "The backup of the original shortcut is gone.")
        old.parentFile?.mkdirs()
        saved.copyTo(old, overwrite = true)
        backup.listFiles()?.filter { it.name.startsWith("icon-") }?.forEach { icon ->
            val container = ContainerManager(context).getContainerById(entry.oldContainerId)
            if (container != null) icon.copyTo(File(container.getIconsDir(64), icon.name.removePrefix("icon-")), overwrite = true)
        }
        File(entry.newFile).delete()
        remove(context, journalId)
        return Outcome(true, "Moved back.", old)
    }

    @JvmStatic
    fun entries(context: Context): List<Entry> = try {
        val array = JSONArray(journalFile(context).takeIf { it.isFile }?.readText() ?: "[]")
        (0 until array.length()).map { array.getJSONObject(it) }.map {
            Entry(it.getString("id"), it.getLong("time"), it.getString("name"), it.getString("oldFile"), it.getString("newFile"),
                it.getInt("oldContainerId"), it.getInt("newContainerId"), it.getString("backup"))
        }
    } catch (e: Exception) { emptyList() }

    private fun append(context: Context, entry: Entry) = save(context, entries(context) + entry)
    private fun remove(context: Context, id: String) = save(context, entries(context).filter { it.id != id })

    private fun save(context: Context, list: List<Entry>) {
        val array = JSONArray()
        for (e in list) array.put(JSONObject().put("id", e.id).put("time", e.time).put("name", e.name).put("oldFile", e.oldFile).put("newFile", e.newFile)
            .put("oldContainerId", e.oldContainerId).put("newContainerId", e.newContainerId).put("backup", e.backup))
        val tmp = File(root(context), "journal.json.tmp")
        tmp.writeText(array.toString())
        tmp.renameTo(journalFile(context))
    }
}
