package com.winlator.cmod.core;

import static org.junit.Assert.assertArrayEquals;
import static org.junit.Assert.assertEquals;
import static org.junit.Assert.assertFalse;
import static org.junit.Assert.assertThrows;
import static org.junit.Assert.assertTrue;

import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.Arrays;
import java.util.List;
import org.junit.Before;
import org.junit.Rule;
import org.junit.Test;
import org.junit.rules.TemporaryFolder;

public class FileTransferTest {
    @Rule public final TemporaryFolder folder = new TemporaryFolder();
    private File from, to;

    @Before public void folders() throws IOException {
        from = folder.newFolder("from");
        to = folder.newFolder("to");
    }

    private static File write(File directory, String path, String text) throws IOException {
        File file = new File(directory, path);
        Files.createDirectories(file.getParentFile().toPath());
        Files.write(file.toPath(), text.getBytes());
        return file;
    }

    private static String read(File directory, String path) throws IOException {
        return new String(Files.readAllBytes(new File(directory, path).toPath()));
    }

    private static FileTransfer transfer(boolean move, FileTransfer.Conflict conflict) {
        return new FileTransfer(move, conflict, () -> false, (done, total) -> {});
    }

    private List<File> twoMods() throws IOException {
        write(from, "mod a/data/one.txt", "1");
        write(from, "mod b.zip", "22");
        return Arrays.asList(new File(from, "mod a"), new File(from, "mod b.zip"));
    }

    @Test public void copiesFilesAndFolders() throws IOException {
        long[] last = new long[2];
        FileTransfer transfer = new FileTransfer(false, FileTransfer.Conflict.RENAME, () -> false, (done, total) -> { last[0] = done; last[1] = total; });
        transfer.run(twoMods(), to);
        assertEquals("1", read(to, "mod a/data/one.txt"));
        assertEquals("22", read(to, "mod b.zip"));
        assertEquals("1", read(from, "mod a/data/one.txt"));
        assertArrayEquals(new long[]{3, 3}, last);
        assertEquals(2, transfer.finished());
    }

    @Test public void movesFilesAndFolders() throws IOException {
        transfer(true, FileTransfer.Conflict.RENAME).run(twoMods(), to);
        assertEquals("1", read(to, "mod a/data/one.txt"));
        assertEquals(0, from.list().length);
    }

    @Test public void renameKeepsWhatIsThere() throws IOException {
        write(to, "mod a/old.txt", "old");
        write(to, "mod b.zip", "old");
        transfer(false, FileTransfer.Conflict.RENAME).run(twoMods(), to);
        assertEquals("old", read(to, "mod b.zip"));
        assertEquals("22", read(to, "mod b (1).zip"));
        assertEquals("1", read(to, "mod a (1)/data/one.txt"));
        assertTrue(new File(to, "mod a/old.txt").isFile());
    }

    @Test public void replaceLeavesOnlyTheNewOne() throws IOException {
        write(to, "mod a/old.txt", "old");
        transfer(false, FileTransfer.Conflict.REPLACE).run(twoMods(), to);
        assertArrayEquals(new String[]{"data"}, new File(to, "mod a").list());
        assertEquals(2, to.list().length);
    }

    @Test public void cancelledReplaceBringsTheOldOneBack() throws IOException {
        write(to, "mod b.zip", "old");
        int[] asked = {0};
        FileTransfer transfer = new FileTransfer(false, FileTransfer.Conflict.REPLACE, () -> asked[0] > 0, (done, total) -> asked[0]++);
        transfer.run(twoMods().subList(1, 2), to);
        assertEquals("old", read(to, "mod b.zip"));
        assertEquals(1, to.list().length);
        assertEquals(0, transfer.finished());
    }

    @Test public void failureKeepsTheSourceAndEarlierItems() throws IOException {
        List<File> sources = Arrays.asList(twoMods().get(0), new File(from, "gone"), new File(from, "mod b.zip"));
        FileTransfer transfer = transfer(true, FileTransfer.Conflict.RENAME);
        assertThrows(IOException.class, () -> transfer.run(sources, to));
        assertEquals(1, transfer.finished());
        assertTrue(new File(to, "mod a").isDirectory());
        assertFalse(new File(to, "gone").exists());
        assertTrue(new File(from, "mod b.zip").isFile());
    }

    @Test public void deletingALinkKeepsItsTarget() throws IOException {
        File target = write(from, "target/keep.txt", "x").getParentFile();
        File link = new File(to, "link");
        Files.createSymbolicLink(link.toPath(), target.toPath());
        assertTrue(FileTransfer.delete(link));
        assertTrue(new File(target, "keep.txt").isFile());
    }
}
