package auth;

/**
 * Represents a registered user in the system.
 */
public class User {

    private final String username;
    private final String passwordHash; // SHA-256 hex string sent by client
    private final String displayName;

    public User(String username, String passwordHash, String displayName) {
        this.username = username;
        this.passwordHash = passwordHash;
        this.displayName = displayName;
    }

    public String getUsername() {
        return username;
    }

    public String getPasswordHash() {
        return passwordHash;
    }

    public String getDisplayName() {
        return displayName;
    }

    @Override
    public String toString() {
        return "User{username='" + username + "', displayName='" + displayName + "'}";
    }
}
