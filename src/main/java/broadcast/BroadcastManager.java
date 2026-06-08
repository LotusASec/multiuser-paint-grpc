package broadcast;

import generated.paint.*;
import io.grpc.stub.StreamObserver;
import util.Logger;

import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;

/**
 * gRPC versiyonu: her dosya için açık olan StreamObserver'ları yönetir.
 * Delta, cursor, presence ve force-close olaylarını tüm abonelere iletir.
 *
 * Thread safety: addSubscriber/removeSubscriber ConcurrentHashMap ile güvenli.
 * onNext() aynı observer'dan eş zamanlı çağrılmamalı → per-observer synchronized.
 */
public class BroadcastManager {

    private static final String TAG = "BroadcastManager";

    // fileId → (username → StreamObserver<CanvasEvent>)
    private final ConcurrentHashMap<String, ConcurrentHashMap<String, StreamObserver<CanvasEvent>>>
        subscribers = new ConcurrentHashMap<>();

    // ─── Abonelik yönetimi ────────────────────────────────────────────────────

    public void addSubscriber(String fileId, String username,
                               StreamObserver<CanvasEvent> observer) {
        subscribers
            .computeIfAbsent(fileId, k -> new ConcurrentHashMap<>())
            .put(username, observer);
        Logger.info(TAG, "Subscriber added: " + username + " → file " + fileId);
    }

    public void removeSubscriber(String fileId, String username) {
        ConcurrentHashMap<String, StreamObserver<CanvasEvent>> fileMap =
            subscribers.get(fileId);
        if (fileMap != null) {
            fileMap.remove(username);
            if (fileMap.isEmpty()) subscribers.remove(fileId);
        }
        Logger.info(TAG, "Subscriber removed: " + username + " → file " + fileId);
    }

    // ─── Yayın metotları ─────────────────────────────────────────────────────

    public void broadcastDelta(String fileId, String senderUsername,
                                String operation, String params, int seqNum) {
        CanvasEvent event = CanvasEvent.newBuilder()
            .setDelta(DeltaBroadcast.newBuilder()
                .setUsername(senderUsername)
                .setOperation(operation)
                .setParams(params)
                .setSeqNum(seqNum)
                .build())
            .build();
        broadcast(fileId, event, senderUsername);
    }

    public void broadcastCursor(String fileId, String senderUsername,
                                 int x, int y, boolean visible) {
        CanvasEvent event = CanvasEvent.newBuilder()
            .setCursor(CursorBroadcast.newBuilder()
                .setUsername(senderUsername)
                .setX(x).setY(y).setVisible(visible)
                .build())
            .build();
        broadcast(fileId, event, senderUsername);
    }

    public void broadcastUserJoined(String fileId, String username, String displayName,
                                     String joinerUsername) {
        CanvasEvent event = CanvasEvent.newBuilder()
            .setPresence(UserPresence.newBuilder()
                .setUsername(username)
                .setDisplayName(displayName)
                .setJoined(true)
                .build())
            .build();
        broadcast(fileId, event, joinerUsername);
    }

    public void broadcastUserLeft(String fileId, String username) {
        CanvasEvent event = CanvasEvent.newBuilder()
            .setPresence(UserPresence.newBuilder()
                .setUsername(username)
                .setJoined(false)
                .build())
            .build();
        broadcast(fileId, event, null);
    }

    public void sendForceClose(String fileId, String targetUsername, String reason) {
        ConcurrentHashMap<String, StreamObserver<CanvasEvent>> fileMap =
            subscribers.get(fileId);
        if (fileMap == null) return;

        StreamObserver<CanvasEvent> observer = fileMap.get(targetUsername);
        if (observer == null) return;

        CanvasEvent event = CanvasEvent.newBuilder()
            .setClose(ForceClose.newBuilder().setReason(reason).build())
            .build();
        try {
            synchronized (observer) {
                observer.onNext(event);
                observer.onCompleted();
            }
        } catch (Exception e) {
            Logger.error(TAG, "Error sending force-close to " + targetUsername, e);
        }
        removeSubscriber(fileId, targetUsername);
    }

    // ─── İç yardımcı ─────────────────────────────────────────────────────────

    private void broadcast(String fileId, CanvasEvent event, String excludeUsername) {
        ConcurrentHashMap<String, StreamObserver<CanvasEvent>> fileMap =
            subscribers.get(fileId);
        if (fileMap == null) return;

        for (Map.Entry<String, StreamObserver<CanvasEvent>> entry : fileMap.entrySet()) {
            if (excludeUsername != null && entry.getKey().equals(excludeUsername)) continue;
            try {
                synchronized (entry.getValue()) {
                    entry.getValue().onNext(event);
                }
            } catch (Exception e) {
                Logger.error(TAG, "Error broadcasting to " + entry.getKey(), e);
                fileMap.remove(entry.getKey());
            }
        }
    }
}
