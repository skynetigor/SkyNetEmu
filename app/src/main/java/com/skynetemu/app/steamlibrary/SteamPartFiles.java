package com.skynetemu.app.steamlibrary;

import java.io.FileNotFoundException;
import java.io.IOException;
import java.util.ArrayDeque;
import java.util.Collections;
import java.util.HashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;

import in.dragonbra.javasteam.depotdownloader.BaseCaseInsensitiveFileSystem;
import okio.Buffer;
import okio.FileMetadata;
import okio.FileSystem;
import okio.ForwardingSink;
import okio.Path;
import okio.Sink;
import okio.Source;

/**
 * The downloader's file system, with the parts it has fetched and not unpacked yet kept in memory. The library writes each part (up to 1 MB) to a file of its own beside the
 * game, reads it back and deletes it; on shared storage, making and deleting those files took half of the time of a download. When the parts that wait reach the limit, the
 * next one waits too: that holds the network back to what the device can unpack, and the memory within bounds. Everything else goes to the real files.
 */
final class SteamPartFiles extends BaseCaseInsensitiveFileSystem {
    private static final String STAGING = "/.DepotDownloader/staging/";
    private static final String PART = ".chunk";
    private static final FileMetadata FOLDER = new FileMetadata(false, true, null, null, null, null, null, Collections.emptyMap());

    private final long limit;
    private final Map<String, ArrayDeque<Buffer>> parts = new HashMap<>();
    /** Folders that are there: the library asks for the folder of each file again, and each question costs a trip through Android's shared storage. */
    private final Set<String> folders = ConcurrentHashMap.newKeySet();
    private long held;
    private boolean closed;

    /** @param limit bytes of parts that may wait; one larger part is always let in */
    SteamPartFiles(long limit) { this(FileSystem.SYSTEM, limit); }

    SteamPartFiles(FileSystem files, long limit) {
        super(files);
        this.limit = limit;
    }

    private static boolean inStaging(Path path) { return (path + "/").contains(STAGING); }

    private static boolean isPart(Path path) { return inStaging(path) && path.name().endsWith(PART); }

    @Override
    public Sink sink(Path file, boolean mustCreate) throws IOException {
        if (!isPart(file)) return super.sink(file, mustCreate);
        Buffer data = new Buffer();
        return new ForwardingSink(data) {
            private boolean done;

            @Override public void close() throws IOException {
                if (done) return;
                done = true;
                put(file.toString(), data);
            }
        };
    }

    private synchronized void put(String name, Buffer data) throws IOException {
        long size = data.size();
        try {
            while (!closed && held > 0 && held + size > limit) wait();
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted");
        }
        if (closed) return;
        held += size;
        // Two files whose names the library takes for the same one can have the same part.
        parts.computeIfAbsent(name, n -> new ArrayDeque<>()).add(data);
    }

    /** A part is read once: it leaves the memory with that. */
    @Override
    public Source source(Path file) throws IOException {
        if (!isPart(file)) return super.source(file);
        synchronized (this) {
            ArrayDeque<Buffer> of = parts.get(file.toString());
            if (of == null) throw new FileNotFoundException("The part " + file.name() + " is not there.");
            Buffer data = of.remove();
            if (of.isEmpty()) parts.remove(file.toString());
            held -= data.size();
            notifyAll();
            return data;
        }
    }

    @Override
    public void delete(Path path, boolean mustExist) throws IOException {
        if (inStaging(path)) return;
        folders.remove(path.toString());
        super.delete(path, mustExist);
    }

    /** The staging folder holds nothing but the parts. Its folders are always there and always empty: nothing of them is made or looked for on the storage. */
    @Override
    public FileMetadata metadataOrNull(Path path) throws IOException {
        if (isPart(path)) return null;
        if (inStaging(path) || folders.contains(path.toString())) return FOLDER;
        FileMetadata found = super.metadataOrNull(path);
        if (found != null && found.isDirectory()) folders.add(path.toString());
        return found;
    }

    @Override
    public void createDirectory(Path dir, boolean mustCreate) throws IOException {
        if (inStaging(dir)) return;
        super.createDirectory(dir, mustCreate);
        folders.add(dir.toString());
    }

    @Override
    public List<Path> list(Path dir) throws IOException { return inStaging(dir) ? Collections.emptyList() : super.list(dir); }

    @Override
    public List<Path> listOrNull(Path dir) { return inStaging(dir) ? Collections.emptyList() : super.listOrNull(dir); }

    /** The downloader was closed: nothing waits any more, and what is left is of no use. */
    @Override
    public synchronized void clearAllCaches() {
        closed = true;
        parts.clear();
        held = 0;
        notifyAll();
    }

    synchronized long held() { return held; }
}
