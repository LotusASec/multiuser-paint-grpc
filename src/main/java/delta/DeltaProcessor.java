package delta;

import file.Canvas;
import file.PaintFile;

import java.util.List;
import java.util.Map;

/**
 * Validates and applies delta updates to a PaintFile's canvas.
 * Handles Seq checking, conflict detection, and delta history recording.
 *
 * All public methods assume the caller has NOT yet acquired the file lock;
 * locking is managed internally.
 */
public class DeltaProcessor {

    /**
     * Result of attempting to apply a delta.
     */
    public static class DeltaResult {
        public final boolean success;
        public final int newSeq;         // New sequence number (if success)
        public final int errorCode;      // Error code (if failure)
        public final String errorName;   // Error name (if failure)
        public final String errorDetail; // Error detail message (if failure)

        private DeltaResult(boolean success, int newSeq, int errorCode, String errorName, String errorDetail) {
            this.success = success;
            this.newSeq = newSeq;
            this.errorCode = errorCode;
            this.errorName = errorName;
            this.errorDetail = errorDetail;
        }

        public static DeltaResult ok(int newSeq) {
            return new DeltaResult(true, newSeq, 0, null, null);
        }

        public static DeltaResult error(int code, String name, String detail) {
            return new DeltaResult(false, -1, code, name, detail);
        }
    }

    /**
     * Attempts to apply a delta update to a file.
     *
     * @param file      the target PaintFile
     * @param timestamp the client's timestamp (nanoseconds epoch)
     * @param bodyFields parsed body fields from the DELTA-UPDATE message
     * @return DeltaResult indicating success (with new seq) or failure (with error details)
     */
    public static DeltaResult applyDelta(PaintFile file, long timestamp,
                                          Map<String, String> bodyFields) {
        String operation = bodyFields.get("operation");
        if (operation == null || operation.isEmpty()) {
            return DeltaResult.error(303, "INVALID-DELTA", "Missing operation field");
        }

        // Acquire write lock for canvas mutation
        file.getLock().writeLock().lock();
        try {
            // Validate and apply the operation
            try {
                boolean applied = DeltaOperations.applyOperation(file.getCanvas(), operation, bodyFields);

                if (!applied) {
                    // paste returned false — empty intersection
                    return DeltaResult.error(303, "INVALID-DELTA",
                        "Paste operation has no intersection with canvas");
                }
            } catch (IllegalArgumentException e) {
                return DeltaResult.error(303, "INVALID-DELTA", e.getMessage());
            } catch (Exception e) {
                return DeltaResult.error(305, "INTERNAL-ERROR",
                    "Error applying delta: " + e.getMessage());
            }

            // Increment sequence number
            int newSeq = file.incrementSeq();

            // Record in delta history
            DeltaRecord record = new DeltaRecord(newSeq, operation, bodyFields, timestamp);
            file.addDeltaRecord(record);

            return DeltaResult.ok(newSeq);

        } finally {
            file.getLock().writeLock().unlock();
        }
    }

    /**
     * Handles a DELTA-CATCHUP-REQUEST.
     * Returns the deltas after the given seq, or null if history is unavailable.
     *
     * @param file     the target PaintFile
     * @param afterSeq the client's last known seq
     * @return list of DeltaRecords, or null if catch-up is not possible
     */
    public static List<DeltaRecord> getCatchupDeltas(PaintFile file, int afterSeq) {
        file.getLock().readLock().lock();
        try {
            return file.getDeltasAfter(afterSeq);
        } finally {
            file.getLock().readLock().unlock();
        }
    }

    /**
     * Builds the body string for a DELTA-CATCHUP-RESPONSE.
     */
    public static String buildCatchupResponseBody(List<DeltaRecord> deltas, int fromSeq, int toSeq) {
        StringBuilder sb = new StringBuilder();
        sb.append("from_seq=").append(fromSeq);
        sb.append(";to_seq=").append(toSeq);
        sb.append(";delta_count=").append(deltas.size());

        int i = 1;
        for (DeltaRecord dr : deltas) {
            sb.append(";delta_").append(i).append("=").append(dr.toCompactString());
            i++;
        }

        return sb.toString();
    }

    /**
     * Builds the body string for a canvas sync response (full state).
     */
    public static String buildCanvasSyncBody(PaintFile file) {
        file.getLock().readLock().lock();
        try {
            Canvas canvas = file.getCanvas();
            return "width=" + canvas.getWidth() +
                   ";height=" + canvas.getHeight() +
                   ";last_seq=" + file.getCurrentSeq() +
                   ";pixels=" + canvas.toBase64();
        } finally {
            file.getLock().readLock().unlock();
        }
    }
}
