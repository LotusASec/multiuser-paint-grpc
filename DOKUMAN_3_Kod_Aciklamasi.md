# Doküman 3: Genel Kod Açıklaması — Multi-User Paint gRPC

## 1. Sistem Mimarisi

```
┌─────────────────────────────────────────────────┐
│               İstemci (Swing UI)                │
│  ┌──────────┐  ┌────────────┐  ┌─────────────┐  │
│  │LoginPanel│  │FileManager │  │CanvasPanel  │  │
│  │          │  │Panel       │  │(çizim alanı)│  │
│  └────┬─────┘  └─────┬──────┘  └──────┬──────┘  │
│       │              │                │          │
│  ┌────▼──────────────▼────────────────▼──────┐  │
│  │              MainFrame                    │  │
│  │  (CanvasEventHandler, gRPC çağrı merkezi) │  │
│  └────────────────────┬──────────────────────┘  │
│                       │                          │
│  ┌────────────────────▼──────────────────────┐  │
│  │            GrpcConnection                 │  │
│  │  blockingStub (unary)  asyncStub (stream) │  │
│  └────────────────────┬──────────────────────┘  │
└───────────────────────┼─────────────────────────┘
                        │  HTTP/2 + TLS (usePlaintext → düz)
                        │  dns:///host:port
┌───────────────────────┼─────────────────────────┐
│               Sunucu  │                          │
│  ┌────────────────────▼──────────────────────┐  │
│  │            PaintServer                    │  │
│  │  ServerBuilder.forPort(8888)              │  │
│  │  + AuthInterceptor                        │  │
│  └────────────────────┬──────────────────────┘  │
│                       │                          │
│  ┌────────────────────▼──────────────────────┐  │
│  │          PaintServiceImpl                 │  │
│  │  register/login/openFile/sendDelta/...    │  │
│  └───┬──────────┬───────────────┬────────────┘  │
│      │          │               │                │
│  ┌───▼───┐ ┌────▼─────┐ ┌──────▼─────────────┐  │
│  │User   │ │File      │ │BroadcastManager    │  │
│  │Store  │ │Manager   │ │StreamObserver map  │  │
│  └───────┘ └──────────┘ └────────────────────┘  │
│                                                  │
│  ┌────────────────────────────────────────────┐  │
│  │           SessionManager                   │  │
│  │  ConcurrentHashMap<sessionId, Session>     │  │
│  └────────────────────────────────────────────┘  │
└─────────────────────────────────────────────────┘
```

---

## 2. Klasör Yapısı ve Her Sınıfın Görevi

```
src/main/
├── proto/
│   └── paint_service.proto       ← TÜM mesaj tipleri ve RPC tanımları
├── java/
│   ├── Main.java                 ← Sunucu giriş noktası
│   ├── server/
│   │   ├── PaintServer.java      ← gRPC sunucuyu başlatır
│   │   ├── PaintServiceImpl.java ← Tüm RPC metodlarının implementasyonu
│   │   └── AuthInterceptor.java  ← Her çağrıda session doğrulaması
│   ├── session/
│   │   ├── Session.java          ← Bir oturumun durumu (kim, hangi dosya açık)
│   │   └── SessionManager.java   ← Oturum CRUD, timeout temizliği
│   ├── auth/
│   │   ├── UserStore.java        ← Kullanıcı kayıt/doğrulama + disk kalıcılığı
│   │   └── User.java             ← Kullanıcı veri modeli
│   ├── broadcast/
│   │   └── BroadcastManager.java ← StreamObserver'ları tutar, delta/cursor/presence yayar
│   ├── file/
│   │   ├── FileManager.java      ← Dosya CRUD, erişim kontrolleri, disk kalıcılığı
│   │   ├── PaintFile.java        ← Bir dosyanın tüm durumu (canvas + delta log)
│   │   └── Canvas.java           ← Piksel verisi (ARGB byte dizisi)
│   ├── delta/
│   │   ├── DeltaProcessor.java   ← "draw", "fill", "erase" vb. operasyonları uygular
│   │   ├── DeltaOperations.java  ← Operasyon sabitleri (DRAW, FILL, ERASE, PASTE, ...)
│   │   └── DeltaRecord.java      ← Kaydedilen bir delta (seq, op, params, timestamp)
│   ├── util/
│   │   ├── Config.java           ← PORT, DATA_DIR gibi sabitler
│   │   └── Logger.java           ← Zaman damgalı konsol loglama
│   └── client/
│       ├── ClientMain.java       ← İstemci giriş noktası (Swing başlatır)
│       ├── net/
│       │   └── GrpcConnection.java ← ManagedChannel + stub yönetimi
│       ├── model/
│       │   ├── CanvasModel.java  ← İstemci tarafı piksel tamponu
│       │   ├── SessionInfo.java  ← Giriş yapan kullanıcının bilgileri
│       │   └── FileEntry.java    ← Dosya listesi satırı modeli
│       ├── ui/
│       │   ├── MainFrame.java    ← Ana pencere, gRPC çağrı koordinatörü
│       │   ├── LoginPanel.java   ← Giriş/kayıt formu
│       │   ├── FileManagerPanel.java ← Dosya listesi ve işlemleri
│       │   ├── CanvasPanel.java  ← Çizim alanı (mouse event → delta)
│       │   ├── ToolBar.java      ← Araç seçimi (kalem, silgi, doldur, ...)
│       │   └── UserListPanel.java ← Aktif kullanıcılar listesi
│       └── util/
│           └── HashUtil.java     ← SHA-256 şifre hash yardımcısı
```

---

## 3. gRPC Kavramları ve Bu Projede Kullanımı

### 3.1 Unary RPC (İstek → Yanıt)

Tek bir istek gönderilir, tek bir yanıt alınır. Bloklama stili:

```java
// İstemci (blocking stub — çağıran thread bloklar):
RegisterResponse resp = stub.register(RegisterRequest.newBuilder()
    .setUsername("ahmet").setPasswordHash("abc123").setDisplayName("Ahmet").build());

// Sunucu:
@Override
public void register(RegisterRequest req, StreamObserver<RegisterResponse> out) {
    boolean ok = userStore.register(req.getUsername(), req.getPasswordHash(), req.getDisplayName());
    out.onNext(RegisterResponse.newBuilder().setSuccess(ok).build());
    out.onCompleted(); // yanıt bitti, stream kapat
}
```

Projede unary kullanan RPC'ler: `Register`, `Login`, `Logout`, `Ping`, `ListFiles`,
`CreateFile`, `DeleteFile`, `GrantAccess`, `RevokeAccess`, `UploadFile`, `OpenFile`,
`CloseFile`, `SyncCanvas`, `SendDelta`, `CatchupDeltas`, `UpdateCursor`

### 3.2 Server-Streaming RPC (İstek → Çok Yanıt)

İstemci bir kez ister, sunucu stream açık kaldıkça yanıt push'lar:

```java
// İstemci (async stub — callback tabanlı):
asyncStub.subscribeToFile(
    SubscribeRequest.newBuilder().setFileId("abc").build(),
    new StreamObserver<CanvasEvent>() {
        @Override
        public void onNext(CanvasEvent event) {
            // Sunucu her push'ta burayı çağırır
            switch (event.getEventCase()) {
                case DELTA -> canvasModel.applyDelta(event.getDelta());
                case CURSOR -> canvasPanel.updateCursor(event.getCursor());
                case PRESENCE -> userListPanel.update(event.getPresence());
                case CLOSE -> showClosedMessage(event.getClose().getReason());
            }
        }
        @Override public void onError(Throwable t) { /* bağlantı koptu */ }
        @Override public void onCompleted() { /* sunucu kapattı */ }
    });

// Sunucu (observer açık kaldıkça push yapılabilir):
@Override
public void subscribeToFile(SubscribeRequest req, StreamObserver<CanvasEvent> observer) {
    String fileId = req.getFileId();
    Session session = AuthInterceptor.SESSION_CONTEXT_KEY.get(); // interceptor'dan
    broadcastManager.addSubscriber(fileId, session.getUsername(), observer);
    // Metot burada biter ama observer açık kalır!
    // BroadcastManager.broadcastDelta() → observer.onNext() ile push yapılır
}
```

### 3.3 Metadata (HTTP/2 Header) ile Session Taşıma

Her gRPC çağrısına session-id otomatik eklenir:

```java
// GrpcConnection.withSession():
private PaintServiceGrpc.PaintServiceBlockingStub withSession() {
    Metadata headers = new Metadata();
    headers.put(AuthInterceptor.SESSION_KEY, sessionId); // "session-id" header'ı
    return blockingStub.withInterceptors(MetadataUtils.newAttachHeadersInterceptor(headers));
}

// Sunucuda AuthInterceptor okur:
String sessionId = headers.get(SESSION_KEY);
```

### 3.4 oneof — Tek Stream, Çok Tip

`CanvasEvent` mesajı dört farklı olay tipinden birini taşıyabilir:

```protobuf
message CanvasEvent {
  oneof event {
    DeltaBroadcast  delta    = 1;  // Çizim operasyonu yayını
    CursorBroadcast cursor   = 2;  // İmleç konumu yayını
    UserPresence    presence = 3;  // Kullanıcı giriş/çıkış bildirimi
    ForceClose      close    = 4;  // Dosya zorla kapatıldı bildirimi
  }
}
```

Bu sayede `subscribeToFile` RPC'si **tek bir stream** ile tüm canlı olayları taşır.
Alternatif: her tip için ayrı stream → dört paralel RPC → daha fazla bağlantı yükü.

---

## 4. Tipik Kullanım Akışı (Uçtan Uca)

```
1. SUNUCU BAŞLANGICI
   Main.main()
   └── new PaintServer(8888).start()
       ├── FileManager(userStore) → data/files/ dizinini yükle
       ├── SessionManager → heartbeat thread başlat (60s timeout)
       ├── BroadcastManager → boş subscriber map
       └── ServerBuilder.forPort(8888)
               .addService(intercept(PaintServiceImpl, AuthInterceptor))
               .build().start()

2. İSTEMCİ BAĞLANIR
   ClientMain → MainFrame → LoginPanel göster
   "Bağlan" butonu → GrpcConnection.connect("dns:///localhost:8888")
       → ManagedChannelBuilder.forTarget("dns:///localhost:8888").usePlaintext().build()
       → HTTP/2 bağlantısı kurulur

3. KAYIT
   LoginPanel → MainFrame.sendRegister("ahmet", "parola", "Ahmet F.")
   new Thread() → GrpcConnection.register(user, sha256(parola), display)
       → blockingStub.register(RegisterRequest)
       → AuthInterceptor: "/Register" → whitelist, geç
       → PaintServiceImpl.register():
           userStore.register() → data/users.json dosyasına yaz
           out.onNext(RegisterResponse{success:true})
   SwingUtilities.invokeLater → LoginPanel.showMessage("Kayıt başarılı")

4. GİRİŞ
   LoginPanel → MainFrame.sendLogin("ahmet", "parola")
   GrpcConnection.login() → LoginResponse{success, sessionId, displayName}
   → session = new SessionInfo(sessionId, "ahmet", "Ahmet F.")
   → GrpcConnection.sessionId = sessionId (artık withSession() çalışır)
   → showFileManager()

5. DOSYA AÇMA
   FileManagerPanel → seçilen dosyaya çift tıklama
   → MainFrame.sendOpenFile(fileId)
   new Thread():
     a) GrpcConnection.openFile(fileId) → OpenFileResponse{canvasData[], width, height, lastSeq}
     b) GrpcConnection.subscribeToFile(fileId, mainFrame) → stream başlar (non-blocking)
   SwingUtilities.invokeLater:
     → canvasModel.loadFromBytes(canvasData, w, h, lastSeq)
     → showCanvas() → CanvasPanel görünür

6. ÇİZİM VE DELTA AKIŞI
   Kullanıcı CanvasPanel'de kalem sürükler:
   CanvasPanel.mouseDragged()
     → canvasModel.applyLocalDraw(x, y, color, size) // anlık lokal güncelleme
     → MainFrame.sendDelta("draw", "x=100;y=200;color=ff0000;size=3")
       new Thread():
         → GrpcConnection.sendDelta(fileId, "draw", params)
         → withSession().sendDelta(DeltaRequest)
         → PaintServiceImpl.sendDelta():
             file.applyDelta(op, params) // sunucu state'i güncelle
             broadcastManager.broadcastDelta(fileId, "ahmet", op, params, seqNum)
             out.onNext(DeltaAck{success, serverSeq})

   Aynı anda BAŞKA İSTEMCİDE:
   BroadcastManager.broadcast():
     otherObserver.onNext(CanvasEvent{delta: DeltaBroadcast{...}})
   ↓
   GrpcConnection StreamObserver.onNext()
   ↓
   MainFrame.onDelta(DeltaBroadcast)
   ↓
   SwingUtilities.invokeLater()
   ↓
   canvasModel.applyRemoteDelta(delta)
   ↓
   canvasPanel.repaint()

7. İMLEÇ GÜNCELLEMESI
   CanvasPanel.mouseMoved()
   → MainFrame.sendCursorUpdate(x, y, true)
     new Thread() → GrpcConnection.updateCursor(fileId, x, y, true)
     → PaintServiceImpl.updateCursor():
         broadcastManager.broadcastCursor(fileId, "ahmet", x, y, true)
   Diğer istemciler: onCursor() → CanvasPanel.updateRemoteCursor(username, x, y)

8. DOSYA KAPAMA
   CanvasPanel'de "Kapat" → MainFrame.sendCloseFile()
   → GrpcConnection.closeFile(fileId)
   → PaintServiceImpl.closeFile():
       session.setOpenFileId(null)
       broadcastManager.removeSubscriber(fileId, "ahmet")
       broadcastManager.broadcastUserLeft(fileId, "ahmet")
   → istemci tarafında: subscribeToFile stream → onCompleted()
   → MainFrame.onStreamCompleted() → showFileManager()
```

---

## 5. Kritik Tasarım Kararları

### 5.1 `synchronized(observer)` — Thread Güvenliği

gRPC `StreamObserver.onNext()` aynı observer nesnesine eş zamanlı çağrılamaz. İki farklı
kullanıcı aynı anda delta gönderirse `BroadcastManager` aynı observer'a iki thread'den
`onNext()` çağırabilir. Bu bozar. Çözüm:

```java
private void broadcast(String fileId, CanvasEvent event, String exclude) {
    for (Map.Entry<String, StreamObserver<CanvasEvent>> e : map.entrySet()) {
        synchronized (e.getValue()) {   // her observer için ayrı kilit
            try { e.getValue().onNext(event); }
            catch (Exception ex) { /* observer kapalı, sonraki döngüde temizlenir */ }
        }
    }
}
```

### 5.2 `SwingUtilities.invokeLater()` — EDT Güvenliği

gRPC callback'leri (onNext, onError, onCompleted) gRPC'nin kendi thread havuzunda çalışır.
Swing bileşenleri yalnızca **Event Dispatch Thread (EDT)** üzerinde güncellenebilir.

```java
// YANLIŞ (gRPC thread'inden doğrudan):
canvasPanel.repaint(); // EDT dışı → sporadik bozulma

// DOĞRU:
SwingUtilities.invokeLater(() -> canvasPanel.repaint()); // EDT'ye kuyruğa al
```

### 5.3 Bloklayan Çağrılar Background Thread'de

`blockingStub.*` çağrıları çağıran thread'i bloklar. Eğer EDT'den çağrılırsa UI donar.

```java
// YANLIŞ (Action Listener içinde, EDT üzerinde):
RegisterResponse r = stub.register(...); // UI donar!

// DOĞRU:
new Thread(() -> {
    RegisterResponse r = stub.register(...);
    SwingUtilities.invokeLater(() -> loginPanel.showMessage(r.getMessage(), !r.getSuccess()));
}, "Register").start();
```

### 5.4 `dns:///` Scheme — UDS Resolver Bypass

`grpc-netty-shaded` kütüphanesi `UdsNameResolverProvider`'ı ServiceLoader'a kaydeder ve
bu resolver, scheme belirtilmediğinde tüm adreslere öncelik kazanır. `127.0.0.1:8888` için
bile unix socket çözümlemesi denenip hata verir:

```
IllegalArgumentException: Address types of NameResolver 'unix' for '127.0.0.1:8888'
                           not supported by transport
```

Çözüm: scheme açıkça belirtilir → `DnsNameResolverProvider` seçilir:

```java
ManagedChannelBuilder.forTarget("dns:///" + host + ":" + port).usePlaintext().build();
//                               ^^^^^^^^^^^
//                  DnsNameResolverProvider'ı açıkça seç
```

### 5.5 `maven-shade-plugin` + `ServicesResourceTransformer`

`maven-assembly-plugin`'in `jar-with-dependencies` descriptor'ı `META-INF/services/`
dosyalarını birleştirmez; sadece son dosyayı tutar. Bu şu sonuçlara yol açıyordu:

- `io.grpc.NameResolverProvider`: yalnızca `UdsNameResolverProvider` (DNS kayboldu)
- `io.grpc.LoadBalancerProvider`: `PickFirstLoadBalancerProvider` kayboldu
  → `"Panic! This is a bug!"` hatası (gRPC pick_first LB bulamayınca panikler)

`ServicesResourceTransformer` tüm JAR'lardaki aynı service dosyalarını **birleştirerek** tek
bir dosyaya yazar:

```
META-INF/services/io.grpc.NameResolverProvider:
  io.grpc.netty.shaded.io.grpc.netty.UdsNameResolverProvider   ← grpc-netty-shaded'dan
  io.grpc.internal.DnsNameResolverProvider                     ← grpc-core'dan

META-INF/services/io.grpc.LoadBalancerProvider:
  io.grpc.util.SecretRoundRobinLoadBalancerProvider$Provider   ← grpc-util'den
  io.grpc.util.OutlierDetectionLoadBalancerProvider            ← grpc-util'den
  io.grpc.internal.PickFirstLoadBalancerProvider               ← grpc-core'dan
```

---

## 6. Sunucu Güvenlik Katmanları

```
HTTP/2 İsteği
     │
     ▼
AuthInterceptor.interceptCall()
     │
     ├─► Register veya Login?  → Whitelist: doğrudan geç
     │
     ├─► session-id header yok? → UNAUTHENTICATED döndür
     │
     ├─► SessionManager.getSession(id) == null? → UNAUTHENTICATED döndür
     │
     └─► Session geçerli → Context'e koy → PaintServiceImpl'e aktar
              │
              ▼
       PaintServiceImpl.metodAdı()
              │
              ├─► AuthInterceptor.SESSION_CONTEXT_KEY.get() → Session al
              │
              ├─► FileManager üzerinden yetki kontrolü
              │     (dosya sahibi mi? erişim izni var mı?)
              │
              └─► İşlemi yap → out.onNext(yanıt) → out.onCompleted()
```

---

## 7. Delta Mekanizması (Çizim Senkronizasyonu)

Tüm çizim operasyonları "delta" olarak kodlanır ve sıra numarasıyla takip edilir.
Bu, birden fazla kullanıcının aynı anda çizdiğinde tutarlı bir durum elde etmesini sağlar.

```
İstemci A (seq=5 bekliyor)    Sunucu              İstemci B (seq=5 bekliyor)
        │                        │                        │
        │──SendDelta(op=draw)───►│                        │
        │                        │ seqNum=6               │
        │◄──DeltaAck(seq=6)──────│                        │
        │                        │──CanvasEvent(delta)───►│
        │                        │   (seq=6, A'nın çizimi)│
        │                        │                        │
        │                        │◄──SendDelta(op=fill)───│
        │                        │ seqNum=7               │
        │                        │──CanvasEvent(delta)───►│
        │◄──CanvasEvent(delta)───│   (seq=7, B'nin dolgu) │
        │   (seq=7, B'nin dolgu) │                        │
```

Eğer istemci kaçırılmış delta'lar olduğunu fark ederse (`serverSeq > clientSeq + 1`),
`CatchupDeltas(fromSeq)` RPC'si ile eksik delta'ları sunucudan toplu olarak alır.

---

## 8. Veri Kalıcılığı

| Veri | Dosya | Format |
|------|-------|--------|
| Kullanıcılar | `data/users.json` | Elle yazılmış JSON (dış kütüphane yok) |
| Canvas piksel verisi | `data/files/{id}/canvas.bin` | Ham ARGB byte dizisi |
| Delta logu | `data/files/{id}/deltas.log` | Satır başı ayrılmış metin |
| Dosya metadata | `data/files/{id}/meta.json` | Elle yazılmış JSON |

Sunucu kapanırken `PaintServer.start()` shutdown hook'u tüm dosyaları diske yazar.
Sunucu yeniden başladığında `FileManager` bu dosyaları yükler; tüm delta'lar uygulanarak
son canvas durumu yeniden oluşturulur.
