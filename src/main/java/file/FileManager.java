package file;

import java.io.*;
import java.nio.charset.StandardCharsets;
import java.nio.file.*;
import java.util.*;
import java.util.concurrent.ConcurrentHashMap;
import java.util.concurrent.ThreadLocalRandom;

/**
 * Manages all paint files: CRUD, access control, persistence.
 * Thread-safe via ConcurrentHashMap for the file registry.
 */
public class FileManager {

    private final ConcurrentHashMap<String, PaintFile> files = new ConcurrentHashMap<>();
    private final String dataDir;
    private final int maxDeltaHistory;
    private final int saveIntervalDeltas; // Save canvas after this many deltas
    private final ConcurrentHashMap<String, Integer> deltaSinceLastSave = new ConcurrentHashMap<>();

    // Supported MIME types for upload
    private static final Set<String> SUPPORTED_MIME_TYPES = new HashSet<>(Arrays.asList(
        "image/bmp", "image/png", "image/jpeg"
    ));

    private static final long MAX_FILE_SIZE = 10 * 1024 * 1024; // 10 MB default

    public FileManager(String dataDir, int maxDeltaHistory, int saveIntervalDeltas) {
        this.dataDir = dataDir;
        this.maxDeltaHistory = maxDeltaHistory;
        this.saveIntervalDeltas = saveIntervalDeltas;
        loadAllFiles();
    }

    // ---- File ID generation ----

    /**
     * Generates a unique random File-Id in the format F + 8 hex characters.
     */
    private String generateFileId() {
        String id;
        do {
            id = "F" + String.format("%08x", ThreadLocalRandom.current().nextInt()).toUpperCase();
        } while (files.containsKey(id));
        return id;
    }

    // ---- CRUD operations ----

    /**
     * Creates a new empty file (white canvas).
     * @return the created PaintFile, or null if filename already exists
     */
    public PaintFile createFile(String filename, String owner, int width, int height) {
        // Check for duplicate filename for this user
        for (PaintFile f : files.values()) {
            if (f.isAuthorized(owner) && f.getFilename().equals(filename)) {
                return null; // FILE-ALREADY-EXISTS
            }
        }

        String fileId = generateFileId();
        PaintFile file = new PaintFile(fileId, filename, owner, width, height, maxDeltaHistory);
        files.put(fileId, file);
        saveFileToDisk(file);
        System.out.println("[FileManager] Created file " + fileId + " '" + filename + "' by " + owner);
        return file;
    }

    /**
     * Deletes a file. Returns the removed PaintFile, or null if not found.
     */
    public PaintFile deleteFile(String fileId) {
        PaintFile file = files.remove(fileId);
        if (file != null) {
            deleteFileFromDisk(fileId);
            deltaSinceLastSave.remove(fileId);
            System.out.println("[FileManager] Deleted file " + fileId);
        }
        return file;
    }

    /**
     * Gets a file by ID.
     */
    public PaintFile getFile(String fileId) {
        return files.get(fileId);
    }

    /**
     * Returns all files that a given user is authorized to see.
     */
    public List<PaintFile> getFilesForUser(String username) {
        List<PaintFile> result = new ArrayList<>();
        for (PaintFile f : files.values()) {
            if (f.isAuthorized(username)) {
                result.add(f);
            }
        }
        return result;
    }

    /**
     * Checks if a MIME type is supported for upload.
     */
    public boolean isSupportedMimeType(String mimeType) {
        return SUPPORTED_MIME_TYPES.contains(mimeType);
    }

    /**
     * Checks if a file size exceeds the limit.
     */
    public boolean exceedsFileSize(long size) {
        return size > MAX_FILE_SIZE;
    }

    /**
     * Creates a file from uploaded image data (already decoded to RGBA).
     */
    public PaintFile uploadFile(String filename, String owner, int width, int height, byte[] rgbaPixels) {
        // Check for duplicate filename for this user
        for (PaintFile f : files.values()) {
            if (f.isAuthorized(owner) && f.getFilename().equals(filename)) {
                return null;
            }
        }

        String fileId = generateFileId();
        Canvas canvas = new Canvas(width, height, rgbaPixels);
        Set<String> authorized = new HashSet<>();
        authorized.add(owner);
        PaintFile file = new PaintFile(fileId, filename, owner, canvas, 0, authorized, maxDeltaHistory);
        files.put(fileId, file);
        saveFileToDisk(file);
        System.out.println("[FileManager] Uploaded file " + fileId + " '" + filename + "' by " + owner);
        return file;
    }

    // ---- Delta persistence tracking ----

    /**
     * Records a delta application. Triggers disk save after saveIntervalDeltas.
     */
    public void recordDelta(String fileId) {
        int count = deltaSinceLastSave.merge(fileId, 1, Integer::sum);
        if (count >= saveIntervalDeltas) {
            PaintFile file = files.get(fileId);
            if (file != null) {
                saveFileToDisk(file);
            }
            deltaSinceLastSave.put(fileId, 0);
        }
    }

    // ---- Persistence ----

    /**
     * Saves a file's canvas and metadata to disk.
     */
    public void saveFileToDisk(PaintFile file) {
        try {
            Path filesDir = Paths.get(dataDir, "files");
            Files.createDirectories(filesDir);

            // Save metadata as JSON
            Path metaPath = filesDir.resolve(file.getFileId() + ".meta.json");
            file.getLock().readLock().lock();
            try {
                StringBuilder json = new StringBuilder();
                json.append("{\n");
                json.append("  \"file_id\": \"").append(escJson(file.getFileId())).append("\",\n");
                json.append("  \"filename\": \"").append(escJson(file.getFilename())).append("\",\n");
                json.append("  \"owner\": \"").append(escJson(file.getOwner())).append("\",\n");
                json.append("  \"width\": ").append(file.getCanvas().getWidth()).append(",\n");
                json.append("  \"height\": ").append(file.getCanvas().getHeight()).append(",\n");
                json.append("  \"current_seq\": ").append(file.getCurrentSeq()).append(",\n");
                json.append("  \"authorized_users\": [");
                boolean first = true;
                for (String u : file.getAuthorizedUsers()) {
                    if (!first) json.append(", ");
                    json.append("\"").append(escJson(u)).append("\"");
                    first = false;
                }
                json.append("]\n");
                json.append("}");
                Files.write(metaPath, json.toString().getBytes(StandardCharsets.UTF_8),
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);

                // Save canvas pixels as raw binary
                Path canvasPath = filesDir.resolve(file.getFileId() + ".canvas.bin");
                Files.write(canvasPath, file.getCanvas().snapshot(),
                    StandardOpenOption.CREATE, StandardOpenOption.TRUNCATE_EXISTING);
            } finally {
                file.getLock().readLock().unlock();
            }
        } catch (IOException e) {
            System.err.println("[FileManager] Error saving file " + file.getFileId() + ": " + e.getMessage());
        }
    }

    /**
     * Loads all files from disk on startup.
     */
    private void loadAllFiles() {
        Path filesDir = Paths.get(dataDir, "files");
        if (!Files.exists(filesDir)) return;

        try {
            Files.list(filesDir)
                .filter(p -> p.toString().endsWith(".meta.json"))
                .forEach(metaPath -> {
                    try {
                        String json = new String(Files.readAllBytes(metaPath), StandardCharsets.UTF_8);
                        String fileId = extractJsonStr(json, "file_id");
                        String filename = extractJsonStr(json, "filename");
                        String owner = extractJsonStr(json, "owner");
                        int width = extractJsonInt(json, "width");
                        int height = extractJsonInt(json, "height");
                        int seq = extractJsonInt(json, "current_seq");
                        Set<String> authorized = extractJsonStrArray(json, "authorized_users");

                        Path canvasPath = filesDir.resolve(fileId + ".canvas.bin");
                        if (!Files.exists(canvasPath)) {
                            System.err.println("[FileManager] Canvas file missing for " + fileId);
                            return;
                        }

                        byte[] canvasBytes = Files.readAllBytes(canvasPath);
                        Canvas canvas = Canvas.fromRawBytes(canvasBytes, width, height);
                        PaintFile file = new PaintFile(fileId, filename, owner, canvas, seq, authorized, maxDeltaHistory);
                        files.put(fileId, file);
                    } catch (Exception e) {
                        System.err.println("[FileManager] Error loading file: " + metaPath + " — " + e.getMessage());
                    }
                });

            System.out.println("[FileManager] Loaded " + files.size() + " files from disk.");
        } catch (IOException e) {
            System.err.println("[FileManager] Error listing files: " + e.getMessage());
        }
    }

    /**
     * Deletes file data from disk.
     */
    private void deleteFileFromDisk(String fileId) {
        try {
            Path filesDir = Paths.get(dataDir, "files");
            Files.deleteIfExists(filesDir.resolve(fileId + ".meta.json"));
            Files.deleteIfExists(filesDir.resolve(fileId + ".canvas.bin"));
        } catch (IOException e) {
            System.err.println("[FileManager] Error deleting files for " + fileId + ": " + e.getMessage());
        }
    }

    /**
     * Saves all files to disk (called on shutdown).
     */
    public void saveAll() {
        for (PaintFile file : files.values()) {
            saveFileToDisk(file);
        }
        System.out.println("[FileManager] Saved all " + files.size() + " files to disk.");
    }

    // ---- Simple JSON helpers (no external library) ----

    private static String escJson(String s) {
        return s.replace("\\", "\\\\").replace("\"", "\\\"");
    }

    private static String extractJsonStr(String json, String key) {
        String search = "\"" + key + "\": \"";
        int alt = json.indexOf("\"" + key + "\":\"");
        if (alt != -1) search = "\"" + key + "\":\"";
        int start = json.indexOf(search);
        if (start == -1) {
            // Try without space after colon
            search = "\"" + key + "\":\"";
            start = json.indexOf(search);
            if (start == -1) return null;
        }
        start += search.length();
        int end = json.indexOf("\"", start);
        if (end == -1) return null;
        return json.substring(start, end);
    }

    private static int extractJsonInt(String json, String key) {
        // Match "key": <number> or "key":<number>
        String pattern1 = "\"" + key + "\": ";
        String pattern2 = "\"" + key + "\":";
        int start = json.indexOf(pattern1);
        if (start != -1) {
            start += pattern1.length();
        } else {
            start = json.indexOf(pattern2);
            if (start == -1) return 0;
            start += pattern2.length();
        }
        // Skip whitespace
        while (start < json.length() && json.charAt(start) == ' ') start++;
        int end = start;
        while (end < json.length() && (Character.isDigit(json.charAt(end)) || json.charAt(end) == '-')) end++;
        if (start == end) return 0;
        return Integer.parseInt(json.substring(start, end));
    }

    private static Set<String> extractJsonStrArray(String json, String key) {
        Set<String> result = new HashSet<>();
        String search = "\"" + key + "\":";
        int start = json.indexOf(search);
        if (start == -1) {
            search = "\"" + key + "\": ";
            start = json.indexOf(search);
        }
        if (start == -1) return result;

        int bracketStart = json.indexOf('[', start);
        int bracketEnd = json.indexOf(']', bracketStart);
        if (bracketStart == -1 || bracketEnd == -1) return result;

        String inner = json.substring(bracketStart + 1, bracketEnd).trim();
        if (inner.isEmpty()) return result;

        String[] parts = inner.split(",");
        for (String part : parts) {
            part = part.trim();
            if (part.startsWith("\"") && part.endsWith("\"")) {
                result.add(part.substring(1, part.length() - 1));
            }
        }
        return result;
    }
}
