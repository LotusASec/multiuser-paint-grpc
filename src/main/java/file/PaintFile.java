package file;

import delta.DeltaRecord;
import session.Session;

import java.util.LinkedList;
import java.util.Set;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.atomic.AtomicInteger;
import java.util.concurrent.locks.ReentrantReadWriteLock;

/**
 * Represents a shared paint file on the server.
 * Contains canvas data, access control, sequence numbering, and delta history.
 *
 * Thread safety:
 *   - Use the read/write lock for canvas and delta history access.
 *   - activeUsers and authorizedUsers are concurrent collections.
 */
public class PaintFile {

    private final String fileId;
    private final String filename;
    private final String owner; // Username of the file creator
    private final Set<String> authorizedUsers; // Usernames with access (includes owner)
    private final Canvas canvas;
    private final AtomicInteger currentSeq;
    private final LinkedList<DeltaRecord> deltaHistory;
    private final int maxDeltaHistory;

    // Sessions currently viewing/editing this file
    private final ConcurrentHashMap<String, Session> activeUsers = new ConcurrentHashMap<>();

    // Lock: write for delta application/canvas mutation, read for snapshots/broadcasts
    private final ReentrantReadWriteLock lock = new ReentrantReadWriteLock();

    public PaintFile(String fileId, String filename, String owner, int width, int height, int maxDeltaHistory) {
        this.fileId = fileId;
        this.filename = filename;
        this.owner = owner;
        this.authorizedUsers = ConcurrentHashMap.newKeySet();
        this.authorizedUsers.add(owner); // Owner always has access
        this.canvas = new Canvas(width, height);
        this.currentSeq = new AtomicInteger(0);
        this.deltaHistory = new LinkedList<>();
        this.maxDeltaHistory = maxDeltaHistory;
    }

    /**
     * Constructor for loading from disk with existing canvas data and sequence.
     */
    public PaintFile(String fileId, String filename, String owner, Canvas canvas,
                     int currentSeq, Set<String> authorizedUsers, int maxDeltaHistory) {
        this.fileId = fileId;
        this.filename = filename;
        this.owner = owner;
        this.authorizedUsers = ConcurrentHashMap.newKeySet();
        this.authorizedUsers.addAll(authorizedUsers);
        this.authorizedUsers.add(owner);
        this.canvas = canvas;
        this.currentSeq = new AtomicInteger(currentSeq);
        this.deltaHistory = new LinkedList<>();
        this.maxDeltaHistory = maxDeltaHistory;
    }

    // ---- Getters ----

    public String getFileId() { return fileId; }
    public String getFilename() { return filename; }
    public String getOwner() { return owner; }
    public Canvas getCanvas() { return canvas; }
    public int getCurrentSeq() { return currentSeq.get(); }
    public ReentrantReadWriteLock getLock() { return lock; }

    // ---- Seq management ----

    /**
     * Increments and returns the new sequence number.
     * Must be called inside write lock.
     */
    public int incrementSeq() {
        return currentSeq.incrementAndGet();
    }

    // ---- Delta history ----

    /**
     * Adds a delta record to the history. Evicts oldest if at capacity.
     * Must be called inside write lock.
     */
    public void addDeltaRecord(DeltaRecord record) {
        deltaHistory.addLast(record);
        while (deltaHistory.size() > maxDeltaHistory) {
            deltaHistory.removeFirst();
        }
    }

    /**
     * Returns delta records with seq > afterSeq (for catch-up).
     * Must be called inside read lock.
     *
     * @return list of delta records, or null if the requested range is unavailable
     */
    public java.util.List<DeltaRecord> getDeltasAfter(int afterSeq) {
        if (deltaHistory.isEmpty()) {
            // No history available
            if (afterSeq < currentSeq.get()) return null; // Gap exists
            return new java.util.ArrayList<>(); // Already up to date
        }

        int oldestAvailable = deltaHistory.getFirst().getSeq();
        if (afterSeq + 1 < oldestAvailable) {
            // Requested range is older than what we have
            return null;
        }

        java.util.List<DeltaRecord> result = new java.util.ArrayList<>();
        for (DeltaRecord dr : deltaHistory) {
            if (dr.getSeq() > afterSeq) {
                result.add(dr);
            }
        }
        return result;
    }

    // ---- Access control ----

    public boolean isOwner(String username) {
        return owner.equals(username);
    }

    public boolean isAuthorized(String username) {
        return authorizedUsers.contains(username);
    }

    public boolean grantAccess(String username) {
        return authorizedUsers.add(username);
    }

    public boolean revokeAccess(String username) {
        if (username.equals(owner)) return false; // Cannot revoke owner's access
        return authorizedUsers.remove(username);
    }

    public Set<String> getAuthorizedUsers() {
        return java.util.Collections.unmodifiableSet(authorizedUsers);
    }

    // ---- Active users (sessions with this file open) ----

    public void addActiveUser(Session session) {
        activeUsers.put(session.getSessionId(), session);
    }

    public void removeActiveUser(String sessionId) {
        activeUsers.remove(sessionId);
    }

    public Session getActiveUser(String sessionId) {
        return activeUsers.get(sessionId);
    }

    public ConcurrentHashMap<String, Session> getActiveUsers() {
        return activeUsers;
    }

    /**
     * Returns a comma-separated list of active usernames (for OPEN-FILE-RESPONSE).
     */
    public String getActiveUsernames() {
        StringBuilder sb = new StringBuilder();
        boolean first = true;
        for (Session s : activeUsers.values()) {
            if (!first) sb.append(',');
            sb.append(s.getUsername());
            first = false;
        }
        return sb.toString();
    }

    public boolean hasActiveUsers() {
        return !activeUsers.isEmpty();
    }

    @Override
    public String toString() {
        return "PaintFile{id='" + fileId + "', name='" + filename + "', owner='" + owner +
               "', seq=" + currentSeq.get() + ", active=" + activeUsers.size() + "}";
    }
}
