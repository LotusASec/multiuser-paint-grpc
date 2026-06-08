# Doküman 1: TCP → gRPC Geçişinde Değişen Kod Parçaları

## Genel Bakış

Bu proje, Proje 1'deki özel TCP/metin protokolünün tamamen gRPC (HTTP/2 + Protocol Buffers) ile
değiştirilmesidir. Uygulama mantığı (canvas, delta, dosya yönetimi, kullanıcı yönetimi) büyük
ölçüde korunmuş; sadece **ağ iletişim katmanı** değiştirilmiştir.

---

## 1. Protokol Tanımı — YENİ DOSYA

### Proje 1 (TCP): `src/protocol/MessageType.java` + `Message.java` + `MessageBuilder.java`

Proje 1'de protokol elle yazılmış düz metin başlık + gövde formatındaydı:

```
Message-Type: REGISTER-REQUEST\r\n
Content-Length: 45\r\n
\r\n
username=ahmet;password_hash=abc;display_name=Ahmet
```

Bu format için 4 ayrı sınıf vardı:
- `MessageType.java` — 40'tan fazla enum sabiti
- `Message.java` — parse edilmiş mesaj nesnesi
- `MessageBuilder.java` — mesaj inşa eden yardımcı
- `MessageParser.java` — byte akışından mesaj ayrıştırıcı
- `BodyParser.java` — gövde alanlarını çözümleyen yardımcı

### Proje 2 (gRPC): `src/main/proto/paint_service.proto`

**Bu 5 sınıfın tamamı tek bir `.proto` dosyasıyla değiştirildi.**

```protobuf
service PaintService {
  rpc Register(RegisterRequest)   returns (RegisterResponse);    // Unary
  rpc Login(LoginRequest)         returns (LoginResponse);       // Unary
  rpc SubscribeToFile(SubscribeRequest) returns (stream CanvasEvent); // Server-Streaming
  rpc SendDelta(DeltaRequest)     returns (DeltaAck);            // Unary
  // ... toplam 15 RPC
}

message CanvasEvent {
  oneof event {
    DeltaBroadcast  delta    = 1;
    CursorBroadcast cursor   = 2;
    UserPresence    presence = 3;
    ForceClose      close    = 4;
  }
}
```

**Ne değişti:** Tüm mesaj formatları proto3 şeması ile tanımlanır. `protoc` derleyicisi otomatik
olarak `PaintServiceGrpc.java`, `RegisterRequest.java`, `CanvasEvent.java` vb. sınıfları üretir.
Manuel ayrıştırma (parse), serileştirme (serialize) kodu tamamen ortadan kalktı.

---

## 2. Sunucu Başlatma — DEĞİŞTİ

### Proje 1: `server/PaintServer.java`

```java
// TCP: ServerSocket ile bağlantı kabul et, her istemci için Thread aç
ServerSocket serverSocket = new ServerSocket(port);
while (running) {
    Socket clientSocket = serverSocket.accept();
    new ClientHandler(clientSocket, ...).start(); // her istemci = 1 thread
}
```

### Proje 2: `server/PaintServer.java`

```java
// gRPC: Netty tabanlı HTTP/2 sunucu, thread yönetimi gRPC'ye devredildi
server = ServerBuilder.forPort(port)
    .addService(ServerInterceptors.intercept(
        new PaintServiceImpl(...),
        new AuthInterceptor(sessionManager)
    ))
    .build();
server.start();
server.awaitTermination();
```

**Ne değişti:**
- `ServerSocket` → `ServerBuilder.forPort()`
- `ClientHandler` thread sınıfı tamamen silindi (gRPC thread havuzunu kendi yönetiyor)
- Kimlik doğrulama: her handler'da elle yazılmış kontrol → `AuthInterceptor` ile merkezi kontrol

---

## 3. Kimlik Doğrulama — YENİ SINIF

### Proje 1: `ClientHandler.java` içinde dağınık kontrol

```java
// Her mesaj handler metodunda tekrar tekrar:
String sessionId = msg.getSessionId();
Session session = sessionManager.getSession(sessionId);
if (session == null) {
    sendError(out, "UNAUTHENTICATED");
    return;
}
```

### Proje 2: `server/AuthInterceptor.java` (ServerInterceptor)

```java
public <Req, Resp> ServerCall.Listener<Req> interceptCall(
        ServerCall<Req, Resp> call, Metadata headers, ServerCallHandler<Req, Resp> next) {

    String method = call.getMethodDescriptor().getFullMethodName();

    if (method.endsWith("/Register") || method.endsWith("/Login")) {
        return next.startCall(call, headers); // token gerektirmez
    }

    String sessionId = headers.get(SESSION_KEY); // gRPC metadata'sından
    Session session = sessionManager.getSession(sessionId);
    if (session == null) {
        call.close(Status.UNAUTHENTICATED.withDescription("Geçersiz oturum"), new Metadata());
        return new ServerCall.Listener<>() {};
    }

    Context ctx = Context.current().withValue(SESSION_CONTEXT_KEY, session);
    return Contexts.interceptCall(ctx, call, headers, next); // session'ı context'e koy
}
```

**Ne değişti:**
- Session kontrolü **her RPC metodunun başında elle** yapılmak yerine interceptor otomatik çalışır
- Session ID artık mesaj gövdesinde değil, gRPC **Metadata** (HTTP/2 header) içinde taşınır
- `session-id` header'ı tüm stub çağrılarına otomatik ekleniyor (`withInterceptors(MetadataUtils...)`)

---

## 4. Servis İmplementasyonu — YENİ SINIF

### Proje 1: `server/ClientHandler.java` (~600 satır)

```java
// TCP mesaj tipine göre switch-case, her tip için ayrı handler
private void handleMessage(Message msg) {
    switch (msg.getType()) {
        case REGISTER_REQUEST -> handleRegister(msg);
        case LOGIN_REQUEST    -> handleLogin(msg);
        case DELTA_UPDATE     -> handleDelta(msg);
        // ... 20+ case
    }
}
```

### Proje 2: `server/PaintServiceImpl.java` (ImplBase'den türeyen sınıf)

```java
public class PaintServiceImpl extends PaintServiceGrpc.PaintServiceImplBase {

    @Override
    public void register(RegisterRequest req, StreamObserver<RegisterResponse> out) {
        boolean ok = userStore.register(req.getUsername(), req.getPasswordHash(), req.getDisplayName());
        out.onNext(RegisterResponse.newBuilder().setSuccess(ok).build());
        out.onCompleted();
    }

    @Override
    public void subscribeToFile(SubscribeRequest req, StreamObserver<CanvasEvent> observer) {
        // Bu çağrı BLOKLAYICI DEĞİL — observer açık kalır, sunucu push yapar
        broadcastManager.addSubscriber(fileId, username, observer);
        // Bağlantı kopunca broadcastManager.removeSubscriber() çağrılır
    }
}
```

**Ne değişti:**
- `switch-case` büyük dispatch bloğu → her RPC için ayrı `@Override` metot
- `StreamObserver<T>` ile hem yanıt göndermek (`out.onNext()`) hem hata döndürmek (`out.onError()`)
  aynı arayüzle yapılıyor
- `subscribeToFile`: istemciye push için TCP'deki broadcast listesi yerine **gRPC StreamObserver**
  doğrudan `BroadcastManager`'a kaydediliyor

---

## 5. Yayın Yöneticisi — DEĞİŞTİ

### Proje 1: `broadcast/BroadcastManager.java`

```java
// TCP: her istemcinin OutputStream'ine yazarak yayın
private final Map<String, List<PrintWriter>> fileSubscribers;

public void broadcastDelta(String fileId, String sender, ...) {
    for (PrintWriter pw : fileSubscribers.get(fileId)) {
        pw.println(MessageBuilder.build(MessageType.DELTA_BROADCAST, ...));
    }
}
```

### Proje 2: `broadcast/BroadcastManager.java`

```java
// gRPC: her istemcinin StreamObserver'ına yazarak yayın
private final ConcurrentHashMap<String, ConcurrentHashMap<String, StreamObserver<CanvasEvent>>>
    subscribers;

public void broadcastDelta(String fileId, String sender, String op, String params, int seq) {
    CanvasEvent event = CanvasEvent.newBuilder()
        .setDelta(DeltaBroadcast.newBuilder()
            .setUsername(sender).setOperation(op).setParams(params).setSeqNum(seq)
            .build())
        .build();
    broadcast(fileId, event, sender);
}

private void broadcast(String fileId, CanvasEvent event, String excludeUser) {
    Map<String, StreamObserver<CanvasEvent>> map = subscribers.get(fileId);
    if (map == null) return;
    for (Map.Entry<String, StreamObserver<CanvasEvent>> e : map.entrySet()) {
        if (!e.getKey().equals(excludeUser)) {
            synchronized (e.getValue()) {    // aynı observer'a eş zamanlı yazma engeli
                try { e.getValue().onNext(event); }
                catch (Exception ex) { /* bağlantı kopmuş, subscriber sonradan temizlenir */ }
            }
        }
    }
}
```

**Ne değişti:**
- `PrintWriter` (TCP metin yazımı) → `StreamObserver<CanvasEvent>` (gRPC protobuf)
- `Map<String, List<PrintWriter>>` → `ConcurrentHashMap<fileId, ConcurrentHashMap<user, observer>>`
- Mesaj formatı: elle oluşturulan metin → `CanvasEvent.newBuilder()` ile tip-güvenli protobuf nesnesi
- Dört farklı olay tipi (delta, cursor, presence, close) **tek bir stream** üzerinden `oneof` ile gönderiliyor

---

## 6. İstemci Bağlantı Katmanı — TAM DEĞİŞİM

### Proje 1: `client/net/ServerConnection.java` + `MessageListener.java`

```java
// TCP socket bağlantısı + gelen mesajlar için ayrı okuma thread'i
socket = new Socket(host, port);
outputStream = socket.getOutputStream();

// Gelen mesajları dinleyen arka plan thread'i
listener = new MessageListener(socket.getInputStream());
listener.addHandler(msg -> {
    switch (msg.getType()) {
        case DELTA_BROADCAST -> handleDelta(msg);
        case USER_JOINED     -> handleUserJoined(msg);
        // ...
    }
});
listener.start();
```

### Proje 2: `client/net/GrpcConnection.java`

```java
// gRPC: ManagedChannel (HTTP/2 bağlantı havuzu) + üretilmiş stub'lar
channel = ManagedChannelBuilder.forTarget("dns:///" + host + ":" + port)
    .usePlaintext()
    .build();

blockingStub = PaintServiceGrpc.newBlockingStub(channel);   // unary çağrılar
asyncStub    = PaintServiceGrpc.newStub(channel);            // streaming

// Kayıt — blocking (çağıran thread bloklar, SwingWorker/Thread içinde çağrılmalı)
public RegisterResponse register(String user, String hash, String display) {
    return blockingStub.register(RegisterRequest.newBuilder()
        .setUsername(user).setPasswordHash(hash).setDisplayName(display).build());
}

// Canlı yayın aboneliği — non-blocking, sunucu push yapar
public void subscribeToFile(String fileId, CanvasEventHandler handler) {
    withSessionAsync().subscribeToFile(
        SubscribeRequest.newBuilder().setFileId(fileId).build(),
        new StreamObserver<CanvasEvent>() {
            @Override public void onNext(CanvasEvent event) {
                switch (event.getEventCase()) {
                    case DELTA    -> handler.onDelta(event.getDelta());
                    case CURSOR   -> handler.onCursor(event.getCursor());
                    case PRESENCE -> handler.onUserPresence(event.getPresence());
                    case CLOSE    -> handler.onForceClose(event.getClose());
                }
            }
            @Override public void onError(Throwable t)  { handler.onStreamError(t); }
            @Override public void onCompleted()          { handler.onStreamCompleted(); }
        });
}
```

**Ne değişti:**
- `Socket` → `ManagedChannel` (HTTP/2 kanal, çoklu istek aynı bağlantıyı paylaşır)
- `MessageListener` (arka plan okuma thread'i) → `StreamObserver` (gRPC async callback)
- `messageType` ile switch-case dispatch → `event.getEventCase()` ile tip-güvenli switch
- Session ID: her mesajın gövdesine elle eklenmesi → `withInterceptors(MetadataUtils.newAttachHeadersInterceptor())` ile otomatik header

---

## 7. Build Sistemi — DEĞİŞTİ

### Proje 1: `Makefile` / elle javac derlemesi

```makefile
SOURCES := $(shell find src -name "*.java")
javac -cp lib/* -d bin $(SOURCES)
```

### Proje 2: `pom.xml` (Maven)

```xml
<!-- proto → Java kodu üretici -->
<plugin>
  <groupId>io.github.nethibernate</groupId>
  <artifactId>protobuf-maven-plugin</artifactId>
  <version>0.6.2</version>
</plugin>

<!-- META-INF/services dosyalarını birleştirerek fat-JAR -->
<plugin>
  <groupId>org.apache.maven.plugins</groupId>
  <artifactId>maven-shade-plugin</artifactId>
  <version>3.5.1</version>
  <configuration>
    <transformers>
      <transformer implementation=
        "...ServicesResourceTransformer"/> <!-- kritik: provider kayıtları korunur -->
    </transformers>
  </configuration>
</plugin>
```

**Ne değişti:**
- Bağımlılık yönetimi: elle indirilen `.jar` dosyaları → Maven Central'dan otomatik indirme
- `protobuf-maven-plugin`: `.proto` → `*Grpc.java` + `*OuterClass.java` üretimi
- `maven-shade-plugin` (assembly-plugin yerine): `META-INF/services/` dosyalarını birleştirmek
  **zorunlu** — aksi hâlde `DnsNameResolverProvider` ve `PickFirstLoadBalancerProvider` kaybolur

---

## Özet Tablo — Değişen / Değişmeyen Dosyalar

| Dosya / Paket             | Proje 1          | Proje 2           | Durum            |
|---------------------------|------------------|-------------------|------------------|
| `protocol/` paketi        | 5 sınıf (~600 satır) | —            | **SİLİNDİ**      |
| `paint_service.proto`     | —                | ~200 satır        | **YENİ**         |
| `generated.paint.*`       | —                | protoc çıktısı    | **YENİ (üretildi)**|
| `ServerConnection.java`   | TCP Socket       | —                 | **SİLİNDİ**      |
| `MessageListener.java`    | TCP okuma thread | —                 | **SİLİNDİ**      |
| `GrpcConnection.java`     | —                | gRPC stub wrapper | **YENİ**         |
| `ClientHandler.java`      | switch-case (~600 satır) | —        | **SİLİNDİ**      |
| `PaintServiceImpl.java`   | —                | ImplBase override | **YENİ**         |
| `AuthInterceptor.java`    | —                | ServerInterceptor | **YENİ**         |
| `PaintServer.java`        | ServerSocket     | ServerBuilder     | **DEĞİŞTİ**      |
| `BroadcastManager.java`   | PrintWriter list | StreamObserver map| **DEĞİŞTİ**      |
| `MainFrame.java`          | TCP callback     | gRPC CanvasEventHandler | **DEĞİŞTİ**|
| `Session.java`            | +socket alanı    | yalnızca token    | **DEĞİŞTİ**      |
| `DeltaProcessor.java`     | TCP import'ları  | TCP import'sız    | **KÜÇÜK DEĞİŞİM**|
| `UserStore`, `FileManager`, `Canvas`, `DeltaRecord` | aynı | aynı | **DEĞİŞMEDİ** |
| `CanvasPanel`, `ToolBar`, `UserListPanel` | aynı | aynı | **DEĞİŞMEDİ** |
