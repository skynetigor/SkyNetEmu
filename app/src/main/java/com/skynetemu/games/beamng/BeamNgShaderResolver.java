package com.skynetemu.games.beamng;

import android.content.Context;
import android.os.Build;
import android.util.Log;

import com.winlator.cmod.core.GPUInformation;
import com.winlator.cmod.core.GpuIdentity;
import com.winlator.cmod.gameprofile.GameProfiles;
import com.winlator.cmod.linux.LinuxLiftedBionicSession;

import java.io.File;
import java.io.IOException;
import java.io.InputStream;
import java.io.RandomAccessFile;
import java.nio.charset.StandardCharsets;
import java.nio.file.Files;
import java.nio.file.Path;
import java.nio.file.StandardCopyOption;
import java.security.MessageDigest;
import java.security.NoSuchAlgorithmException;
import java.util.regex.Pattern;

/** Resolves the tested SGSR 2 adaptation before BeamNG opens its shader cache. */
public final class BeamNgShaderResolver {
    public static final String EXTRA = "beamngUpscaler";
    public static final String SGSR2 = "sgsr2";

    private static final String TAG = "BeamNgShaderResolver";
    private static final String DRIVER = "DD-Turnip v0.5.0";
    private static final String DRIVER_HASH = "e4798d3cb37814f0bd6389dc0c10f7b2f39a393682c0fd9394368952fb44f30e";
    private static final String STOCK_HASH = "36af4c1c6064cc65f67014f563171e754c3f9184354cfce263ca2b036586a259";
    private static final String SHADER_DIR = "shaders/common/postFx/upscale/fsr3/";
    private static final String SHADER = SHADER_DIR + "fsr3Accumulate.cs.hlsl";
    private static final Pattern GPU = Pattern.compile("(?i)\\bAdreno\\b.*\\b840\\b");
    private static final Pattern VERSION = Pattern.compile("\"version\"\\s*:\\s*\"0\\.40\\.5\\.0\"\\s*\\}\\s*$");

    private BeamNgShaderResolver() {}

    public static boolean supportedDevice(Context context) {
        if (Build.VERSION.SDK_INT < 31) return false;
        String vendor = Build.SOC_MANUFACTURER;
        if (!"QTI".equalsIgnoreCase(vendor) && !"Qualcomm".equalsIgnoreCase(vendor)) return false;
        if (!"SM8850P".equalsIgnoreCase(Build.SOC_MODEL) && !"SM8850".equalsIgnoreCase(Build.SOC_MODEL)) return false;
        String renderer = GpuIdentity.identified();
        try {
            if (renderer.isEmpty()) renderer = GpuIdentity.note(GPUInformation.getRenderer(null, context));
        } catch (RuntimeException | LinkageError failure) {
            return false;
        }
        return GPU.matcher(renderer).find();
    }

    public static File resolve(Context context, GameProfiles.Effective profile, File executable,
                        String driverId, File stockProfile) {
        if (!"beamng-drive-arm64".equals(profile.profile.id) || !DRIVER.equals(driverId)
                || executable == null || !supportedDevice(context)) return null;
        try {
            if (!new File(profile.rootHost, "BinLinuxArm64/BeamNG.drive.x64").getCanonicalFile()
                    .equals(executable.getCanonicalFile()) || !LinuxLiftedBionicSession.isBionicProgram(executable)
                    || !matchesGameVersion(new File(profile.rootHost, "integrity.json"))) return null;
            File driver = new File(context.getFilesDir(), "contents/adrenotools/" + DRIVER + "/libvulkan_freedreno.so");
            if (!DRIVER_HASH.equals(hash(driver))) return null;

            byte[] stock = Files.readAllBytes(new File(profile.rootHost, SHADER).toPath());
            if (!STOCK_HASH.equals(hex(digest().digest(stock)))) return null;
            String source = new String(stock, StandardCharsets.UTF_8);
            int end = source.indexOf("#include \"ffx_fsr3upscaler_sample.h\"");
            if (end < 0) return null;
            String preamble = source.substring(0, end);
            for (String include : new String[]{"fsr3Options.h.hlsl", "ffx_fsr3upscaler_callbacks_hlsl.h",
                    "ffx_fsr3upscaler_common.h"}) {
                preamble = preamble.replace("\"" + include + "\"", "\"" + SHADER_DIR + include + "\"");
            }
            byte[] tail;
            try (InputStream input = context.getAssets().open("linux/beamng-sgsr2/accumulate.hlsl")) {
                tail = input.readAllBytes();
            }
            byte[] shader = (preamble + new String(tail, StandardCharsets.UTF_8)).getBytes(StandardCharsets.UTF_8);
            String key = hex(digest().digest(shader)).substring(0, 16);
            File profileDir = new File(stockProfile.getParentFile(), stockProfile.getName() + "-sgsr2-" + key);
            Path output = new File(profileDir, "current/" + SHADER).toPath();
            Files.createDirectories(output.getParent());
            if (!Files.isRegularFile(output) || !java.util.Arrays.equals(shader, Files.readAllBytes(output))) {
                Path temp = Files.createTempFile(output.getParent(), "accumulate-", ".tmp");
                try {
                    Files.write(temp, shader);
                    Files.move(temp, output, StandardCopyOption.REPLACE_EXISTING, StandardCopyOption.ATOMIC_MOVE);
                } finally {
                    Files.deleteIfExists(temp);
                }
            }
            Log.i(TAG, "Staged BeamNG SGSR 2 profile " + profileDir.getPath());
            return profileDir;
        } catch (IOException | SecurityException failure) {
            Log.w(TAG, "Using stock FSR 3 after SGSR 2 setup failed", failure);
            return null;
        }
    }

    private static boolean matchesGameVersion(File manifest) throws IOException {
        try (RandomAccessFile file = new RandomAccessFile(manifest, "r")) {
            int length = (int) Math.min(file.length(), 256);
            byte[] tail = new byte[length];
            file.seek(file.length() - length);
            file.readFully(tail);
            return VERSION.matcher(new String(tail, StandardCharsets.UTF_8)).find();
        }
    }

    private static String hash(File file) throws IOException {
        MessageDigest sha256 = digest();
        try (InputStream input = Files.newInputStream(file.toPath())) {
            byte[] buffer = new byte[65536];
            int count;
            while ((count = input.read(buffer)) != -1) sha256.update(buffer, 0, count);
        }
        return hex(sha256.digest());
    }

    private static MessageDigest digest() {
        try {
            return MessageDigest.getInstance("SHA-256");
        } catch (NoSuchAlgorithmException impossible) {
            throw new AssertionError(impossible);
        }
    }

    private static String hex(byte[] bytes) {
        StringBuilder text = new StringBuilder(bytes.length * 2);
        for (byte value : bytes) {
            text.append(Character.forDigit((value & 0xff) >>> 4, 16));
            text.append(Character.forDigit(value & 0xf, 16));
        }
        return text.toString();
    }
}
