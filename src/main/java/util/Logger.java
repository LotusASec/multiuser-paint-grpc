package util;

import java.time.LocalDateTime;
import java.time.format.DateTimeFormatter;

/**
 * Simple console logger with timestamp and level prefixes.
 */
public class Logger {

    private static final DateTimeFormatter FMT = DateTimeFormatter.ofPattern("yyyy-MM-dd HH:mm:ss.SSS");

    public static void info(String tag, String message) {
        log("INFO", tag, message);
    }

    public static void warn(String tag, String message) {
        log("WARN", tag, message);
    }

    public static void error(String tag, String message) {
        log("ERROR", tag, message);
    }

    public static void error(String tag, String message, Throwable t) {
        log("ERROR", tag, message + " — " + t.getClass().getSimpleName() + ": " + t.getMessage());
    }

    public static void debug(String tag, String message) {
        log("DEBUG", tag, message);
    }

    private static void log(String level, String tag, String message) {
        String timestamp = LocalDateTime.now().format(FMT);
        String threadName = Thread.currentThread().getName();
        System.out.printf("[%s] [%s] [%s] [%s] %s%n", timestamp, level, threadName, tag, message);
    }
}
