package client.ui;

import client.model.CanvasModel;

import javax.swing.*;
import java.awt.*;
import java.awt.event.*;
import java.awt.image.BufferedImage;
import java.util.Base64;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * Tuval paneli. Proje 1 ile aynı çizim ve zoom mantığı.
 * Değişiklik: removeRemoteCursor() eklendi (varlık bildirimleri için).
 * sendDelta / sendCursorUpdate hâlâ mainFrame üzerinden gider; gRPC geçişi
 * MainFrame katmanında şeffafça gerçekleşir.
 */
public class CanvasPanel extends JPanel {

    private final MainFrame mainFrame;
    private CanvasModel model;
    private BufferedImage displayImage;

    private double zoomScale = 1.0;
    private static final double ZOOM_MIN  = 0.25;
    private static final double ZOOM_MAX  = 10.0;
    private static final double ZOOM_STEP = 0.25;

    private int startX = -1, startY = -1;
    private boolean dragging = false;

    private int selX1, selY1, selX2, selY2;
    private boolean hasSelection = false;

    private final Map<String, int[]> remoteCursors = new ConcurrentHashMap<>();
    private final Color[] cursorColors = {
        Color.RED, Color.BLUE, Color.GREEN, new Color(255, 128, 0),
        Color.MAGENTA, Color.CYAN, new Color(128, 0, 255), new Color(255, 0, 128)
    };
    private int colorIndex = 0;
    private final Map<String, Color> userColors = new ConcurrentHashMap<>();

    public CanvasPanel(MainFrame mainFrame) {
        this.mainFrame = mainFrame;
        setBackground(Color.LIGHT_GRAY);
        setCursor(Cursor.getPredefinedCursor(Cursor.CROSSHAIR_CURSOR));

        MouseAdapter mouseHandler = new MouseAdapter() {
            @Override public void mousePressed(MouseEvent e) {
                if (model == null) return;
                int cx = toCanvasX(e.getX()); int cy = toCanvasY(e.getY());
                startX = cx; startY = cy; dragging = true;
                String tool = mainFrame.getToolBar().getSelectedTool();
                if      ("put_pixel".equals(tool)) applyAndSendPutPixel(cx, cy);
                else if ("fill".equals(tool))      applyAndSendFill(cx, cy);
                else if ("paste".equals(tool))     applyAndSendPaste(cx, cy);
            }

            @Override public void mouseReleased(MouseEvent e) {
                if (model == null || !dragging) return;
                dragging = false;
                int endX = toCanvasX(e.getX()); int endY = toCanvasY(e.getY());
                switch (mainFrame.getToolBar().getSelectedTool()) {
                    case "draw_line"    -> applyAndSendLine(startX, startY, endX, endY);
                    case "draw_rect"    -> applyAndSendRect(startX, startY, endX, endY);
                    case "draw_ellipse" -> applyAndSendEllipse(startX, startY, endX, endY);
                    case "erase"        -> applyAndSendErase(startX, startY, endX, endY);
                    case "select" -> {
                        selX1 = startX; selY1 = startY; selX2 = endX; selY2 = endY;
                        hasSelection = true;
                        applyAndSendSelect(startX, startY, endX, endY);
                    }
                }
                refreshImage();
            }

            @Override public void mouseMoved(MouseEvent e) {
                mainFrame.sendCursorUpdate(toCanvasX(e.getX()), toCanvasY(e.getY()), true);
            }

            @Override public void mouseDragged(MouseEvent e) {
                int cx = toCanvasX(e.getX()); int cy = toCanvasY(e.getY());
                mainFrame.sendCursorUpdate(cx, cy, true);
                if ("put_pixel".equals(mainFrame.getToolBar().getSelectedTool()))
                    applyAndSendPutPixel(cx, cy);
            }
        };
        addMouseListener(mouseHandler);
        addMouseMotionListener(mouseHandler);

        addMouseWheelListener(e -> {
            if ((e.getModifiersEx() & InputEvent.CTRL_DOWN_MASK) != 0) {
                if (e.getWheelRotation() < 0) zoomIn(); else zoomOut();
            }
        });

        addMouseListener(new MouseAdapter() {
            @Override public void mouseExited(MouseEvent e) {
                mainFrame.sendCursorUpdate(-1, -1, false);
            }
        });
    }

    // ─── Zoom ────────────────────────────────────────────────────────────────

    private int toCanvasX(int sx) { return (int)(sx / zoomScale); }
    private int toCanvasY(int sy) { return (int)(sy / zoomScale); }
    private int toScreenX(int cx) { return (int)(cx * zoomScale); }
    private int toScreenY(int cy) { return (int)(cy * zoomScale); }

    public void zoomIn()  { setZoom(zoomScale + ZOOM_STEP); }
    public void zoomOut() { setZoom(zoomScale - ZOOM_STEP); }
    public void zoomReset() { setZoom(1.0); }

    public void setZoom(double s) {
        s = Math.max(ZOOM_MIN, Math.min(ZOOM_MAX, s));
        s = Math.round(s * 4.0) / 4.0;
        if (s == zoomScale) return;
        zoomScale = s;
        updatePreferredSize();
        repaint();
        mainFrame.onZoomChanged(zoomScale);
    }

    public double getZoomScale() { return zoomScale; }

    private void updatePreferredSize() {
        if (model != null) {
            setPreferredSize(new Dimension(
                (int)(model.getWidth() * zoomScale), (int)(model.getHeight() * zoomScale)));
            revalidate();
        }
    }

    // ─── Model ───────────────────────────────────────────────────────────────

    public void setCanvasModel(CanvasModel model) {
        this.model = model;
        refreshImage();
        updatePreferredSize();
        repaint();
    }

    public void refreshImage() {
        if (model != null) { displayImage = model.toBufferedImage(); repaint(); }
    }

    // ─── Render ──────────────────────────────────────────────────────────────

    @Override
    protected void paintComponent(Graphics g) {
        super.paintComponent(g);
        Graphics2D g2 = (Graphics2D) g;
        if (displayImage != null) {
            g2.setRenderingHint(RenderingHints.KEY_INTERPOLATION,
                zoomScale >= 1.0
                    ? RenderingHints.VALUE_INTERPOLATION_NEAREST_NEIGHBOR
                    : RenderingHints.VALUE_INTERPOLATION_BILINEAR);
            g2.drawImage(displayImage, 0, 0,
                (int)(displayImage.getWidth() * zoomScale),
                (int)(displayImage.getHeight() * zoomScale), null);
        }

        if (hasSelection) {
            int sx = toScreenX(Math.min(selX1, selX2)), sy = toScreenY(Math.min(selY1, selY2));
            int sw = toScreenX(Math.abs(selX2 - selX1)), sh = toScreenY(Math.abs(selY2 - selY1));
            g2.setColor(new Color(0, 120, 215, 80)); g2.fillRect(sx, sy, sw, sh);
            g2.setColor(new Color(0, 120, 215));
            g2.setStroke(new BasicStroke(1, BasicStroke.CAP_BUTT, BasicStroke.JOIN_BEVEL,
                0, new float[]{4}, 0));
            g2.drawRect(sx, sy, sw, sh);
        }

        g2.setStroke(new BasicStroke(1));
        for (Map.Entry<String, int[]> entry : remoteCursors.entrySet()) {
            int[] pos = entry.getValue();
            if (pos[2] == 0) continue;
            Color c = userColors.computeIfAbsent(entry.getKey(), k -> {
                Color cc = cursorColors[colorIndex % cursorColors.length]; colorIndex++; return cc;
            });
            int cx = toScreenX(pos[0]), cy = toScreenY(pos[1]);
            g2.setColor(c);
            g2.drawLine(cx - 8, cy, cx + 8, cy);
            g2.drawLine(cx, cy - 8, cx, cy + 8);
            g2.setFont(new Font("SansSerif", Font.PLAIN, 10));
            g2.drawString(entry.getKey(), cx + 10, cy - 4);
        }
    }

    public void updateRemoteCursor(String username, int x, int y, boolean visible) {
        remoteCursors.put(username, new int[]{x, y, visible ? 1 : 0});
        repaint();
    }

    public void removeRemoteCursor(String username) {
        remoteCursors.remove(username);
        userColors.remove(username);
        repaint();
    }

    // ─── Kopyala / Kes ───────────────────────────────────────────────────────

    public void copySelection() {
        if (!hasSelection || model == null) return;
        int minX = Math.min(selX1, selX2), minY = Math.min(selY1, selY2);
        int maxX = Math.max(selX1, selX2), maxY = Math.max(selY1, selY2);
        byte[] data = model.extractRegion(minX, minY, maxX, maxY);
        mainFrame.setClipboard(data, maxX - minX + 1, maxY - minY + 1);
    }

    public void cutSelection() {
        copySelection();
        if (hasSelection) {
            applyAndSendErase(selX1, selY1, selX2, selY2);
            hasSelection = false;
            refreshImage();
        }
    }

    // ─── Delta gönderim yardımcıları ─────────────────────────────────────────

    private String getColor() {
        Color c = mainFrame.getToolBar().getSelectedColor();
        return String.format("#%02X%02X%02X%02X", c.getRed(), c.getGreen(), c.getBlue(), c.getAlpha());
    }
    private int getThickness() { return mainFrame.getToolBar().getThickness(); }
    private boolean getFilled() { return mainFrame.getToolBar().isFilled(); }

    private void applyAndSendPutPixel(int x, int y) {
        int[] c = CanvasModel.parseColor(getColor());
        model.setPixel(x, y, c[0], c[1], c[2], c[3]);
        refreshImage();
        mainFrame.sendDelta("operation=put_pixel;x=" + x + ";y=" + y + ";color=" + getColor());
    }

    private void applyAndSendLine(int x1, int y1, int x2, int y2) {
        int t = getThickness();
        model.drawLine(x1, y1, x2, y2, CanvasModel.parseColor(getColor()), t);
        mainFrame.sendDelta("operation=draw_line;x1=" + x1 + ";y1=" + y1 +
            ";x2=" + x2 + ";y2=" + y2 + ";color=" + getColor() + ";thickness=" + t);
    }

    private void applyAndSendRect(int x1, int y1, int x2, int y2) {
        int t = getThickness(); boolean f = getFilled();
        model.drawRect(x1, y1, x2, y2, CanvasModel.parseColor(getColor()), t, f);
        mainFrame.sendDelta("operation=draw_rect;x1=" + x1 + ";y1=" + y1 +
            ";x2=" + x2 + ";y2=" + y2 + ";color=" + getColor() +
            ";thickness=" + t + ";filled=" + f);
    }

    private void applyAndSendEllipse(int x1, int y1, int x2, int y2) {
        int t = getThickness(); boolean f = getFilled();
        model.drawEllipse(x1, y1, x2, y2, CanvasModel.parseColor(getColor()), t, f);
        mainFrame.sendDelta("operation=draw_ellipse;x1=" + x1 + ";y1=" + y1 +
            ";x2=" + x2 + ";y2=" + y2 + ";color=" + getColor() +
            ";thickness=" + t + ";filled=" + f);
    }

    private void applyAndSendErase(int x1, int y1, int x2, int y2) {
        model.erase(x1, y1, x2, y2);
        mainFrame.sendDelta("operation=erase;x1=" + x1 + ";y1=" + y1 +
            ";x2=" + x2 + ";y2=" + y2);
    }

    private void applyAndSendFill(int x, int y) {
        model.floodFill(x, y, CanvasModel.parseColor(getColor()));
        refreshImage();
        mainFrame.sendDelta("operation=fill;x=" + x + ";y=" + y + ";color=" + getColor());
    }

    private void applyAndSendSelect(int x1, int y1, int x2, int y2) {
        mainFrame.sendDelta("operation=select;x1=" + x1 + ";y1=" + y1 +
            ";x2=" + x2 + ";y2=" + y2);
    }

    private void applyAndSendPaste(int targetX, int targetY) {
        byte[] clipData = mainFrame.getClipboardData();
        if (clipData == null) return;
        int cw = mainFrame.getClipboardWidth(), ch = mainFrame.getClipboardHeight();
        model.paste(targetX, targetY, cw, ch, clipData);
        refreshImage();
        // Pano verisi params string'inde Base64 olarak taşınır (DeltaProcessor uyumluluğu)
        String b64 = Base64.getEncoder().encodeToString(clipData);
        mainFrame.sendDelta("operation=paste;target_x=" + targetX + ";target_y=" + targetY +
            ";clipboard_width=" + cw + ";clipboard_height=" + ch + ";clipboard_data=" + b64);
    }
}
