package delta;

import file.Canvas;

import java.util.*;

/**
 * Implements the drawing operations supported by the protocol:
 *   put_pixel, draw_line, draw_rect, draw_ellipse, erase, fill, select, paste
 *
 * Each method applies the operation directly to the Canvas pixel array.
 * Thread safety: caller must hold the PaintFile write lock before calling these.
 */
public class DeltaOperations {

    /**
     * Draws a single pixel.
     * Required: x, y, color
     */
    public static void putPixel(Canvas canvas, Map<String, String> params) {
        int x = intParam(params, "x");
        int y = intParam(params, "y");
        String color = params.get("color");
        canvas.setPixelFromHex(x, y, color);
    }

    /**
     * Draws a line using Bresenham's algorithm.
     * Required: x1, y1, x2, y2, color
     * Optional: thickness (default 1)
     */
    public static void drawLine(Canvas canvas, Map<String, String> params) {
        int x1 = intParam(params, "x1");
        int y1 = intParam(params, "y1");
        int x2 = intParam(params, "x2");
        int y2 = intParam(params, "y2");
        String color = params.get("color");
        int thickness = intParamOr(params, "thickness", 1);
        byte[] rgba = Canvas.parseHexColor(color);

        if (thickness <= 1) {
            bresenhamLine(canvas, x1, y1, x2, y2, rgba);
        } else {
            // Draw thick line by drawing multiple parallel lines
            int halfT = thickness / 2;
            int dx = Math.abs(x2 - x1);
            int dy = Math.abs(y2 - y1);

            if (dx >= dy) {
                // More horizontal — offset in y
                for (int offset = -halfT; offset <= halfT; offset++) {
                    bresenhamLine(canvas, x1, y1 + offset, x2, y2 + offset, rgba);
                }
            } else {
                // More vertical — offset in x
                for (int offset = -halfT; offset <= halfT; offset++) {
                    bresenhamLine(canvas, x1 + offset, y1, x2 + offset, y2, rgba);
                }
            }
        }
    }

    /**
     * Draws a rectangle (outline or filled).
     * Required: x1, y1, x2, y2, color
     * Optional: thickness (default 1), filled (default false)
     */
    public static void drawRect(Canvas canvas, Map<String, String> params) {
        int x1 = intParam(params, "x1");
        int y1 = intParam(params, "y1");
        int x2 = intParam(params, "x2");
        int y2 = intParam(params, "y2");
        String color = params.get("color");
        boolean filled = boolParam(params, "filled");
        int thickness = intParamOr(params, "thickness", 1);
        byte[] rgba = Canvas.parseHexColor(color);

        int minX = Math.min(x1, x2);
        int maxX = Math.max(x1, x2);
        int minY = Math.min(y1, y2);
        int maxY = Math.max(y1, y2);

        if (filled) {
            for (int y = minY; y <= maxY; y++) {
                for (int x = minX; x <= maxX; x++) {
                    canvas.setPixel(x, y, rgba[0], rgba[1], rgba[2], rgba[3]);
                }
            }
        } else {
            // Outline with thickness
            for (int t = 0; t < thickness; t++) {
                // Top and bottom edges
                for (int x = minX; x <= maxX; x++) {
                    canvas.setPixel(x, minY + t, rgba[0], rgba[1], rgba[2], rgba[3]);
                    canvas.setPixel(x, maxY - t, rgba[0], rgba[1], rgba[2], rgba[3]);
                }
                // Left and right edges
                for (int y = minY; y <= maxY; y++) {
                    canvas.setPixel(minX + t, y, rgba[0], rgba[1], rgba[2], rgba[3]);
                    canvas.setPixel(maxX - t, y, rgba[0], rgba[1], rgba[2], rgba[3]);
                }
            }
        }
    }

    /**
     * Draws an ellipse (outline or filled) inscribed in the bounding box (x1,y1)-(x2,y2).
     * Required: x1, y1, x2, y2, color
     * Optional: thickness (default 1), filled (default false)
     */
    public static void drawEllipse(Canvas canvas, Map<String, String> params) {
        int x1 = intParam(params, "x1");
        int y1 = intParam(params, "y1");
        int x2 = intParam(params, "x2");
        int y2 = intParam(params, "y2");
        String color = params.get("color");
        boolean filled = boolParam(params, "filled");
        byte[] rgba = Canvas.parseHexColor(color);

        int minX = Math.min(x1, x2);
        int maxX = Math.max(x1, x2);
        int minY = Math.min(y1, y2);
        int maxY = Math.max(y1, y2);

        double cx = (minX + maxX) / 2.0;
        double cy = (minY + maxY) / 2.0;
        double rx = (maxX - minX) / 2.0;
        double ry = (maxY - minY) / 2.0;

        if (rx <= 0 || ry <= 0) return;

        if (filled) {
            for (int y = minY; y <= maxY; y++) {
                for (int x = minX; x <= maxX; x++) {
                    double dx = (x - cx) / rx;
                    double dy = (y - cy) / ry;
                    if (dx * dx + dy * dy <= 1.0) {
                        canvas.setPixel(x, y, rgba[0], rgba[1], rgba[2], rgba[3]);
                    }
                }
            }
        } else {
            // Midpoint ellipse algorithm — outline
            int thickness = intParamOr(params, "thickness", 1);
            for (int y = minY; y <= maxY; y++) {
                for (int x = minX; x <= maxX; x++) {
                    double dx = (x - cx) / rx;
                    double dy = (y - cy) / ry;
                    double dist = dx * dx + dy * dy;
                    // Check if pixel is on the ellipse border (within thickness)
                    double dxOuter = (x - cx) / (rx + thickness / 2.0);
                    double dyOuter = (y - cy) / (ry + thickness / 2.0);
                    double dxInner = (x - cx) / Math.max(rx - thickness / 2.0, 0.5);
                    double dyInner = (y - cy) / Math.max(ry - thickness / 2.0, 0.5);
                    double distOuter = dxOuter * dxOuter + dyOuter * dyOuter;
                    double distInner = dxInner * dxInner + dyInner * dyInner;
                    if (distOuter <= 1.0 && distInner >= 1.0) {
                        canvas.setPixel(x, y, rgba[0], rgba[1], rgba[2], rgba[3]);
                    }
                }
            }
        }
    }

    /**
     * Erases a rectangular region by filling it with opaque white (#FFFFFFFF).
     * Required: x1, y1, x2, y2
     */
    public static void erase(Canvas canvas, Map<String, String> params) {
        int x1 = intParam(params, "x1");
        int y1 = intParam(params, "y1");
        int x2 = intParam(params, "x2");
        int y2 = intParam(params, "y2");

        int minX = Math.min(x1, x2);
        int maxX = Math.max(x1, x2);
        int minY = Math.min(y1, y2);
        int maxY = Math.max(y1, y2);

        for (int y = minY; y <= maxY; y++) {
            for (int x = minX; x <= maxX; x++) {
                canvas.setPixel(x, y, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF, (byte) 0xFF);
            }
        }
    }

    /**
     * Flood fill from a seed point.
     * Required: x, y, color
     */
    public static void fill(Canvas canvas, Map<String, String> params) {
        int seedX = intParam(params, "x");
        int seedY = intParam(params, "y");
        String color = params.get("color");
        byte[] rgba = Canvas.parseHexColor(color);

        if (!canvas.inBounds(seedX, seedY)) return;

        int[] targetColor = canvas.getPixelInt(seedX, seedY);
        int[] fillColor = new int[] { rgba[0] & 0xFF, rgba[1] & 0xFF, rgba[2] & 0xFF, rgba[3] & 0xFF };

        // Don't fill if target colour is the same as fill colour
        if (Arrays.equals(targetColor, fillColor)) return;

        // BFS flood fill
        Queue<int[]> queue = new LinkedList<>();
        Set<Long> visited = new HashSet<>();
        queue.add(new int[] { seedX, seedY });
        visited.add(coordKey(seedX, seedY));

        while (!queue.isEmpty()) {
            int[] point = queue.poll();
            int px = point[0];
            int py = point[1];

            int[] currentColor = canvas.getPixelInt(px, py);
            if (!Arrays.equals(currentColor, targetColor)) continue;

            canvas.setPixel(px, py, rgba[0], rgba[1], rgba[2], rgba[3]);

            // Check 4 neighbours
            int[][] neighbors = { {px - 1, py}, {px + 1, py}, {px, py - 1}, {px, py + 1} };
            for (int[] n : neighbors) {
                if (canvas.inBounds(n[0], n[1]) && visited.add(coordKey(n[0], n[1]))) {
                    queue.add(n);
                }
            }
        }
    }

    /**
     * Paste operation: places Base64 RGBA clipboard data onto the canvas.
     * Required: target_x, target_y, clipboard_width, clipboard_height, clipboard_data
     * Clips to canvas bounds (protocol requirement).
     *
     * @return true if at least one pixel was within bounds, false otherwise (empty intersection)
     */
    public static boolean paste(Canvas canvas, Map<String, String> params) {
        int targetX = intParam(params, "target_x");
        int targetY = intParam(params, "target_y");
        int clipWidth = intParam(params, "clipboard_width");
        int clipHeight = intParam(params, "clipboard_height");
        String clipData = params.get("clipboard_data");

        byte[] clipPixels = Base64.getDecoder().decode(clipData);
        if (clipPixels.length != clipWidth * clipHeight * 4) {
            throw new IllegalArgumentException("Clipboard data length mismatch");
        }

        boolean anyPixelApplied = false;

        for (int cy = 0; cy < clipHeight; cy++) {
            for (int cx = 0; cx < clipWidth; cx++) {
                int canvasX = targetX + cx;
                int canvasY = targetY + cy;
                if (canvas.inBounds(canvasX, canvasY)) {
                    int srcOffset = (cy * clipWidth + cx) * 4;
                    canvas.setPixel(canvasX, canvasY,
                        clipPixels[srcOffset], clipPixels[srcOffset + 1],
                        clipPixels[srcOffset + 2], clipPixels[srcOffset + 3]);
                    anyPixelApplied = true;
                }
            }
        }

        return anyPixelApplied;
    }

    /**
     * Select operation — server acknowledges and records the selection.
     * No canvas modification. Returns immediately.
     */
    public static void select(Canvas canvas, Map<String, String> params) {
        // Server-side: no canvas change for selection.
        // The selection is recorded in the delta history for potential replay.
    }

    /**
     * Dispatches to the appropriate operation handler.
     * @return true if applied successfully
     * @throws IllegalArgumentException if operation is unknown or params are invalid
     */
    public static boolean applyOperation(Canvas canvas, String operation, Map<String, String> params) {
        switch (operation) {
            case "put_pixel":    putPixel(canvas, params); return true;
            case "draw_line":    drawLine(canvas, params); return true;
            case "draw_rect":    drawRect(canvas, params); return true;
            case "draw_ellipse": drawEllipse(canvas, params); return true;
            case "erase":        erase(canvas, params); return true;
            case "fill":         fill(canvas, params); return true;
            case "select":       select(canvas, params); return true;
            case "paste":        return paste(canvas, params);
            default:
                throw new IllegalArgumentException("Unknown operation: " + operation);
        }
    }

    // ---- Helper methods ----

    private static int intParam(Map<String, String> params, String key) {
        String val = params.get(key);
        if (val == null) throw new IllegalArgumentException("Missing required parameter: " + key);
        return Integer.parseInt(val.trim());
    }

    private static int intParamOr(Map<String, String> params, String key, int defaultVal) {
        String val = params.get(key);
        if (val == null || val.isEmpty()) return defaultVal;
        try {
            return Integer.parseInt(val.trim());
        } catch (NumberFormatException e) {
            return defaultVal;
        }
    }

    private static boolean boolParam(Map<String, String> params, String key) {
        String val = params.get(key);
        return val != null && (val.equalsIgnoreCase("true") || val.equals("1"));
    }

    private static long coordKey(int x, int y) {
        return ((long) x << 32) | (y & 0xFFFFFFFFL);
    }

    /**
     * Bresenham's line algorithm.
     */
    private static void bresenhamLine(Canvas canvas, int x0, int y0, int x1, int y1, byte[] rgba) {
        int dx = Math.abs(x1 - x0);
        int dy = Math.abs(y1 - y0);
        int sx = x0 < x1 ? 1 : -1;
        int sy = y0 < y1 ? 1 : -1;
        int err = dx - dy;

        while (true) {
            canvas.setPixel(x0, y0, rgba[0], rgba[1], rgba[2], rgba[3]);

            if (x0 == x1 && y0 == y1) break;

            int e2 = 2 * err;
            if (e2 > -dy) {
                err -= dy;
                x0 += sx;
            }
            if (e2 < dx) {
                err += dx;
                y0 += sy;
            }
        }
    }
}
