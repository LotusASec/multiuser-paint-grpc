package client.model;

import java.awt.image.BufferedImage;
import java.util.Base64;

/**
 * Client-side canvas model holding the RGBA pixel buffer.
 * Provides drawing operations and Base64 encode/decode.
 */
public class CanvasModel {

    private int width;
    private int height;
    private byte[] pixels; // RGBA, row-major
    private int currentSeq;

    public CanvasModel(int width, int height) {
        this.width = width;
        this.height = height;
        this.pixels = new byte[width * height * 4];
        // Initialize to opaque white
        for (int i = 0; i < pixels.length; i += 4) {
            pixels[i]     = (byte) 0xFF; // R
            pixels[i + 1] = (byte) 0xFF; // G
            pixels[i + 2] = (byte) 0xFF; // B
            pixels[i + 3] = (byte) 0xFF; // A
        }
        this.currentSeq = 0;
    }

    /**
     * Loads canvas from OPEN-FILE-RESPONSE / CANVAS-SYNC-RESPONSE data.
     */
    public void loadFromBase64(String b64Pixels, int w, int h, int lastSeq) {
        this.width = w;
        this.height = h;
        this.currentSeq = lastSeq;
        this.pixels = Base64.getDecoder().decode(b64Pixels);
        if (this.pixels.length != w * h * 4) {
            throw new IllegalArgumentException("Pixel data length mismatch: expected " +
                (w * h * 4) + " but got " + this.pixels.length);
        }
    }

    /**
     * gRPC versiyonunda kullanılır. Ham RGBA bytes'ı doğrudan yükler
     * (TCP versiyonundaki Base64 dönüşümü gerekmez).
     */
    public void loadFromBytes(byte[] data, int w, int h, int lastSeq) {
        this.width = w;
        this.height = h;
        this.currentSeq = lastSeq;
        this.pixels = data;
        if (this.pixels.length != w * h * 4) {
            throw new IllegalArgumentException("Pixel data length mismatch: expected " +
                (w * h * 4) + " but got " + this.pixels.length);
        }
    }

    public int getWidth() { return width; }
    public int getHeight() { return height; }
    public int getCurrentSeq() { return currentSeq; }
    public void setCurrentSeq(int seq) { this.currentSeq = seq; }

    /**
     * Gets a pixel color as ARGB int (for BufferedImage compatibility).
     */
    public int getPixelARGB(int x, int y) {
        if (x < 0 || x >= width || y < 0 || y >= height) return 0;
        int idx = (y * width + x) * 4;
        int r = pixels[idx] & 0xFF;
        int g = pixels[idx + 1] & 0xFF;
        int b = pixels[idx + 2] & 0xFF;
        int a = pixels[idx + 3] & 0xFF;
        return (a << 24) | (r << 16) | (g << 8) | b;
    }

    /**
     * Sets a single pixel (RGBA).
     */
    public void setPixel(int x, int y, int r, int g, int b, int a) {
        if (x < 0 || x >= width || y < 0 || y >= height) return;
        int idx = (y * width + x) * 4;
        pixels[idx]     = (byte) r;
        pixels[idx + 1] = (byte) g;
        pixels[idx + 2] = (byte) b;
        pixels[idx + 3] = (byte) a;
    }

    /**
     * Parses a color string (#RRGGBB or #RRGGBBAA) into int[] {r,g,b,a}.
     */
    public static int[] parseColor(String color) {
        if (color == null || !color.startsWith("#")) return new int[]{0, 0, 0, 255};
        String hex = color.substring(1);
        int r = Integer.parseInt(hex.substring(0, 2), 16);
        int g = Integer.parseInt(hex.substring(2, 4), 16);
        int b = Integer.parseInt(hex.substring(4, 6), 16);
        int a = hex.length() >= 8 ? Integer.parseInt(hex.substring(6, 8), 16) : 255;
        return new int[]{r, g, b, a};
    }

    /**
     * Draws a line using Bresenham's algorithm.
     */
    public void drawLine(int x1, int y1, int x2, int y2, int[] color, int thickness) {
        int dx = Math.abs(x2 - x1), dy = Math.abs(y2 - y1);
        int sx = x1 < x2 ? 1 : -1, sy = y1 < y2 ? 1 : -1;
        int err = dx - dy;
        while (true) {
            drawThickPixel(x1, y1, color, thickness);
            if (x1 == x2 && y1 == y2) break;
            int e2 = 2 * err;
            if (e2 > -dy) { err -= dy; x1 += sx; }
            if (e2 < dx)  { err += dx; y1 += sy; }
        }
    }

    /**
     * Draws a rectangle (outline or filled).
     */
    public void drawRect(int x1, int y1, int x2, int y2, int[] color, int thickness, boolean filled) {
        int minX = Math.min(x1, x2), maxX = Math.max(x1, x2);
        int minY = Math.min(y1, y2), maxY = Math.max(y1, y2);
        if (filled) {
            for (int y = minY; y <= maxY; y++)
                for (int x = minX; x <= maxX; x++)
                    setPixel(x, y, color[0], color[1], color[2], color[3]);
        } else {
            drawLine(minX, minY, maxX, minY, color, thickness);
            drawLine(maxX, minY, maxX, maxY, color, thickness);
            drawLine(maxX, maxY, minX, maxY, color, thickness);
            drawLine(minX, maxY, minX, minY, color, thickness);
        }
    }

    /**
     * Draws an ellipse inscribed in the bounding box.
     */
    public void drawEllipse(int x1, int y1, int x2, int y2, int[] color, int thickness, boolean filled) {
        int minX = Math.min(x1, x2), maxX = Math.max(x1, x2);
        int minY = Math.min(y1, y2), maxY = Math.max(y1, y2);
        double cx = (minX + maxX) / 2.0, cy = (minY + maxY) / 2.0;
        double rx = (maxX - minX) / 2.0, ry = (maxY - minY) / 2.0;
        if (rx < 1) rx = 1; if (ry < 1) ry = 1;

        if (filled) {
            for (int y = minY; y <= maxY; y++) {
                for (int x = minX; x <= maxX; x++) {
                    double dx = (x - cx) / rx, dy = (y - cy) / ry;
                    if (dx * dx + dy * dy <= 1.0)
                        setPixel(x, y, color[0], color[1], color[2], color[3]);
                }
            }
        } else {
            // Midpoint ellipse with thickness
            for (int y = minY; y <= maxY; y++) {
                for (int x = minX; x <= maxX; x++) {
                    double dx = (x - cx) / rx, dy = (y - cy) / ry;
                    double dist = dx * dx + dy * dy;
                    double outerR = 1.0;
                    double innerR = ((rx - thickness) / rx) * ((ry - thickness) / ry);
                    if (dist <= outerR && dist >= innerR)
                        setPixel(x, y, color[0], color[1], color[2], color[3]);
                }
            }
        }
    }

    /**
     * Erases a region to opaque white.
     */
    public void erase(int x1, int y1, int x2, int y2) {
        int minX = Math.max(0, Math.min(x1, x2)), maxX = Math.min(width - 1, Math.max(x1, x2));
        int minY = Math.max(0, Math.min(y1, y2)), maxY = Math.min(height - 1, Math.max(y1, y2));
        for (int y = minY; y <= maxY; y++)
            for (int x = minX; x <= maxX; x++)
                setPixel(x, y, 255, 255, 255, 255);
    }

    /**
     * BFS 4-connected flood fill from seed.
     */
    public void floodFill(int x, int y, int[] color) {
        if (x < 0 || x >= width || y < 0 || y >= height) return;
        int targetARGB = getPixelARGB(x, y);
        int fillARGB = (color[3] << 24) | (color[0] << 16) | (color[1] << 8) | color[2];
        if (targetARGB == fillARGB) return;

        java.util.Queue<int[]> queue = new java.util.LinkedList<>();
        boolean[][] visited = new boolean[height][width];
        queue.add(new int[]{x, y});
        visited[y][x] = true;

        while (!queue.isEmpty()) {
            int[] p = queue.poll();
            setPixel(p[0], p[1], color[0], color[1], color[2], color[3]);
            int[][] dirs = {{0, -1}, {0, 1}, {-1, 0}, {1, 0}};
            for (int[] d : dirs) {
                int nx = p[0] + d[0], ny = p[1] + d[1];
                if (nx >= 0 && nx < width && ny >= 0 && ny < height
                    && !visited[ny][nx] && getPixelARGB(nx, ny) == targetARGB) {
                    visited[ny][nx] = true;
                    queue.add(new int[]{nx, ny});
                }
            }
        }
    }

    /**
     * Pastes clipboard RGBA data at the target position.
     */
    public void paste(int targetX, int targetY, int clipW, int clipH, byte[] clipData) {
        for (int cy = 0; cy < clipH; cy++) {
            for (int cx = 0; cx < clipW; cx++) {
                int tx = targetX + cx, ty = targetY + cy;
                if (tx < 0 || tx >= width || ty < 0 || ty >= height) continue;
                int srcIdx = (cy * clipW + cx) * 4;
                if (srcIdx + 3 >= clipData.length) continue;
                setPixel(tx, ty,
                    clipData[srcIdx] & 0xFF, clipData[srcIdx + 1] & 0xFF,
                    clipData[srcIdx + 2] & 0xFF, clipData[srcIdx + 3] & 0xFF);
            }
        }
    }

    /**
     * Extracts a region as RGBA byte array (for clipboard copy).
     */
    public byte[] extractRegion(int x1, int y1, int x2, int y2) {
        int minX = Math.max(0, Math.min(x1, x2)), maxX = Math.min(width - 1, Math.max(x1, x2));
        int minY = Math.max(0, Math.min(y1, y2)), maxY = Math.min(height - 1, Math.max(y1, y2));
        int rw = maxX - minX + 1, rh = maxY - minY + 1;
        byte[] result = new byte[rw * rh * 4];
        for (int y = 0; y < rh; y++) {
            for (int x = 0; x < rw; x++) {
                int srcIdx = ((minY + y) * width + (minX + x)) * 4;
                int dstIdx = (y * rw + x) * 4;
                System.arraycopy(pixels, srcIdx, result, dstIdx, 4);
            }
        }
        return result;
    }

    /**
     * Renders the pixel buffer to a BufferedImage for display.
     */
    public BufferedImage toBufferedImage() {
        BufferedImage img = new BufferedImage(width, height, BufferedImage.TYPE_INT_ARGB);
        for (int y = 0; y < height; y++) {
            for (int x = 0; x < width; x++) {
                img.setRGB(x, y, getPixelARGB(x, y));
            }
        }
        return img;
    }

    /**
     * Applies a delta received from the server (DELTA-BROADCAST).
     */
    public void applyDelta(java.util.Map<String, String> fields) {
        String op = fields.get("operation");
        if (op == null) return;

        int[] color;
        int thickness;
        boolean filled;

        switch (op) {
            case "put_pixel":
                color = parseColor(fields.get("color"));
                setPixel(intField(fields, "x"), intField(fields, "y"),
                    color[0], color[1], color[2], color[3]);
                break;
            case "draw_line":
                color = parseColor(fields.get("color"));
                thickness = intFieldOr(fields, "thickness", 1);
                drawLine(intField(fields, "x1"), intField(fields, "y1"),
                    intField(fields, "x2"), intField(fields, "y2"), color, thickness);
                break;
            case "draw_rect":
                color = parseColor(fields.get("color"));
                thickness = intFieldOr(fields, "thickness", 1);
                filled = boolField(fields, "filled");
                drawRect(intField(fields, "x1"), intField(fields, "y1"),
                    intField(fields, "x2"), intField(fields, "y2"), color, thickness, filled);
                break;
            case "draw_ellipse":
                color = parseColor(fields.get("color"));
                thickness = intFieldOr(fields, "thickness", 1);
                filled = boolField(fields, "filled");
                drawEllipse(intField(fields, "x1"), intField(fields, "y1"),
                    intField(fields, "x2"), intField(fields, "y2"), color, thickness, filled);
                break;
            case "erase":
                erase(intField(fields, "x1"), intField(fields, "y1"),
                    intField(fields, "x2"), intField(fields, "y2"));
                break;
            case "fill":
                color = parseColor(fields.get("color"));
                floodFill(intField(fields, "x"), intField(fields, "y"), color);
                break;
            case "paste":
                byte[] clipData = Base64.getDecoder().decode(fields.get("clipboard_data"));
                paste(intField(fields, "target_x"), intField(fields, "target_y"),
                    intField(fields, "clipboard_width"), intField(fields, "clipboard_height"), clipData);
                break;
            case "select":
                // Select doesn't modify the canvas
                break;
        }
    }

    private void drawThickPixel(int cx, int cy, int[] color, int thickness) {
        int r = thickness / 2;
        for (int dy = -r; dy <= r; dy++)
            for (int dx = -r; dx <= r; dx++)
                setPixel(cx + dx, cy + dy, color[0], color[1], color[2], color[3]);
    }

    private static int intField(java.util.Map<String, String> f, String key) {
        String v = f.get(key);
        return v != null ? Integer.parseInt(v.trim()) : 0;
    }

    private static int intFieldOr(java.util.Map<String, String> f, String key, int def) {
        String v = f.get(key);
        if (v == null) return def;
        try { return Integer.parseInt(v.trim()); } catch (NumberFormatException e) { return def; }
    }

    private static boolean boolField(java.util.Map<String, String> f, String key) {
        String v = f.get(key);
        return "true".equalsIgnoreCase(v) || "1".equals(v);
    }
}
