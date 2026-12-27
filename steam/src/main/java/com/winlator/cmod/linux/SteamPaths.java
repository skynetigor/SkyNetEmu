package com.winlator.cmod.linux;

import java.io.File;

/** Where Steam's files are in a Linux container's home (a folder given as a parameter, so that host tests need no Android). */
public final class SteamPaths {
    /** Guest path of the home folder: what the container sees as ~. */
    public static final String GUEST_HOME = "/root";

    private final File home;

    public SteamPaths(File linuxHome) {
        this.home = linuxHome;
    }

    public File home() {
        return home;
    }

    public File steamRoot() {
        return new File(home, ".local/share/Steam");
    }

    /** The client's app data: {@code appinfo.vdf}, or the folder {@code appinfo/} that newer clients write instead (see {@link SteamAppInfo#openCache}). */
    public File appCache() {
        return new File(steamRoot(), "appcache");
    }

    public File appInfo() {
        return new File(appCache(), "appinfo.vdf");
    }

    /** Whether the client has written its app data, in either layout. */
    public boolean hasAppInfo() {
        return appInfo().isFile() || new File(appCache(), "appinfo").isDirectory();
    }

    public File packageInfo() {
        return new File(steamRoot(), "appcache/packageinfo.vdf");
    }

    public File consoleLog() {
        return new File(steamRoot(), "logs/console_log.txt");
    }

    /** The folders where {@code download_depot} may leave app_&lt;id&gt;/depot_&lt;id&gt;: the client's own root and the runtime's one under it. */
    public File[] contentRoots() {
        return new File[]{new File(steamRoot(), "steamapps/content"), new File(steamRoot(), "steamrtarm64/steamapps/content")};
    }

    /** Where a downloaded version is put together and kept, for either platform: visible on shared storage. */
    public static final File GAMES_ROOT = new File("/storage/emulated/0/SkyNetEmu/Games");

    /**
     * The library of the games the app installs itself (no Steam client): the games' folders are in its steamapps/common, their manifests in its
     * steamapps. {@link #GAMES_ROOT} holds the libraries of the older Steam client, which this one never touches.
     */
    public static final File APP_LIBRARY = new File("/storage/emulated/0/SkyNetEmu/SteamLibrary");

    /** {@link #APP_LIBRARY} as the guest names it (shared storage is bound at /sdcard). */
    public static final String APP_LIBRARY_GUEST = "/sdcard/SkyNetEmu/SteamLibrary";

    public File versionsRoot(String platform) {
        return GAMES_ROOT;
    }

    /**
     * The container's own folder for versions: a Linux version is moved here when the environment that runs it needs executable files
     * (FEX), which shared storage does not allow; Box64 and Wine read it where it is.
     */
    public File containerVersionsRoot() {
        return new File(home, "games-versions");
    }

    public File jobsDir() {
        return new File(home, ".skynet/downloads");
    }

    /** A guest path ("/root/...", as Steam prints it) as a path on the host; null when it is not under the guest home. */
    public File hostFile(String guestPath) {
        if (guestPath == null) return null;
        String path = guestPath.trim();
        if (path.equals(GUEST_HOME)) return home;
        if (!path.startsWith(GUEST_HOME + "/")) return null;
        return new File(home, path.substring(GUEST_HOME.length() + 1));
    }

    public String guestPath(File host) {
        String base = home.getAbsolutePath();
        String path = host.getAbsolutePath();
        if (path.equals(base)) return GUEST_HOME;
        return path.startsWith(base + "/") ? GUEST_HOME + path.substring(base.length()) : path;
    }
}
