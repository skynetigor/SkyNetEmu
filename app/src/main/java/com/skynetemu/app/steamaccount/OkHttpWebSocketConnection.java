package com.skynetemu.app.steamaccount;

import in.dragonbra.javasteam.networking.steam3.Connection;
import in.dragonbra.javasteam.networking.steam3.DisconnectedEventArgs;
import in.dragonbra.javasteam.networking.steam3.NetMsgEventArgs;
import in.dragonbra.javasteam.networking.steam3.ProtocolTypes;
import in.dragonbra.javasteam.util.event.EventArgs;

import java.net.InetAddress;
import java.net.InetSocketAddress;
import java.util.concurrent.TimeUnit;
import java.util.concurrent.atomic.AtomicBoolean;

import okhttp3.OkHttpClient;
import okhttp3.Request;
import okhttp3.Response;
import okhttp3.WebSocket;
import okhttp3.WebSocketListener;
import okio.ByteString;

/**
 * JavaSteam's connection to a Steam server (a web socket carrying Steam's messages), made with OkHttp instead of the library's own ktor client.
 * Why: JavaSteam's client validates the server certificate by calling the platform trust manager without a host name, and Android refuses that
 * as soon as the app has any per-domain network security rule ("Domain specific configurations require that hostname aware
 * checkServerTrusted ... is used"). This app has one (cleartext to loopback), so the library's own connection always fails here. OkHttp checks the
 * certificate with the host name, as Android wants.
 *
 * The protocol is the library's: one binary frame is one Steam message, at {@code wss://host:port/cmsocket/}.
 */
public final class OkHttpWebSocketConnection extends Connection {
    private static final OkHttpClient CLIENT = new OkHttpClient.Builder()
            .readTimeout(0, TimeUnit.MILLISECONDS)         // a Steam connection is quiet between heartbeats
            .pingInterval(30, TimeUnit.SECONDS)
            .build();

    private volatile WebSocket socket;
    private volatile InetSocketAddress endpoint;
    private final AtomicBoolean ended = new AtomicBoolean(true);

    @Override
    public void connect(InetSocketAddress target, int timeoutMillis) {
        endpoint = target;
        ended.set(false);
        String host = target.getHostString();
        Request request = new Request.Builder().url("wss://" + host + ":" + target.getPort() + "/cmsocket/").build();
        OkHttpClient client = CLIENT.newBuilder().connectTimeout(Math.max(timeoutMillis, 1000), TimeUnit.MILLISECONDS).build();
        socket = client.newWebSocket(request, new WebSocketListener() {
            @Override
            public void onOpen(WebSocket webSocket, Response response) {
                getConnected().handleEvent(OkHttpWebSocketConnection.this, EventArgs.EMPTY);
            }

            @Override
            public void onMessage(WebSocket webSocket, ByteString bytes) {
                getNetMsgReceived().handleEvent(OkHttpWebSocketConnection.this, new NetMsgEventArgs(bytes.toByteArray(), endpoint));
            }

            @Override
            public void onClosing(WebSocket webSocket, int code, String reason) {
                webSocket.close(1000, null);
            }

            @Override
            public void onClosed(WebSocket webSocket, int code, String reason) {
                raiseDisconnected(false);
            }

            @Override
            public void onFailure(WebSocket webSocket, Throwable t, Response response) {
                raiseDisconnected(false);
            }
        });
    }

    private void raiseDisconnected(boolean userInitiated) {
        if (ended.compareAndSet(false, true)) {
            getDisconnected().handleEvent(this, new DisconnectedEventArgs(userInitiated));
        }
    }

    @Override
    public void disconnect(boolean userInitiated) {
        WebSocket s = socket;
        socket = null;
        if (s != null) s.cancel();
        raiseDisconnected(userInitiated);
    }

    @Override
    public void send(byte[] data) {
        WebSocket s = socket;
        if (s != null) s.send(ByteString.of(data));
    }

    @Override
    public InetAddress getLocalIP() {
        // The library only sends this (obfuscated) in the log-on message; Steam's own web socket client reports the loopback address too.
        return InetAddress.getLoopbackAddress();
    }

    @Override
    public InetSocketAddress getCurrentEndPoint() {
        return endpoint;
    }

    @Override
    public ProtocolTypes getProtocolTypes() {
        return ProtocolTypes.WEB_SOCKET;
    }
}
