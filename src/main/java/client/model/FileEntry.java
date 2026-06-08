package client.model;

import java.util.Arrays;

/**
 * Represents a file entry parsed from LIST-FILES-RESPONSE.
 */
public class FileEntry {
    private final String id;
    private final String name;
    private final String owner;
    private final String[] sharedWith;

    public FileEntry(String id, String name, String owner, String[] sharedWith) {
        this.id = id;
        this.name = name;
        this.owner = owner;
        this.sharedWith = sharedWith != null ? sharedWith : new String[0];
    }

    /**
     * Parses a single file entry from the LIST-FILES-RESPONSE format:
     * "id:F0A3B7C1,name:MyFile,owner:ali,shared_with:ayse|veli"
     */
    public static FileEntry parse(String entry) {
        String id = "", name = "", owner = "";
        String[] shared = new String[0];

        String[] parts = entry.split(",");
        for (String part : parts) {
            int colon = part.indexOf(':');
            if (colon == -1) continue;
            String key = part.substring(0, colon).trim();
            String val = part.substring(colon + 1).trim();
            switch (key) {
                case "id": id = val; break;
                case "name": name = val; break;
                case "owner": owner = val; break;
                case "shared_with":
                    if (!val.isEmpty()) {
                        shared = val.split("\\|");
                    }
                    break;
            }
        }
        return new FileEntry(id, name, owner, shared);
    }

    public String getId() { return id; }
    public String getName() { return name; }
    public String getOwner() { return owner; }
    public String[] getSharedWith() { return sharedWith; }

    public String getSharedWithString() {
        return String.join(", ", sharedWith);
    }

    @Override
    public String toString() {
        return name + " (" + id + ") by " + owner;
    }
}
