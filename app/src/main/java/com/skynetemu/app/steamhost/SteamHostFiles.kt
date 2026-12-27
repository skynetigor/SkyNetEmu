package com.skynetemu.app.steamhost

import java.io.File
import java.io.IOException

/** What the host program reports in `host.status`. */
class HostState(val state: String, val detail: String, val steamId: Long) {
    val loggedOn get() = state == "logged_on"

    /** Started offline: the account is not online, a game can still find a running Steam. */
    val offline get() = state == "offline"
    val failed get() = state == "failed"
}

/**
 * The host's folder inside a Windows container (`C:\SkyNetSteam`): what the app puts there before a game starts, and what it reads back. The
 * host program's own contract is in tools/steam-host/steamhost.c of the companion repository.
 */
object SteamHostFiles {
    const val FOLDER = "SkyNetSteam"
    const val HOST_EXE = "steamhost.exe"

    /** The folder inside a prefix's `drive_c`. */
    fun folderIn(driveC: File) = File(driveC, FOLDER)

    /** DOS name of the folder, as the guest sees it. */
    const val DOS_FOLDER = "C:\\$FOLDER"

    /**
     * Makes the folder ready: the runtime files (copied only when missing or of another size, they are 48 MB), the host program, and no leftovers of a
     * session before (status, markers, stop file, an unread login).
     */
    @Throws(IOException::class)
    fun stage(driveC: File, runtimeFiles: List<File>, hostExe: () -> ByteArray): File {
        val folder = folderIn(driveC)
        folder.mkdirs()
        for (source in runtimeFiles) {
            val target = File(folder, source.name)
            if (!target.isFile || target.length() != source.length()) {
                val temp = File(folder, source.name + ".part")
                source.copyTo(temp, overwrite = true)
                if (!temp.renameTo(target)) throw IOException("Cannot copy " + source.name)
            }
        }
        val exe = File(folder, HOST_EXE)
        val bytes = hostExe()
        if (!exe.isFile || exe.length() != bytes.size.toLong() || !exe.readBytes().contentEquals(bytes)) exe.writeBytes(bytes)
        for (name in listOf("host.status", "host.status.tmp", "ready", "failed", "stop.txt", "login.dat", "login.keep")) File(folder, name).delete()
        return folder
    }

    /**
     * The login for the host: account name, SteamID64 and token, one per line, in a file only this app can read. The host deletes it as soon as it has read
     * it. For a host that starts offline there is no token ([token] null): it never leaves the app's store.
     */
    @Throws(IOException::class)
    fun writeLogin(folder: File, accountName: String, steamId: Long, token: String?) {
        require(!accountName.contains('\n') && token?.contains('\n') != true) { "bad login" }
        val file = File(folder, "login.dat")
        file.writeText("$accountName\n$steamId\n" + (token?.let { it + "\n" } ?: ""))
        file.setReadable(false, false); file.setReadable(true, true)
        file.setWritable(false, false); file.setWritable(true, true)
    }

    /** The host's state, or null before it has written one. */
    fun readState(folder: File): HostState? {
        val file = File(folder, "host.status")
        if (!file.isFile) return null
        val values = try {
            file.readLines().mapNotNull { line -> line.indexOf('=').takeIf { it > 0 }?.let { line.substring(0, it) to line.substring(it + 1) } }.toMap()
        } catch (e: IOException) {
            return null
        }
        return HostState(values["state"] ?: return null, values["detail"].orEmpty(), values["steamid"]?.toLongOrNull() ?: 0L)
    }

    /** Asks the host to end (it does not log the account off). */
    fun requestStop(folder: File) {
        try { File(folder, "stop.txt").writeText("stop") } catch (e: IOException) { /* the session ends the host anyway */ }
    }
}

/**
 * The batch file that a Windows game with the app's Steam sign-in is started from: it starts the host, waits until it says the account is logged on
 * (or gave up, or the wait is over: the game then starts without Steam and the host's state says why), starts the game in its own folder with the Steam
 * environment a game expects, and asks the host to end when the game has.
 */
object SteamLaunchScript {
    const val FILE = "launch.bat"

    /** @param exeDir the game's folder as a DOS path, @param file the program's file name, @param arguments its arguments as typed, @param steamAppId Steam's app id of the game, or null */
    fun build(exeDir: String, file: String, arguments: String, steamAppId: String?, offline: Boolean = false, waitSeconds: Int = 60, settleSeconds: Int = 6): String {
        fun q(s: String) = s.replace("%", "%%").replace("\"", "")
        val app = steamAppId?.takeIf { it.matches(Regex("\\d{1,10}")) }
        val lines = ArrayList<String>()
        lines += "@echo off"
        lines += "set \"SKY=${SteamHostFiles.DOS_FOLDER}\""
        lines += "del \"%SKY%\\host.status\" \"%SKY%\\ready\" \"%SKY%\\failed\" \"%SKY%\\stop.txt\" >nul 2>&1"
        lines += "start \"\" /b \"%SKY%\\${SteamHostFiles.HOST_EXE}\" \"%SKY%\"" + (if (offline) " --offline" else "")
        lines += "set /a tries=0"
        lines += ":wait"
        lines += "if exist \"%SKY%\\ready\" goto ready"
        lines += "if exist \"%SKY%\\failed\" goto ready"
        lines += "set /a tries+=1"
        lines += "if %tries% geq $waitSeconds goto ready"
        lines += "ping -n 2 127.0.0.1 >nul"
        lines += "goto wait"
        lines += ":ready"
        // The host says "logged on" while the library is still starting up (on a first run it also fetches its own data); a game that asks for Steam in that moment
        // finds none ("SteamAPI_Init failed"). A few seconds more, only when the host is on.
        if (settleSeconds > 0) lines += "if exist \"%SKY%\\ready\" ping -n ${settleSeconds + 1} 127.0.0.1 >nul"
        if (app != null) {
            lines += "set \"SteamAppId=$app\""
            lines += "set \"SteamGameId=$app\""
        }
        lines += "cd /d \"${q(exeDir)}\""
        lines += "\"${q(file)}\"" + if (arguments.isNotBlank()) " " + arguments.replace("%", "%%") else ""
        lines += "echo stop> \"%SKY%\\stop.txt\""
        return lines.joinToString("\r\n", postfix = "\r\n")
    }
}

/**
 * The Linux host's folder inside a container's home (`~/.skynet/steamhost`, `/root/.skynet/steamhost` for the guest): the host program, the runtime
 * libraries in the folders `~/.steam/sdk*` will point to, and the files the host and the app exchange (the same contract as [SteamHostFiles]).
 */
object SteamLinuxHostFiles {
    const val FOLDER = ".skynet/steamhost"
    const val HOST = "steamhost"

    fun folderIn(home: File) = File(home, FOLDER)

    /**
     * Makes the folder ready: the host program (executable), the runtime files (copied only when missing or of another size) and no leftovers of a session
     * before. [runtimeFiles] pairs a path in the folder (`x64/steamclient.so`) with the installed file.
     */
    @Throws(IOException::class)
    fun stage(home: File, runtimeFiles: Map<String, File>, hostBinary: () -> ByteArray): File {
        val folder = folderIn(home)
        folder.mkdirs()
        for ((path, source) in runtimeFiles) {
            val target = File(folder, path)
            target.parentFile?.mkdirs()
            if (!target.isFile || target.length() != source.length()) {
                val temp = File(target.parentFile, target.name + ".part")
                source.copyTo(temp, overwrite = true)
                temp.setExecutable(true, true)
                if (!temp.renameTo(target)) throw IOException("Cannot copy $path")
            }
        }
        val exe = File(folder, HOST)
        val bytes = hostBinary()
        if (!exe.isFile || exe.length() != bytes.size.toLong() || !exe.readBytes().contentEquals(bytes)) exe.writeBytes(bytes)
        exe.setExecutable(true, false)
        for (name in listOf("host.status", "host.status.tmp", "ready", "failed", "stop.txt", "login.dat", "login.keep")) File(folder, name).delete()
        return folder
    }
}
