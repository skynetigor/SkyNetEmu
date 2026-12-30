package com.skynetemu.app.steamlibrary;

import java.io.File;
import java.util.List;

/** What the installer needs from a download engine; {@link SteamLibrarySession} is the real one, tests use a fake. */
public interface DepotEngine {
    /** One app's depots to download for one platform, into one folder. Manifests are the depots' (same order); a depot is downloaded at exactly that manifest. */
    final class DepotRequest {
        public final int appId;
        public final String os, branch, language;
        public final List<Integer> depots;
        public final List<Long> manifests;
        public final File directory;
        /** The size Steam listed for the depots (bytes), 0 when unknown. */
        public final long totalBytes;

        public DepotRequest(int appId, String os, String branch, String language, List<Integer> depots, List<Long> manifests, File directory, long totalBytes) {
            this.appId = appId;
            this.os = os;
            this.branch = branch;
            this.language = language;
            this.depots = depots;
            this.manifests = manifests;
            this.directory = directory;
            this.totalBytes = totalBytes;
        }
    }

    interface DepotProgress {
        void onMessage(String message);
        void onBytes(long done, long total);
        /** Called once; {@code error} is null on success. */
        void onFinished(boolean ok, String error);
    }

    interface Handle {
        void cancel();
    }

    Handle download(DepotRequest request, DepotProgress progress);

    /** Fetches only Steam's file lists of the depots, to {@code <directory>/.DepotDownloader/<depot>_<manifest>.manifest}. Blocks. */
    default void fetchLists(DepotRequest request) throws java.io.IOException {
        throw new java.io.IOException("No file lists.");
    }
}
