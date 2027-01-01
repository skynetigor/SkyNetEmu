package com.skynetemu.app.steamaccount;

import in.dragonbra.javasteam.enums.EResult;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthSessionGuardType;
import in.dragonbra.javasteam.protobufs.steamclient.SteammessagesAuthSteamclient.EAuthTokenPlatformType;
import in.dragonbra.javasteam.steam.authentication.AuthPollResult;
import in.dragonbra.javasteam.steam.authentication.AuthSessionDetails;
import in.dragonbra.javasteam.steam.authentication.AuthenticationException;
import in.dragonbra.javasteam.steam.authentication.CredentialsAuthSession;
import in.dragonbra.javasteam.steam.authentication.IAuthenticator;
import in.dragonbra.javasteam.steam.authentication.QrAuthSession;
import in.dragonbra.javasteam.steam.authentication.SteamAuthentication;
import in.dragonbra.javasteam.steam.handlers.steamuser.LogOnDetails;
import in.dragonbra.javasteam.steam.handlers.steamuser.SteamUser;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOffCallback;
import in.dragonbra.javasteam.steam.handlers.steamuser.callback.LoggedOnCallback;
import in.dragonbra.javasteam.networking.steam3.ProtocolTypes;
import in.dragonbra.javasteam.steam.steamclient.SteamClient;
import in.dragonbra.javasteam.steam.steamclient.configuration.SteamConfiguration;
import in.dragonbra.javasteam.steam.steamclient.callbackmgr.CallbackManager;
import in.dragonbra.javasteam.steam.steamclient.callbacks.ConnectedCallback;
import in.dragonbra.javasteam.steam.steamclient.callbacks.DisconnectedCallback;

import android.util.Log;

import java.nio.charset.StandardCharsets;
import java.util.Base64;
import java.util.EnumSet;
import java.util.concurrent.CancellationException;
import java.util.concurrent.CompletableFuture;
import java.util.concurrent.ExecutionException;
import java.util.concurrent.ExecutorService;
import java.util.concurrent.Executors;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.TimeoutException;
import java.util.regex.Matcher;
import java.util.regex.Pattern;

/**
 * The Steam side of the sign-in, on JavaSteam (GameNative's fork, MIT). This is the only class that touches JavaSteam. Written in Java because
 * that library is built with a newer Kotlin than this app; everything above it sees only {@link SteamAuthBackend}.
 *
 * Every operation opens its own connection to a Steam server and closes it again. A sign-in asks Steam for a token of the Steam
 * <em>client</em> kind (the kind a genuine Steam client accepts later) and marks it persistent. A plain disconnect never sends a logoff; the logoff is
 * sent only by {@link #signOut}, because Steam treats it as "sign out" and ends the session.
 */
public final class JavaSteamBackend implements SteamAuthBackend {
    /** Our own login id, so that our sessions never displace the session another Steam client of the same account has. */
    private static final int LOGIN_ID = 0x534b4e32;
    private static final long CONNECT_SECONDS = 20;
    private static final long LOGON_SECONDS = 30;
    /** How long a person has to type a code or approve in the app before the attempt is given up. */
    private static final long PROMPT_MINUTES = 6;
    private static final Pattern SUB = Pattern.compile("\"sub\"\\s*:\\s*\"(\\d+)\"");

    static {
        // JavaSteam's own warnings and errors go to the device log (kinds of exception and the library's wording only, nothing typed by the person).
        in.dragonbra.javasteam.util.log.LogManager.addListener(new in.dragonbra.javasteam.util.log.LogListener() {
            @Override
            public void onLog(Class<?> clazz, String message, Throwable throwable) {
                // Informational lines are not forwarded.
            }

            @Override
            public void onError(Class<?> clazz, String message, Throwable throwable) {
                String detail = "";
                for (Throwable c = throwable; c != null; c = c.getCause() == c ? null : c.getCause()) {
                    detail += (detail.isEmpty() ? "" : " <- ") + c.getClass().getName();
                    // A certificate problem's message names a host and a reason, nothing typed by the person.
                    if (c instanceof java.security.cert.CertificateException && c.getMessage() != null) detail += "(" + c.getMessage() + ")";
                }
                Log.w("SteamSignIn", "library " + clazz.getSimpleName() + ": " + (message == null ? "" : message.replaceAll("\\s+", " ")) + " " + detail);
            }
        });
    }

    private final ExecutorService executor = Executors.newCachedThreadPool(runnable -> {
        Thread t = new Thread(runnable, "steam-signin");
        t.setDaemon(true);
        return t;
    });

    @Override
    public Attempt signIn(String account, char[] password, Listener listener) {
        AttemptImpl attempt = new AttemptImpl(listener, account, new String(password), false);
        executor.execute(attempt::run);
        return attempt;
    }

    @Override
    public Attempt signInWithQr(Listener listener) {
        AttemptImpl attempt = new AttemptImpl(listener, null, null, true);
        executor.execute(attempt::run);
        return attempt;
    }

    @Override
    public SessionCheck check(SteamAccount account) {
        try (Connection c = Connection.open()) {
            LoggedOnCallback result = c.logOn(account, LOGON_SECONDS);
            EResult r = result.getResult();
            if (r == EResult.OK) return new SessionCheck(SessionState.VALID, 0);
            if (isRejection(r)) return new SessionCheck(SessionState.REJECTED, r.code());
            return new SessionCheck(SessionState.ERROR, r.code());
        } catch (TimeoutException | ConnectionException e) {
            return new SessionCheck(SessionState.OFFLINE, 0);
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return new SessionCheck(SessionState.ERROR, 0);
        } catch (RuntimeException e) {
            return new SessionCheck(SessionState.ERROR, 0);
        }
    }

    @Override
    public boolean signOut(SteamAccount account) {
        try (Connection c = Connection.open()) {
            LoggedOnCallback result = c.logOn(account, LOGON_SECONDS);
            EResult r = result.getResult();
            if (r == EResult.OK) {
                c.logOffAndWait(10);
                return true;
            }
            // A sign-in Steam already refuses has nothing left to end.
            return isRejection(r);
        } catch (TimeoutException | ConnectionException | RuntimeException e) {
            return false;
        } catch (InterruptedException e) {
            Thread.currentThread().interrupt();
            return false;
        }
    }

    /** Why an operation ended badly: the kind of exception and where, never a message (it could repeat what was typed). */
    private static void why(String where, Throwable t) {
        StringBuilder chain = new StringBuilder();
        for (Throwable c = t; c != null && chain.length() < 300; c = c.getCause() == c ? null : c.getCause()) {
            if (chain.length() > 0) chain.append(" <- ");
            chain.append(c.getClass().getName());
            if (c instanceof ConnectionException) chain.append('(').append(c.getMessage()).append(')');
        }
        Log.w("SteamSignIn", where + ": " + chain);
        com.skynetemu.app.steam.SteamErrors.report(com.skynetemu.app.steam.SteamErrors.SIGN_IN, where, chain.toString());
    }

    private static boolean isRejection(EResult r) {
        return r == EResult.AccessDenied || r == EResult.InvalidPassword || r == EResult.Expired || r == EResult.NotLoggedOn
                || r == EResult.AccountDisabled || r == EResult.AccountLoginDeniedNeedTwoFactor;
    }

    /** The SteamID64 inside a Steam token (its subject), 0 when it cannot be read. */
    static long steamIdOf(String token) {
        String[] parts = token.split("\\.");
        if (parts.length != 3) return 0;
        try {
            Matcher m = SUB.matcher(new String(Base64.getUrlDecoder().decode(parts[1]), StandardCharsets.UTF_8));
            return m.find() ? Long.parseLong(m.group(1)) : 0;
        } catch (IllegalArgumentException e) {
            return 0;
        }
    }

    // ---------------------------------------------------------------------------------------------------------------------------------

    private static final class ConnectionException extends Exception {
        ConnectionException(String message) {
            super(message);
        }
    }

    /** One connection to a Steam server, with the thread that delivers its callbacks. Closing it disconnects without any logoff. */
    private static final class Connection implements AutoCloseable {
        // Our own web socket connection (OkHttp): see OkHttpWebSocketConnection for why the library's is not used.
        final SteamClient client = new SteamClient(SteamConfiguration.create(builder -> builder
                .withProtocolTypes(EnumSet.of(ProtocolTypes.WEB_SOCKET))
                .withConnectionFactory((configuration, types) -> new OkHttpWebSocketConnection())));
        final CallbackManager manager = new CallbackManager(client);
        final SteamUser user = client.getHandler(SteamUser.class);
        private final CompletableFuture<Void> connected = new CompletableFuture<>();
        private final CompletableFuture<LoggedOnCallback> loggedOn = new CompletableFuture<>();
        private final CompletableFuture<LoggedOffCallback> loggedOff = new CompletableFuture<>();
        private volatile boolean stopped;
        private volatile boolean closing;
        /** Called when the connection drops by itself (not because we closed it). */
        volatile Runnable onDropped;

        static Connection open() throws ConnectionException, InterruptedException, TimeoutException {
            Connection c = new Connection();
            try {
                c.connect();
                return c;
            } catch (ConnectionException | InterruptedException | TimeoutException | RuntimeException e) {
                c.close();
                throw e;
            }
        }

        private Connection() {
            manager.subscribe(ConnectedCallback.class, cb -> connected.complete(null));
            manager.subscribe(DisconnectedCallback.class, cb -> {
                if (!closing) {
                    connected.completeExceptionally(new ConnectionException("disconnected"));
                    loggedOn.completeExceptionally(new ConnectionException("disconnected"));
                    Runnable dropped = onDropped;
                    if (dropped != null) dropped.run();
                }
            });
            manager.subscribe(LoggedOnCallback.class, loggedOn::complete);
            manager.subscribe(LoggedOffCallback.class, loggedOff::complete);
            Thread pump = new Thread(() -> {
                while (!stopped) {
                    try {
                        manager.runWaitCallbacks(300);
                    } catch (RuntimeException e) {
                        // A broken callback must not stop the pump.
                    }
                }
            }, "steam-callbacks");
            pump.setDaemon(true);
            pump.start();
        }

        private void connect() throws ConnectionException, InterruptedException, TimeoutException {
            client.connect();
            try {
                connected.get(CONNECT_SECONDS, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                throw new ConnectionException("cannot connect");
            }
        }

        /** Logs on with the stored sign-in (a persistent one, under our own login id). */
        LoggedOnCallback logOn(SteamAccount account, long seconds) throws ConnectionException, InterruptedException, TimeoutException {
            LogOnDetails details = new LogOnDetails();
            details.setUsername(account.getAccountName());
            details.setAccessToken(account.getRefreshToken());
            details.setShouldRememberPassword(true);
            details.setLoginID(LOGIN_ID);
            user.logOn(details);
            try {
                return loggedOn.get(seconds, TimeUnit.SECONDS);
            } catch (ExecutionException e) {
                throw new ConnectionException("dropped while signing in");
            }
        }

        void logOffAndWait(long seconds) throws InterruptedException {
            user.logOff();
            try {
                loggedOff.get(seconds, TimeUnit.SECONDS);
            } catch (ExecutionException | TimeoutException e) {
                // Steam closes the connection on a logoff; not hearing back is not a failure.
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

    /** One sign-in in progress: the thread that talks to Steam, and the answers the person gives it. */
    private final class AttemptImpl implements Attempt {
        private final Listener listener;
        private final String account;
        private final String password;
        private final boolean qr;
        private volatile boolean cancelled;
        private volatile Connection connection;
        private volatile CompletableFuture<String> pendingCode;
        private volatile CredentialsAuthSession session;
        private volatile boolean sessionAllowsDeviceCode;
        private volatile Thread thread;

        AttemptImpl(Listener listener, String account, String password, boolean qr) {
            this.listener = listener;
            this.account = account;
            this.password = password;
            this.qr = qr;
        }

        void run() {
            thread = Thread.currentThread();
            try {
                if (cancelled) return;
                Connection c = Connection.open();
                connection = c;
                c.onDropped = () -> {
                    if (!cancelled) {
                        cancelled = true;
                        listener.onFailure(new AuthFailure(0, true, false));
                    }
                };
                AuthSessionDetails details = new AuthSessionDetails();
                details.deviceFriendlyName = "SkyNetEmu";
                details.platformType = EAuthTokenPlatformType.k_EAuthTokenPlatformType_SteamClient;
                details.persistentSession = true;
                SteamAuthentication auth = c.client.getAuthentication();
                AuthPollResult result;
                if (qr) {
                    QrAuthSession qrSession = auth.beginAuthSessionViaQR(details).get(CONNECT_SECONDS, TimeUnit.SECONDS);
                    listener.onQr(qrSession.getChallengeUrl());
                    qrSession.setChallengeUrlChanged(changed -> {
                        if (!cancelled) listener.onQr(changed.getChallengeUrl());
                    });
                    result = qrSession.pollingWaitForResult().get(PROMPT_MINUTES, TimeUnit.MINUTES);
                } else {
                    details.username = account;
                    details.password = password;
                    details.authenticator = new Authenticator();
                    CredentialsAuthSession s = auth.beginAuthSessionViaCredentials(details).get(CONNECT_SECONDS, TimeUnit.SECONDS);
                    session = s;
                    sessionAllowsDeviceCode = allowsDeviceCode(s);
                    result = s.pollingWaitForResult().get(PROMPT_MINUTES, TimeUnit.MINUTES);
                }
                if (cancelled) return;
                String token = result.getRefreshToken();
                long steamId = steamIdOf(token);
                if (token == null || token.isEmpty() || steamId == 0) {
                    fail(new AuthFailure(0, false, false));
                    return;
                }
                cancelled = true;
                listener.onSuccess(new AuthSuccess(result.getAccountName(), steamId, token));
            } catch (InterruptedException | CancellationException e) {
                if (!cancelled) fail(new AuthFailure(0, false, true));
            } catch (TimeoutException e) {
                why("sign-in timed out", e);
                fail(new AuthFailure(EResult.Timeout.code(), false, false));
            } catch (ConnectionException e) {
                why("sign-in connection", e);
                fail(new AuthFailure(0, true, false));
            } catch (AuthenticationException e) {
                why("sign-in refused", e);
                fail(failureOf(e));
            } catch (ExecutionException e) {
                why("sign-in failed", e);
                fail(failureOf(e.getCause()));
            } catch (RuntimeException e) {
                why("sign-in error", e);
                fail(failureOf(e));
            } finally {
                Connection c = connection;
                if (c != null) c.close();
                // The password String lives only as long as this attempt; nothing keeps it after this.
            }
        }

        private boolean allowsDeviceCode(CredentialsAuthSession s) {
            for (var allowed : s.getAllowedConfirmations()) {
                if (allowed.getConfirmationType() == EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode) return true;
            }
            return false;
        }

        private void fail(AuthFailure failure) {
            if (cancelled && !failure.getCancelled()) return;
            cancelled = true;
            listener.onFailure(failure);
        }

        private AuthFailure failureOf(Throwable t) {
            if (t instanceof AuthenticationException) {
                EResult r = ((AuthenticationException) t).getResult();
                return new AuthFailure(r == null ? 0 : r.code(), false, false);
            }
            if (t instanceof CancellationException) return new AuthFailure(0, false, true);
            if (t instanceof TimeoutException) return new AuthFailure(EResult.Timeout.code(), false, false);
            if (t instanceof java.io.IOException || t instanceof ConnectionException) return new AuthFailure(0, true, false);
            Throwable cause = t == null ? null : t.getCause();
            if (cause != null && cause != t) return failureOf(cause);
            return new AuthFailure(0, false, false);
        }

        @Override
        public void submitCode(String code) {
            CompletableFuture<String> waiting = pendingCode;
            if (waiting != null && !waiting.isDone()) {
                waiting.complete(code);
                return;
            }
            // Steam is waiting for an approval in the app and the person chose a code instead: send it ourselves while the polling goes on.
            CredentialsAuthSession s = session;
            if (s != null && sessionAllowsDeviceCode) {
                executor.execute(() -> {
                    try {
                        s.sendSteamGuardCode(code, EAuthSessionGuardType.k_EAuthSessionGuardType_DeviceCode).get(CONNECT_SECONDS, TimeUnit.SECONDS);
                    } catch (AuthenticationException | ExecutionException | TimeoutException | InterruptedException | RuntimeException e) {
                        if (!cancelled) listener.onDeviceCode(true);
                    }
                });
            }
        }

        @Override
        public void useCodeInstead() {
            if (!cancelled && sessionAllowsDeviceCode) listener.onDeviceCode(false);
        }

        @Override
        public void cancel() {
            if (cancelled) return;
            cancelled = true;
            CompletableFuture<String> waiting = pendingCode;
            if (waiting != null) waiting.cancel(true);
            Connection c = connection;
            if (c != null) c.close();
            Thread t = thread;
            if (t != null) t.interrupt();
        }

        /** Steam asks; the person answers on the screen. The library waits on each future, so a screen is shown first. */
        private final class Authenticator implements IAuthenticator {
            @Override
            public CompletableFuture<String> getDeviceCode(boolean previousCodeWasIncorrect) {
                CompletableFuture<String> f = new CompletableFuture<>();
                pendingCode = f;
                listener.onDeviceCode(previousCodeWasIncorrect);
                return f;
            }

            @Override
            public CompletableFuture<String> getEmailCode(String email, boolean previousCodeWasIncorrect) {
                CompletableFuture<String> f = new CompletableFuture<>();
                pendingCode = f;
                listener.onEmailCode(email == null || email.isEmpty() ? null : email, previousCodeWasIncorrect);
                return f;
            }

            @Override
            public CompletableFuture<Boolean> acceptDeviceConfirmation() {
                listener.onApproval(sessionAllowsDeviceCode);
                // Waiting for the approval is what Steam wants: the polling that follows ends when the person approves.
                return CompletableFuture.completedFuture(Boolean.TRUE);
            }
        }
    }
}
