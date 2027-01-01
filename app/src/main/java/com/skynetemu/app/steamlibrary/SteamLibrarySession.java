package com.skynetemu.app.steamlibrary;

import com.skynetemu.app.steamaccount.OkHttpWebSocketConnection;
import com.winlator.cmod.linux.SteamAppInfo;

import in.dragonbra.javasteam.depotdownloader.DepotDownloader;
import in.dragonbra.javasteam.depotdownloader.IDownloadListener;
import in.dragonbra.javasteam.depotdownloader.data.AppItem;
import in.dragonbra.javasteam.depotdownloader.data.DownloadItem;
import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.networking.steam3.ProtocolTypes;
import in.dragonbra.javasteam.steam.handlers.steamapps.License;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSRequest;
import in.dragonbra.javasteam.steam.handlers.steamapps.SteamApps;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.LicenseListCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSProductInfoCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.callback.PICSTokensCallback;
import in.dragonbra.javasteam.steam.handlers.steamapps.PICSProductInfo;
import in.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration;
import in.dragonbra.javasteam.types.KeyValue;

import java.io.File;
import java.io.IOException;
import java.util.ArrayList;
import java.util.Collection;
import java.util.Collections;
import java.util.EnumSet;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.Map;
import java.util.Set;
import java.util.TreeSet;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;

import kotlinx.coroutines.CompletableJob;
import kotlinx.coroutines.JobKt;

/**
 * One signed-in connection to Steam for the library and the downloads (JavaSteam, GameNative's fork). Like the sign-in's connection it logs on with the
 * stored token under our own login id, never sends a logoff, and is closed by a plain disconnect. Only this class (and the sign-in backend) touches JavaSteam.
 */
public final class SteamLibrarySession implements AutoCloseable, DepotEngine, CloudEngine {
    private static final int LOGIN_ID = 0x534b4e33;
    private static final long CONNECT_SECONDS = 20, LOGON_SECONDS = 30, LICENSE_SECONDS = 60, QUERY_SECONDS = 90, STOP_SECONDS = 30;

    private final SteamClient client = new SteamClient(SteamConfiguration.create(builder -> builder
            .withProtocolTypes(EnumSet.of(ProtocolTypes.WEB_SOCKET))
            .withConnectionFactory((configuration, types) -> new OkHttpWebSocketConnection())));
    private final CallbackManager manager = new CallbackManager(client);
    private final SteamUser user = client.getHandler(SteamUser.class);
    private final SteamApps apps = client.getHandler(SteamApps.class);
    private final in.dragonbra.javasteam.steam.handlers.steamcloud.SteamCloud cloud = client.getHandler(in.dragonbra.javasteam.steam.handlers.steamcloud.SteamCloud.class);
    private final CompletableFuture<Void> connected = new CompletableFuture<>();
    private final CompletableFuture<LoggedOnCallback> loggedOn = new CompletableFuture<>();
    private final CompletableFuture<List<License>> licenses = new CompletableFuture<>();
    private volatile boolean stopped;
    private volatile boolean closing;
    private volatile String lostReason;

    private SteamLibrarySession() {
        manager.subscribe(ConnectedCallback.class, cb -> connected.complete(null));
        manager.subscribe(DisconnectedCallback.class, cb -> {
            if (!closing) {
                lostReason = "The connection to Steam ended.";
                connected.completeExceptionally(new IOException("disconnected"));
                loggedOn.completeExceptionally(new IOException("disconnected"));
                licenses.completeExceptionally(new IOException("disconnected"));
            }
        });
        manager.subscribe(LoggedOnCallback.class, loggedOn::complete);
        manager.subscribe(LicenseListCallback.class, cb -> licenses.complete(cb.getLicenseList()));
        Thread pump = new Thread(() -> {
            while (!stopped) {
                try {
                    manager.runWaitCallbacks(300);
                } catch (RuntimeException e) {
                    // A broken callback must not stop the pump.
                }
            }
        }, "steam-library-callbacks");
        pump.setDaemon(true);
        pump.start();
    }

    /** Connects and logs on; throws {@link IOException} with a plain message when Steam cannot be reached or refuses the sign-in. */
    public static SteamLibrarySession open(String accountName, String refreshToken) throws IOException {
        SteamLibrarySession session = new SteamLibrarySession();
        try {
            session.client.connect();
            session.connected.get(CONNECT_SECONDS, TimeUnit.SECONDS);
            LogOnDetails details = new LogOnDetails();
            details.setUsername(accountName);
            details.setAccessToken(refreshToken);
            details.setShouldRememberPassword(true);
            details.setLoginID(LOGIN_ID);
            session.user.logOn(details);
            LoggedOnCallback result = session.loggedOn.get(LOGON_SECONDS, TimeUnit.SECONDS);
            if (result.getResult() != EResult.OK) {
                if (result.getResult() == EResult.AccessDenied || result.getResult() == EResult.InvalidPassword) throw new SessionEndedException();
                throw new IOException("Steam did not accept the sign-in (" + result.getResult() + ").");
            }
            return session;
        } catch (InterruptedException e) {
            session.close();
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted");
        } catch (ExecutionException | TimeoutException e) {
            android.util.Log.w("SteamLibrarySession", "Connect or logon failed: " + e);
            session.close();
            throw new IOException("Cannot reach Steam. Check your connection and try again.", new IOException(session.connected.isDone() && !session.connected.isCompletedExceptionally() ? "signing in" : "connecting", e));
        } catch (IOException | RuntimeException e) {
            session.close();
            throw e;
        }
    }

    private <T> T await(CompletableFuture<T> future, long seconds) throws IOException {
        try {
            return future.get(seconds, TimeUnit.SECONDS);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            throw new IOException("Interrupted");
        } catch (ExecutionException | TimeoutException e) {
            throw new IOException(lostReason != null ? lostReason : "Steam did not answer in time.");
        }
    }

    /** The apps (and DLC) of the account's licences. */
    public Set<Long> ownedAppIds() throws IOException {
        List<License> list = await(licenses, LICENSE_SECONDS);
        List<PICSRequest> packages = new ArrayList<>();
        for (License l : list) packages.add(new PICSRequest(l.getPackageID(), l.getAccessToken()));
        Set<Long> out = new TreeSet<>();
        for (int i = 0; i < packages.size(); i += 200) {
            List<PICSRequest> chunk = packages.subList(i, Math.min(packages.size(), i + 200));
            var reply = await(apps.picsGetProductInfo(Collections.<PICSRequest>emptyList(), chunk, false).toFuture(), QUERY_SECONDS);
            for (PICSProductInfoCallback cb : reply.getResults()) {
                for (PICSProductInfo p : cb.getPackages().values()) {
                    KeyValue ids = p.getKeyValues().get("appids");
                    if (ids != null) for (KeyValue c : ids.getChildren()) out.add((long) c.asInteger(0));
                }
            }
        }
        return out;
    }

    /** The product info of apps, as the app's own {@link SteamAppInfo}; an app Steam has nothing for is missing from the result. */
    public Map<Long, SteamAppInfo> appInfos(Collection<Long> appIds) throws IOException {
        Map<Long, SteamAppInfo> out = new LinkedHashMap<>();
        List<Long> ids = new ArrayList<>(appIds);
        for (int i = 0; i < ids.size(); i += 40) {
            List<Integer> chunk = new ArrayList<>();
            for (long id : ids.subList(i, Math.min(ids.size(), i + 40))) chunk.add((int) id);
            PICSTokensCallback tokens = await(apps.picsGetAccessTokens(chunk, Collections.<Integer>emptyList()).toFuture(), QUERY_SECONDS);
            List<PICSRequest> requests = new ArrayList<>();
            for (int id : chunk) requests.add(new PICSRequest(id, tokens.getAppTokens().getOrDefault(id, 0L)));
            var reply = await(apps.picsGetProductInfo(requests, Collections.<PICSRequest>emptyList(), false).toFuture(), QUERY_SECONDS);
            for (PICSProductInfoCallback cb : reply.getResults()) {
                for (Map.Entry<Integer, PICSProductInfo> e : cb.getApps().entrySet()) {
                    Map<String, Object> tree = tree(e.getValue().getKeyValues());
                    out.put((long) e.getKey(), SteamAppInfo.fromTree(e.getKey(), tree));
                }
            }
        }
        return out;
    }

    private static final okhttp3.OkHttpClient HTTP = new okhttp3.OkHttpClient.Builder()
            .connectTimeout(20, TimeUnit.SECONDS).readTimeout(60, TimeUnit.SECONDS).writeTimeout(60, TimeUnit.SECONDS).build();

    private static String hex(byte[] bytes) {
        StringBuilder out = new StringBuilder();
        for (byte b : bytes) out.append(String.format("%02x", b));
        return out.toString();
    }

    @Override
    public CloudListing cloudList(int appId) throws IOException {
        try {
            in.dragonbra.javasteam.steam.handlers.steamcloud.AppFileChangeList list = cloud.getAppFileListChange(appId, 0L).get(QUERY_SECONDS, TimeUnit.SECONDS);
            java.util.List<CloudFile> files = new java.util.ArrayList<>();
            for (in.dragonbra.javasteam.steam.handlers.steamcloud.AppFileInfo f : list.getFiles()) {
                if (f.getPersistState() != in.dragonbra.javasteam.protobufs.steamclient.Enums.ECloudStoragePersistState.k_ECloudStoragePersistStatePersisted) continue;
                files.add(new CloudFile(f.getFilename(), hex(f.getShaFile()), f.getRawFileSize(), f.getTimestamp().getTime(), f.getHasPathPrefixIndex()));
            }
            return new CloudListing(list.getCurrentChangeNumber(), files);
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
            throw new IOException("Steam Cloud did not answer: " + e);
        }
    }

    @Override
    public byte[] cloudDownload(int appId, CloudFile file) throws IOException {
        try {
            in.dragonbra.javasteam.steam.handlers.steamcloud.FileDownloadInfo info = cloud.clientFileDownload(appId, file.getName()).get(QUERY_SECONDS, TimeUnit.SECONDS);
            if (info.getEncrypted()) throw new IOException("The cloud file " + file.getName() + " is encrypted.");
            okhttp3.Request.Builder request = new okhttp3.Request.Builder().url((info.getUseHttps() ? "https://" : "http://") + info.getUrlHost() + info.getUrlPath());
            for (in.dragonbra.javasteam.steam.handlers.steamcloud.HttpHeaders h : info.getRequestHeaders()) request.header(h.getName(), h.getValue());
            byte[] body;
            try (okhttp3.Response response = HTTP.newCall(request.build()).execute()) {
                if (!response.isSuccessful() || response.body() == null) throw new IOException("Steam's cloud server answered " + response.code());
                body = response.body().bytes();
            }
            byte[] data = unpack(body, info.getRawFileSize());
            java.security.MessageDigest digest;
            try { digest = java.security.MessageDigest.getInstance("SHA-1"); } catch (java.security.NoSuchAlgorithmException e) { throw new IOException(e); }
            if (!hex(digest.digest(data)).equals(file.getSha1())) throw new IOException("The cloud file " + file.getName() + " did not arrive intact.");
            return data;
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
            throw new IOException("Steam Cloud did not answer: " + e);
        }
    }

    /** The cloud sends a file as it is, or compressed (a zip with one entry, or zlib): the one that gives its real size. */
    private static byte[] unpack(byte[] body, int rawSize) throws IOException {
        if (body.length == rawSize) return body;
        if (body.length > 4 && body[0] == 'P' && body[1] == 'K') {
            try (java.util.zip.ZipInputStream zip = new java.util.zip.ZipInputStream(new java.io.ByteArrayInputStream(body))) {
                if (zip.getNextEntry() != null) return readAll(zip);
            }
        }
        try (java.util.zip.InflaterInputStream in = new java.util.zip.InflaterInputStream(new java.io.ByteArrayInputStream(body))) {
            return readAll(in);
        } catch (IOException e) {
            try (java.util.zip.InflaterInputStream in = new java.util.zip.InflaterInputStream(new java.io.ByteArrayInputStream(body), new java.util.zip.Inflater(true))) {
                return readAll(in);
            }
        }
    }

    private static byte[] readAll(java.io.InputStream in) throws IOException {
        java.io.ByteArrayOutputStream out = new java.io.ByteArrayOutputStream();
        byte[] buffer = new byte[8192];
        for (int n; (n = in.read(buffer)) > 0; ) out.write(buffer, 0, n);
        return out.toByteArray();
    }

    /** Removes a file from an app's cloud (for tests with a throwaway file only: the sync itself never deletes). */
    public boolean cloudDelete(int appId, String name) throws IOException {
        try {
            return Boolean.TRUE.equals(cloud.deleteFile(appId, name).get(QUERY_SECONDS, TimeUnit.SECONDS));
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
            throw new IOException("Steam Cloud did not answer: " + e);
        }
    }

    @Override
    public void cloudUpload(int appId, java.util.List<CloudUpload> files) throws IOException {
        try {
            java.util.List<String> names = new java.util.ArrayList<>();
            for (CloudUpload f : files) names.add(f.getName());
            in.dragonbra.javasteam.steam.handlers.steamcloud.AppUploadBatchResponse batch =
                    cloud.beginAppUploadBatch(appId, "SkyNetEmu", names, new java.util.ArrayList<String>(), 0L, 0L).get(QUERY_SECONDS, TimeUnit.SECONDS);
            for (CloudUpload f : files) {
                byte[] sha = new byte[f.getSha1().length() / 2];
                for (int i = 0; i < sha.length; i++) sha[i] = (byte) Integer.parseInt(f.getSha1().substring(2 * i, 2 * i + 2), 16);
                in.dragonbra.javasteam.steam.handlers.steamcloud.FileUploadInfo begin = cloud.beginFileUpload(appId, f.getBytes().length, f.getBytes().length, sha,
                        new java.util.Date(f.getTimeMillis()), f.getName(), -1, 0, false, false, null, batch.getBatchID(), kotlinx.coroutines.GlobalScope.INSTANCE).get(QUERY_SECONDS, TimeUnit.SECONDS);
                boolean ok = true;
                for (in.dragonbra.javasteam.steam.handlers.steamcloud.FileUploadBlockDetails block : begin.getBlockRequests()) {
                    byte[] part = java.util.Arrays.copyOfRange(f.getBytes(), (int) block.getBlockOffset(), (int) block.getBlockOffset() + block.getBlockLength());
                    okhttp3.Request.Builder request = new okhttp3.Request.Builder().url((block.getUseHttps() ? "https://" : "http://") + block.getUrlHost() + block.getUrlPath())
                            .put(okhttp3.RequestBody.create(part, null));
                    for (in.dragonbra.javasteam.steam.handlers.steamcloud.HttpHeaders h : block.getRequestHeaders()) request.header(h.getName(), h.getValue());
                    try (okhttp3.Response response = HTTP.newCall(request.build()).execute()) {
                        if (!response.isSuccessful()) ok = false;
                    }
                }
                Boolean committed = cloud.commitFileUpload(ok, appId, sha, f.getName()).get(QUERY_SECONDS, TimeUnit.SECONDS);
                if (!ok || !Boolean.TRUE.equals(committed)) throw new IOException("Steam Cloud did not take " + f.getName());
            }
            cloud.completeAppUploadBatch(appId, batch.getBatchID(), EResult.OK).get(QUERY_SECONDS, TimeUnit.SECONDS);
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
            throw new IOException("Steam Cloud did not answer: " + e);
        }
    }

    /** What the account has in Steam Cloud for an app: one line per file (name, size, time, platforms, which root), for diagnostics. */
    public java.util.List<String> cloudFiles(int appId) throws IOException {
        try {
            in.dragonbra.javasteam.steam.handlers.steamcloud.AppFileChangeList list = cloud.getAppFileListChange(appId, 0L).get(QUERY_SECONDS, TimeUnit.SECONDS);
            java.util.List<String> lines = new java.util.ArrayList<>();
            lines.add("change=" + list.getCurrentChangeNumber() + " files=" + list.getFiles().size() + " prefixes=" + list.getPathPrefixes() + " machines=" + list.getMachineNames());
            for (in.dragonbra.javasteam.steam.handlers.steamcloud.AppFileInfo f : list.getFiles()) {
                lines.add(f.getFilename() + " size=" + f.getRawFileSize() + " time=" + f.getTimestamp() + " platforms=" + f.getPlatformsToSync()
                        + " prefix=" + (f.getHasPathPrefixIndex() ? list.getPathPrefixes().get(f.getPathPrefixIndex()) : "-") + " persist=" + f.getPersistState());
            }
            return lines;
        } catch (InterruptedException | ExecutionException | TimeoutException e) {
            throw new IOException("Steam Cloud did not answer: " + e);
        }
    }

    public SteamAppInfo appInfo(long appId) throws IOException {
        return appInfos(Collections.singletonList(appId)).get(appId);
    }

    private static Map<String, Object> tree(KeyValue node) {
        Map<String, Object> map = new LinkedHashMap<>();
        for (KeyValue child : node.getChildren()) {
            if (child.getChildren().isEmpty()) map.put(child.getName(), child.getValue() == null ? "" : child.getValue());
            else map.put(child.getName(), tree(child));
        }
        return map;
    }

    @Override
    public Handle download(DepotRequest request, DepotProgress progress) {
        return new Download(request, progress);
    }

    @Override
    public void fetchLists(DepotRequest request) throws IOException {
        fileList(request);
    }

    /**
     * The names and the size of a build's files, without its files: only Steam's file lists are fetched (a few megabytes for a big game), into {@code request.directory}. Blocks.
     */
    public SteamFileList fileList(DepotRequest request) throws IOException {
        List<License> list = await(licenses, LICENSE_SECONDS);
        File lists = new File(request.directory, ".DepotDownloader");
        String[] failure = {null};
        DepotDownloader dd = new DepotDownloader(client, list, false, false, 2, 2, false, null, true);
        try {
            dd.addListener(new IDownloadListener() {
                @Override public void onDownloadFailed(DownloadItem item, Throwable error) { failure[0] = String.valueOf(error.getMessage() != null ? error.getMessage() : error); }
            });
            dd.add(new AppItem(request.appId, false, request.directory.getAbsolutePath(), request.branch, null, false, request.os, false, "64",
                    false, request.language, false, request.depots, request.manifests, false, true));
            dd.finishAdding();
            await(dd.getCompletion(), QUERY_SECONDS);
        } finally {
            dd.close();
        }
        List<String> names = new ArrayList<>();
        long bytes = 0;
        for (int i = 0; i < request.depots.size(); i++) {
            // The id is unsigned in the file's name.
            SteamFileList of = SteamPlatforms.INSTANCE.readFileList(new File(lists, request.depots.get(i) + "_" + Long.toUnsignedString(request.manifests.get(i)) + ".manifest"));
            if (of == null) throw new IOException(failure[0] != null ? failure[0] : "Steam did not send the list of the game's files.");
            names.addAll(of.getNames());
            bytes += of.getBytes();
        }
        return new SteamFileList(names, bytes);
    }

    private final class Download implements Handle {
        private final DepotRequest request;
        private final DepotProgress progress;
        private volatile DepotDownloader downloader;
        private volatile boolean cancelled;
        /** The parent of all the downloader's work: it ends when nothing writes to the game's folder any more. */
        private final CompletableJob work = JobKt.Job(null);
        private final CompletableFuture<Object> workEnded = new CompletableFuture<>();

        Download(DepotRequest request, DepotProgress progress) {
            this.request = request;
            this.progress = progress;
            work.invokeOnCompletion(cause -> {
                workEnded.complete(this);
                return kotlin.Unit.INSTANCE;
            });
            Thread thread = new Thread(this::run, "steam-depot-download");
            thread.setDaemon(true);
            thread.start();
        }

        private void run() {
            Map<Integer, long[]> byDepot = new java.util.concurrent.ConcurrentHashMap<>();
            String[] failure = {null};
            try {
                List<License> list = await(licenses, LICENSE_SECONDS);
                // More than 16 at once was hardly faster, and came close to the limit of the app's memory.
                DepotDownloader dd = new DepotDownloader(client, list, false, false, 16, 8, false, work, true, false,
                        new SteamPartFiles(Runtime.getRuntime().maxMemory() / 8));
                downloader = dd;
                dd.addListener(new IDownloadListener() {
                    @Override public void onStatusUpdate(String message) { progress.onMessage(message); }
                    @Override public void onChunkCompleted(int depotId, float percent, long done, long total) {
                        byDepot.put(depotId, new long[]{done, total});
                        long d = 0, t = 0;
                        for (long[] v : byDepot.values()) { d += v[0]; t += v[1]; }
                        progress.onBytes(d, Math.max(t, request.totalBytes));
                    }
                    @Override public void onDownloadFailed(DownloadItem item, Throwable error) {
                        failure[0] = String.valueOf(error.getMessage() != null ? error.getMessage() : error);
                        // A downloader that failed never completes its future either.
                        stop(dd);
                    }
                });
                AppItem item = new AppItem(request.appId, false, request.directory.getAbsolutePath(), request.branch, null, false, request.os, false, "64",
                        false, request.language, false, request.depots, request.manifests, false, false);
                dd.add(item);
                dd.finishAdding();
                // It came before there was a downloader to stop.
                if (cancelled) stop(dd);
                // A stopped downloader never completes its own future.
                CompletableFuture.anyOf(dd.getCompletion(), workEnded).get();
                stop(dd);
                try {
                    workEnded.get(STOP_SECONDS, TimeUnit.SECONDS);
                } catch (TimeoutException e) {
                    // A write that hangs must not keep the queue waiting for ever.
                }
                if (cancelled) progress.onFinished(false, "Cancelled.");
                else if (failure[0] != null) progress.onFinished(false, failure[0]);
                else if (!listsThere()) progress.onFinished(false, "Steam did not send all of the game's files. Try again later.");
                else progress.onFinished(true, null);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
                progress.onFinished(false, "Cancelled.");
            } catch (ExecutionException | IOException | RuntimeException e) {
                progress.onFinished(false, cancelled ? "Cancelled." : (failure[0] != null ? failure[0] : (e.getMessage() != null ? e.getMessage() : e.toString())));
            }
        }

        @Override
        public void cancel() {
            cancelled = true;
            DepotDownloader dd = downloader;
            if (dd != null) stop(dd);
        }

        /** The downloader leaves out a depot whose file list Steam refuses, and ends as if everything was there. */
        private boolean listsThere() {
            File lists = new File(request.directory, ".DepotDownloader");
            for (int i = 0; i < request.depots.size(); i++)
                if (!new File(lists, request.depots.get(i) + "_" + Long.toUnsignedString(request.manifests.get(i)) + ".manifest").isFile()) return false;
            return true;
        }

        private void stop(DepotDownloader dd) {
            try { dd.close(); } catch (RuntimeException e) { /* already closing */ }
            work.complete();
        }
    }

    @Override
    public void close() {
        closing = true;
        stopped = true;
        try {
            client.disconnect();
        } catch (RuntimeException e) {
            // Already closed.
        }
    }
}
