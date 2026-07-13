package com.marketdata.websocket;

import org.java_websocket.client.WebSocketClient;
import org.java_websocket.handshake.ServerHandshake;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;

import javax.net.ssl.SSLContext;
import java.net.URI;

public class OkxWebSocketClient extends WebSocketClient {

    private static final Logger log = LoggerFactory.getLogger(OkxWebSocketClient.class);

    private final OkxMessageHandler messageHandler;
    private final Runnable onCloseCallback;

    public OkxWebSocketClient(URI serverUri,
                               OkxMessageHandler messageHandler,
                               Runnable onCloseCallback) {
        super(serverUri);
        this.messageHandler = messageHandler;
        this.onCloseCallback = onCloseCallback;
        configureSsl();
    }

    private void configureSsl() {
        try {
            // Use SSLContext.getDefault() — this is the trust-all context installed by AppConfig
            setSocketFactory(SSLContext.getDefault().getSocketFactory());
        } catch (Exception e) {
            log.error("Failed to configure SSL for OKX WebSocket", e);
        }
    }

    @Override
    public void onOpen(ServerHandshake handshake) {
        log.info("Connected to OKX WebSocket (status={})", handshake.getHttpStatus());
    }

    @Override
    public void onMessage(String message) {
        // Respond to OKX ping frames
        if ("ping".equals(message)) {
            send("pong");
            return;
        }
        messageHandler.handle(message);
    }

    @Override
    public void onClose(int code, String reason, boolean remote) {
        log.warn("OKX WebSocket closed: code={} reason='{}' remote={}", code, reason, remote);
        if (onCloseCallback != null) {
            onCloseCallback.run();
        }
    }

    @Override
    public void onError(Exception ex) {
        log.error("OKX WebSocket error: {}", ex.getMessage());
    }
}
