package file;

import java.util.Arrays;
import java.util.Base64;

/**
 * Represents a single-layer RGBA canvas.
 * Pixel layout: row-major (left-to-right, top-to-bottom), 4 bytes per pixel (R, G, B, A).
 * Total byte count = width * height * 4.
 *
 * Thread safety: callers must hold the parent PaintFile's lock before mutating pixels.
 */
public class Canvas {

    private final int width;
    private final int height;
    private final byte[] pixels; // RGBA, length = width * height * 4

    /**
     * Creates a canvas filled with opaque white (0xFF each channel).
     */
    public Canvas(int width, int height) {
        this.width = width;
        this.height = height;
        this.pixels = new byte[width * height * 4];
        // Fill with opaque white (FFFFFFFF)
        Arrays.fill(pixels, (byte) 0xFF);
    }

    /**
     * Creates a canvas from existing pixel data.
     */
    public Canvas(int width, int height, byte[] pixels) {
        if (pixels.length != width * height * 4) {
            throw new IllegalArgumentException("Pixel data length mismatch: expected " +
                (width * height * 4) + ", got " + pixels.length);
        }
        this.width = width;
        this.height = height;
        this.pixels = Arrays.copyOf(pixels, pixels.length);
    }

    public int getWidth() {
        return width;
    }

    public int getHeight() {
        return height;
    }

    /**
     * Returns the raw pixel array (direct reference — caller must hold lock).
     */
    public byte[] getPixels() {
        return pixels;
    }

    /**
     * Gets the pixel colour at (x, y) as a 4-element byte array [R, G, B, A].
     */
    public byte[] getPixel(int x, int y) {
        if (x < 0 || x >= width || y < 0 || y >= height) {
            throw new IllegalArgumentException("Pixel out of bounds: (" + x + ", " + y + ")");
        }
        int offset = (y * width + x) * 4;
        return new byte[] { pixels[offset], pixels[offset + 1], pixels[offset + 2], pixels[offset + 3] };
    }

    /**
     * Sets the pixel colour at (x, y).
     */
    public void setPixel(int x, int y, byte r, byte g, byte b, byte a) {
        if (x < 0 || x >= width || y < 0 || y >= height) return; // Silently ignore out-of-bounds
        int offset = (y * width + x) * 4;
        pixels[offset] = r;
        pixels[offset + 1] = g;
        pixels[offset + 2] = b;
        pixels[offset + 3] = a;
    }

    /**
     * Sets the pixel colour at (x, y) from a parsed #RRGGBB or #RRGGBBAA hex colour.
     */
    public void setPixelFromHex(int x, int y, String hexColor) {
        byte[] rgba = parseHexColor(hexColor);
        setPixel(x, y, rgba[0], rgba[1], rgba[2], rgba[3]);
    }

    /**
     * Returns a defensive copy of the pixel data.
     */
    public byte[] snapshot() {
        return Arrays.copyOf(pixels, pixels.length);
    }

    /**
     * Encodes the pixel data as a Base64 string.
     */
    public String toBase64() {
        return Base64.getEncoder().encodeToString(pixels);
    }

    /**
     * Creates a canvas from Base64-encoded RGBA pixel data.
     */
    public static Canvas fromBase64(String base64Data, int width, int height) {
        byte[] decoded = Base64.getDecoder().decode(base64Data);
        return new Canvas(width, height, decoded);
    }

    /**
     * Saves the raw pixel data to a byte array (for disk persistence).
     */
    public byte[] toRawBytes() {
        return snapshot();
    }

    /**
     * Creates a canvas from raw bytes loaded from disk.
     */
    public static Canvas fromRawBytes(byte[] data, int width, int height) {
        return new Canvas(width, height, data);
    }

    /**
     * Checks if (x, y) is within canvas bounds.
     */
    public boolean inBounds(int x, int y) {
        return x >= 0 && x < width && y >= 0 && y < height;
    }

    /**
     * Gets the RGBA values at (x, y) as integers (0-255).
     * Returns null if out of bounds.
     */
    public int[] getPixelInt(int x, int y) {
        if (!inBounds(x, y)) return null;
        int offset = (y * width + x) * 4;
        return new int[] {
            pixels[offset] & 0xFF,
            pixels[offset + 1] & 0xFF,
            pixels[offset + 2] & 0xFF,
            pixels[offset + 3] & 0xFF
        };
    }

    /**
     * Parses a hex colour string (#RRGGBB or #RRGGBBAA) into byte[4] {R, G, B, A}.
     */
    public static byte[] parseHexColor(String hex) {
        if (hex == null || hex.isEmpty()) {
            return new byte[] { 0, 0, 0, (byte) 0xFF }; // Default: opaque black
        }
        if (hex.startsWith("#")) hex = hex.substring(1);

        byte r, g, b, a;
        if (hex.length() >= 6) {
            r = (byte) Integer.parseInt(hex.substring(0, 2), 16);
            g = (byte) Integer.parseInt(hex.substring(2, 4), 16);
            b = (byte) Integer.parseInt(hex.substring(4, 6), 16);
            a = hex.length() >= 8
                ? (byte) Integer.parseInt(hex.substring(6, 8), 16)
                : (byte) 0xFF; // Default: fully opaque
        } else {
            return new byte[] { 0, 0, 0, (byte) 0xFF };
        }
        return new byte[] { r, g, b, a };
    }

    /**
     * Converts RGBA byte values to a #RRGGBBAA hex string.
     */
    public static String toHexColor(byte r, byte g, byte b, byte a) {
        return String.format("#%02X%02X%02X%02X", r & 0xFF, g & 0xFF, b & 0xFF, a & 0xFF);
    }
}
