# Doküman 2: gRPC vs TCP — Avantaj, Dezavantaj ve Alternatifler

## 1. Proje 1 (TCP) vs Proje 2 (gRPC) Karşılaştırması

### 1.1 Avantajlar — gRPC'nin TCP'ye Göre Üstünlükleri

#### a) Otomatik Serileştirme (Protocol Buffers)

| Kriter | TCP (Proje 1) | gRPC (Proje 2) |
|--------|--------------|----------------|
| Format | Elle yazılmış metin (`key=value;key2=val2`) | Binary protobuf |
| Boyut | ~80 byte (REGISTER-REQUEST için) | ~25 byte (aynı veri) |
| Tip güvenliği | Çalışma zamanında hata (string parse) | Derleme zamanında hata |
| Kod üretimi | Elle yazılan Builder/Parser | `protoc` otomatik üretir |

TCP'de bir kayıt isteği oluşturmak:
```java
// Proje 1: elle inşa, elle ayrıştırma, hata kolay
byte[] msg = MessageBuilder.build(MessageType.REGISTER_REQUEST,
    Map.of("username", user, "password_hash", hash, "display_name", display));
```

gRPC'de aynı işlem:
```java
// Proje 2: tip-güvenli, IDE otomatik tamamlar, yanlış alan adı derlenmez
RegisterRequest req = RegisterRequest.newBuilder()
    .setUsername(user)
    .setPasswordHash(hash)
    .setDisplayName(display)
    .build();
```

#### b) Yerleşik Kimlik Doğrulama Altyapısı

TCP'de her `ClientHandler` metodunda session kontrolü tekrarlanıyordu (~20 yerde).
gRPC'de `AuthInterceptor` bir kez yazılır, tüm RPC çağrılarına otomatik uygulanır:

```java
// gRPC: token HTTP/2 header'ında, interceptor her çağrıda çalışır
public void interceptCall(ServerCall call, Metadata headers, ServerCallHandler next) {
    String sid = headers.get(SESSION_KEY);  // gRPC metadata'sından otomatik
    // ... doğrula, Context'e koy, ya da UNAUTHENTICATED döndür
}
```

#### c) Server-Streaming ile Temiz Push Mimarisi

TCP'de broadcast için her istemcinin `OutputStream`'i tutuluyordu ve her push öncesi
oturum geçerliliği elle kontrol ediliyordu. gRPC'de `SubscribeToFile` → `stream CanvasEvent`
ile sunucu **açık HTTP/2 stream'i** üzerinden push yapar:

```
İstemci                    Sunucu
  |──SubscribeToFile(req)───>|
  |                          | (stream açık kalır)
  |<──CanvasEvent(delta)─────|  (başkası çizince)
  |<──CanvasEvent(cursor)────|  (imleç hareket edince)
  |<──CanvasEvent(presence)──|  (kullanıcı girince)
  |<──onCompleted()──────────|  (dosya kapanınca)
```

Bu yapı aşağıdaki avantajları sağlar:
- Her olay için ayrı bağlantı açılmaz (HTTP/2 multiplexing)
- Bağlantı koptuğunda gRPC framework otomatik `onError()` çağırır
- Sunucu `observer.onCompleted()` ile temiz kapatma yapabilir

#### d) Çoklu Bağlantı Yönetimi (HTTP/2 Multiplexing)

TCP'de her işlem (kayıt, giriş, dosya listele, delta gönder) genellikle aynı
socket üzerinden sıralı ilerler ya da çoklu bağlantı gerektirir. gRPC'de tek bir
`ManagedChannel` üzerinde onlarca eş zamanlı RPC çalışabilir:

```
Tek TCP bağlantısı       Tek gRPC kanalı (HTTP/2)
[stream 1] → Register
[stream 3] → Login        ← eş zamanlı
[stream 5] → ListFiles    ← eş zamanlı
[stream 7] → SubscribeToFile (açık stream, push alır)
```

#### e) Hata Yönetimi Standardizasyonu

TCP'de `ERROR` mesaj tipi ile özel hata protokolü gerekiyordu. gRPC'de `Status`
kodları (NOT_FOUND, UNAUTHENTICATED, PERMISSION_DENIED vb.) HTTP/2 standartlarına göre
otomatik iletilir:

```java
// Sunucu:
throw Status.NOT_FOUND.withDescription("Dosya bulunamadı: " + fileId).asRuntimeException();

// İstemci:
} catch (StatusRuntimeException e) {
    if (e.getStatus().getCode() == Status.Code.NOT_FOUND) { ... }
}
```

---

### 1.2 Dezavantajlar — gRPC'nin TCP'ye Göre Zayıflıkları

#### a) Kurulum Karmaşıklığı

- TCP: tek bir `ServerSocket`, sıfır dış bağımlılık
- gRPC: Maven, protobuf-maven-plugin, `protoc` binary, gRPC runtime (~8 MB JAR)
  Projede yaşanan sorunlar:
  - `maven-assembly-plugin` `META-INF/services/` dosyalarını birleştirmediği için
    `DnsNameResolverProvider` ve `PickFirstLoadBalancerProvider` kayboluyordu
  - `UdsNameResolverProvider` tüm adreslere öncelik kazandığı için bağlantı kurulamamıyordu
  - Bu sorunları çözmek için `maven-shade-plugin` + `ServicesResourceTransformer` + `dns:///` scheme gerekti

#### b) Debugging Zorluğu

TCP mesajları Wireshark'ta düz metin okunabilir:
```
Message-Type: DELTA-UPDATE\r\n
File-Id: abc123\r\n
operation=draw;x=100;y=200;color=ff0000
```

gRPC mesajları binary (protobuf) kodludur. Analiz için özel araç gerekir:
- `grpcurl` CLI aracı
- Wireshark gRPC dissector eklentisi
- gRPC server reflection API

#### c) Browser Desteği Yok (Düz gRPC)

Standart gRPC HTTP/2 framing, tarayıcıların `fetch()` / `XMLHttpRequest` API'si ile uyumsuz.
Web istemcisi için `grpc-web` ek bir proxy katmanı gerektirir. Bu projede Java Swing
istemcisi kullandığımız için sorun yok, ancak web tabanlı bir istemci yazılmak istenirse
gRPC doğrudan kullanılamaz.

#### d) Küçük Mesajlarda Ek Yük (Overhead)

gRPC her mesaja 5-byte "length-prefixed message" çerçevesi ekler ve HTTP/2 HEADERS frame'i
birkaç yüz byte ek başlık taşır. Çok küçük ve çok sık gönderilen mesajlar (örn. imleç
pozisyonu her 16 ms'de güncelleme) için bu overhead göze batabilir.

---

## 2. Alternatif Teknolojiler — Kullanılsaydı Ne Olurdu?

### 2.1 REST / HTTP (Spring Boot veya Servlet)

**Nasıl çalışırdı:**
```
POST /api/register     { "username": "ahmet", "password": "..." }
POST /api/login        { "username": "ahmet", "password": "..." }
POST /api/delta        { "fileId": "xxx", "operation": "draw", ... }
GET  /api/events/{fileId}   ← Server-Sent Events (SSE) ile push
```

**Avantajları:**
- Tarayıcıdan doğrudan erişilebilir (web istemcisi kolayca yazılır)
- Postman, curl ile test edilebilir
- Her Java geliştiricisi HTTP bilir

**Dezavantajları:**
- Server-Sent Events tek yönlü; WebSocket eklenmeden tam çift yönlü iletişim yok
- Mesaj doğrulama ve tip güvenliği için ek framework (Jackson, Bean Validation) gerekir
- HTTP/1.1 ile her istek yeni bağlantı → yüksek gecikme; HTTP/2 gerekirse yapılandırma karmaşık
- Bu projedeki gerçek zamanlı çizim için SSE yeterli olabilirdi ama gRPC stream kadar verimli değil

### 2.2 WebSocket (javax.websocket / Tyrus)

**Nasıl çalışırdı:**
```java
// Sunucu
@ServerEndpoint("/ws/paint")
public class PaintEndpoint {
    @OnMessage
    public void onMessage(String json, Session session) {
        JsonObject msg = JsonParser.parseString(json).getAsJsonObject();
        String type = msg.get("type").getAsString();
        switch (type) {
            case "REGISTER" -> handleRegister(msg, session);
            // ...
        }
    }
}
```

**Avantajları:**
- Tam çift yönlü, gerçek zamanlı (bu proje için ideal boyut)
- Tarayıcı desteği mükemmel
- Proje 1'deki TCP mantığına en yakın geçiş yolu

**Dezavantajları:**
- Mesaj formatı (JSON vs binary) elle tanımlanmalı — Proje 1'den farkı yok
- Tip güvenliği ve kod üretimi yok (JSON string ayrıştırma hataları çalışma zamanında)
- Kimlik doğrulama için özel mekanizma (JWT header, custom handshake) gerekir
- Sunucu tarafı ölçekleme için yapılandırma karmaşık

**Sonuç:** WebSocket bu proje için gRPC'ye göre daha kolay başlanabilir, ancak uzun vadede
protokol yönetimi (versiyon, tip güvenliği) daha zor.

### 2.3 Apache Kafka / RabbitMQ (Mesaj Kuyruğu)

**Nasıl çalışırdı:**
```
İstemci → Kafka topic "deltas" → Sunucu tüketir → "broadcasts" topic → İstemciler tüketir
```

**Avantajları:**
- Yüksek ölçeklenebilirlik (milyonlarca mesaj/saniye)
- Kalıcı mesaj geçmişi (delta log'ları otomatik saklanır)
- Sunucu çöküp yeniden başladığında delta'lar kaybolmaz

**Dezavantajları:**
- Ayrı bir Kafka/RabbitMQ kurulumu gerekir (karmaşık dağıtım)
- Gerçek zamanlı düşük gecikme garantisi zor
- İstemci → broker → sunucu → broker → istemci: fazladan atlama, gecikme artar
- Bu proje için **aşırı mühendislik** (over-engineering)

### 2.4 RSocket

**Nasıl çalışırdı:**
- TCP veya WebSocket üzerinde çalışan, gRPC'ye benzer ancak daha esnek bir protokol
- Request-Stream, Request-Channel (çift yönlü stream) modları var

**Avantajları:**
- Back-pressure desteği (istemci ne kadar mesaj alabileceğini söyler)
- TCP/WebSocket/HTTP/2 taşıma katmanı seçilebilir
- Spring ekosisteminde iyi destek (Spring Webflux + RSocket)

**Dezavantajları:**
- gRPC kadar yaygın değil (daha az topluluk kaynağı)
- Protobuf gibi olgun bir şema sistemi yok (JSON veya custom binary)
- Bu projedeki ölçekte avantajları belirgin değil

### 2.5 MQTT (IoT protokolü)

**Neden uygun değil:**
- Pub/Sub mimarisi: istemciler topic'e yayın yapar, sunucu dinler
- Kimlik doğrulama primitif (basit kullanıcı adı/şifre)
- İkili (canvas byte, delta) büyük veri aktarımı için tasarlanmamış
- Ağ iletişimi dersinde akademik değeri düşük

---

## 3. Neden gRPC Doğru Seçimdi?

Bu proje için gRPC'nin seçilmesini haklı kılan üç temel özellik:

### 3.1 Server-Streaming ile Doğal Push Mimarisi
Çizim uygulamasındaki en kritik gereksinim: **bir istemci çizince diğerleri anlık görmeli**.
gRPC `stream CanvasEvent` bu gereksinimi protokol düzeyinde destekler; TCP'de bu için özel
thread + socket yönetimi gerekirken gRPC'de `observer.onNext(event)` yeterlidir.

### 3.2 Tip Güvenliği ve Şema Yönetimi
Proje genişledikçe (yeni operasyon tipleri, yeni alanlar) `.proto` dosyasına alan eklenir,
`protoc` yeni kodu üretir, derleme hataları değişiklikleri zorlar. TCP'deki string parse
kodunda bu güvence yoktur.

### 3.3 Akademik Öğrenme Değeri
gRPC; HTTP/2, Protocol Buffers, RPC paradigması, interceptor pattern gibi endüstride yaygın
kullanılan teknolojileri bir arada sunar. Ağ iletişimi dersinde bu teknolojilerin pratikte
nasıl birleştiğini göstermek açısından TCP'den sonra gRPC ideal bir ikinci adımdır.

---

## 4. Karar Matrisi

| Kriter                        | Özel TCP | gRPC | REST+SSE | WebSocket | Kafka |
|-------------------------------|----------|------|----------|-----------|-------|
| Gerçek zamanlı push           | ✓        | ✓✓   | ✓        | ✓✓        | ✓     |
| Tip güvenliği                 | ✗        | ✓✓   | ✗        | ✗         | ✗     |
| Binary verimlilik             | ✗        | ✓✓   | ✗        | ✓         | ✓     |
| Kolay kurulum                 | ✓✓       | ✗    | ✓        | ✓         | ✗✗    |
| Browser desteği               | ✗        | ✗    | ✓✓       | ✓✓        | ✗     |
| Debugging kolaylığı           | ✓✓       | ✗    | ✓✓       | ✓         | ✓     |
| Endüstri kullanımı            | ✗        | ✓✓   | ✓✓       | ✓         | ✓✓    |
| Akademik öğrenme değeri       | ✓        | ✓✓   | ✓        | ✓         | ✓     |
