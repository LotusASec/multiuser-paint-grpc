# Multi-User Paint — gRPC

İstanbul Üniversitesi-Cerrahpaşa, Ağ İletişimi dersi Proje 2.

Birden fazla kullanıcının aynı anda aynı tuvali düzenleyebildiği, gerçek zamanlı çok kullanıcılı bir çizim uygulaması. İstemci-sunucu iletişimi **gRPC (HTTP/2 + Protocol Buffers)** ile sağlanır; tuval değişiklikleri server-streaming RPC aracılığıyla tüm bağlı istemcilere anlık olarak iletilir.

> Proje 1 (TCP tabanlı özel protokol) → Proje 2 (gRPC) geçişi olarak geliştirilmiştir.

---

## Özellikler

- Kullanıcı kaydı ve girişi (SHA-256 şifre hash)
- Çoklu dosya yönetimi — oluşturma, silme, erişim izni verme/alma
- Görüntü yükleme (PNG/JPG → tuval olarak açma)
- Gerçek zamanlı çizim senkronizasyonu (delta tabanlı)
- Diğer kullanıcıların imleçlerini canlı görme
- Kullanıcı giriş/çıkış bildirimleri
- Tuval operasyonları: kalem, silgi, doldur, dikdörtgen, daire, çizgi, yapıştır
- Oturum yönetimi ve heartbeat timeout
- Disk kalıcılığı (kullanıcılar, dosyalar ve delta logu)

---

## Teknolojiler

| Katman | Teknoloji |
|--------|-----------|
| İletişim protokolü | gRPC 1.64 (HTTP/2) |
| Mesaj formatı | Protocol Buffers 3 |
| Sunucu taşıma | Netty (grpc-netty-shaded) |
| İstemci arayüzü | Java Swing |
| Derleme | Maven 3 |
| Java sürümü | Java 21 |

---

## Mimari

```
İstemci (Swing)                     Sunucu (Netty/gRPC)
┌─────────────────────┐             ┌──────────────────────────┐
│ LoginPanel          │             │ AuthInterceptor           │
│ FileManagerPanel    │  HTTP/2     │  (session-id metadata)   │
│ CanvasPanel         │◄───────────►│ PaintServiceImpl          │
│ MainFrame           │  Protobuf   │  (15 RPC metodu)         │
│ GrpcConnection      │             │ BroadcastManager          │
│  blockingStub       │             │  (StreamObserver map)    │
│  asyncStub ─────────┼─────────────┼─► SubscribeToFile stream │
└─────────────────────┘             └──────────────────────────┘
```

### gRPC RPC Türleri

- **Unary (14 adet):** Register, Login, ListFiles, CreateFile, SendDelta, SyncCanvas vb.
- **Server-Streaming (1 adet):** `SubscribeToFile` — sunucu, tüm tuval olaylarını (delta, imleç, varlık, kapatma) açık stream üzerinden push eder.

---

## Kurulum ve Çalıştırma

### Gereksinimler

- Java 21+
- Maven 3.6+ (`sudo apt install maven` veya `brew install maven`)

### Derleme

```bash
git clone https://github.com/KULLANICI_ADI/multiuser-paint-grpc.git
cd multiuser-paint-grpc
mvn clean package
```

`target/` altında iki fat-JAR oluşur:
- `paint-server-jar-with-dependencies.jar`
- `paint-client-jar-with-dependencies.jar`

### Sunucuyu Başlatma

```bash
java -jar target/paint-server-jar-with-dependencies.jar [port]
# Varsayılan port: 8888
```

Örnek çıktı:
```
[INFO] [Main] Multi-User Paint gRPC Sunucu v2.0
[INFO] [Main] Port: 8888
[INFO] [PaintServer] gRPC sunucu başlatıldı — port: 8888
[INFO] [PaintServer] Veri dizini: data
```

### İstemciyi Başlatma

```bash
java -jar target/paint-client-jar-with-dependencies.jar
```

Bağlantı ekranında sunucu adresini (`localhost` veya IP) ve portu girin, ardından kayıt olun veya giriş yapın.

---

## Kullanım

1. **Kayıt / Giriş** — Uygulama açıldığında kullanıcı adı, şifre ve görünen ad ile kayıt olun.
2. **Dosya Yöneticisi** — Yeni dosya oluşturun veya var olan bir dosyayı açın. Diğer kullanıcılara erişim izni verebilirsiniz.
3. **Tuval** — Araç çubuğundan araç seçip çizmeye başlayın. Aynı dosyayı açan diğer kullanıcıların değişiklikleri anlık görünür.
4. **Çoklu İstemci** — Birden fazla terminalde istemci JAR'ı çalıştırarak gerçek zamanlı senkronizasyonu test edebilirsiniz.

---

## Proje Yapısı

```
src/main/
├── proto/
│   └── paint_service.proto       # Tüm RPC ve mesaj tanımları
└── java/
    ├── Main.java                 # Sunucu giriş noktası
    ├── server/
    │   ├── PaintServer.java      # gRPC sunucu başlatma
    │   ├── PaintServiceImpl.java # RPC implementasyonları
    │   └── AuthInterceptor.java  # Metadata tabanlı oturum doğrulama
    ├── session/                  # Oturum yönetimi
    ├── auth/                     # Kullanıcı kayıt/doğrulama
    ├── broadcast/                # Gerçek zamanlı yayın yöneticisi
    ├── file/                     # Dosya ve tuval yönetimi
    ├── delta/                    # Çizim operasyonları ve delta işleme
    ├── util/                     # Config, Logger
    └── client/
        ├── ClientMain.java       # İstemci giriş noktası
        ├── net/GrpcConnection    # ManagedChannel + stub yönetimi
        ├── model/                # CanvasModel, SessionInfo, FileEntry
        └── ui/                   # Swing arayüz bileşenleri
```

---

## Teknik Dokümanlar

| Doküman | İçerik |
|---------|--------|
| [DOKUMAN_1](DOKUMAN_1_gRPC_Degisiklikler.md) | TCP → gRPC geçişinde değişen kod parçaları |
| [DOKUMAN_2](DOKUMAN_2_Karsilastirma_Alternatifler.md) | Avantaj/dezavantaj ve alternatif teknoloji karşılaştırması |
| [DOKUMAN_3](DOKUMAN_3_Kod_Aciklamasi.md) | Genel mimari, akış diyagramları ve kod açıklaması |

---

## Lisans

Akademik kullanım — İÜC Ağ İletişimi dersi.
