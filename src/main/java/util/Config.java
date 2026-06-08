package util;

/**
 * Server configuration constants.
 * All values can be overridden via system properties.
 */
public class Config {

    /** TCP port the server listens on. */
    public static final int PORT = intProp("paint.server.port", 9000);

    /** Directory for persistent data (users, files). */
    public static final String DATA_DIR = sysProp("paint.server.datadir", "data");

    /** Maximum delta history entries per file. */
    public static final int MAX_DELTA_HISTORY = intProp("paint.server.maxdeltas", 1000);

    /** Number of deltas between canvas-to-disk saves. */
    public static final int SAVE_INTERVAL_DELTAS = intProp("paint.server.saveinterval", 50);

    /** Heartbeat check interval in milliseconds. */
    public static final long HEARTBEAT_CHECK_INTERVAL_MS = longProp("paint.server.heartbeatcheck", 30000);

    /** Heartbeat timeout in milliseconds (3 missed PINGs at 30s = 90s). */
    public static final long HEARTBEAT_TIMEOUT_MS = longProp("paint.server.heartbeattimeout", 90000);

    /** Maximum file upload size in bytes (10 MB default). */
    public static final long MAX_UPLOAD_SIZE = longProp("paint.server.maxupload", 10 * 1024 * 1024);

    /** Maximum canvas dimensions (prevent OOM). */
    public static final int MAX_CANVAS_WIDTH = intProp("paint.server.maxwidth", 4096);
    public static final int MAX_CANVAS_HEIGHT = intProp("paint.server.maxheight", 4096);

    private static String sysProp(String key, String defaultVal) {
        String val = System.getProperty(key);
        return val != null ? val : defaultVal;
    }

    private static int intProp(String key, int defaultVal) {
        String val = System.getProperty(key);
        if (val != null) {
            try { return Integer.parseInt(val); }
            catch (NumberFormatException e) { /* ignore */ }
        }
        return defaultVal;
    }

    private static long longProp(String key, long defaultVal) {
        String val = System.getProperty(key);
        if (val != null) {
            try { return Long.parseLong(val); }
            catch (NumberFormatException e) { /* ignore */ }
        }
        return defaultVal;
    }
}
