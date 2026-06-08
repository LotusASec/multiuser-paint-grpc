package server;

import auth.UserStore;
import broadcast.BroadcastManager;
import file.FileManager;
import io.grpc.Server;
import io.grpc.ServerBuilder;
import io.grpc.ServerInterceptors;
import session.Session;
import session.SessionManager;
import util.Config;
import util.Logger;

import java.io.IOException;
import java.util.concurrent.Executors;
import java.util.concurrent.ScheduledExecutorService;
import java.util.concurrent.TimeUnit;

/**
 * gRPC sunucusu. TCP ServerSocket yerine ServerBuilder kullanır.
 * Autosave ve heartbeat timeout denetimi korunur.
 */
public class PaintServer {

    private static final String TAG = "PaintServer";

    private final int port;
    private final UserStore userStore;
    private final SessionManager sessionManager;
    private final FileManager fileManager;
    private final BroadcastManager broadcastManager;

    private Server grpcServer;
    private ScheduledExecutorService autosaveScheduler;
    private ScheduledExecutorService heartbeatScheduler;

    public PaintServer(int port) {
        this.port = port;
        this.userStore         = new UserStore(Config.DATA_DIR);
        this.sessionManager    = new SessionManager();
        this.fileManager       = new FileManager(Config.DATA_DIR, Config.MAX_DELTA_HISTORY,
                                                  Config.SAVE_INTERVAL_DELTAS);
        this.broadcastManager  = new BroadcastManager();
    }

    public void start() throws IOException, InterruptedException {
        PaintServiceImpl service = new PaintServiceImpl(
            sessionManager, userStore, fileManager, broadcastManager);
        AuthInterceptor interceptor = new AuthInterceptor(sessionManager);

        grpcServer = ServerBuilder.forPort(port)
            .addService(ServerInterceptors.intercept(service, interceptor))
            .build()
            .start();

        Logger.info(TAG, "gRPC sunucu başlatıldı — port: " + port);
        Logger.info(TAG, "Veri dizini: " + Config.DATA_DIR);

        startAutosaveTimer();
        startHeartbeatChecker();

        Runtime.getRuntime().addShutdownHook(new Thread(this::shutdown, "Shutdown"));

        grpcServer.awaitTermination();
    }

    private void startAutosaveTimer() {
        autosaveScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "AutosaveTimer");
            t.setDaemon(true);
            return t;
        });
        autosaveScheduler.scheduleAtFixedRate(() -> {
            try { fileManager.saveAll(); }
            catch (Exception e) { Logger.error(TAG, "Autosave hatası", e); }
        }, 10, 10, TimeUnit.SECONDS);
    }

    private void startHeartbeatChecker() {
        heartbeatScheduler = Executors.newSingleThreadScheduledExecutor(r -> {
            Thread t = new Thread(r, "HeartbeatChecker");
            t.setDaemon(true);
            return t;
        });
        heartbeatScheduler.scheduleAtFixedRate(() -> {
            try {
                long now = System.currentTimeMillis();
                for (Session session : sessionManager.getAllSessions().values()) {
                    long elapsed = now - session.getLastPingTime();
                    if (elapsed > Config.HEARTBEAT_TIMEOUT_MS) {
                        Logger.warn(TAG, "Heartbeat zaman aşımı: " + session.getUsername());
                        String fileId = session.getOpenFileId();
                        if (fileId != null) {
                            file.PaintFile f = fileManager.getFile(fileId);
                            if (f != null) {
                                f.removeActiveUser(session.getSessionId());
                                broadcastManager.broadcastUserLeft(fileId, session.getUsername());
                                broadcastManager.removeSubscriber(fileId, session.getUsername());
                                fileManager.saveFileToDisk(f);
                            }
                        }
                        sessionManager.destroySession(session.getSessionId());
                    }
                }
            } catch (Exception e) {
                Logger.error(TAG, "Heartbeat checker hatası", e);
            }
        }, Config.HEARTBEAT_CHECK_INTERVAL_MS, Config.HEARTBEAT_CHECK_INTERVAL_MS,
            TimeUnit.MILLISECONDS);
    }

    private void shutdown() {
        Logger.info(TAG, "Sunucu kapatılıyor...");
        if (autosaveScheduler != null) autosaveScheduler.shutdownNow();
        if (heartbeatScheduler != null) heartbeatScheduler.shutdownNow();
        fileManager.saveAll();
        if (grpcServer != null) grpcServer.shutdown();
        Logger.info(TAG, "Sunucu kapatıldı.");
    }
}
