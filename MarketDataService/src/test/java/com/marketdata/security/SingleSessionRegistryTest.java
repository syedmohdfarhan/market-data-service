package com.marketdata.security;

import jakarta.servlet.http.HttpSession;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;

import java.util.Optional;

import static org.junit.jupiter.api.Assertions.*;
import static org.mockito.Mockito.*;

class SingleSessionRegistryTest {

    private SingleSessionRegistry registry;

    @BeforeEach
    void setUp() {
        registry = new SingleSessionRegistry();
    }

    @Test
    void registerSession_firstLogin_storesSession() {
        HttpSession session = mockSession("session-1");

        registry.registerSession("alice", session);

        Optional<HttpSession> result = registry.getActiveSession("alice");
        assertTrue(result.isPresent());
        assertEquals("session-1", result.get().getId());
    }

    @Test
    void registerSession_secondLogin_invalidatesOldSession() {
        HttpSession oldSession = mockSession("old-session");
        HttpSession newSession = mockSession("new-session");

        registry.registerSession("alice", oldSession);
        registry.registerSession("alice", newSession);

        verify(oldSession, times(1)).invalidate();
        Optional<HttpSession> active = registry.getActiveSession("alice");
        assertTrue(active.isPresent());
        assertEquals("new-session", active.get().getId());
    }

    @Test
    void registerSession_sameSession_doesNotInvalidate() {
        HttpSession session = mockSession("same-session");

        registry.registerSession("alice", session);
        registry.registerSession("alice", session); // same session again

        verify(session, never()).invalidate();
    }

    @Test
    void registerSession_differentUsers_independentSessions() {
        HttpSession sessionA = mockSession("session-a");
        HttpSession sessionB = mockSession("session-b");

        registry.registerSession("alice", sessionA);
        registry.registerSession("bob", sessionB);

        assertEquals("session-a", registry.getActiveSession("alice").get().getId());
        assertEquals("session-b", registry.getActiveSession("bob").get().getId());
        verify(sessionA, never()).invalidate();
        verify(sessionB, never()).invalidate();
    }

    @Test
    void removeSession_removesFromRegistry() {
        HttpSession session = mockSession("session-1");
        registry.registerSession("alice", session);

        registry.removeSession("alice");

        assertFalse(registry.getActiveSession("alice").isPresent());
    }

    @Test
    void isSessionActive_returnsTrueForActiveSession() {
        HttpSession session = mockSession("session-1");
        registry.registerSession("alice", session);

        assertTrue(registry.isSessionActive("session-1"));
    }

    @Test
    void isSessionActive_returnsFalseForUnknownSession() {
        assertFalse(registry.isSessionActive("unknown-session-id"));
    }

    @Test
    void getActiveSession_unknownUser_returnsEmpty() {
        assertTrue(registry.getActiveSession("nobody").isEmpty());
    }

    @Test
    void registerSession_invalidatedOldSession_handlesIllegalStateException() {
        HttpSession oldSession = mockSession("old");
        doThrow(new IllegalStateException("already invalidated"))
            .when(oldSession).invalidate();
        HttpSession newSession = mockSession("new");

        registry.registerSession("alice", oldSession);
        // Should not throw even if old session is already invalidated
        assertDoesNotThrow(() -> registry.registerSession("alice", newSession));
    }

    private HttpSession mockSession(String id) {
        HttpSession session = mock(HttpSession.class);
        when(session.getId()).thenReturn(id);
        return session;
    }
}
