package client.ui;

import client.model.CanvasModel;
import client.model.FileEntry;
import client.model.SessionInfo;
import client.net.GrpcConnection;
import client.net.GrpcConnection.CanvasEventHandler;
import client.util.HashUtil;
import generated.paint.*;
import io.grpc.StatusRuntimeException;

import javax.swing.*;
import java.awt.*;
import java.util.List;

/**
 * Ana uygulama penceresi. gRPC versiyonunda:
 *  - MessageListener.MessageHandler implement etmez (artık callback yok).
 *  - Unary çağrılar SwingWorker ile arka planda çağrılır.
 *  - Broadcast olayları CanvasEventHandler ile alınır (server-streaming).
 */
public class MainFrame extends JFrame implements CanvasEventHandler {

    private static final String PANEL_LOGIN  = "login";
    private static final String PANEL_FILES  = "files";
    private static final String PANEL_EDITOR = "editor";

    private final GrpcConnection connection;
    private final CardLayout cardLayout;
    private final JPanel contentPanel;
    private final JLabel statusLabel;

    private final LoginPanel loginPanel;
    private final FileManagerPanel fileManagerPanel;
    private CanvasPanel canvasPanel;
    private ToolBar toolBar;
    private UserListPanel userListPanel;
    private JPanel editorPanel;

    private SessionInfo session;
    private CanvasModel canvasModel;
    private String openFileId;
    private String openFileName;

    // Pano (copy-paste)
    private byte[] clipboardData;
    private int clipboardWidth, clipboardHeight;

    // Heartbeat
    private Timer heartbeatTimer;
    private volatile boolean expectingDisconnect = false;

    public MainFrame(GrpcConnection connection) {
        super("Multi-User Paint — gRPC");
        this.connection = connection;

        setDefaultCloseOperation(JFrame.EXIT_ON_CLOSE);
        setSize(1200, 800);
        setMinimumSize(new Dimension(900, 600));
        setLocationRelativeTo(null);

        statusLabel = new JLabel(" Bağlı");
        statusLabel.setBorder(BorderFactory.createEmptyBorder(2, 8, 2, 8));

        cardLayout   = new CardLayout();
        contentPanel = new JPanel(cardLayout);

        loginPanel       = new LoginPanel(this);
        fileManagerPanel = new FileManagerPanel(this);
        editorPanel      = buildEditorPanel();

        contentPanel.add(loginPanel,       PANEL_LOGIN);
        contentPanel.add(fileManagerPanel, PANEL_FILES);
        contentPanel.add(editorPanel,      PANEL_EDITOR);

        add(contentPanel, BorderLayout.CENTER);
        add(statusLabel,  BorderLayout.SOUTH);

        showLogin();
    }

    private JPanel buildEditorPanel() {
        JPanel panel = new JPanel(new BorderLayout());
        toolBar      = new ToolBar(this);
        userListPanel = new UserListPanel();
        canvasPanel  = new CanvasPanel(this);

        JScrollPane scroll = new JScrollPane(canvasPanel);
        scroll.getHorizontalScrollBar().setUnitIncrement(16);
        scroll.getVerticalScrollBar().setUnitIncrement(16);

        JButton backBtn = new JButton("◀ Dosyalar");
        backBtn.addActionListener(e -> closeCurrentFile());
        JPanel topBar = new JPanel(new BorderLayout());
        topBar.add(backBtn, BorderLayout.WEST);
        topBar.add(toolBar, BorderLayout.CENTER);

        panel.add(topBar,      BorderLayout.NORTH);
        panel.add(scroll,      BorderLayout.CENTER);
        panel.add(userListPanel, BorderLayout.EAST);
        return panel;
    }

    // ─── Navigasyon ──────────────────────────────────────────────────────────

    public void showLogin() {
        cardLayout.show(contentPanel, PANEL_LOGIN);
        setTitle("Multi-User Paint — Giriş");
    }

    public void showFileManager() {
        cardLayout.show(contentPanel, PANEL_FILES);
        setTitle("Multi-User Paint — " + (session != null ? session.getDisplayName() : ""));
        requestFileList();
    }

    public void showEditor(String fileId, String fileName) {
        this.openFileId   = fileId;
        this.openFileName = fileName;
        cardLayout.show(contentPanel, PANEL_EDITOR);
        setTitle("Multi-User Paint — " + fileName);
    }

    // ─── Kayıt / Giriş ───────────────────────────────────────────────────────

    public void sendRegister(String username, String password, String displayName) {
        String hash = HashUtil.sha256(password);
        new Thread(() -> {
            try {
                RegisterResponse resp = connection.register(username, hash, displayName);
                SwingUtilities.invokeLater(() -> {
                    if (resp.getSuccess()) {
                        loginPanel.showMessage("Kayıt başarılı! Giriş yapabilirsiniz.", false);
                        loginPanel.switchToLogin();
                    } else {
                        loginPanel.showMessage(resp.getMessage(), true);
                    }
                });
            } catch (StatusRuntimeException e) {
                SwingUtilities.invokeLater(() ->
                    loginPanel.showMessage("Hata: " + e.getStatus().getDescription(), true));
            }
        }, "Register").start();
    }

    public void sendLogin(String username, String password) {
        String hash = HashUtil.sha256(password);
        new Thread(() -> {
            try {
                LoginResponse resp = connection.login(username, hash);
                SwingUtilities.invokeLater(() -> {
                    if (resp.getSuccess()) {
                        session = new SessionInfo(resp.getSessionId(), username, resp.getDisplayName());
                        startHeartbeat();
                        showFileManager();
                        statusLabel.setText(" Bağlı — " + resp.getDisplayName());
                    } else {
                        loginPanel.showMessage(resp.getMessage(), true);
                    }
                });
            } catch (StatusRuntimeException e) {
                SwingUtilities.invokeLater(() ->
                    loginPanel.showMessage("Bağlantı hatası: " + e.getStatus().getDescription(), true));
            }
        }, "Login").start();
    }

    public void sendLogout() {
        expectingDisconnect = true;
        stopHeartbeat();
        new Thread(() -> {
            try { connection.logout(); } catch (Exception ignored) {}
        }).start();
        session = null;
        openFileId = null;
        canvasModel = null;
    }

    // ─── Dosya işlemleri ─────────────────────────────────────────────────────

    public void requestFileList() {
        new Thread(() -> {
            try {
                ListFilesResponse resp = connection.listFiles();
                SwingUtilities.invokeLater(() -> fileManagerPanel.updateFileList(resp.getFilesList()));
            } catch (StatusRuntimeException e) {
                SwingUtilities.invokeLater(() ->
                    statusLabel.setText(" Dosya listesi alınamadı: " + e.getStatus().getDescription()));
            }
        }, "ListFiles").start();
    }

    public void sendCreateFile(String filename, int width, int height) {
        new Thread(() -> {
            try {
                CreateFileResponse resp = connection.createFile(filename, width, height);
                SwingUtilities.invokeLater(() -> {
                    if (resp.getSuccess()) requestFileList();
                    else statusLabel.setText(" Hata: " + resp.getMessage());
                });
            } catch (StatusRuntimeException e) {
                SwingUtilities.invokeLater(() ->
                    statusLabel.setText(" Dosya oluşturulamadı: " + e.getStatus().getDescription()));
            }
        }, "CreateFile").start();
    }

    public void sendDeleteFile(String fileId) {
        new Thread(() -> {
            try {
                connection.deleteFile(fileId);
                SwingUtilities.invokeLater(this::requestFileList);
            } catch (StatusRuntimeException e) {
                SwingUtilities.invokeLater(() ->
                    statusLabel.setText(" Silme hatası: " + e.getStatus().getDescription()));
            }
        }, "DeleteFile").start();
    }

    public void sendGrantAccess(String fileId, String targetUser) {
        new Thread(() -> {
            try {
                connection.grantAccess(fileId, targetUser);
                SwingUtilities.invokeLater(() -> {
                    statusLabel.setText(" Yetki verildi: " + targetUser);
                    requestFileList();
                });
            } catch (StatusRuntimeException e) {
                SwingUtilities.invokeLater(() ->
                    statusLabel.setText(" Yetki hatası: " + e.getStatus().getDescription()));
            }
        }, "GrantAccess").start();
    }

    public void sendRevokeAccess(String fileId, String targetUser) {
        new Thread(() -> {
            try {
                connection.revokeAccess(fileId, targetUser);
                SwingUtilities.invokeLater(() -> {
                    statusLabel.setText(" Yetki kaldırıldı: " + targetUser);
                    requestFileList();
                });
            } catch (StatusRuntimeException e) {
                SwingUtilities.invokeLater(() ->
                    statusLabel.setText(" Yetki kaldırma hatası: " + e.getStatus().getDescription()));
            }
        }, "RevokeAccess").start();
    }

    public void sendUploadFile(String filename, String mimeType, byte[] imageBytes) {
        new Thread(() -> {
            try {
                UploadFileResponse resp = connection.uploadFile(filename, imageBytes, mimeType);
                SwingUtilities.invokeLater(() -> {
                    if (resp.getSuccess()) requestFileList();
                    else statusLabel.setText(" Yükleme hatası: " + resp.getMessage());
                });
            } catch (StatusRuntimeException e) {
                SwingUtilities.invokeLater(() ->
                    statusLabel.setText(" Yükleme hatası: " + e.getStatus().getDescription()));
            }
        }, "UploadFile").start();
    }

    public void sendOpenFile(String fileId) {
        new Thread(() -> {
            try {
                OpenFileResponse resp = connection.openFile(fileId);
                if (!resp.getSuccess()) {
                    SwingUtilities.invokeLater(() ->
                        statusLabel.setText(" Dosya açılamadı: " + resp.getMessage()));
                    return;
                }

                int width   = resp.getWidth();
                int height  = resp.getHeight();
                int lastSeq = resp.getLastSeq();
                byte[] canvasBytes = resp.getCanvasData().toByteArray();

                CanvasModel model = new CanvasModel(width, height);
                model.loadFromBytes(canvasBytes, width, height, lastSeq);

                SwingUtilities.invokeLater(() -> {
                    canvasModel = model;
                    canvasPanel.setCanvasModel(canvasModel);

                    userListPanel.clear();
                    String activeUsers = resp.getActiveUsers();
                    if (!activeUsers.isEmpty()) {
                        for (String u : activeUsers.split(",")) {
                            if (!u.trim().isEmpty()) userListPanel.addUser(u.trim());
                        }
                    }

                    showEditor(fileId, openFileName != null ? openFileName : fileId);
                    statusLabel.setText(" Dosya açıldı — Seq=" + lastSeq);
                });

                // Dosya aboneliği (server-streaming)
                connection.subscribeToFile(fileId, this);

            } catch (StatusRuntimeException e) {
                SwingUtilities.invokeLater(() ->
                    statusLabel.setText(" Dosya açma hatası: " + e.getStatus().getDescription()));
            }
        }, "OpenFile").start();
    }

    public void sendCloseFile() {
        if (openFileId == null) return;
        String fid = openFileId;
        new Thread(() -> connection.closeFile(fid), "CloseFile").start();
        openFileId = null;
        canvasModel = null;
        userListPanel.clear();
        showFileManager();
    }

    // ─── Delta / imleç ───────────────────────────────────────────────────────

    /**
     * CanvasPanel'den çağrılır. Body: "key=val;key=val" formatı (Proje 1 ile aynı).
     * İlk token operation= değeridir.
     */
    public void sendDelta(String body) {
        if (canvasModel == null || openFileId == null) return;
        // operation= ilk alan
        String operation = "";
        String params = body;
        int semi = body.indexOf(';');
        String firstPart = semi < 0 ? body : body.substring(0, semi);
        if (firstPart.startsWith("operation=")) {
            operation = firstPart.substring("operation=".length());
            params = semi < 0 ? "" : body.substring(semi + 1);
        }
        String fid  = openFileId;
        String op   = operation;
        String prms = params;
        new Thread(() -> {
            try {
                DeltaAck ack = connection.sendDelta(fid, op, prms);
                if (ack.getSuccess()) {
                    SwingUtilities.invokeLater(() -> {
                        if (canvasModel != null && ack.getServerSeq() > canvasModel.getCurrentSeq()) {
                            canvasModel.setCurrentSeq(ack.getServerSeq());
                        }
                    });
                }
            } catch (Exception ignored) {}
        }, "SendDelta").start();
    }

    public void sendCursorUpdate(int x, int y, boolean visible) {
        if (openFileId == null || session == null) return;
        String fid = openFileId;
        new Thread(() -> connection.updateCursor(fid, x, y, visible), "Cursor").start();
    }

    public void sendCanvasSync() {
        if (openFileId == null) return;
        String fid = openFileId;
        new Thread(() -> {
            try {
                SyncCanvasResponse resp = connection.syncCanvas(fid);
                byte[] bytes = resp.getCanvasData().toByteArray();
                SwingUtilities.invokeLater(() -> {
                    if (canvasModel == null)
                        canvasModel = new CanvasModel(resp.getWidth(), resp.getHeight());
                    canvasModel.loadFromBytes(bytes, resp.getWidth(), resp.getHeight(), resp.getSeqNum());
                    canvasPanel.setCanvasModel(canvasModel);
                    canvasPanel.repaint();
                    statusLabel.setText(" Tuval eşitlendi (Seq=" + resp.getSeqNum() + ")");
                });
            } catch (Exception e) {
                SwingUtilities.invokeLater(() ->
                    statusLabel.setText(" Sync hatası: " + e.getMessage()));
            }
        }, "CanvasSync").start();
    }

    public void sendDeltaCatchup(int fromSeq) {
        if (openFileId == null) return;
        String fid = openFileId;
        new Thread(() -> {
            try {
                List<DeltaEntry> deltas = connection.catchupDeltas(fid, fromSeq);
                SwingUtilities.invokeLater(() -> {
                    int applied = 0;
                    for (DeltaEntry d : deltas) {
                        if (canvasModel != null && d.getSeqNum() > canvasModel.getCurrentSeq()) {
                            java.util.Map<String, String> fields = new java.util.LinkedHashMap<>();
                            fields.put("operation", d.getOperation());
                            for (String part : d.getParams().split(";")) {
                                int eq = part.indexOf('=');
                                if (eq > 0) fields.put(part.substring(0, eq), part.substring(eq + 1));
                            }
                            canvasModel.applyDelta(fields);
                            canvasModel.setCurrentSeq(d.getSeqNum());
                            applied++;
                        }
                    }
                    if (canvasPanel != null) canvasPanel.refreshImage();
                    statusLabel.setText(" Yakalama tamamlandı (" + applied + " delta)");
                });
            } catch (StatusRuntimeException e) {
                // Geçmiş mevcut değil — tam sync
                SwingUtilities.invokeLater(this::sendCanvasSync);
            }
        }, "Catchup").start();
    }

    // ─── CanvasEventHandler (server-streaming geri çağrılar) ─────────────────

    @Override
    public void onDelta(DeltaBroadcast delta) {
        SwingUtilities.invokeLater(() -> {
            if (canvasModel == null) return;
            int seq = delta.getSeqNum();
            if (seq <= canvasModel.getCurrentSeq()) return;

            java.util.Map<String, String> fields = new java.util.LinkedHashMap<>();
            fields.put("operation", delta.getOperation());
            for (String part : delta.getParams().split(";")) {
                int eq = part.indexOf('=');
                if (eq > 0) fields.put(part.substring(0, eq), part.substring(eq + 1));
            }
            canvasModel.applyDelta(fields);
            canvasModel.setCurrentSeq(seq);
            canvasPanel.refreshImage();
        });
    }

    @Override
    public void onCursor(CursorBroadcast cursor) {
        SwingUtilities.invokeLater(() ->
            canvasPanel.updateRemoteCursor(cursor.getUsername(),
                cursor.getX(), cursor.getY(), cursor.getVisible()));
    }

    @Override
    public void onUserPresence(UserPresence presence) {
        SwingUtilities.invokeLater(() -> {
            if (presence.getJoined()) {
                userListPanel.addUser(presence.getUsername());
            } else {
                userListPanel.removeUser(presence.getUsername());
                canvasPanel.removeRemoteCursor(presence.getUsername());
            }
        });
    }

    @Override
    public void onForceClose(ForceClose close) {
        SwingUtilities.invokeLater(() -> {
            openFileId = null;
            canvasModel = null;
            userListPanel.clear();
            showFileManager();
            JOptionPane.showMessageDialog(this,
                "Dosya zorla kapatıldı: " + close.getReason(),
                "Dosya Kapatıldı", JOptionPane.WARNING_MESSAGE);
        });
    }

    @Override
    public void onStreamError(Throwable t) {
        SwingUtilities.invokeLater(() -> {
            if (!expectingDisconnect) {
                statusLabel.setText(" Bağlantı hatası: " + t.getMessage());
            }
        });
    }

    @Override
    public void onStreamCompleted() {
        // Subscription normal şekilde kapandı
    }

    // ─── Heartbeat ────────────────────────────────────────────────────────────

    private void startHeartbeat() {
        stopHeartbeat();
        heartbeatTimer = new Timer(30000, e -> {
            if (session != null) new Thread(connection::ping, "Ping").start();
        });
        heartbeatTimer.start();
    }

    private void stopHeartbeat() {
        if (heartbeatTimer != null) { heartbeatTimer.stop(); heartbeatTimer = null; }
    }

    private void closeCurrentFile() {
        if (openFileId != null) sendCloseFile();
        else showFileManager();
    }

    // ─── Public erişimciler ───────────────────────────────────────────────────

    public SessionInfo getSession()    { return session; }
    public CanvasModel getCanvasModel() { return canvasModel; }
    public String getOpenFileId()      { return openFileId; }
    public ToolBar getToolBar()        { return toolBar; }
    public CanvasPanel getCanvasPanel() { return canvasPanel; }

    public void setClipboard(byte[] data, int w, int h) {
        clipboardData = data; clipboardWidth = w; clipboardHeight = h;
    }
    public byte[] getClipboardData()  { return clipboardData; }
    public int    getClipboardWidth() { return clipboardWidth; }
    public int    getClipboardHeight(){ return clipboardHeight; }

    public void setOpenFileName(String name) { this.openFileName = name; }

    public void onZoomChanged(double scale) {
        if (toolBar != null) toolBar.updateZoomLabel(scale);
    }
}
