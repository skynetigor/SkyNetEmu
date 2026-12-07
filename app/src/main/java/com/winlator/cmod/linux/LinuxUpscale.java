package com.winlator.cmod.linux;

import android.content.Context;
import android.util.Log;

import com.winlator.cmod.container.Container;
import com.winlator.cmod.container.Shortcut;
import com.winlator.cmod.core.FileUtils;
import com.winlator.cmod.gameprofile.GameProfiles;

import org.json.JSONException;
import org.json.JSONObject;

import java.io.File;
import java.io.IOException;
import java.util.Locale;

/**
 * The in-game temporal upscaler (SGSR 2, filter mode {@link #MODE_SGSR2}) of a lifted Linux game: the game renders at its own resolution
 * and the lifted runtime upscales each finished frame to the container's resolution before it is presented. The app does not scale
 * the picture again.
 *
 * <p>Two resolutions describe it: the container's (the output, {@code screenSize}) and the game's ({@link #GAME_RESOLUTION}, what the
 * game renders at). The scale is whatever their ratio is; there is no render percentage setting.
 *
 * <p>What a game offers is a capability list: "temporal" means it hands over the frame and its motion vectors (see
 * {@link #capabilities}). The upscaler list shows SGSR 2 only for such a game. The runtime reads its configuration from
 * {@code SKY_UP*} environment variables, which this class puts into the launch options.
 */
public final class LinuxUpscale {
    private static final String TAG = "LinuxUpscale";

    /** The renderer filter mode that selects this upscaler (the compositor itself then does no scaling). */
    public static final int MODE_SGSR2 = 7;
    public static final String MODE_EXTRA = "graphicsFilterMode";

    /** Shortcut or container extras. */
    public static final String GAME_RESOLUTION = "gameResolution";      // "960x544"
    public static final String ASPECT = "upscaleAspect";                // auto (stretch below 2 % difference, else fit), stretch, fit
    public static final String SHARPNESS = "sgsr2Sharp";               // 0 (off) to 100
    public static final String ANTIALIAS = "sgsr2AA";                  // none, fxaa, smaa
    public static final String VELOCITY = "sgsr2Velocity";             // 1 or 0
    public static final String SHADOWS = "sgsr2Shadows";               // the game's shadow quality: auto, Lowest, Low, Normal, High
    /** A container (or shortcut) may declare what its game provides; a space separated list. */
    public static final String CAPABILITIES = "upscaleCapabilities";

    public static final String DEFAULT_GAME_RESOLUTION = "960x544";
    public static final String[] GAME_RESOLUTIONS = {"640x360", "854x480", "960x544", "1280x720", "1600x900"};
    public static final String[] ASPECTS = {"auto", "stretch", "fit"};
    public static final String[] ANTIALIASES = {"none", "fxaa", "smaa"};
    /** "auto" raises a Lowest game setting to Low and leaves a higher one alone; the others are written as they are. */
    public static final String[] SHADOW_QUALITIES = {"auto", "Lowest", "Low", "Normal", "High"};
    /** The marker the shipped game build writes next to its library (see games/BeamNG.drive/0.39.4/standalone). */
    public static final String PAYLOAD_MARKER = "BinLinuxArm64/SKYNET-UPSCALER";

    /** The aspect ratios differ by at most this much: the picture is stretched, without a border. */
    private static final double STRETCH_TOLERANCE = 0.02;

    private LinuxUpscale() {}

    /** The extra from the shortcut, then the container, then the default. */
    public static String extra(Shortcut shortcut, Container container, String key, String fallback) {
        String value = shortcut == null ? "" : shortcut.getExtra(key);
        if (value == null || value.isEmpty()) value = container == null ? "" : container.getExtra(key);
        return value == null || value.isEmpty() ? fallback : value;
    }

    /**
     * Whether the registry profile says this game is the lifted BeamNG 0.39 build ("beamng-drive-arm64", version 0.39): it provides the
     * finished frame and its velocity buffer, but only a game folder whose payload contains the upscaler can use it ({@link #payloadHasUpscaler}).
     */
    private static boolean liftedBeamNg039(GameProfiles.Effective profile) {
        return profile != null && profile.profile != null && "beamng-drive-arm64".equals(profile.profile.id)
                && profile.version != null && "0.39".equals(profile.version.id);
    }

    /** The game folder's payload carries the upscaler: the marker file of the shipped build, with its first line. Cheap: one small file. */
    public static boolean payloadHasUpscaler(GameProfiles.Effective profile) {
        if (profile == null || profile.rootHost == null) return false;
        File marker = new File(profile.rootHost, PAYLOAD_MARKER);
        if (!marker.isFile() || marker.length() > 4096) return false;
        String text = FileUtils.readString(marker);
        return text != null && text.startsWith("skynet-upscaler sgsr2-temporal");
    }

    /**
     * What the game provides to an upscaler: "temporal" means the finished frame and its motion vectors. The lifted BeamNG 0.39.x
     * provides them when its payload has the upscaler; any other game says so with {@link #CAPABILITIES}.
     */
    public static String capabilities(Shortcut shortcut, Container container, GameProfiles.Effective profile) {
        String declared = extra(shortcut, container, CAPABILITIES, "");
        if (!declared.isEmpty()) return declared;
        if (liftedBeamNg039(profile) && payloadHasUpscaler(profile)) return "temporal";
        return "";
    }

    public static boolean temporalSupported(Shortcut shortcut, Container container, GameProfiles.Effective profile) {
        return (" " + capabilities(shortcut, container, profile) + " ").contains(" temporal ");
    }

    /** Why the temporal upscaler is not offered, for the sidebar. */
    public static String unavailableReason(Shortcut shortcut, Container container, GameProfiles.Effective profile) {
        if (temporalSupported(shortcut, container, profile)) return "";
        if (liftedBeamNg039(profile))
            return "SGSR 2 (temporal) is not available: this game build does not include the upscaler (the game folder has no " + PAYLOAD_MARKER + ").";
        return "SGSR 2 (temporal) needs motion vectors from the game; this game does not provide them, so only spatial upscalers are offered.";
    }

    public static boolean selected(Shortcut shortcut, Container container) {
        String mode = extra(shortcut, container, MODE_EXTRA, "0");
        return String.valueOf(MODE_SGSR2).equals(mode);
    }

    /** "WxH" to {w, h}, or null. */
    public static int[] parseSize(String size) {
        if (size == null) return null;
        String[] parts = size.trim().toLowerCase(Locale.ROOT).split("x");
        if (parts.length != 2) return null;
        try {
            int w = Integer.parseInt(parts[0].trim()), h = Integer.parseInt(parts[1].trim());
            return w >= 64 && h >= 64 && w <= 8192 && h <= 8192 ? new int[]{w, h} : null;
        }
        catch (NumberFormatException e) {
            return null;
        }
    }

    public static int[] gameSize(Shortcut shortcut, Container container) {
        int[] size = parseSize(extra(shortcut, container, GAME_RESOLUTION, DEFAULT_GAME_RESOLUTION));
        return size != null ? size : parseSize(DEFAULT_GAME_RESOLUTION);
    }

    /** The container's resolution, the size the upscaled picture is made for. */
    public static int[] containerSize(Shortcut shortcut, Container container) {
        int[] size = parseSize(shortcut == null ? null : shortcut.getExtra("screenSize"));
        if (size == null && container != null) size = parseSize(container.getScreenSize());
        return size != null ? size : new int[]{1920, 1080};
    }

    /**
     * The size of the upscaled picture: the container's, or when the aspect ratios differ (see {@link #ASPECT}) the largest picture of
     * the game's aspect inside it, which the compositor then centres with a border.
     */
    public static int[] outputSize(Shortcut shortcut, Container container) {
        int[] game = gameSize(shortcut, container), box = containerSize(shortcut, container);
        String aspect = extra(shortcut, container, ASPECT, "auto");
        double gameAspect = (double) game[0] / game[1], boxAspect = (double) box[0] / box[1];
        boolean stretch = aspect.equals("stretch") || (!aspect.equals("fit") && Math.abs(gameAspect / boxAspect - 1.0) <= STRETCH_TOLERANCE);
        if (stretch) return box;
        double scale = Math.min((double) box[0] / game[0], (double) box[1] / game[1]);
        int w = (int) Math.round(game[0] * scale) & ~1, h = (int) Math.round(game[1] * scale) & ~1;
        return new int[]{Math.max(2, w), Math.max(2, h)};
    }

    /** "960x544 -> 1920x1080", for the sidebar. */
    public static String describe(Shortcut shortcut, Container container) {
        int[] game = gameSize(shortcut, container), out = outputSize(shortcut, container);
        return game[0] + "x" + game[1] + " -> " + out[0] + "x" + out[1];
    }

    private static int clamp(String text, int low, int high, int fallback) {
        try {
            return Math.max(low, Math.min(high, Integer.parseInt(text.trim())));
        }
        catch (NumberFormatException e) {
            return fallback;
        }
    }

    /**
     * Adds the runtime's configuration to the launch options and writes the game's own graphics settings that the upscaler needs (its
     * resolution, anti-aliasing, shadow quality, texture filtering), when SGSR 2 is selected and the game offers it.
     */
    public static void apply(Context context, Container container, Shortcut shortcut, GameProfiles.Effective profile, LinuxLaunchOptions options) {
        if (shortcut == null || options == null || !selected(shortcut, container)) return;
        if (!temporalSupported(shortcut, container, profile)) {
            Log.w(TAG, "SGSR 2 is selected, but this game does not provide motion vectors; it is ignored");
            return;
        }
        int[] game = gameSize(shortcut, container), out = outputSize(shortcut, container);
        String aa = extra(shortcut, container, ANTIALIAS, "smaa");
        int sharp = clamp(extra(shortcut, container, SHARPNESS, "30"), 0, 100, 30);
        boolean velocity = !"0".equals(extra(shortcut, container, VELOCITY, "1"));
        String shadows = extra(shortcut, container, SHADOWS, "auto");
        options.env.put("SKY_UP", out[0] + " " + out[1] + " " + game[0] + " " + game[1] + " 0");
        options.env.put("SKY_UP_FX", aa.equals("none") ? "0 75 100" : "1 75 100");
        options.env.put("SKY_UP_SHARP", sharp > 0 ? String.valueOf(sharp) : "-1");
        if (!velocity) options.env.put("SKY_UP_NOVEL", "1");
        if (profile != null && profile.rootHost != null && profile.userData != null) {
            String settings = profile.userData.links.get("current/settings");
            if (settings != null) {
                File file = new File(profile.rootHost, settings + "/settings.json");
                try {
                    writeBeamNgSettings(file, game[0], game[1], aa, shadows);
                }
                catch (IOException | JSONException e) {
                    Log.w(TAG, "Cannot write the game's graphics settings " + file + ": " + e.getMessage());
                }
            }
        }
    }

    /**
     * BeamNG's {@code settings.json}: the window size the game renders at, its own anti-aliasing (SMAA is the one that works with the
     * upscaler; "fxaa" is done on the upscaled picture, "none" turns the game's off), the shadow quality (Lowest uses a dithered
     * shadow filter that shows as a coarse raster at a low resolution) and 8x anisotropic filtering.
     */
    static void writeBeamNgSettings(File file, int width, int height, String antialias, String shadows) throws IOException, JSONException {
        if (!file.isFile()) throw new IOException("the game has not written its settings yet");
        JSONObject json = new JSONObject(FileUtils.readString(file));
        json.put("GraphicDisplayResolutions", width + " " + height);
        if (antialias.equals("smaa")) {
            json.put("GraphicAntialias", 4);
            json.put("GraphicAntialiasType", "smaa");
        }
        else json.put("GraphicAntialias", 0);
        // The player's own levels are never lowered: "auto" lifts only a Lowest shadow quality; the texture filtering stays if it is higher.
        String shadowNow = json.optString("GraphicShadowsQuality", "Lowest");
        if (!shadows.equals("auto")) json.put("GraphicShadowsQuality", shadows);
        else if (shadowNow.isEmpty() || shadowNow.equals("Lowest")) json.put("GraphicShadowsQuality", "Low");
        // The engine renders its velocity buffer (the camera and object motion SGSR 2 needs) only in the deferred pipeline; "Lowest" is basic
        // forward lighting, which has none and makes the temporal upscaler smear foliage while the camera moves, so keep at least "Low".
        if ("Lowest".equals(json.optString("GraphicLightingQuality", ""))) json.put("GraphicLightingQuality", "Low");
        json.put("GraphicAnisotropic", Math.max(8, json.optInt("GraphicAnisotropic", 0)));
        json.put("GraphicOverallQuality", "Custom");
        File tmp = new File(file.getParentFile(), file.getName() + ".skytmp");
        if (!FileUtils.writeString(tmp, json.toString(2))) throw new IOException("cannot write " + tmp);
        if (!tmp.renameTo(file)) throw new IOException("cannot replace " + file);
    }
}
