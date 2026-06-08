package auth;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Thread-safe user registration and credential store with JSON persistence.
 * Persists user data to data/users.json on every registration.
 */
public class UserStore {

    private final ConcurrentHashMap<String, User> users = new ConcurrentHashMap<>();
    private final Path storagePath;

    public UserStore(String dataDir) {
        this.storagePath = Paths.get(dataDir, "users.json");
        loadFromDisk();
    }

    /**
     * Registers a new user. Thread-safe.
     * @return true if registration succeeded, false if username already taken
     */
    public boolean register(String username, String passwordHash, String displayName) {
        User user = new User(username, passwordHash, displayName);
        if (users.putIfAbsent(username, user) != null) {
            return false; // username already taken
        }
        saveToDisk();
        return true;
    }

    /**
     * Validates login credentials.
     * @return the User if credentials match, null otherwise
     */
    public User authenticate(String username, String passwordHash) {
        User user = users.get(username);
        if (user != null && user.getPasswordHash().equals(passwordHash)) {
            return user;
        }
        return null;
    }

    /**
     * Checks if a username exists in the store.
     */
    public boolean userExists(String username) {
        return users.containsKey(username);
    }

    /**
     * Gets a user by username.
     */
    public User getUser(String username) {
        return users.get(username);
    }

    /**
     * Loads user data from the JSON file on disk.
     * JSON format is a simple manual parse (no external libraries):
     *   [{"username":"...","password_hash":"...","display_name":"..."},...]
     */
    private void loadFromDisk() {
        if (!Files.exists(storagePath)) return;

        try {
            String content = new String(Files.readAllBytes(storagePath), StandardCharsets.UTF_8).trim();
            if (content.isEmpty() || content.equals("[]")) return;

            // Strip outer [ ]
            if (content.startsWith("[")) content = content.substring(1);
            if (content.endsWith("]")) content = content.substring(0, content.length() - 1);

            // Split on },{ pattern
            String[] entries = content.split("\\},\\s*\\{");
            for (String entry : entries) {
                entry = entry.trim();
                if (entry.startsWith("{")) entry = entry.substring(1);
                if (entry.endsWith("}")) entry = entry.substring(0, entry.length() - 1);

                String username = extractJsonValue(entry, "username");
                String passwordHash = extractJsonValue(entry, "password_hash");
                String displayName = extractJsonValue(entry, "display_name");

                if (username != null && passwordHash != null && displayName != null) {
                    users.put(username, new User(username, passwordHash, displayName));
                }
            }
            System.out.println("[UserStore] Loaded " + users.size() + " users from disk.");
        } catch (IOException e) {
            System.err.println("[UserStore] Error loading users: " + e.getMessage());
        }
    }

    /**
     * Saves all users to disk as JSON.
     */
    private synchronized void saveToDisk() {
        try {
            Files.createDirectories(storagePath.getParent());
            StringBuilder sb = new StringBuilder("[\n");
            boolean first = true;
            for (User user : users.values()) {
                if (!first) sb.append(",\n");
                sb.append("  {");
                sb.append("\"username\":\"").append(escapeJson(user.getUsername())).append("\",");
                sb.append("\"password_hash\":\"").append(escapeJson(user.getPasswordHash())).append("\",");
                sb.append("\"display_name\":\"").append(escapeJson(user.getDisplayName())).append("\"");
                sb.append("}");
                first = false;
            }
            sb.append("\n]");
            Files.write(storagePath, sb.toString().getBytes(StandardCharsets.UTF_8),
                StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
        } catch (IOException e) {
            System.err.println("[UserStore] Error saving users: " + e.getMessage());
        }
    }

    /**
     * Extracts a JSON string value for the given key from a JSON object body.
     * Simple parser — no nested objects expected.
     */
    private static String extractJsonValue(String json, String key) {
        String search = "\"" + key + "\":\"";
        int start = json.indexOf(search);
        if (start == -1) return null;
        start += search.length();
        int end = json.indexOf("\"", start);
        if (end == -1) return null;
        return unescapeJson(json.substring(start, end));
    }

    private static String escapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\", "\\\\")
                .replace("\"", "\\\"")
                .replace("\n", "\\n")
                .replace("\r", "\\r")
                .replace("\t", "\\t");
    }

    private static String unescapeJson(String s) {
        if (s == null) return "";
        return s.replace("\\\"", "\"")
                .replace("\\\\", "\\")
                .replace("\\n", "\n")
                .replace("\\r", "\r")
                .replace("\\t", "\t");
    }
}
