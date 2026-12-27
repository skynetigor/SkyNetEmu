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

/**
 * One signed-in connection to Steam for the library and the downloads (JavaSteam, GameNative's fork). Like the sign-in's connection it logs on with the
 * stored token under our own login id, never sends a logoff, and is closed by a plain disconnect. Only this class (and the sign-in backend) touches JavaSteam.
 */
public final class SteamLibrarySession implements AutoCloseable, DepotEngine {
    private static final int LOGIN_ID = 0x534b4e33;
    private static final long CONNECT_SECONDS = 20, LOGON_SECONDS = 30, LICENSE_SECONDS = 60, QUERY_SECONDS = 90;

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
            throw new IOException("Cannot reach Steam. Check your connection and try again.");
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

    private final class Download implements Handle {
        private final DepotRequest request;
        private final DepotProgress progress;
        private volatile DepotDownloader downloader;
        private volatile boolean cancelled;

        Download(DepotRequest request, DepotProgress progress) {
            this.request = request;
            this.progress = progress;
            Thread thread = new Thread(this::run, "steam-depot-download");
            thread.setDaemon(true);
            thread.start();
        }

        private void run() {
            Map<Integer, long[]> byDepot = new java.util.concurrent.ConcurrentHashMap<>();
            String[] failure = {null};
            try {
                List<License> list = await(licenses, LICENSE_SECONDS);
                DepotDownloader dd = new DepotDownloader(client, list, false, false, 8, 8, false, null, true);
                downloader = dd;
                dd.addListener(new IDownloadListener() {
                    @Override public void onStatusUpdate(String message) { progress.onMessage(message); }
                    @Override public void onChunkCompleted(int depotId, float percent, long done, long total) {
                        byDepot.put(depotId, new long[]{done, total});
                        long d = 0, t = 0;
                        for (long[] v : byDepot.values()) { d += v[0]; t += v[1]; }
                        progress.onBytes(d, Math.max(t, request.totalBytes));
                    }
                    @Override public void onDownloadFailed(DownloadItem item, Throwable error) { failure[0] = String.valueOf(error.getMessage() != null ? error.getMessage() : error); }
                });
                AppItem item = new AppItem(request.appId, false, request.directory.getAbsolutePath(), request.branch, null, false, request.os, false, "64",
                        false, request.language, false, request.depots, request.manifests, false, false);
                dd.add(item);
                dd.finishAdding();
                dd.getCompletion().get();
                dd.close();
                if (cancelled) progress.onFinished(false, "Cancelled.");
                else if (failure[0] != null) progress.onFinished(false, failure[0]);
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
            if (dd != null) {
                try { dd.close(); } catch (RuntimeException e) { /* already closing */ }
            }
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
