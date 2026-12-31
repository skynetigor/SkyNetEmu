package com.winlator.cmod.core;

import android.content.Context;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.contents.RendererDriverCatalog;

import org.json.JSONException;
import org.json.JSONObject;

import java.util.Locale;

public final class OpenGLDriverDefaults {
    private static final String INITIALIZED = "openGlDefaultInitialized";
    private static final String AUTO_MESA_OVERRIDE = "autoMesaGlVersionOverride";
    private static final String MESA_OVERRIDE = "MESA_GL_VERSION_OVERRIDE";

    private OpenGLDriverDefaults() {}

    public static boolean initialize(Context context, JSONObject data) {
        if (data == null) return false;

        try {
            JSONObject extraData = data.optJSONObject("extraData");
            if (extraData == null) extraData = new JSONObject();
            if ("1".equals(extraData.optString(INITIALIZED, "0"))) return false;

            String config = data.optString("graphicsDriverConfig", Container.DEFAULT_GRAPHICSDRIVERCONFIG);
            String selectedVersion = resolveDriverVersion(context, configValue(config, "version"));
            boolean freedreno = usesTurnip(context, selectedVersion);
            EnvVars environment = new EnvVars(data.optString("envVars", Container.DEFAULT_ENV_VARS));
            boolean automaticOverride = false;

            if (freedreno && !environment.has(MESA_OVERRIDE)) {
                environment.put(MESA_OVERRIDE, "3.3");
                automaticOverride = true;
            }

            data.put("graphicsDriver", freedreno ? "freedreno" : Container.DEFAULT_GRAPHICS_DRIVER);
            data.put("graphicsDriverConfig", putConfigValue(config, "version", selectedVersion));
            data.put("envVars", environment.toString());
            if (!extraData.has("surfaceFormat")) {
                extraData.put("surfaceFormat",
                        "1".equals(extraData.optString("useDisplayX", "0")) ? "rgba8" : "bgra8");
            }
            extraData.put(INITIALIZED, "1");
            extraData.put(AUTO_MESA_OVERRIDE, automaticOverride ? "1" : "0");
            data.put("extraData", extraData);
            return true;
        } catch (JSONException error) {
            return false;
        }
    }

    public static boolean initialize(Context context, Container container) {
        if (container == null || "1".equals(container.getExtra(INITIALIZED, "0"))) return false;

        String config = container.getGraphicsDriverConfig();
        String selectedVersion = resolveDriverVersion(context, configValue(config, "version"));
        boolean freedreno = usesTurnip(context, selectedVersion);
        EnvVars environment = new EnvVars(container.getEnvVars());
        boolean automaticOverride = false;

        if (freedreno && !environment.has(MESA_OVERRIDE)) {
            environment.put(MESA_OVERRIDE, "3.3");
            automaticOverride = true;
        }

        container.setGraphicsDriver(freedreno ? "freedreno" : Container.DEFAULT_GRAPHICS_DRIVER);
        container.setGraphicsDriverConfig(putConfigValue(config, "version", selectedVersion));
        container.setEnvVars(environment.toString());
        container.putExtra(INITIALIZED, "1");
        container.putExtra(AUTO_MESA_OVERRIDE, automaticOverride ? "1" : "0");
        container.saveData();
        return true;
    }

    /**
     * The OpenGL driver a Windows program starts with: {@code selected}, but Zink for freedreno on a GPU that is no Adreno. freedreno talks to the
     * Adreno kernel driver; without it no OpenGL context can be made, and Proton 10 and newer end before they show a window. Presets name freedreno.
     */
    public static String forLaunch(Context context, String selected) {
        boolean freedreno = "freedreno".equalsIgnoreCase(selected) && GpuDriverType.forDevice(context) == GpuDriverType.TURNIP;
        return freedreno ? "freedreno" : "zink";
    }

    /** "auto" and a Turnip name mean a Turnip build only on an Adreno: elsewhere "auto" is another driver, without freedreno's OpenGL. */
    public static boolean usesTurnip(Context context, String version) {
        return isTurnipDriver(version) && GpuDriverType.forDevice(context) == GpuDriverType.TURNIP;
    }

    public static boolean isTurnipDriver(String version) {
        String value = version == null ? "" : version.toLowerCase(Locale.ROOT);
        // "auto" is the catalog's driver for this GPU, a Turnip build on an Adreno (see usesTurnip)
        return value.contains("turnip") || value.startsWith("tu-") || value.startsWith("mesa-turnip") || value.equals(GameDriverDefaults.AUTO);
    }

    private static String resolveDriverVersion(Context context, String configuredVersion) {
        // a blank version is a new container that has no choice yet: the same "auto"
        if (configuredVersion == null || configuredVersion.isEmpty() || GameDriverDefaults.AUTO.equalsIgnoreCase(configuredVersion)) {
            return RendererDriverCatalog.systemOnly(context) ? DefaultVersion.WRAPPER : GameDriverDefaults.AUTO;
        }
        if (RendererDriverCatalog.otherGpuEntry(context) != null) {
            boolean keep = DefaultVersion.WRAPPER.equalsIgnoreCase(configuredVersion) || RendererDriverCatalog.fitsOtherGpu(context, configuredVersion);
            return keep ? configuredVersion : GameDriverDefaults.AUTO;
        }
        String candidate = isTurnipDriver(configuredVersion)
                ? configuredVersion
                : DefaultVersion.WRAPPER_ADRENO;
        try {
            if (GPUInformation.isDriverSupported(candidate, context)) return candidate;
        } catch (Throwable ignored) {}
        return DefaultVersion.WRAPPER;
    }

    private static String configValue(String config, String key) {
        if (config == null || config.isEmpty()) return "";
        String prefix = key + "=";
        for (String item : config.split(";", -1)) {
            if (item.startsWith(prefix)) return item.substring(prefix.length());
        }
        return "";
    }

    private static String putConfigValue(String config, String key, String value) {
        String source = config == null ? "" : config;
        String prefix = key + "=";
        String[] items = source.split(";", -1);
        StringBuilder result = new StringBuilder();
        boolean replaced = false;

        for (String item : items) {
            if (result.length() > 0) result.append(';');
            if (item.startsWith(prefix)) {
                result.append(prefix).append(value);
                replaced = true;
            } else {
                result.append(item);
            }
        }

        if (!replaced) {
            if (result.length() > 0 && result.charAt(result.length() - 1) != ';') result.append(';');
            result.append(prefix).append(value);
        }
        return result.toString();
    }
}
