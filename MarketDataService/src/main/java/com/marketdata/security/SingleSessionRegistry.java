package com.marketdata.security;

import jakarta.servlet.http.HttpSession;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.EventListener;
import org.springframework.security.web.session.HttpSessionDestroyedEvent;
import org.springframework.stereotype.Component;

import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;

@Component
public class SingleSessionRegistry {

    private static final Logger log = LoggerFactory.getLogger(SingleSessionRegistry.class);

    // username -> active HttpSession
    private final Map<String, HttpSession> activeSessions = new ConcurrentHashMap<>();
    // sessionId -> username (reverse lookup for cleanup)
    private final Map<String, String> sessionToUser = new ConcurrentHashMap<>();

    /**
     * Register a new session for the user. If an existing session is found,
     * it is invalidated — enforcing the single-session-per-user rule.
     */
    public void registerSession(String username, HttpSession newSession) {
        synchronized (username.intern()) {
            HttpSession existing = activeSessions.get(username);
            if (existing != null && !existing.getId().equals(newSession.getId())) {
                log.info("Invalidating previous session for user '{}' (session={})", username, existing.getId());
                try {
                    existing.invalidate();
                } catch (IllegalStateException e) {
                    // already invalidated
                }
            }
            activeSessions.put(username, newSession);
            sessionToUser.put(newSession.getId(), username);
            log.info("Registered session {} for user '{}'", newSession.getId(), username);
        }
    }

    public void removeSession(String username) {
        HttpSession session = activeSessions.remove(username);
        if (session != null) {
            sessionToUser.remove(session.getId());
        }
    }

    public Optional<HttpSession> getActiveSession(String username) {
        return Optional.ofNullable(activeSessions.get(username));
    }

    public boolean isSessionActive(String sessionId) {
        return sessionToUser.containsKey(sessionId);
    }

    @EventListener
    public void onSessionDestroyed(HttpSessionDestroyedEvent event) {
        String sessionId = event.getId();
        String username = sessionToUser.remove(sessionId);
        if (username != null) {
            activeSessions.remove(username);
            log.info("Cleaned up session {} for user '{}'", sessionId, username);
        }
    }
}
