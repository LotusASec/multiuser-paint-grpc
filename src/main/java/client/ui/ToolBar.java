package client.ui;

import javax.imageio.ImageIO;
import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import java.awt.*;
import java.io.File;
import java.util.Enumeration;

/**
 * Toolbar with drawing tool selector, color picker, thickness, fill toggle,
 * and zoom controls.
 */
public class ToolBar extends JToolBar {

    private final ButtonGroup toolGroup;
    private final JSpinner thicknessSpinner;
    private final JCheckBox filledCheckbox;
    private Color selectedColor = Color.BLACK;
    private final JPanel colorPreview;
    private final JLabel zoomLabel;
    private final MainFrame mainFrame;

    private static final String[][] TOOLS = {
        {"put_pixel", "Piksel"},
        {"draw_line", "Çizgi"},
        {"draw_rect", "Dikdörtgen"},
        {"draw_ellipse", "Elips"},
        {"erase", "Sil"},
        {"fill", "Doldur"},
        {"select", "Seç"},
        {"paste", "Yapıştır"},
    };

    public ToolBar(MainFrame mainFrame) {
        this.mainFrame = mainFrame;
        setFloatable(false);
        setBorder(BorderFactory.createEmptyBorder(2, 4, 2, 4));

        toolGroup = new ButtonGroup();

        for (String[] tool : TOOLS) {
            JToggleButton btn = new JToggleButton(tool[1]);
            btn.setActionCommand(tool[0]);
            btn.setFocusPainted(false);
            btn.setMargin(new Insets(2, 6, 2, 6));
            toolGroup.add(btn);
            add(btn);
        }

        // Select first tool by default
        Enumeration<AbstractButton> buttons = toolGroup.getElements();
        if (buttons.hasMoreElements()) buttons.nextElement().setSelected(true);

        addSeparator();

        // Color picker
        colorPreview = new JPanel();
        colorPreview.setBackground(selectedColor);
        colorPreview.setPreferredSize(new Dimension(24, 24));
        colorPreview.setBorder(BorderFactory.createLineBorder(Color.GRAY));
        colorPreview.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        colorPreview.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                Color c = JColorChooser.showDialog(ToolBar.this, "Renk Seç", selectedColor);
                if (c != null) {
                    selectedColor = c;
                    colorPreview.setBackground(c);
                }
            }
        });
        add(new JLabel(" Renk: "));
        add(colorPreview);

        addSeparator();

        // Thickness
        add(new JLabel(" Kalınlık: "));
        thicknessSpinner = new JSpinner(new SpinnerNumberModel(1, 1, 50, 1));
        thicknessSpinner.setMaximumSize(new Dimension(60, 28));
        add(thicknessSpinner);

        addSeparator();

        // Filled toggle
        filledCheckbox = new JCheckBox("Dolu");
        add(filledCheckbox);

        addSeparator();

        // Cut/Copy/Paste buttons
        JButton copyBtn = new JButton("Kopyala");
        copyBtn.setMargin(new Insets(2, 6, 2, 6));
        copyBtn.addActionListener(e -> {
            if (mainFrame.getCanvasModel() != null) {
                findCanvasPanel(mainFrame.getContentPane()).copySelection();
            }
        });

        JButton cutBtn = new JButton("Kes");
        cutBtn.setMargin(new Insets(2, 6, 2, 6));
        cutBtn.addActionListener(e -> {
            findCanvasPanel(mainFrame.getContentPane()).cutSelection();
        });

        add(cutBtn);
        add(copyBtn);

        addSeparator();

        // ========== Zoom controls ==========
        JButton zoomOutBtn = new JButton("−");
        zoomOutBtn.setToolTipText("Uzaklaştır");
        zoomOutBtn.setMargin(new Insets(2, 6, 2, 6));
        zoomOutBtn.setFocusPainted(false);
        zoomOutBtn.addActionListener(e -> {
            CanvasPanel cp = mainFrame.getCanvasPanel();
            if (cp != null) cp.zoomOut();
        });

        JButton zoomInBtn = new JButton("+");
        zoomInBtn.setToolTipText("Yakınlaştır");
        zoomInBtn.setMargin(new Insets(2, 6, 2, 6));
        zoomInBtn.setFocusPainted(false);
        zoomInBtn.addActionListener(e -> {
            CanvasPanel cp = mainFrame.getCanvasPanel();
            if (cp != null) cp.zoomIn();
        });

        zoomLabel = new JLabel(" 100% ");
        zoomLabel.setFont(new Font("SansSerif", Font.PLAIN, 12));
        zoomLabel.setToolTipText("Yakınlaştırma düzeyi (sıfırlamak için tıklayın)");
        zoomLabel.setCursor(Cursor.getPredefinedCursor(Cursor.HAND_CURSOR));
        zoomLabel.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                CanvasPanel cp = mainFrame.getCanvasPanel();
                if (cp != null) cp.zoomReset();
            }
        });

        add(new JLabel(" Zoom: "));
        add(zoomOutBtn);
        add(zoomLabel);
        add(zoomInBtn);

        addSeparator();

        // Download (export) button
        JButton downloadBtn = new JButton("İndir");
        downloadBtn.setToolTipText("Tuvali PNG olarak kaydet");
        downloadBtn.setMargin(new Insets(2, 6, 2, 6));
        downloadBtn.setFocusPainted(false);
        downloadBtn.addActionListener(e -> exportCanvas());
        add(downloadBtn);
    }

    private CanvasPanel findCanvasPanel(Container container) {
        for (Component c : container.getComponents()) {
            if (c instanceof CanvasPanel) return (CanvasPanel) c;
            if (c instanceof Container) {
                CanvasPanel found = findCanvasPanel((Container) c);
                if (found != null) return found;
            }
        }
        return null;
    }

    /** Called by MainFrame when zoom level changes. */
    public void updateZoomLabel(double scale) {
        int pct = (int) Math.round(scale * 100);
        zoomLabel.setText(" " + pct + "% ");
    }

    public String getSelectedTool() {
        ButtonModel model = toolGroup.getSelection();
        return model != null ? model.getActionCommand() : "put_pixel";
    }

    public Color getSelectedColor() {
        return selectedColor;
    }

    public int getThickness() {
        return (int) thicknessSpinner.getValue();
    }

    public boolean isFilled() {
        return filledCheckbox.isSelected();
    }

    private void exportCanvas() {
        client.model.CanvasModel model = mainFrame.getCanvasModel();
        if (model == null) {
            JOptionPane.showMessageDialog(this, "Açık bir dosya yok.", "Hata", JOptionPane.WARNING_MESSAGE);
            return;
        }

        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Tuvali Kaydet");
        chooser.setFileFilter(new FileNameExtensionFilter("PNG Resim", "png"));
        chooser.setSelectedFile(new File("canvas.png"));

        int ret = chooser.showSaveDialog(mainFrame);
        if (ret != JFileChooser.APPROVE_OPTION) return;

        File file = chooser.getSelectedFile();
        if (!file.getName().toLowerCase().endsWith(".png")) {
            file = new File(file.getAbsolutePath() + ".png");
        }

        try {
            java.awt.image.BufferedImage img = model.toBufferedImage();
            ImageIO.write(img, "png", file);
            JOptionPane.showMessageDialog(mainFrame,
                "Tuval başarıyla kaydedildi:\n" + file.getAbsolutePath(),
                "Başarılı", JOptionPane.INFORMATION_MESSAGE);
        } catch (Exception ex) {
            JOptionPane.showMessageDialog(mainFrame,
                "Kayıt hatası: " + ex.getMessage(), "Hata", JOptionPane.ERROR_MESSAGE);
        }
    }
}
