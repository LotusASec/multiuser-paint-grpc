package session;

/**
 * Authenticated user session. Created on Login, destroyed on Logout or timeout.
 * gRPC versiyonunda socket/stream alanı yoktur; oturum token ile taşınır.
 */
public class Session {

    private final String sessionId;
    private final String username;
    private volatile String openFileId;
    private volatile long lastPingTime;

    public Session(String sessionId, String username) {
        this.sessionId = sessionId;
        this.username = username;
        this.openFileId = null;
        this.lastPingTime = System.currentTimeMillis();
    }

    public String getSessionId() { return sessionId; }
    public String getUsername()  { return username; }

    public String getOpenFileId()            { return openFileId; }
    public void   setOpenFileId(String fid)  { this.openFileId = fid; }
    public boolean hasOpenFile()             { return openFileId != null; }

    public long getLastPingTime()     { return lastPingTime; }
    public void updateLastPingTime()  { this.lastPingTime = System.currentTimeMillis(); }

    @Override
    public String toString() {
        return "Session{id='" + sessionId + "', user='" + username + "', file=" + openFileId + "}";
    }
}
