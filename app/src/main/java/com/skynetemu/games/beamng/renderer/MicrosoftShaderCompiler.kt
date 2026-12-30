package com.skynetemu.games.beamng.renderer

import android.content.Context
import com.skynetemu.app.games.NeedState
import com.skynetemu.app.games.RendererNeed
import com.skynetemu.app.games.WindowsGameLaunch
import com.winlator.cmod.container.Shortcut
import com.winlator.cmod.core.WindowsExecutable
import kotlinx.coroutines.Dispatchers
import kotlinx.coroutines.withContext
import okhttp3.OkHttpClient
import okhttp3.Request
import java.io.File
import java.io.IOException
import java.io.RandomAccessFile
import java.security.MessageDigest
import java.util.zip.DataFormatException
import java.util.zip.Inflater

/**
 * Microsoft's Direct3D shader compiler for ARM64 (`d3dcompiler_47.dll`). BeamNG's ARM64 build comes without it and Wine's own cannot compile its shaders.
 *
 * The app does not ship the file. It fetches it from Microsoft's Windows SDK package on nuget.org, where it is one of the redistributable files:
 * only that entry of the package is downloaded (it is a zip, so the entry is one range of bytes), and its checksum is checked.
 */
object MicrosoftShaderCompiler : RendererNeed {
    private const val PACKAGE = "https://api.nuget.org/v3-flatcontainer/microsoft.windows.sdk.cpp/10.0.28000.3231/microsoft.windows.sdk.cpp.10.0.28000.3231.nupkg"
    /** `c/Redist/D3D/arm64/d3dcompiler_47.dll` in it: where its compressed bytes start, how many they are, and the file they make. */
    private const val OFFSET = 55441802L
    private const val COMPRESSED = 3648830
    private const val SIZE = 8262648
    private const val SHA256 = "d29881a189c8ef0e5a91e8f70af73745d4ef57593b41244121ca917e014710d7"

    private const val NAME = "d3dcompiler_47.dll"
    private const val WHAT = "Microsoft's shader compiler"

    private fun stored(context: Context) = File(context.filesDir, "windows-files/arm64/$NAME")
    private fun inSystem32(rootDir: File) = File(rootDir, ".wine/drive_c/windows/system32/$NAME")

    /** An ARM64 file that is not Wine's own: Wine marks its files after the DOS header. */
    internal fun isMicrosofts(file: File): Boolean {
        if (!file.isFile || WindowsExecutable.detect(file) != WindowsExecutable.Architecture.ARM64) return false
        val mark = ByteArray(16)
        return try {
            RandomAccessFile(file, "r").use { it.seek(0x40); it.readFully(mark) }
            String(mark, Charsets.ISO_8859_1) != "Wine builtin DLL"
        } catch (e: IOException) {
            false
        }
    }

    private fun ready(context: Context, shortcut: Shortcut) =
        stored(context).length() == SIZE.toLong() || isMicrosofts(inSystem32(shortcut.container.rootDir))

    override fun state(context: Context, shortcut: Shortcut): NeedState =
        if (ready(context, shortcut)) NeedState.Ready else NeedState.Missing(WHAT, COMPRESSED.toLong())

    override suspend fun provide(context: Context, shortcut: Shortcut) = withContext(Dispatchers.IO) {
        val request = Request.Builder().url(PACKAGE).header("Range", "bytes=$OFFSET-${OFFSET + COMPRESSED - 1}").build()
        val packed = try {
            OkHttpClient().newCall(request).execute().use { if (it.code == 206) it.body?.bytes() else null }
        } catch (e: IOException) {
            throw IOException("$WHAT could not be downloaded. Check the internet connection and try again.", e)
        }
        val file = packed?.let(::unpack) ?: throw IOException("$WHAT could not be downloaded: Microsoft's package did not answer as expected.")
        val target = stored(context)
        val part = File(target.path + ".part")
        target.parentFile?.mkdirs()
        part.writeBytes(file)
        if (!part.renameTo(target)) throw IOException("$WHAT could not be saved.")
    }

    private fun unpack(packed: ByteArray): ByteArray? {
        val inflater = Inflater(true)
        val file = ByteArray(SIZE)
        try {
            inflater.setInput(packed)
            var at = 0
            while (at < SIZE) { val n = inflater.inflate(file, at, SIZE - at); if (n <= 0) return null; at += n }
        } catch (e: DataFormatException) {
            return null
        } finally {
            inflater.end()
        }
        val sum = MessageDigest.getInstance("SHA-256").digest(file).joinToString("") { "%02x".format(it) }
        return file.takeIf { sum == SHA256 }
    }

    override fun launchProblem(context: Context, shortcut: Shortcut): String? = if (ready(context, shortcut)) null else
        "DirectX 11 needs $WHAT for this version of the game. Choose DirectX 11 again under Renderer in the game's settings to download it, or choose another renderer."

    /** Puts it in the environment, where Wine's own file is; one a person put there stays. */
    override fun prepare(launch: WindowsGameLaunch) {
        val target = inSystem32((launch.container ?: return).rootDir)
        val source = stored(launch.context ?: return)
        if (!source.isFile || isMicrosofts(target)) return
        target.parentFile?.mkdirs()
        source.copyTo(target, overwrite = true)
    }
}
