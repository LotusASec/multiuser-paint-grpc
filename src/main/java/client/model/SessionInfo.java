package client.model;

/**
 * Holds the current session information after successful login.
 */
public class SessionInfo {
    private String sessionId;
    private String username;
    private String displayName;

    public SessionInfo(String sessionId, String username, String displayName) {
        this.sessionId = sessionId;
        this.username = username;
        this.displayName = displayName;
    }

    public String getSessionId() { return sessionId; }
    public String getUsername() { return username; }
    public String getDisplayName() { return displayName; }

    @Override
    public String toString() {
        return "Session[" + username + " / " + sessionId + "]";
    }
}
