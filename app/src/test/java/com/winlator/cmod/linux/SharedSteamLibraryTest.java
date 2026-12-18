package com.winlator.cmod.linux;

import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertNotNull;
import static org.junit.Assert.assertTrue;

import java.io.File;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

/** The shared Steam library the app makes when there is none, and leaves alone when there is one. */
public class SharedSteamLibraryTest {
    @Rule public TemporaryFolder tmp = new TemporaryFolder();

    @Test
    public void aFreshInstallGetsSteamLibraryWithSteamappsAndAMarker() throws Exception {
        File games = new File(tmp.getRoot(), "Games");
        File library = LinuxSteamGames.ensureSharedLibrary(games);
        assertNotNull(library);
        assertEquals("SteamLibrary", library.getName());
        assertTrue(new File(library, "steamapps").isDirectory());
        assertTrue(new File(library, "libraryfolder.vdf").isFile());
    }

    @Test
    public void aGameVersionFolderWithoutSteamappsIsNotALibrary() throws Exception {
        File games = tmp.newFolder("Games");
        assertTrue(new File(games, "BeamNG.drive 0.39.4 (Linux)").mkdirs());
        File library = LinuxSteamGames.ensureSharedLibrary(games);
        assertEquals("SteamLibrary", library.getName());
    }

    @Test
    public void anExistingLibraryIsKeptAndNothingElseIsMade() throws Exception {
        File games = tmp.newFolder("Games");
        File mine = new File(games, "MyGames");
        assertTrue(new File(mine, "steamapps").mkdirs());
        assertEquals(mine, LinuxSteamGames.ensureSharedLibrary(games));
        assertFalse(new File(games, "SteamLibrary").exists());
    }

    @Test
    public void aFreshLibraryIsListedInSteamsRegistrations() throws Exception {
        File games = new File(tmp.getRoot(), "Games");
        File steamRoot = tmp.newFolder("Steam");
        LinuxSteamGames.ensureSharedLibrary(games);
        // registerLibrariesIn names the library by its guest path, below /sdcard/SkyNetEmu/Games
        LinuxSteamGames.registerLibrariesIn(games, steamRoot);
        String list = com.winlator.cmod.core.FileUtils.readString(new File(steamRoot, "steamapps/libraryfolders.vdf"));
        assertTrue(list, list.contains("/sdcard/SkyNetEmu/Games/SteamLibrary"));
        assertTrue(list.contains("/root/.local/share/Steam"));
    }

    private static final String REGISTRATIONS = "\"libraryfolders\"\n{\n\t\"0\"\n\t{\n\t\t\"path\"\t\t\"/root/.local/share/Steam\"\n\t\t\"apps\"\n\t\t{\n\t\t}\n\t}\n"
            + "\t\"1\"\n\t{\n\t\t\"path\"\t\t\"/sdcard/SkyNetEmu/Games/SteamLibrary\"\n\t}\n}\n";

    @Test
    public void theLibraryNumberIsItsPositionInTheRegistrations() {
        assertEquals(0, LinuxSteamGames.libraryIndexOf(REGISTRATIONS, "/root/.local/share/Steam"));
        assertEquals(1, LinuxSteamGames.libraryIndexOf(REGISTRATIONS, "/sdcard/SkyNetEmu/Games/SteamLibrary"));
        assertEquals(-1, LinuxSteamGames.libraryIndexOf(REGISTRATIONS, "/sdcard/Elsewhere"));
    }

    @Test
    public void theDefaultInstallFolderIsAddedWhenAnAccountHasNone() {
        String config = "\"UserLocalConfigStore\"\n{\n\t\"Software\"\n\t{\n\t}\n}\n";
        String updated = LinuxSteamGames.withDefaultInstallFolder(config, 1);
        assertTrue(updated, updated.contains("\"LastInstallFolderIndex\"\t\t\"1\""));
        assertTrue(updated.trim().endsWith("}"));
    }

    @Test
    public void theFirstLibraryAsDefaultIsReplacedButAnotherChoiceIsKept() {
        String first = "\"S\"\n{\n\t\"LastInstallFolderIndex\"\t\t\"0\"\n}\n";
        assertTrue(LinuxSteamGames.withDefaultInstallFolder(first, 1).contains("\"LastInstallFolderIndex\"\t\t\"1\""));
        String chosen = "\"S\"\n{\n\t\"LastInstallFolderIndex\"\t\t\"2\"\n}\n";
        assertEquals(chosen, LinuxSteamGames.withDefaultInstallFolder(chosen, 1));
    }

    @Test
    public void selectingTheDefaultIsDoneOncePerAccountAndOnlyBeforeAChoice() throws Exception {
        File steam = tmp.newFolder("Steam");
        File apps = new File(steam, "steamapps");
        assertTrue(apps.mkdirs());
        com.winlator.cmod.core.FileUtils.writeString(new File(apps, "libraryfolders.vdf"), REGISTRATIONS);
        File config = new File(steam, "userdata/42/config");
        assertTrue(config.mkdirs());
        File local = new File(config, "localconfig.vdf");
        com.winlator.cmod.core.FileUtils.writeString(local, "\"UserLocalConfigStore\"\n{\n}\n");
        LinuxSteamGames.selectAsDefaultInstallFolder(steam, "/sdcard/SkyNetEmu/Games/SteamLibrary");
        assertTrue(com.winlator.cmod.core.FileUtils.readString(local).contains("\"LastInstallFolderIndex\"\t\t\"1\""));
        // the user then picks Steam's own library again: it is not overridden a second time
        com.winlator.cmod.core.FileUtils.writeString(local, "\"UserLocalConfigStore\"\n{\n\t\"LastInstallFolderIndex\"\t\t\"0\"\n}\n");
        LinuxSteamGames.selectAsDefaultInstallFolder(steam, "/sdcard/SkyNetEmu/Games/SteamLibrary");
        assertTrue(com.winlator.cmod.core.FileUtils.readString(local).contains("\"LastInstallFolderIndex\"\t\t\"0\""));
    }
}
