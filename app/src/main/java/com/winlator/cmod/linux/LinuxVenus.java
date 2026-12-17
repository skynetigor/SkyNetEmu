package com.winlator.cmod.linux;

import android.content.Context;
import android.os.Process;
import android.util.Log;

import com.winlator.cmod.core.FileUtils;
import com.winlator.cmod.core.GPUInformation;
import com.winlator.cmod.core.GpuIdentity;
import com.winlator.cmod.core.ProcessHelper;
import com.winlator.cmod.core.VenusRoute;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;

/**
 * Vulkan for a Mali (or other known non-Adreno) session through Venus.
 * The guest is glibc and cannot load the phone's bionic driver. It loads Mesa's Venus ICD, which
 * sends every Vulkan call over a unix socket to virglrenderer's vtest server. That server runs on
 * Android and replays the calls on the phone's own driver. The socket lives under the app's files
 * directory, which the session binds at its own path, so the same path works inside and out.
 */
public final class LinuxVenus {
    private static final String TAG = "Venus";
    private static final String DIR = "venus";
    private static final String ICD_LIB = "libvulkan_virtio.so";
    private static final String LAYER_LIB = "libVkLayer_droiddeck_mali_compat.so";
    private static final String LAYER_NAME = "VK_LAYER_DROIDDECK_mali_compat";
    private static final String SERVER = "libvirgl_test_server.so";
    private static final String RENDER_SERVER = "libvirgl_render_server.so";
    private static final Object LOCK = new Object();
    private static int users;
    private static int pid = -1;
    private static String cachedApi;

    private LinuxVenus() {}

    /** Whether this APK carries the server, the guest ICD and the Mali compatibility layer. */
    public static boolean packaged(Context context) {
        try {
            String[] names = context.getAssets().list(DIR);
            boolean icd = false;
            boolean layer = false;
            if (names != null) {
                for (String name : names) {
                    if (ICD_LIB.equals(name)) icd = true;
                    if (LAYER_LIB.equals(name)) layer = true;
                }
            }
            File libDir = new File(context.getApplicationInfo().nativeLibraryDir);
            return icd && layer && new File(libDir, SERVER).isFile() && new File(libDir, RENDER_SERVER).isFile();
        } catch (IOException e) {
            return false;
        }
    }

    /**
     * Venus replaces Turnip only for a GPU that has been named and is not Adreno, and only when the
     * phone driver is not known to be older than Vulkan 1.2.
     */
    public static boolean selected(Context context) {
        if (context == null || !packaged(context)) return false;
        String renderer = null;
        try {
            renderer = GPUInformation.getRenderer(null, context);
        } catch (Throwable ignored) {
        }
        return VenusRoute.selected(GpuIdentity.classify(GpuIdentity.note(renderer)), true, hostApi(context));
    }

    /** Copies the ICD and layer out of the APK and writes manifests with absolute paths. */
    public static void stage(Context context) {
        File dir = new File(context.getFilesDir(), DIR);
        if (!dir.isDirectory() && !dir.mkdirs())
            throw new IllegalStateException("Cannot create " + dir);
        File icd = copyAsset(context, DIR + "/" + ICD_LIB, new File(dir, ICD_LIB));
        File layer = copyAsset(context, DIR + "/" + LAYER_LIB, new File(dir, LAYER_LIB));
        String icdJson = "{\"file_format_version\":\"1.0.1\",\"ICD\":{\"library_path\":\""
                + json(icd.getPath()) + "\",\"api_version\":\"1.4.354\"}}";
        String layerJson = "{\"file_format_version\":\"1.2.0\",\"layer\":{\"name\":\"" + LAYER_NAME
                + "\",\"type\":\"GLOBAL\",\"library_path\":\"" + json(layer.getPath())
                + "\",\"api_version\":\"1.4.357\",\"implementation_version\":\"1\","
                + "\"description\":\"Features DXVK requires and Mali lacks, made up for\"}}";
        if (!FileUtils.writeString(new File(dir, "virtio_icd.json"), icdJson)
                || !FileUtils.writeString(new File(dir, "VkLayer_droiddeck_mali_compat.json"), layerJson))
            throw new IllegalStateException("Cannot write the Venus Vulkan manifests");
    }

    /** Guest variables that point Mesa at the staged ICD and the Android vtest socket. */
    public static void apply(Context context, Map<String, String> env) {
        if (!selected(context)) return;
        stage(context);
        File dir = new File(context.getFilesDir(), DIR);
        env.put("VK_ICD_FILENAMES", new File(dir, "virtio_icd.json").getPath());
        env.remove("VK_DRIVER_FILES");
        env.put("VN_DEBUG", "vtest");
        env.put("VTEST_SOCKET_NAME", socket(context).getPath());
        env.put("MESA_VK_WSI_DEBUG", "sw");
        env.put("DROIDDECK_MALI_COMPAT", "1");
        env.put("BL_VENUS", "1");
        env.put("GAMESCOPE_NO_YCBCR_SAMPLERS", "1");
        env.put("VK_LAYER_PATH", dir.getPath());
        env.put("VK_ADD_IMPLICIT_LAYER_PATH", dir.getPath());
        env.put("VK_INSTANCE_LAYERS", LAYER_NAME);
        env.put("MESA_LOADER_DRIVER_OVERRIDE", "zink");
        env.put("GALLIUM_DRIVER", "zink");
        env.remove("LIBGL_ALWAYS_SOFTWARE");
        Log.i(TAG, "Guest Vulkan is Venus on " + socket(context).getPath());
    }

    /** Whether this APK carries the vtest server (Cross86 needs only that: its guest driver is the root filesystem's own Mesa). */
    public static boolean hasServer(Context context) {
        File libDir = new File(context.getApplicationInfo().nativeLibraryDir);
        return new File(libDir, SERVER).isFile() && new File(libDir, RENDER_SERVER).isFile();
    }

    /** Starts the Android vtest server, or reuses one already running for another session. */
    public static void start(Context context) {
        synchronized (LOCK) {
            if (!selected(context)) throw new IllegalStateException("Venus is not selected");
            stage(context);
            startLocked(context, null);
        }
    }

    /**
     * Starts the vtest server for a session that brings its own guest driver (Cross86), in [environment] (KEY=value words), or reuses one
     * already running. The caller owns one claim and gives it back with {@link #release()}.
     */
    public static void startFor(Context context, String[] environment) {
        synchronized (LOCK) {
            startLocked(context, environment);
        }
    }

    private static void startLocked(Context context, String[] environment) {
        if (alive(pid) && socket(context).exists()) {
            users++;
            return;
        }
        new File(context.getFilesDir(), DIR).mkdirs();
        stopLocked();
        File socket = socket(context);
        if (socket.exists() && !socket.delete()) Log.w(TAG, "Cannot remove stale Venus socket " + socket);
        String libDir = context.getApplicationInfo().nativeLibraryDir;
        File server = new File(libDir, SERVER);
        File renderServer = new File(libDir, RENDER_SERVER);
        FileUtils.chmod(server, 0755);
        FileUtils.chmod(renderServer, 0755);
        StringBuilder output = new StringBuilder();
        pid = ProcessHelper.exec(new String[]{
                server.getPath(), "--venus", "--no-virgl", "--socket-path", socket.getPath()
        }, environment != null ? environment : new String[]{
                "LD_LIBRARY_PATH=" + libDir,
                "RENDER_SERVER_EXEC_PATH=" + renderServer.getPath(),
                "TMPDIR=" + context.getCacheDir().getPath()
        }, context.getFilesDir(), status -> Log.w(TAG, "vtest server exited: " + status), line -> {
            Log.i(TAG, line);
            synchronized (output) {
                if (output.length() < 4000) output.append(line).append('\n');
            }
        });
        if (pid <= 0 || !waitForSocket(socket)) {
            String detail = output.length() == 0 ? "" : ": " + output;
            stopLocked();
            throw new IllegalStateException("Cannot start Venus render server" + detail);
        }
        users++;
        Log.i(TAG, "vtest server pid " + pid + " on " + socket);
    }

    /** Drops one session's claim and stops the server when none remain. */
    public static void release() {
        synchronized (LOCK) {
            if (users > 0) users--;
            if (users == 0) stopLocked();
        }
    }

    public static void setSuspended(boolean suspended) {
        synchronized (LOCK) {
            if (pid <= 1) return;
            if (suspended && users != 1) return;
            for (int child : tree(pid)) {
                if (suspended) ProcessHelper.suspendProcess(child);
                else ProcessHelper.resumeProcess(child);
            }
        }
    }

    private static void stopLocked() {
        if (pid > 1) {
            for (int child : tree(pid)) Process.killProcess(child);
        }
        pid = -1;
    }

    private static File socket(Context context) {
        return new File(new File(context.getFilesDir(), DIR), "vtest.sock");
    }

    private static boolean waitForSocket(File socket) {
        long deadline = android.os.SystemClock.elapsedRealtime() + 3000;
        while (android.os.SystemClock.elapsedRealtime() < deadline) {
            if (!alive(pid)) return false;
            if (socket.exists()) return true;
            try {
                Thread.sleep(50);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                return false;
            }
        }
        return socket.exists();
    }

    private static boolean alive(int process) {
        return process > 1 && new File("/proc/" + process).isDirectory();
    }

    private static List<Integer> tree(int root) {
        List<Integer> all = new ArrayList<>();
        java.util.Map<Integer, List<Integer>> children = new java.util.HashMap<>();
        File[] entries = new File("/proc").listFiles();
        if (entries != null) {
            for (File entry : entries) {
                int id;
                try {
                    id = Integer.parseInt(entry.getName());
                } catch (NumberFormatException e) {
                    continue;
                }
                int parent = parentOf(entry);
                if (parent <= 0) continue;
                List<Integer> list = children.get(parent);
                if (list == null) children.put(parent, list = new ArrayList<>());
                list.add(id);
            }
        }
        List<Integer> pending = new ArrayList<>();
        pending.add(root);
        for (int i = 0; i < pending.size(); i++) {
            int id = pending.get(i);
            all.add(id);
            List<Integer> next = children.get(id);
            if (next != null) pending.addAll(next);
        }
        return all;
    }

    private static int parentOf(File proc) {
        try {
            for (String line : FileUtils.readLines(new File(proc, "status"))) {
                if (line.startsWith("PPid:")) return Integer.parseInt(line.substring(5).trim());
            }
        } catch (RuntimeException ignored) {
        }
        return -1;
    }

    private static String hostApi(Context context) {
        if (cachedApi != null) return cachedApi;
        try {
            cachedApi = GPUInformation.getVulkanVersion("System", context);
        } catch (Throwable e) {
            Log.w(TAG, "Cannot read the phone Vulkan version", e);
            cachedApi = "Unknown";
        }
        if (cachedApi == null || cachedApi.isEmpty()) cachedApi = "Unknown";
        return cachedApi;
    }

    private static File copyAsset(Context context, String asset, File destination) {
        File staged = LinuxSession.stageAsset(context, DIR, destination.getName(), asset);
        if (staged == null) throw new IllegalStateException("Cannot stage " + asset);
        return staged;
    }

    private static String json(String value) {
        return value.replace("\\", "\\\\").replace("\"", "\\\"");
    }
}
