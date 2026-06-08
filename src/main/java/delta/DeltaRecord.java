package delta;

import java.util.Map;
import java.util.LinkedHashMap;

/**
 * Immutable record of a single delta (canvas change) that has been applied.
 * Stored in PaintFile's delta history for catch-up support.
 */
public class DeltaRecord {

    private final int seq;
    private final String operation;
    private final Map<String, String> params;
    private final long timestamp;

    public DeltaRecord(int seq, String operation, Map<String, String> params, long timestamp) {
        this.seq = seq;
        this.operation = operation;
        this.params = new LinkedHashMap<>(params);
        this.timestamp = timestamp;
    }

    public int getSeq() {
        return seq;
    }

    public String getOperation() {
        return operation;
    }

    public Map<String, String> getParams() {
        return params;
    }

    public long getTimestamp() {
        return timestamp;
    }

    /**
     * Serializes this delta record to a compact string format for DELTA-CATCHUP-RESPONSE.
     * Format: seq:N,operation:op,key1:val1,key2:val2
     */
    public String toCompactString() {
        StringBuilder sb = new StringBuilder();
        sb.append("seq:").append(seq);
        sb.append(",operation:").append(operation);
        for (Map.Entry<String, String> e : params.entrySet()) {
            if (e.getKey().equals("operation")) continue; // Already included
            sb.append(",").append(e.getKey()).append(":").append(e.getValue());
        }
        return sb.toString();
    }

    @Override
    public String toString() {
        return "DeltaRecord{seq=" + seq + ", op=" + operation + ", ts=" + timestamp + "}";
    }
}
