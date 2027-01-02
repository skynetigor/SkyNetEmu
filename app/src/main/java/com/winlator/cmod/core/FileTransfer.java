package com.winlator.cmod.core;

import java.io.File;
import java.io.FileInputStream;
import java.io.FileOutputStream;
import java.io.IOException;
import java.nio.file.Files;
import java.nio.file.LinkOption;
import java.util.List;
import java.util.function.BooleanSupplier;

/** Copies or moves several files and folders into one folder. An item is either complete at the destination or still whole at its source. */
public final class FileTransfer {
    public enum Conflict { REPLACE, RENAME }

    public interface Progress {
        void onProgress(long done, long total);
    }

    private final boolean move;
    private final Conflict conflict;
    private final BooleanSupplier cancelled;
    private final Progress progress;
    private long total;
    private long done;
    private int finished;

    public FileTransfer(boolean move, Conflict conflict, BooleanSupplier cancelled, Progress progress) {
        this.move = move;
        this.conflict = conflict;
        this.cancelled = cancelled;
        this.progress = progress;
    }

    /** Items that are at the destination now, also after a failure. */
    public int finished() {
        return finished;
    }

    /** Runs until all items are done, the user cancels or one fails. */
    public void run(List<File> sources, File directory) throws IOException {
        if (!move) for (File source : sources) total += size(source);
        for (File source : sources) {
            if (cancelled.getAsBoolean()) return;
            if (!transfer(source, directory)) return;
            finished++;
        }
    }

    private boolean transfer(File source, File directory) throws IOException {
        File destination = new File(directory, source.getName());
        File replaced = null;
        if (exists(destination)) {
            if (conflict == Conflict.RENAME) destination = free(directory, source.getName(), source.isDirectory());
            else {
                // The old item comes back if the new one cannot be written.
                replaced = free(directory, "." + source.getName() + ".replaced", true);
                if (!destination.renameTo(replaced)) throw new IOException("Cannot replace " + destination.getName());
            }
        }
        boolean complete = false;
        try {
            complete = move && source.renameTo(destination) || copy(source, destination);
        } finally {
            if (!complete) {
                delete(destination);
                if (replaced != null) replaced.renameTo(destination);
            }
        }
        if (complete && replaced != null) delete(replaced);
        return complete;
    }

    private boolean copy(File source, File destination) throws IOException {
        long size = size(source);
        if (move) total += size;
        copyTree(source, destination);
        if (cancelled.getAsBoolean()) return false;
        if (size(destination) != size) throw new IOException("The copy of " + source.getName() + " is not complete");
        if (move) delete(source);
        return true;
    }

    private void copyTree(File source, File destination) throws IOException {
        if (cancelled.getAsBoolean()) return;
        if (Files.isSymbolicLink(source.toPath())) {
            Files.copy(source.toPath(), destination.toPath(), LinkOption.NOFOLLOW_LINKS);
        } else if (source.isDirectory()) {
            if (!destination.isDirectory() && !destination.mkdirs()) throw new IOException("Cannot create folder " + destination.getName());
            for (File child : children(source)) copyTree(child, new File(destination, child.getName()));
        } else {
            copyFile(source, destination);
        }
    }

    private void copyFile(File source, File destination) throws IOException {
        try (FileInputStream in = new FileInputStream(source); FileOutputStream out = new FileOutputStream(destination)) {
            byte[] buffer = new byte[256 * 1024];
            int length;
            while ((length = in.read(buffer)) > 0) {
                if (cancelled.getAsBoolean()) return;
                out.write(buffer, 0, length);
                done += length;
                progress.onProgress(done, total);
            }
            out.getFD().sync();
        }
    }

    private static File[] children(File directory) throws IOException {
        File[] children = directory.listFiles();
        if (children == null) throw new IOException("Cannot read folder " + directory.getName());
        return children;
    }

    private static long size(File file) throws IOException {
        if (Files.isSymbolicLink(file.toPath())) return 0;
        if (!file.isDirectory()) return file.length();
        long size = 0;
        for (File child : children(file)) size += size(child);
        return size;
    }

    private static boolean exists(File file) {
        return file.exists() || Files.isSymbolicLink(file.toPath());
    }

    /** The name itself, or "name (1).ext" and so on when it is taken. */
    static File free(File directory, String name, boolean folder) {
        int dot = folder ? -1 : name.lastIndexOf('.');
        String base = dot > 0 ? name.substring(0, dot) : name, extension = dot > 0 ? name.substring(dot) : "";
        File file = new File(directory, name);
        for (int i = 1; exists(file); i++) file = new File(directory, base + " (" + i + ")" + extension);
        return file;
    }

    /** Deletes a file or a folder with everything in it; a link goes, what it points to stays. False when something is left. */
    public static boolean delete(File file) {
        if (!Files.isSymbolicLink(file.toPath()) && file.isDirectory()) {
            File[] children = file.listFiles();
            if (children != null) for (File child : children) delete(child);
        }
        return file.delete() || !exists(file);
    }
}
