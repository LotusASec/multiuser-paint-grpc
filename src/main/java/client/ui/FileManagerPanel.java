package client.ui;

import client.model.FileEntry;
import generated.paint.FileInfo;

import javax.swing.*;
import javax.swing.filechooser.FileNameExtensionFilter;
import javax.swing.table.DefaultTableModel;
import java.awt.*;
import java.io.File;
import java.io.IOException;
import java.nio.file.Files;
import java.util.ArrayList;
import java.util.List;

/**
 * Dosya yöneticisi paneli. Proje 2'de:
 *  - updateFileList protobuf FileInfo listesi alır (Map yerine)
 *  - uploadImage ham byte[] gönderir (Base64 yok)
 */
public class FileManagerPanel extends JPanel {

    private final MainFrame mainFrame;
    private final DefaultTableModel tableModel;
    private final JTable fileTable;
    private final List<FileEntry> files = new ArrayList<>();

    public FileManagerPanel(MainFrame mainFrame) {
        this.mainFrame = mainFrame;
        setLayout(new BorderLayout(10, 10));
        setBorder(BorderFactory.createEmptyBorder(10, 10, 10, 10));

        JPanel titleBar = new JPanel(new BorderLayout());
        JLabel title = new JLabel("Dosya Yöneticisi");
        title.setFont(new Font("SansSerif", Font.BOLD, 18));
        titleBar.add(title, BorderLayout.WEST);

        JButton logoutBtn = new JButton("Çıkış");
        logoutBtn.addActionListener(e -> {
            mainFrame.sendLogout();
            mainFrame.showLogin();
        });
        titleBar.add(logoutBtn, BorderLayout.EAST);
        add(titleBar, BorderLayout.NORTH);

        String[] columns = {"Dosya Adı", "Sahip", "Paylaşılan", "Dosya ID"};
        tableModel = new DefaultTableModel(columns, 0) {
            @Override public boolean isCellEditable(int row, int col) { return false; }
        };
        fileTable = new JTable(tableModel);
        fileTable.setSelectionMode(ListSelectionModel.SINGLE_SELECTION);
        fileTable.setRowHeight(24);
        fileTable.getColumnModel().getColumn(3).setPreferredWidth(100);
        add(new JScrollPane(fileTable), BorderLayout.CENTER);

        JPanel btnPanel = new JPanel(new FlowLayout(FlowLayout.LEFT, 8, 4));

        JButton createBtn  = new JButton("Yeni Dosya");  createBtn.addActionListener(e -> showCreateDialog());
        JButton openBtn    = new JButton("Aç");           openBtn.addActionListener(e -> openSelectedFile());
        JButton deleteBtn  = new JButton("Sil");          deleteBtn.addActionListener(e -> deleteSelectedFile());
        JButton shareBtn   = new JButton("Paylaş");       shareBtn.addActionListener(e -> shareSelectedFile());
        JButton revokeBtn  = new JButton("Yetkiyi Kaldır"); revokeBtn.addActionListener(e -> revokeSelectedFile());
        JButton uploadBtn  = new JButton("Yükle");        uploadBtn.addActionListener(e -> uploadImage());
        JButton refreshBtn = new JButton("Yenile");       refreshBtn.addActionListener(e -> mainFrame.requestFileList());

        btnPanel.add(createBtn); btnPanel.add(openBtn); btnPanel.add(deleteBtn);
        btnPanel.add(shareBtn);  btnPanel.add(revokeBtn); btnPanel.add(uploadBtn);
        btnPanel.add(refreshBtn);
        add(btnPanel, BorderLayout.SOUTH);

        fileTable.addMouseListener(new java.awt.event.MouseAdapter() {
            @Override
            public void mouseClicked(java.awt.event.MouseEvent e) {
                if (e.getClickCount() == 2) openSelectedFile();
            }
        });
    }

    /**
     * Protobuf ListFilesResponse.getFilesList() ile gelen listeyi tabloya yükler.
     */
    public void updateFileList(List<FileInfo> fileInfos) {
        files.clear();
        tableModel.setRowCount(0);

        for (FileInfo fi : fileInfos) {
            String sw = fi.getSharedWith();
            String[] sharedArr = sw.isEmpty() ? new String[0] : sw.split(",");
            FileEntry fe = new FileEntry(
                fi.getFileId(),
                fi.getFileName(),
                fi.getOwner(),
                sharedArr
            );
            files.add(fe);
            tableModel.addRow(new Object[]{
                fe.getName(), fe.getOwner(), fe.getSharedWithString(), fe.getId()
            });
        }
    }

    private FileEntry getSelectedFile() {
        int row = fileTable.getSelectedRow();
        if (row < 0 || row >= files.size()) {
            JOptionPane.showMessageDialog(this, "Lütfen bir dosya seçin.");
            return null;
        }
        return files.get(row);
    }

    private void openSelectedFile() {
        FileEntry fe = getSelectedFile();
        if (fe == null) return;
        mainFrame.setOpenFileName(fe.getName());
        mainFrame.sendOpenFile(fe.getId());
    }

    private void deleteSelectedFile() {
        FileEntry fe = getSelectedFile();
        if (fe == null) return;
        int confirm = JOptionPane.showConfirmDialog(this,
            "'" + fe.getName() + "' dosyasını silmek istediğinize emin misiniz?",
            "Dosya Sil", JOptionPane.YES_NO_OPTION);
        if (confirm == JOptionPane.YES_OPTION) mainFrame.sendDeleteFile(fe.getId());
    }

    private void shareSelectedFile() {
        FileEntry fe = getSelectedFile();
        if (fe == null) return;
        String targetUser = JOptionPane.showInputDialog(this,
            "Yetki verilecek kullanıcı adı:", "Dosya Paylaş", JOptionPane.PLAIN_MESSAGE);
        if (targetUser != null && !targetUser.trim().isEmpty())
            mainFrame.sendGrantAccess(fe.getId(), targetUser.trim());
    }

    private void revokeSelectedFile() {
        FileEntry fe = getSelectedFile();
        if (fe == null) return;
        String targetUser = JOptionPane.showInputDialog(this,
            "Yetkisi kaldırılacak kullanıcı adı:", "Yetkiyi Kaldır", JOptionPane.PLAIN_MESSAGE);
        if (targetUser != null && !targetUser.trim().isEmpty())
            mainFrame.sendRevokeAccess(fe.getId(), targetUser.trim());
    }

    private void showCreateDialog() {
        JTextField nameField      = new JTextField("Yeni Dosya");
        JSpinner widthSpinner     = new JSpinner(new SpinnerNumberModel(800, 1, 4096, 100));
        JSpinner heightSpinner    = new JSpinner(new SpinnerNumberModel(600, 1, 4096, 100));

        JPanel panel = new JPanel(new GridLayout(3, 2, 5, 5));
        panel.add(new JLabel("Dosya Adı:")); panel.add(nameField);
        panel.add(new JLabel("Genişlik:")); panel.add(widthSpinner);
        panel.add(new JLabel("Yükseklik:")); panel.add(heightSpinner);

        int result = JOptionPane.showConfirmDialog(this, panel,
            "Yeni Dosya Oluştur", JOptionPane.OK_CANCEL_OPTION);
        if (result == JOptionPane.OK_OPTION) {
            String name = nameField.getText().trim();
            if (!name.isEmpty())
                mainFrame.sendCreateFile(name, (int) widthSpinner.getValue(), (int) heightSpinner.getValue());
        }
    }

    private void uploadImage() {
        JFileChooser chooser = new JFileChooser();
        chooser.setDialogTitle("Resim Yükle");
        chooser.setFileFilter(new FileNameExtensionFilter(
            "Resim Dosyaları (PNG, BMP, JPEG)", "png", "bmp", "jpg", "jpeg"));
        chooser.setAcceptAllFileFilterUsed(false);

        if (chooser.showOpenDialog(this) != JFileChooser.APPROVE_OPTION) return;

        File file = chooser.getSelectedFile();
        String fileName = file.getName();
        String lower = fileName.toLowerCase();
        String mimeType;
        if      (lower.endsWith(".png"))  mimeType = "image/png";
        else if (lower.endsWith(".bmp"))  mimeType = "image/bmp";
        else if (lower.endsWith(".jpg") || lower.endsWith(".jpeg")) mimeType = "image/jpeg";
        else {
            JOptionPane.showMessageDialog(this,
                "Desteklenmeyen dosya biçimi.", "Hata", JOptionPane.ERROR_MESSAGE);
            return;
        }

        try {
            java.awt.image.BufferedImage img = javax.imageio.ImageIO.read(file);
            if (img == null) {
                JOptionPane.showMessageDialog(this,
                    "Seçilen dosya desteklenmeyen veya geçersiz bir resim formatında.\n" +
                    "Lütfen gerçek bir PNG veya JPEG formatına dönüştürüp tekrar deneyin.",
                    "Desteklenmeyen Resim Biçimi", JOptionPane.ERROR_MESSAGE);
                return;
            }
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this,
                "Resim dosyası doğrulanamadı: " + ex.getMessage(), "Hata", JOptionPane.ERROR_MESSAGE);
            return;
        }

        try {
            byte[] raw = Files.readAllBytes(file.toPath());
            String baseName = fileName;
            int dot = baseName.lastIndexOf('.');
            if (dot > 0) baseName = baseName.substring(0, dot);

            // gRPC: raw byte[] gönder (TCP sürümündeki Base64 kodlaması yok)
            mainFrame.sendUploadFile(baseName, mimeType, raw);
        } catch (IOException ex) {
            JOptionPane.showMessageDialog(this,
                "Dosya okunamadı: " + ex.getMessage(), "Hata", JOptionPane.ERROR_MESSAGE);
        }
    }
}
