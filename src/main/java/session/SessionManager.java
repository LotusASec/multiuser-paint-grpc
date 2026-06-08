package session;

import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Manages session lifecycle: creation, validation, and destruction.
 * Thread-safe via ConcurrentHashMap.
 */
public class SessionManager {

    private final ConcurrentHashMap<String, Session> sessions = new ConcurrentHashMap<>();

    // Also track sessions by username to prevent duplicate logins
    private final ConcurrentHashMap<String, Session> sessionsByUser = new ConcurrentHashMap<>();

    /**
     * Creates a new session for the given username.
     * If the user already has an active session, the old one is invalidated.
     *
     * @param username the authenticated username
     * @return the new Session
     */
    public Session createSession(String username) {
        // Invalidate any existing session for this user
        Session existing = sessionsByUser.get(username);
        if (existing != null) {
            destroySession(existing.getSessionId());
        }

        // Generate unique UUID v4 session ID
        String sessionId;
        do {
            sessionId = UUID.randomUUID().toString();
        } while (sessions.containsKey(sessionId));

        Session session = new Session(sessionId, username);
        sessions.put(sessionId, session);
        sessionsByUser.put(username, session);

        System.out.println("[SessionManager] Created session " + sessionId + " for user " + username);
        return session;
    }

    /**
     * Validates a session ID and returns the Session, or null if invalid.
     */
    public Session getSession(String sessionId) {
        if (sessionId == null) return null;
        return sessions.get(sessionId);
    }

    /**
     * Destroys a session by ID.
     * @return the destroyed Session, or null if not found
     */
    public Session destroySession(String sessionId) {
        Session session = sessions.remove(sessionId);
        if (session != null) {
            sessionsByUser.remove(session.getUsername(), session);
            System.out.println("[SessionManager] Destroyed session " + sessionId + " for user " + session.getUsername());
        }
        return session;
    }

    /**
     * Returns all active sessions (for heartbeat checking, etc.).
     */
    public ConcurrentHashMap<String, Session> getAllSessions() {
        return sessions;
    }

    /**
     * Gets a session by username (if one exists).
     */
    public Session getSessionByUsername(String username) {
        return sessionsByUser.get(username);
    }

    /**
     * Returns the number of active sessions.
     */
    public int getActiveSessionCount() {
        return sessions.size();
    }
}
