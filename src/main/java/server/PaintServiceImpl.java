package server;

import auth.User;
import auth.UserStore;
import broadcast.BroadcastManager;
import com.google.protobuf.ByteString;
import delta.DeltaProcessor;
import delta.DeltaRecord;
import file.FileManager;
import file.PaintFile;
import generated.paint.*;
import io.grpc.Context;
import io.grpc.Status;
import io.grpc.stub.StreamObserver;
import session.Session;
import session.SessionManager;
import util.Config;
import util.Logger;

import java.awt.image.BufferedImage;
import java.io.ByteArrayInputStream;
import java.util.List;
import java.util.Map;

/**
 * Tüm gRPC RPC metotlarının implementasyonu.
 * ClientHandler FSM'inin yerini alır; her metot bağımsız çalışır,
 * oturum doğrulaması AuthInterceptor tarafından yapılır.
 */
public class PaintServiceImpl extends PaintServiceGrpc.PaintServiceImplBase {

    private static final String TAG = "PaintServiceImpl";

    private final SessionManager sessionManager;
    private final UserStore userStore;
    private final FileManager fileManager;
    private final BroadcastManager broadcastManager;

    public PaintServiceImpl(SessionManager sessionManager,
                             UserStore userStore,
                             FileManager fileManager,
                             BroadcastManager broadcastManager) {
        this.sessionManager = sessionManager;
        this.userStore = userStore;
        this.fileManager = fileManager;
        this.broadcastManager = broadcastManager;
    }

    // ─── AUTH ────────────────────────────────────────────────────────────────

    @Override
    public void register(RegisterRequest req, StreamObserver<RegisterResponse> out) {
        String username    = req.getUsername().trim();
        String passHash    = req.getPasswordHash().trim();
        String displayName = req.getDisplayName().trim();

        if (username.isEmpty() || passHash.isEmpty() || displayName.isEmpty()) {
            out.onNext(RegisterResponse.newBuilder()
                .setSuccess(false).setMessage("Tüm alanlar zorunlu").build());
            out.onCompleted();
            return;
        }

        boolean ok = userStore.register(username, passHash, displayName);
        out.onNext(RegisterResponse.newBuilder()
            .setSuccess(ok)
            .setMessage(ok ? "Kayıt başarılı" : "'" + username + "' kullanıcı adı zaten alınmış")
            .build());
        out.onCompleted();
        if (ok) Logger.info(TAG, "Yeni kullanıcı: " + username);
    }

    @Override
    public void login(LoginRequest req, StreamObserver<LoginResponse> out) {
        String username = req.getUsername().trim();
        String passHash = req.getPasswordHash().trim();

        User user = userStore.authenticate(username, passHash);
        if (user == null) {
            out.onNext(LoginResponse.newBuilder()
                .setSuccess(false).setMessage("Geçersiz kullanıcı adı veya şifre").build());
            out.onCompleted();
            return;
        }

        // Önceki oturumu sonlandır
        Session existing = sessionManager.getSessionByUsername(username);
        if (existing != null) {
            String openFileId = existing.getOpenFileId();
            if (openFileId != null) {
                PaintFile f = fileManager.getFile(openFileId);
                if (f != null) {
                    f.removeActiveUser(existing.getSessionId());
                    broadcastManager.broadcastUserLeft(openFileId, existing.getUsername());
                    fileManager.saveFileToDisk(f);
                }
                broadcastManager.sendForceClose(openFileId, existing.getUsername(), "duplicate_login");
                broadcastManager.removeSubscriber(openFileId, existing.getUsername());
            }
            sessionManager.destroySession(existing.getSessionId());
        }

        Session session = sessionManager.createSession(username);
        out.onNext(LoginResponse.newBuilder()
            .setSuccess(true)
            .setSessionId(session.getSessionId())
            .setDisplayName(user.getDisplayName())
            .setMessage("Giriş başarılı")
            .build());
        out.onCompleted();
        Logger.info(TAG, "Giriş: " + username + " → " + session.getSessionId());
    }

    @Override
    public void logout(Empty req, StreamObserver<Empty> out) {
        Session session = AuthInterceptor.SESSION_CONTEXT_KEY.get();
        if (session != null) {
            cleanupSession(session, "logout");
        }
        out.onNext(Empty.getDefaultInstance());
        out.onCompleted();
    }

    @Override
    public void ping(Empty req, StreamObserver<Empty> out) {
        // AuthInterceptor zaten lastPingTime günceller
        out.onNext(Empty.getDefaultInstance());
        out.onCompleted();
    }

    // ─── DOSYA YÖNETİMİ ──────────────────────────────────────────────────────

    @Override
    public void listFiles(Empty req, StreamObserver<ListFilesResponse> out) {
        Session session = session();
        List<PaintFile> files = fileManager.getFilesForUser(session.getUsername());

        ListFilesResponse.Builder resp = ListFilesResponse.newBuilder();
        for (PaintFile f : files) {
            StringBuilder shared = new StringBuilder();
            boolean first = true;
            for (String u : f.getAuthorizedUsers()) {
                if (u.equals(f.getOwner())) continue;
                if (!first) shared.append(',');
                shared.append(u);
                first = false;
            }
            resp.addFiles(FileInfo.newBuilder()
                .setFileId(f.getFileId())
                .setFileName(f.getFilename())
                .setOwner(f.getOwner())
                .setWidth(f.getCanvas().getWidth())
                .setHeight(f.getCanvas().getHeight())
                .setSharedWith(shared.toString())
                .build());
        }
        out.onNext(resp.build());
        out.onCompleted();
    }

    @Override
    public void createFile(CreateFileRequest req, StreamObserver<CreateFileResponse> out) {
        Session session = session();
        String filename = req.getFileName().trim();
        int width  = req.getWidth();
        int height = req.getHeight();

        if (filename.isEmpty()) {
            out.onNext(CreateFileResponse.newBuilder()
                .setSuccess(false).setMessage("Dosya adı boş olamaz").build());
            out.onCompleted();
            return;
        }
        if (width <= 0 || height <= 0 || width > Config.MAX_CANVAS_WIDTH || height > Config.MAX_CANVAS_HEIGHT) {
            out.onNext(CreateFileResponse.newBuilder()
                .setSuccess(false).setMessage("Geçersiz boyutlar").build());
            out.onCompleted();
            return;
        }

        PaintFile file = fileManager.createFile(filename, session.getUsername(), width, height);
        if (file == null) {
            out.onNext(CreateFileResponse.newBuilder()
                .setSuccess(false).setMessage("'" + filename + "' zaten var").build());
            out.onCompleted();
            return;
        }

        out.onNext(CreateFileResponse.newBuilder()
            .setSuccess(true).setFileId(file.getFileId()).setMessage("Dosya oluşturuldu").build());
        out.onCompleted();
    }

    @Override
    public void deleteFile(DeleteFileRequest req, StreamObserver<Empty> out) {
        Session session = session();
        PaintFile file = fileManager.getFile(req.getFileId());
        if (file == null) {
            out.onError(Status.NOT_FOUND.withDescription("Dosya bulunamadı").asRuntimeException());
            return;
        }
        if (!file.isOwner(session.getUsername())) {
            out.onError(Status.PERMISSION_DENIED.withDescription("Sadece sahip silebilir").asRuntimeException());
            return;
        }

        // Açık tüm kullanıcılara force-close gönder
        for (Session s : file.getActiveUsers().values()) {
            broadcastManager.sendForceClose(req.getFileId(), s.getUsername(), "file_deleted");
            s.setOpenFileId(null);
        }

        fileManager.deleteFile(req.getFileId());
        out.onNext(Empty.getDefaultInstance());
        out.onCompleted();
    }

    @Override
    public void grantAccess(AccessRequest req, StreamObserver<Empty> out) {
        Session session = session();
        PaintFile file = fileManager.getFile(req.getFileId());
        if (file == null) {
            out.onError(Status.NOT_FOUND.withDescription("Dosya bulunamadı").asRuntimeException());
            return;
        }
        if (!file.isOwner(session.getUsername())) {
            out.onError(Status.PERMISSION_DENIED.withDescription("Sadece sahip yetki verebilir").asRuntimeException());
            return;
        }
        if (!userStore.userExists(req.getTargetUser())) {
            out.onError(Status.NOT_FOUND.withDescription("Hedef kullanıcı bulunamadı").asRuntimeException());
            return;
        }
        file.grantAccess(req.getTargetUser());
        fileManager.saveFileToDisk(file);
        out.onNext(Empty.getDefaultInstance());
        out.onCompleted();
    }

    @Override
    public void revokeAccess(AccessRequest req, StreamObserver<Empty> out) {
        Session session = session();
        PaintFile file = fileManager.getFile(req.getFileId());
        if (file == null) {
            out.onError(Status.NOT_FOUND.withDescription("Dosya bulunamadı").asRuntimeException());
            return;
        }
        if (!file.isOwner(session.getUsername())) {
            out.onError(Status.PERMISSION_DENIED.withDescription("Sadece sahip yetki kaldırabilir").asRuntimeException());
            return;
        }
        if (!file.revokeAccess(req.getTargetUser())) {
            out.onError(Status.INVALID_ARGUMENT.withDescription("Sahibin yetkisi kaldırılamaz").asRuntimeException());
            return;
        }

        // Hedef dosyada açıksa force-close
        for (Session s : file.getActiveUsers().values()) {
            if (s.getUsername().equals(req.getTargetUser())) {
                broadcastManager.sendForceClose(req.getFileId(), s.getUsername(), "access_revoked");
                file.removeActiveUser(s.getSessionId());
                s.setOpenFileId(null);
                broadcastManager.broadcastUserLeft(req.getFileId(), req.getTargetUser());
            }
        }

        fileManager.saveFileToDisk(file);
        out.onNext(Empty.getDefaultInstance());
        out.onCompleted();
    }

    @Override
    public void uploadFile(UploadFileRequest req, StreamObserver<UploadFileResponse> out) {
        Session session = session();
        String filename = req.getFileName().trim();

        if (filename.isEmpty() || req.getImageData().isEmpty()) {
            out.onNext(UploadFileResponse.newBuilder()
                .setSuccess(false).setMessage("Dosya adı ve veri zorunlu").build());
            out.onCompleted();
            return;
        }

        byte[] imageBytes = req.getImageData().toByteArray();

        if (!fileManager.isSupportedMimeType(req.getMimeType())) {
            out.onNext(UploadFileResponse.newBuilder()
                .setSuccess(false).setMessage("Desteklenmeyen format: " + req.getMimeType()).build());
            out.onCompleted();
            return;
        }
        if (fileManager.exceedsFileSize(imageBytes.length)) {
            out.onNext(UploadFileResponse.newBuilder()
                .setSuccess(false).setMessage("Dosya boyutu sınırı aşıldı").build());
            out.onCompleted();
            return;
        }

        int width, height;
        byte[] rgbaPixels;
        try {
            BufferedImage image = javax.imageio.ImageIO.read(new ByteArrayInputStream(imageBytes));
            if (image == null) {
                out.onNext(UploadFileResponse.newBuilder()
                    .setSuccess(false).setMessage("Geçersiz resim verisi").build());
                out.onCompleted();
                return;
            }
            width = image.getWidth();
            height = image.getHeight();
            rgbaPixels = new byte[width * height * 4];
            for (int y = 0; y < height; y++) {
                for (int x = 0; x < width; x++) {
                    int argb = image.getRGB(x, y);
                    int offset = (y * width + x) * 4;
                    rgbaPixels[offset]     = (byte) ((argb >> 16) & 0xFF);
                    rgbaPixels[offset + 1] = (byte) ((argb >> 8) & 0xFF);
                    rgbaPixels[offset + 2] = (byte) (argb & 0xFF);
                    rgbaPixels[offset + 3] = (byte) ((argb >> 24) & 0xFF);
                }
            }
        } catch (Exception e) {
            out.onNext(UploadFileResponse.newBuilder()
                .setSuccess(false).setMessage("Resim işleme hatası: " + e.getMessage()).build());
            out.onCompleted();
            return;
        }

        PaintFile file = fileManager.uploadFile(filename, session.getUsername(), width, height, rgbaPixels);
        if (file == null) {
            out.onNext(UploadFileResponse.newBuilder()
                .setSuccess(false).setMessage("'" + filename + "' zaten var").build());
            out.onCompleted();
            return;
        }

        out.onNext(UploadFileResponse.newBuilder()
            .setSuccess(true).setFileId(file.getFileId()).setMessage("Yükleme başarılı").build());
        out.onCompleted();
    }

    @Override
    public void openFile(OpenFileRequest req, StreamObserver<OpenFileResponse> out) {
        Session session = session();
        PaintFile file = fileManager.getFile(req.getFileId());
        if (file == null) {
            out.onError(Status.NOT_FOUND.withDescription("Dosya bulunamadı").asRuntimeException());
            return;
        }
        if (!file.isAuthorized(session.getUsername())) {
            out.onError(Status.PERMISSION_DENIED.withDescription("Erişim yok").asRuntimeException());
            return;
        }

        file.addActiveUser(session);
        session.setOpenFileId(req.getFileId());

        String canvasSyncBody = DeltaProcessor.buildCanvasSyncBody(file);
        Map<String, String> fields = new java.util.HashMap<>();
        for (String part : canvasSyncBody.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0) fields.put(part.substring(0, eq), part.substring(eq + 1));
        }

        int width   = Integer.parseInt(fields.getOrDefault("width", "0"));
        int height  = Integer.parseInt(fields.getOrDefault("height", "0"));
        int lastSeq = Integer.parseInt(fields.getOrDefault("last_seq", "0"));
        String pixelsB64 = fields.getOrDefault("pixels", "");
        byte[] canvasBytes = java.util.Base64.getDecoder().decode(pixelsB64);

        String activeUsers = file.getActiveUsernames();

        out.onNext(OpenFileResponse.newBuilder()
            .setSuccess(true)
            .setCanvasData(ByteString.copyFrom(canvasBytes))
            .setWidth(width)
            .setHeight(height)
            .setLastSeq(lastSeq)
            .setActiveUsers(activeUsers)
            .setMessage("Dosya açıldı")
            .build());
        out.onCompleted();

        // Diğer kullanıcılara USER-JOINED yayını
        User user = userStore.getUser(session.getUsername());
        String displayName = user != null ? user.getDisplayName() : session.getUsername();
        broadcastManager.broadcastUserJoined(req.getFileId(), session.getUsername(),
            displayName, session.getUsername());

        Logger.info(TAG, session.getUsername() + " dosya açtı: " + req.getFileId());
    }

    @Override
    public void closeFile(CloseFileRequest req, StreamObserver<Empty> out) {
        Session session = session();
        String fileId = session.getOpenFileId();
        if (fileId != null) {
            closeSessionFile(session, fileId, "user_closed");
        }
        out.onNext(Empty.getDefaultInstance());
        out.onCompleted();
    }

    // ─── TUVAL ───────────────────────────────────────────────────────────────

    @Override
    public void syncCanvas(SyncCanvasRequest req, StreamObserver<SyncCanvasResponse> out) {
        Session session = session();
        PaintFile file = fileManager.getFile(req.getFileId());
        if (file == null) {
            out.onError(Status.NOT_FOUND.withDescription("Dosya bulunamadı").asRuntimeException());
            return;
        }
        if (!file.isAuthorized(session.getUsername())) {
            out.onError(Status.PERMISSION_DENIED.withDescription("Erişim yok").asRuntimeException());
            return;
        }

        String body = DeltaProcessor.buildCanvasSyncBody(file);
        Map<String, String> fields = new java.util.HashMap<>();
        for (String part : body.split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0) fields.put(part.substring(0, eq), part.substring(eq + 1));
        }

        byte[] canvasBytes = java.util.Base64.getDecoder()
            .decode(fields.getOrDefault("pixels", ""));

        out.onNext(SyncCanvasResponse.newBuilder()
            .setCanvasData(ByteString.copyFrom(canvasBytes))
            .setWidth(Integer.parseInt(fields.getOrDefault("width", "0")))
            .setHeight(Integer.parseInt(fields.getOrDefault("height", "0")))
            .setSeqNum(Integer.parseInt(fields.getOrDefault("last_seq", "0")))
            .build());
        out.onCompleted();
    }

    @Override
    public void sendDelta(DeltaRequest req, StreamObserver<DeltaAck> out) {
        Session session = session();
        String fileId = session.getOpenFileId();
        if (fileId == null) {
            out.onError(Status.FAILED_PRECONDITION.withDescription("Açık dosya yok").asRuntimeException());
            return;
        }

        PaintFile file = fileManager.getFile(fileId);
        if (file == null || !file.isAuthorized(session.getUsername())) {
            out.onError(Status.PERMISSION_DENIED.withDescription("Erişim yok").asRuntimeException());
            return;
        }

        // DeltaProcessor'a uygun Map oluştur
        Map<String, String> deltaFields = new java.util.LinkedHashMap<>();
        deltaFields.put("operation", req.getOperation());
        for (String part : req.getParams().split(";")) {
            int eq = part.indexOf('=');
            if (eq > 0) deltaFields.put(part.substring(0, eq), part.substring(eq + 1));
        }

        long timestamp = System.nanoTime();
        DeltaProcessor.DeltaResult result = DeltaProcessor.applyDelta(file, timestamp, deltaFields);

        if (result.success) {
            out.onNext(DeltaAck.newBuilder()
                .setSuccess(true).setServerSeq(result.newSeq).setMessage("OK").build());
            out.onCompleted();

            broadcastManager.broadcastDelta(fileId, session.getUsername(),
                req.getOperation(), req.getParams(), result.newSeq);
            fileManager.recordDelta(fileId);
        } else {
            out.onNext(DeltaAck.newBuilder()
                .setSuccess(false).setMessage(result.errorDetail).build());
            out.onCompleted();
        }
    }

    @Override
    public void catchupDeltas(CatchupRequest req, StreamObserver<CatchupResponse> out) {
        Session session = session();
        PaintFile file = fileManager.getFile(req.getFileId());
        if (file == null || !file.isAuthorized(session.getUsername())) {
            out.onError(Status.PERMISSION_DENIED.withDescription("Erişim yok").asRuntimeException());
            return;
        }

        List<DeltaRecord> deltas = DeltaProcessor.getCatchupDeltas(file, req.getFromSeq());
        if (deltas == null) {
            out.onError(Status.UNAVAILABLE
                .withDescription("Delta geçmişi mevcut değil; tam sync kullanın").asRuntimeException());
            return;
        }

        CatchupResponse.Builder resp = CatchupResponse.newBuilder();
        for (DeltaRecord d : deltas) {
            // DeltaRecord username alanı yoktur; params Map→string dönüşümü elle yapılır
            StringBuilder paramStr = new StringBuilder();
            for (Map.Entry<String, String> e : d.getParams().entrySet()) {
                if (e.getKey().equals("operation")) continue;
                if (paramStr.length() > 0) paramStr.append(';');
                paramStr.append(e.getKey()).append('=').append(e.getValue());
            }
            resp.addDeltas(DeltaEntry.newBuilder()
                .setSeqNum(d.getSeq())
                .setUsername("")
                .setOperation(d.getOperation())
                .setParams(paramStr.toString())
                .build());
        }
        out.onNext(resp.build());
        out.onCompleted();
    }

    // ─── CANLI YAYIN ─────────────────────────────────────────────────────────

    @Override
    public void subscribeToFile(SubscribeRequest req,
                                 StreamObserver<generated.paint.CanvasEvent> out) {
        Session session = session();
        String fileId = req.getFileId();

        PaintFile file = fileManager.getFile(fileId);
        if (file == null) {
            out.onError(Status.NOT_FOUND.withDescription("Dosya bulunamadı").asRuntimeException());
            return;
        }
        if (!file.isAuthorized(session.getUsername())) {
            out.onError(Status.PERMISSION_DENIED.withDescription("Erişim yok").asRuntimeException());
            return;
        }

        // Abonelik kaydı
        broadcastManager.addSubscriber(fileId, session.getUsername(), out);

        // Bağlantı kesilince temizle
        Context.current().addListener(context -> {
            broadcastManager.removeSubscriber(fileId, session.getUsername());
            PaintFile f = fileManager.getFile(fileId);
            if (f != null) {
                f.removeActiveUser(session.getSessionId());
                broadcastManager.broadcastUserLeft(fileId, session.getUsername());
                fileManager.saveFileToDisk(f);
            }
            session.setOpenFileId(null);
            Logger.info(TAG, session.getUsername() + " bağlantısı kesildi: " + fileId);
        }, Runnable::run);

        // Metot burada return etmez; stream istemci kapanana dek açık kalır.
    }

    @Override
    public void updateCursor(CursorRequest req, StreamObserver<Empty> out) {
        Session session = session();
        String fileId = session.getOpenFileId();
        if (fileId != null) {
            broadcastManager.broadcastCursor(fileId, session.getUsername(),
                req.getX(), req.getY(), req.getVisible());
        }
        out.onNext(Empty.getDefaultInstance());
        out.onCompleted();
    }

    // ─── Yardımcılar ─────────────────────────────────────────────────────────

    private Session session() {
        return AuthInterceptor.SESSION_CONTEXT_KEY.get();
    }

    private void closeSessionFile(Session session, String fileId, String reason) {
        PaintFile file = fileManager.getFile(fileId);
        if (file != null) {
            file.removeActiveUser(session.getSessionId());
            broadcastManager.broadcastUserLeft(fileId, session.getUsername());
            broadcastManager.removeSubscriber(fileId, session.getUsername());
            fileManager.saveFileToDisk(file);
        }
        session.setOpenFileId(null);
        Logger.info(TAG, session.getUsername() + " dosyayı kapattı (" + reason + "): " + fileId);
    }

    private void cleanupSession(Session session, String reason) {
        String fileId = session.getOpenFileId();
        if (fileId != null) closeSessionFile(session, fileId, reason);
        sessionManager.destroySession(session.getSessionId());
    }
}
