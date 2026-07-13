package com.marketdata.service;

import com.fasterxml.jackson.databind.ObjectMapper;
import com.marketdata.websocket.OkxMessageHandler;
import com.marketdata.websocket.OkxWebSocketClient;
import jakarta.annotation.PreDestroy;
import org.java_websocket.enums.ReadyState;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.stereotype.Service;

import java.net.URI;
import java.util.Map;
import java.util.Set;
import java.util.concurrent.*;
import java.util.concurrent.atomic.AtomicBoolean;
import java.util.concurrent.atomic.AtomicInteger;

@Service
public class OkxWebSocketManager {

    private static final Logger log = LoggerFactory.getLogger(OkxWebSocketManager.class);
    private static final String OKX_WS_URL = "wss://ws.okx.com:8443/ws/v5/public";
    private static final int MAX_RECONNECT_ATTEMPTS = 10;

    private final OkxMessageHandler messageHandler;
    private final ObjectMapper objectMapper;

    private OkxWebSocketClient client;
    private final Set<String> activeSubscriptions = ConcurrentHashMap.newKeySet();
    private final AtomicBoolean connected = new AtomicBoolean(false);
    private final AtomicBoolean shuttingDown = new AtomicBoolean(false);
    private final AtomicInteger reconnectAttempts = new AtomicInteger(0);
    private final ScheduledExecutorService scheduler = Executors.newSingleThreadScheduledExecutor();

    public OkxWebSocketManager(OkxMessageHandler messageHandler, ObjectMapper objectMapper) {
        this.messageHandler = messageHandler;
        this.objectMapper = objectMapper;
    }

    public synchronized void subscribe(String instId) {
        activeSubscriptions.add(instId);
        if (!connected.get()) {
            connect();
        } else {
            sendSubscribeFrame(instId, true);
        }
    }

    public synchronized void unsubscribe(String instId) {
        activeSubscriptions.remove(instId);
        if (connected.get() && client != null) {
            sendSubscribeFrame(instId, false);
        }
        if (activeSubscriptions.isEmpty()) {
            disconnect();
        }
    }

    private void connect() {
        try {
            URI uri = new URI(OKX_WS_URL);
            client = new OkxWebSocketClient(uri, messageHandler, this::onDisconnected);
            boolean opened = client.connectBlocking(5, TimeUnit.SECONDS);
            if (opened) {
                connected.set(true);
                reconnectAttempts.set(0);
                log.info("Connected to OKX WebSocket");
                // Subscribe to all tracked instIds
                for (String instId : activeSubscriptions) {
                    sendSubscribeFrame(instId, true);
                }
            } else {
                log.error("Failed to connect to OKX WebSocket within timeout");
                scheduleReconnect();
            }
        } catch (Exception e) {
            log.error("Error connecting to OKX WebSocket: {}", e.getMessage());
            scheduleReconnect();
        }
    }

    private void onDisconnected() {
        connected.set(false);
        if (!shuttingDown.get() && !activeSubscriptions.isEmpty()) {
            scheduleReconnect();
        }
    }

    private void scheduleReconnect() {
        int attempt = reconnectAttempts.incrementAndGet();
        if (attempt > MAX_RECONNECT_ATTEMPTS) {
            log.error("Max reconnect attempts ({}) reached. Giving up.", MAX_RECONNECT_ATTEMPTS);
            return;
        }
        long delaySeconds = Math.min(30, (long) Math.pow(2, attempt - 1)); // exponential back-off
        log.info("Scheduling OKX WebSocket reconnect attempt {} in {}s", attempt, delaySeconds);
        scheduler.schedule(() -> {
            synchronized (this) {
                if (!connected.get() && !activeSubscriptions.isEmpty() && !shuttingDown.get()) {
                    connect();
                }
            }
        }, delaySeconds, TimeUnit.SECONDS);
    }

    private void sendSubscribeFrame(String instId, boolean subscribe) {
        try {
            Map<String, Object> frame = Map.of(
                "op", subscribe ? "subscribe" : "unsubscribe",
                "args", new Object[]{Map.of("channel", "books", "instId", instId)}
            );
            String json = objectMapper.writeValueAsString(frame);
            client.send(json);
            log.info("{} order book for {}", subscribe ? "Subscribed to" : "Unsubscribed from", instId);
        } catch (Exception e) {
            log.error("Failed to send {} frame for {}: {}", subscribe ? "subscribe" : "unsubscribe", instId, e.getMessage());
        }
    }

    public synchronized void disconnect() {
        if (client != null && (client.isOpen() || client.getReadyState() == ReadyState.NOT_YET_CONNECTED)) {
            try {
                client.closeBlocking();
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
        }
        connected.set(false);
        log.info("Disconnected from OKX WebSocket");
    }

    public boolean isConnected() {
        return connected.get();
    }

    @PreDestroy
    public void shutdown() {
        shuttingDown.set(true);
        scheduler.shutdown();
        disconnect();
    }
}
