package client.net;

import generated.paint.*;
import io.grpc.*;
import io.grpc.stub.MetadataUtils;
import io.grpc.stub.StreamObserver;
import util.Logger;

import java.util.List;
import java.util.concurrent.TimeUnit;

/**
 * gRPC bağlantı yöneticisi.
 * ServerConnection + MessageListener'ın yerini alır.
 *
 * Unary çağrılar blocking stub ile (çağıran thread'i bloklar →
 * UI'den SwingWorker/Thread ile çağrılmalı).
 * SubscribeToFile async stub ile (stream).
 */
public class GrpcConnection {

    /** Sunucudan gelen olaylar için geri çağrı arayüzü */
    public interface CanvasEventHandler {
        void onDelta(DeltaBroadcast delta);
        void onCursor(CursorBroadcast cursor);
        void onUserPresence(UserPresence presence);
        void onForceClose(ForceClose close);
        void onStreamError(Throwable t);
        void onStreamCompleted();
    }

    private static final String TAG = "GrpcConnection";

    private ManagedChannel channel;
    private PaintServiceGrpc.PaintServiceBlockingStub blockingStub;
    private PaintServiceGrpc.PaintServiceStub asyncStub;

    private String sessionId;
    private String host;
    private int port;
    private volatile boolean connected = false;

    // ─── Bağlantı ────────────────────────────────────────────────────────────

    public void connect(String host, int port) {
        this.host = host;
        this.port = port;
        if (channel != null) disconnect();

        // grpc-netty-shaded UdsNameResolverProvider'ı scheme belirtilmediğinde
        // tüm adreslere öncelik kazanır. "dns:///" scheme'i ile DnsNameResolverProvider'ı
        // açıkça seçiyoruz; böylece her hostname/IP için TCP bağlantısı kurulur.
        channel = ManagedChannelBuilder.forTarget("dns:///" + host + ":" + port)
            .usePlaintext()
            .build();

        blockingStub = PaintServiceGrpc.newBlockingStub(channel);
        asyncStub    = PaintServiceGrpc.newStub(channel);
        connected = true;
        Logger.info(TAG, "Bağlandı → " + host + ":" + port);
    }

    public void reconnect() {
        connect(host, port);
    }

    public void disconnect() {
        connected = false;
        sessionId = null;
        if (channel != null) {
            try {
                channel.shutdown().awaitTermination(3, TimeUnit.SECONDS);
            } catch (InterruptedException e) {
                Thread.currentThread().interrupt();
            }
            channel = null;
        }
    }

    public boolean isConnected() { return connected && channel != null; }
    public String getSessionId()  { return sessionId; }
    public String getHost()       { return host; }
    public int getPort()          { return port; }

    // ─── AUTH ────────────────────────────────────────────────────────────────

    public RegisterResponse register(String username, String passwordHash, String displayName) {
        return blockingStub.register(RegisterRequest.newBuilder()
            .setUsername(username)
            .setPasswordHash(passwordHash)
            .setDisplayName(displayName)
            .build());
    }

    public LoginResponse login(String username, String passwordHash) {
        LoginResponse resp = blockingStub.login(LoginRequest.newBuilder()
            .setUsername(username)
            .setPasswordHash(passwordHash)
            .build());
        if (resp.getSuccess()) {
            this.sessionId = resp.getSessionId();
        }
        return resp;
    }

    public void logout() {
        try {
            withSession().logout(Empty.getDefaultInstance());
        } catch (Exception ignored) {}
        sessionId = null;
    }

    public void ping() {
        try { withSession().ping(Empty.getDefaultInstance()); }
        catch (Exception ignored) {}
    }

    // ─── DOSYA ───────────────────────────────────────────────────────────────

    public ListFilesResponse listFiles() {
        return withSession().listFiles(Empty.getDefaultInstance());
    }

    public CreateFileResponse createFile(String name, int width, int height) {
        return withSession().createFile(CreateFileRequest.newBuilder()
            .setFileName(name).setWidth(width).setHeight(height).build());
    }

    public void deleteFile(String fileId) {
        withSession().deleteFile(DeleteFileRequest.newBuilder().setFileId(fileId).build());
    }

    public void grantAccess(String fileId, String targetUser) {
        withSession().grantAccess(AccessRequest.newBuilder()
            .setFileId(fileId).setTargetUser(targetUser).build());
    }

    public void revokeAccess(String fileId, String targetUser) {
        withSession().revokeAccess(AccessRequest.newBuilder()
            .setFileId(fileId).setTargetUser(targetUser).build());
    }

    public UploadFileResponse uploadFile(String name, byte[] imageBytes, String mimeType) {
        return withSession().uploadFile(UploadFileRequest.newBuilder()
            .setFileName(name)
            .setImageData(com.google.protobuf.ByteString.copyFrom(imageBytes))
            .setMimeType(mimeType)
            .build());
    }

    public OpenFileResponse openFile(String fileId) {
        return withSession().openFile(OpenFileRequest.newBuilder().setFileId(fileId).build());
    }

    public void closeFile(String fileId) {
        try {
            withSession().closeFile(CloseFileRequest.newBuilder().setFileId(fileId).build());
        } catch (Exception ignored) {}
    }

    // ─── TUVAL ───────────────────────────────────────────────────────────────

    public SyncCanvasResponse syncCanvas(String fileId) {
        return withSession().syncCanvas(SyncCanvasRequest.newBuilder().setFileId(fileId).build());
    }

    public DeltaAck sendDelta(String fileId, String operation, String params) {
        return withSession().sendDelta(DeltaRequest.newBuilder()
            .setFileId(fileId).setOperation(operation).setParams(params).build());
    }

    public List<DeltaEntry> catchupDeltas(String fileId, int fromSeq) {
        CatchupResponse resp = withSession().catchupDeltas(
            CatchupRequest.newBuilder().setFileId(fileId).setFromSeq(fromSeq).build());
        return resp.getDeltasList();
    }

    public void updateCursor(String fileId, int x, int y, boolean visible) {
        try {
            withSession().updateCursor(CursorRequest.newBuilder()
                .setFileId(fileId).setX(x).setY(y).setVisible(visible).build());
        } catch (Exception ignored) {}
    }

    // ─── CANLI YAYIN ─────────────────────────────────────────────────────────

    /**
     * Dosyaya abone olur. Gelen olaylar handler'a iletilir.
     * Async — bloklamaz.
     */
    public void subscribeToFile(String fileId, CanvasEventHandler handler) {
        withSessionAsync().subscribeToFile(
            SubscribeRequest.newBuilder().setFileId(fileId).build(),
            new StreamObserver<CanvasEvent>() {
                @Override
                public void onNext(CanvasEvent event) {
                    switch (event.getEventCase()) {
                        case DELTA    -> handler.onDelta(event.getDelta());
                        case CURSOR   -> handler.onCursor(event.getCursor());
                        case PRESENCE -> handler.onUserPresence(event.getPresence());
                        case CLOSE    -> handler.onForceClose(event.getClose());
                        default       -> {}
                    }
                }
                @Override
                public void onError(Throwable t) {
                    Logger.error(TAG, "Stream hatası: " + fileId, t);
                    handler.onStreamError(t);
                }
                @Override
                public void onCompleted() {
                    handler.onStreamCompleted();
                }
            });
    }

    // ─── Oturum başlıkları ────────────────────────────────────────────────────

    private PaintServiceGrpc.PaintServiceBlockingStub withSession() {
        if (sessionId == null) return blockingStub;
        Metadata headers = new Metadata();
        headers.put(server.AuthInterceptor.SESSION_KEY, sessionId);
        return blockingStub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }

    private PaintServiceGrpc.PaintServiceStub withSessionAsync() {
        if (sessionId == null) return asyncStub;
        Metadata headers = new Metadata();
        headers.put(server.AuthInterceptor.SESSION_KEY, sessionId);
        return asyncStub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
    }
}
