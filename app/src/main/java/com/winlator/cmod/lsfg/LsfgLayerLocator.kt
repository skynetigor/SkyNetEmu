package com.winlator.cmod.lsfg

import android.content.Context
import android.util.Log
import com.winlator.cmod.core.FileUtils
import java.io.File
import java.io.FileOutputStream
import java.io.IOException

/**
 * Finds and installs the lsfg-vk Vulkan layer. The Windows layer binary ships in jniLibs and the Linux (glibc aarch64) build as an
 * asset; the manifest is an asset for both. Each is installed once into a directory that is deliberately not a Vulkan loader search
 * path, so the layer loads only when the launch adds it through `VK_ADD_IMPLICIT_LAYER_PATH`. A version stamp refreshes old installs.
 */
internal object LsfgLayerLocator {
    private const val TAG = "LsfgManager"

    /** Bump whenever the bundled layer binary changes so existing installs are refreshed. */
    private const val RUNTIME_VERSION = "lsfg-vk-android v1.0.4-android, display-clock present pacing"
    private const val LAYER_LIBRARY = "liblsfg-vk-layer.so"
    private const val LAYER_MANIFEST = "VkLayer_LS_frame_generation.json"
    private const val ASSET_MANIFEST = "lsfg_vk/$LAYER_MANIFEST"
    private const val VERSION_FILE = ".version"
    private const val MODE_0755 = 493

    /** Relative to the imagefs root. Deliberately not a vulkan/implicit_layer.d search path. */
    private const val LAYER_DIR = "usr/share/lsfg-vk/layer"

    /** Linux containers: installed under the app's files, which the proot session sees at the same path. Bump when the binary changes. */
    private const val LINUX_RUNTIME_VERSION =
        "lsfg-vk-android v1.0.4-android, linux-arm64 glibc build 3 (single device, no null-instance entry point lookup)"
    private const val LINUX_ASSET_LIBRARY = "lsfg_vk/linux-arm64/liblsfg-vk.so"
    private const val LINUX_LAYER_DIR = "linux-lsfg/layer"

    /** The directory of the Windows layer under the imagefs root. */
    fun layerDir(imageFsRoot: File): File = File(imageFsRoot, LAYER_DIR)

    /** The directory of the Linux layer under the app's files. */
    fun linuxLayerDir(context: Context): File = File(context.filesDir, LINUX_LAYER_DIR)

    fun ensureLinuxRuntimeInstalled(context: Context, layerDir: File): Boolean {
        val library = File(layerDir, LAYER_LIBRARY)
        val manifest = File(layerDir, LAYER_MANIFEST)
        val version = File(layerDir, VERSION_FILE)

        if (library.isFile && manifest.isFile && version.isFile && LINUX_RUNTIME_VERSION == FileUtils.readString(version).trim()) return true
        if (!layerDir.isDirectory && !layerDir.mkdirs()) {
            Log.e(TAG, "Unable to create $layerDir")
            return false
        }

        val tmp = File(layerDir, "$LAYER_LIBRARY.tmp")
        try {
            context.assets.open(LINUX_ASSET_LIBRARY).use { input ->
                FileOutputStream(tmp).use { out ->
                    val buffer = ByteArray(64 * 1024)
                    var read: Int
                    while (input.read(buffer).also { read = it } > 0) out.write(buffer, 0, read)
                }
            }
        } catch (e: IOException) {
            Log.e(TAG, "Unable to install the Linux layer from $LINUX_ASSET_LIBRARY", e)
            tmp.delete()
            return false
        }
        if (!tmp.renameTo(library)) {
            tmp.delete()
            return false
        }
        FileUtils.chmod(library, MODE_0755)
        return writeManifest(context, library, manifest, version, LINUX_RUNTIME_VERSION, layerDir)
    }

    fun ensureRuntimeInstalled(context: Context, layerDir: File): Boolean {
        val library = File(layerDir, LAYER_LIBRARY)
        val manifest = File(layerDir, LAYER_MANIFEST)
        val version = File(layerDir, VERSION_FILE)

        if (library.isFile && manifest.isFile && version.isFile && RUNTIME_VERSION == FileUtils.readString(version).trim()) return true

        val source = File(context.applicationInfo.nativeLibraryDir, LAYER_LIBRARY)
        if (!source.isFile) {
            Log.e(TAG, "Bundled layer not found: $source")
            return false
        }
        if (!layerDir.isDirectory && !layerDir.mkdirs()) {
            Log.e(TAG, "Unable to create $layerDir")
            return false
        }
        // FileUtils.copy reports success even when the copy throws, so verify the size instead.
        FileUtils.copy(source, library)
        if (library.length() != source.length()) {
            Log.e(TAG, "Unable to copy $source to $library")
            library.delete()
            return false
        }
        FileUtils.chmod(library, MODE_0755)
        return writeManifest(context, library, manifest, version, RUNTIME_VERSION, layerDir)
    }

    /** Writes the layer's manifest with its library path pointing at [library], then the version stamp. */
    private fun writeManifest(context: Context, library: File, manifest: File, version: File, stamp: String, layerDir: File): Boolean {
        val manifestText = FileUtils.readString(context, ASSET_MANIFEST)
        if (manifestText == null || manifestText.isEmpty()) {
            Log.e(TAG, "Unable to read asset $ASSET_MANIFEST")
            return false
        }
        val patched = manifestText.replaceFirst(
            Regex("\"library_path\"\\s*:\\s*\"[^\"]*\""),
            java.util.regex.Matcher.quoteReplacement("\"library_path\": \"" + library.absolutePath + "\""),
        )
        if (!FileUtils.writeString(manifest, patched) || !FileUtils.writeString(version, stamp)) {
            Log.e(TAG, "Unable to write the layer manifest")
            return false
        }
        Log.i(TAG, "Installed $stamp into $layerDir")
        return true
    }
}
