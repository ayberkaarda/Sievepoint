<div align="center">

<picture>
  <source media="(prefers-color-scheme: dark)" srcset="docs/images/logo-dark.svg">
  <img src="docs/images/logo.svg" alt="Sievepoint" width="340">
</picture>

**Müşteri beklerken karar veren dolandırıcılık tespiti. Her ödeme gerekçesiyle birlikte tek bir karar alır, aynı ödemeler yeniden işlendiğinde aynı kararlar çıkar.**

[English](README.md) | Türkçe

[![CI](https://github.com/ayberkaarda/Sievepoint/actions/workflows/ci.yml/badge.svg)](https://github.com/ayberkaarda/Sievepoint/actions/workflows/ci.yml)
[![License: MIT](https://img.shields.io/badge/license-MIT-blue.svg)](LICENSE)

<img src="docs/images/cases.png" alt="Sievepoint konsolu: bakılması gereken ödemelerin listesi, açık olanın puanı ve eşleşen her kural için bir cümle" width="900">

</div>

> **Ön sürüm.** Altı fazın tamamı bitti ve entegrasyon, hata, yük ve tarayıcı testleriyle doğrulandı. Henüz etiketli bir sürüm yok. Ayrıntı: [Proje durumu](#proje-durumu).

**Sorun.** Bir kart Ankara'da, yirmi dakika sonra da Lizbon'da ödeme yapar. Lizbon'daki terminal çevrimdışıydı, bu yüzden ödemesi daha yeni bir ödemeden sonra gelir. Tam o sırada bir motor çöker. Biri az önce bir sınırı değiştirmiştir, gelecek ay da bir müşteri ödemesinin neden reddedildiğini sorar. Sievepoint her ödemeye hemen yanıt verir, neye baktığını yazar ve bütün ayı yeniden karara bağlayıp sonucun değişmediğini gösterebilir.

**Göz atmaya değer:**

- **Her pull request'te yük altında öldürülüyor.** Ödemeler gelirken bir motor, Kafka ve PostgreSQL `SIGKILL` ile sonlandırılır. Sonunda her ödemenin tam olarak bir kararı vardır ([rapor](docs/benchmarks.md#killing-parts-of-it)).
- **Tek bir masaüstü bilgisayarda saniyede 15.000 ödeme,** p99 değeri 126 ms. Rapor, sistemin hangi hızda geride kaldığını da gösteriyor ([rapor](docs/benchmarks.md#how-long-a-payment-waits)).
- **455.860 karar yeniden verildi, hepsi aynı çıktı.** Üstelik kurallar bu arada değiştirilmişti ([ADR-0013](docs/adr/0013-replay.md)).
- **Gecikme müşteriye göre ölçülüyor.** Çevrimdışı kalan bir terminal, başkalarının ödemelerini gecikmiş saydırmaz ([ADR-0007](docs/adr/0007-late-payments.md)).
- **Yeni bir kural önce gölgede çalışabiliyor.** Karar veren motor onu da sorar. Konsol kaç sonucun değişeceğini, yalnızca bir sürümle eşleşen ödemelerin de kaçının dolandırıcılık olarak etiketlendiğini gösterir ([ADR-0011](docs/adr/0011-shadow-mode.md)).
- **Kurallar kod değil, veri.** Kimse API üzerinden motora bir şey çalıştıramaz ([ADR-0003](docs/adr/0003-rules-are-data.md)).

## Özellikler

- **Altı tür kural:** tutar, sıklık, imkânsız yolculuk, yeni cihaz, alışılmadık harcama ve birçok müşteri için ödeme yapan tek cihaz.
- **Kurallar motor çalışırken değişir.** Sürümler etkinleştirilir, geri alınır ve kaldırılır. Her karar hangi kural kümesiyle verildiğini söyler.
- **Açıklanan kararlar.** Puan, sorulan her kural ve kuralın gördüğü değerler kararın içindedir.
- **Geciken ve yinelenen ödemeler** bilinçli olarak ele alınır. Bozuk kayıtlar geldikleri gibi, nedeniyle birlikte kenara konur.
- **Vakalar.** Analistler ödemeleri dolandırıcılık ya da meşru olarak işaretler ve işareti geri alabilir.
- **Yeniden oynatma.** Geçmiş, o günün kurallarıyla ya da başka bir sürümle, ayrı bir süreçte yeniden karara bağlanır.
- **Üreteç.** Bir tohum değerinden müşteriler ve beş dolandırıcılık örüntüsü üretir.
- **Konsol.** Vakalar, kurallar ve yeniden oynatmalar için.
- **Metrikler, izler ve bir pano.** Tek bir iz, ödemeden PostgreSQL'deki satıra kadar uzanır.

Kapsam dışı: makine öğrenmesi, onaylanmış ödemeleri geri alma ve gerçek kart verisi.

## Mimari

```mermaid
flowchart LR
  G["Üreteç<br/>kurgusal müşteriler"]
  WEB["Konsol<br/>Angular"]
  K[("Kafka<br/>ödemeler, kararlar,<br/>kurallar, uyarılar, bozuk kayıtlar")]
  subgraph many["Motor (Kafka Streams, istenen sayıda örnek)"]
    D["Karar<br/>kurallar, puan"]
    H[("Diskteki durum<br/>her müşterinin geçmişi")]
  end
  subgraph server["Sunucu (Spring Boot)"]
    API["API<br/>kurallar, kararlar, vakalar"]
    R["Yeniden oynatma<br/>ayrı bir süreç"]
  end
  PG[("PostgreSQL<br/>kararlar, sürümler, vakalar")]

  G -- ödemeler --> K
  K -- "ödemeler, kurallar" --> D
  D <--> H
  D -- "kararlar, uyarılar" --> K
  K -- kararlar --> API
  API -- kurallar --> K
  K -- "ödemeler, kararlar" --> R
  API --> PG
  R --> PG
  WEB --> API
```

**Kritik yol: motor karar verdi ama kaydedemeden öldü**

```mermaid
sequenceDiagram
  participant T as Kasa
  participant K as Kafka
  participant E1 as Motor 1
  participant E2 as Motor 2
  T->>K: ödeme 7f3
  K->>E1: ödeme 7f3
  E1->>K: karar ve yeni geçmiş, açık bir işlemde
  Note over E1: öldürülür
  Note over K: yalnızca tamamlanmış kayıtları okuyanlar bunu görmez
  K->>K: 10 saniye sonra: motor 1 yok, işlemi at
  K->>E2: motor 1'in müşterileri, geçmişleri, ödeme 7f3
  E2->>K: karar ve geçmiş, tamamlandı
  K->>T: tek bir karar
```

Konular, bir ödemenin izlediği yol ve ters gidebilecekler [docs/architecture.md](docs/architecture.md) dosyasında, kararların gerekçeleri [docs/adr/](docs/adr/) klasöründe. Belgeler İngilizcedir.

## Garantiler

| Söz | Neden tutulur |
|---|---|
| Geçerli bir ödeme, iki kez gönderilse de tek bir karar alır | Ödemeyi okumak, geçmişi değiştirmek ve kararı yazmak tek bir Kafka işlemidir. Geçmiş, son bir günün ödemelerini tanır ([ADR-0001](docs/adr/0001-kafka-streams.md)) |
| Her karar açıklanabilir | Puanı, sorulan her kuralın sürümünü ve kuralların gördüğü değerleri taşır |
| Hiçbir motor yarım bir değişiklikle karar vermez | Etkin kurallar ve sınırlar tek bir bütündür, yenisi eskisinin yerine bütün olarak geçer ([ADR-0009](docs/adr/0009-how-rules-reach-the-engines.md)) |
| 5 dakikaya kadar gecikme sonucu değiştirmez | Kurallar ödemeden önce gelene değil, ödemeden önce olana bakar ([ADR-0007](docs/adr/0007-late-payments.md)) |
| Aynı ödemeler aynı kurallarla aynı kararları alır | Hiçbir kural bilgisayarın saatini ya da başka bir müşteriyi görmez. Yeniden oynatma her değeri karşılaştırır |
| Yeniden oynatma motoru etkilemez | Yalnızca okur ve geçmişi kendi belleğinde tutar ([ADR-0013](docs/adr/0013-replay.md)) |

Bir günden daha uzun süre sonra yeniden gönderilen ödeme ikinci bir karar alır. Bu yüzden kararları okuyanlar anahtar olarak ödemenin numarasını kullanır.

## Ekran görüntüleri

Kurgusal müşterilerle çalışan sistemden, görünmez bir tarayıcıyla alındı.

### Vakalar

![Dolandırıcılık olarak işaretlenmiş bir ödeme ve işareti geri alma düğmesi](docs/images/case-marked.png)

![Açık vaka kalmadığında konsol](docs/images/cases-empty.png)

### Kurallar

Gölgedeki sürüm etkin olanın yanında: ne değişirdi ve hangisi haklıydı.

![Bir kuralın sürümleri ve gölgedeki sürümün etkin olanla karşılaştırması](docs/images/rules.png)

Hiçbir şey tek tıkla etkinleşmez.

![Etkin sürümü ve yerine geçecek olanı yan yana gösteren onay penceresi](docs/images/activate-confirm.png)

![Bir sürüm geri alınmadan önceki onay penceresi](docs/images/roll-back-confirm.png)

### Yeniden oynatma

![Yeniden oynatma raporu: kaç karar aynı çıktı](docs/images/replay.png)

### Telefon

<p>
  <img src="docs/images/phone-cases.png" alt="Telefonda bir vaka" width="270">
  <img src="docs/images/phone-rules.png" alt="Telefonda kurallar" width="270">
</p>

## Modüller

| Modül | İçerik |
|---|---|
| `domain` | Kurallar, ödemeler, geçmiş ve kararlar. Yalnızca JDK'ya bağlıdır |
| `schemas` | Konuların Avro şemaları ve bunlarla `domain` arasındaki dönüşüm |
| `engine` | Karar verir. Konunun bölümleriyle birlikte büyüdüğü için ayrı bir süreçtir |
| `server` | API, kurallar, kararlar, vakalar ve yeniden oynatma. PostgreSQL'i yalnızca o kullanır |
| `generator` | Müşterileri ve dolandırıcıları oynar, ölçüm yapar ve eksik karar olmadığını dışarıdan denetler. Canlı ortamda gerekmez |
| `web` | Konsol. API tipleri [docs/openapi.json](docs/openapi.json) dosyasından üretilir, dosyanın güncelliğini bir test denetler |

## Teknolojiler

| Alan | Seçim |
|---|---|
| Dil | Java 25, TypeScript |
| Akış | Kafka 4, tam olarak bir kez işleyen Kafka Streams, Avro, Confluent Schema Registry |
| Servis | Spring Boot 4.2, Spring Security, `JdbcClient` ile açık SQL |
| Veri | PostgreSQL 18, Flyway |
| Konsol | Angular, sade CSS |
| Gözlemlenebilirlik | Micrometer, OpenTelemetry, Grafana |
| Testler | JUnit, jqwik, Testcontainers, ArchUnit, Vitest, Playwright |

## Hızlı başlangıç

**Gereksinim:** Docker ve Docker Compose.

```sh
git clone https://github.com/ayberkaarda/Sievepoint.git
cd Sievepoint
docker compose up -d --build
```

http://localhost:3000 adresini açın ve `demo-admin-key-change-me-0123456789` ile girin. Üreteç önce 5.000 kurgusal müşterinin bir aylık ödemelerini, yaklaşık 455.000 kaydı gönderir, sonra gerçek zamanlı olarak sürdürür. İlk vakalar birkaç saniye içinde görünür.

API http://localhost:8080 adresinde, belgeleri http://localhost:8080/docs adresindedir. Daha çok ödemeyi incelemeye ayırmak için sınırları değiştirin. `revision` değeri, `GET /v1/ruleset` yanıtındaki sayıdır:

```sh
curl -s localhost:8080/v1/ruleset -H 'Authorization: Bearer demo-admin-key-change-me-0123456789'
curl -s -X PUT localhost:8080/v1/ruleset/limits \
  -H 'Authorization: Bearer demo-admin-key-change-me-0123456789' \
  -H 'Content-Type: application/json' \
  -d '{"revision": 5, "review": 30, "decline": 70}'
```

Motorlar yeni sınırları, değişiklik kendilerine ulaşınca, genellikle bir saniye içinde ve yeniden başlatılmadan kullanır. Bu arada kuralları başka biri değiştirdiyse yanıt `409` olur ve hiçbir şey değişmez.

`docker compose down -v` her şeyi durdurur ve verileri siler.

## Gözlemlenebilirlik

```sh
SIEVEPOINT_TELEMETRY=true docker compose --profile observability up -d --build
```

http://localhost:3001 adresindeki Grafana'da Sievepoint adlı bir pano vardır: ödemelerin ne kadar beklediği, kaçının sırada olduğu, hangi kuralların eşleştiği ve nelerin kenara konduğu. Ölçümlerin anlamı [docs/architecture.md](docs/architecture.md#watching-it) dosyasında.

![Ödemelerin bekleme süresini, saniyedeki kararları ve her kuralın eşleşmelerini gösteren pano](docs/images/grafana.png)

## Ölçümler

Dört iş parçacıklı tek bir motor ve 50.000 müşteri. Süre, ödemenin gönderilmesi gereken andan tamamlanmış kararının okunabildiği ana kadardır:

| Saniyedeki ödeme | p50 | p95 | p99 |
|---:|---:|---:|---:|
| 1.000 | 35 ms | 63 ms | 88 ms |
| 5.000 | 36 ms | 62 ms | 73 ms |
| 15.000 | 42 ms | 90 ms | 126 ms |
| 20.000, fazla geliyor | 563 ms | 1.849 ms | 2.324 ms |

<img src="docs/images/failures.svg" alt="Bir motor, Kafka ve PostgreSQL öldürülürken her saniye için p50 ve p99, logaritmik ölçekte" width="760">

Hata deneyinde iki motor müşterileri paylaşır. Biri öldürüldüğünde ödemeler, diğeri işi devralana kadar en çok 10,6 saniye bekler. 158.733 ödemeden hiçbiri kaybolmadı, hiçbirine iki kez karar verilmedi.

Kurallar seçilirken kullanılmayan bir tohum değerinde, durdurulan ödemelerin %65'i dolandırıcılıktı. Dürüst ödemelerin binde 0,6'sı durduruldu. Ödemeler de dolandırıcılık da kurgusaldır, bu yüzden bu sayılar gerçek müşteriler hakkında bir şey söylemez.

Her şey tek bir masaüstü bilgisayarda çalıştı. Yöntem, bütün koşular ve sınırları: [docs/benchmarks.md](docs/benchmarks.md).

## Testleri çalıştırma

```sh
./gradlew build                        # biçim, statik analiz, bütün testler; JDK 25 ve Docker ister
cd web && pnpm install
pnpm typecheck && pnpm lint && pnpm test && pnpm build
```

`scripts/smoke.sh` çalışan bir sistemi, bir yeniden oynatma dahil, dışarıdan denetler. `load/failures.sh` ödemeler gelirken sistemi öldürür, `load/throughput.sh` bekleme süresini ölçer, `load/detection.sh` kuralların neyi bulduğunu sayar.

## CI

Her pull request şu işlerden geçmek zorundadır:

| İş | Denetlenen |
|---|---|
| `build` | Uyarıları hata sayan Error Prone, biçim, gerçek Kafka ve PostgreSQL ile birim, özellik ve entegrasyon testleri |
| `web` | API belgesiyle uyuşan tipler, lint, birim testleri, üretim derlemesi |
| `stack` | Compose sistemi dışarıdan: her ödemenin tek bir kararı var, yeniden oynatma aynı sonucu veriyor, erişilebilirlik denetimli tarayıcı testleri |
| `failures` | Bir motor, Kafka ve PostgreSQL yük altında öldürülür, sonra ödemeler ve kararlar sayılır |
| `dependencies` | İki derlemenin kilitli bağımlılıklarındaki bilinen açıklar |

## Güvenlik notları

- `docker-compose.yml` içindeki parolalar ve yönetici anahtarı örnektir. Başka hiçbir yerde kullanmayın.
- Compose'daki Kafka ve şema kayıt servisi parolasızdır ve dışarı açılmaz. Konulara yazabilen herkes ödeme uydurabilir, bu yüzden gerçek bir kurulumda erişim kuralları gerekir.
- Konsol API anahtarını sekmenin oturum deposunda tutar ([ADR-0015](docs/adr/0015-an-api-key-in-the-browser.md)). Kullanana gerekenden fazlasını yapabilen bir anahtar vermeyin.
- Sunucu, karar ve sürüm ekleyebilen ama bunları değiştiremeyen ve silemeyen bir veritabanı rolüyle çalışır. Göçler ayrı bir süreçte, başka bir rolle çalışır.
- Compose portları yalnızca yerel adreste açar.

## Proje durumu

| Faz | Kapsam | Durum |
|---|---|---|
| 1 | Üreteç, şemalar, geçmişe bakmayan kurallar, bozuk kayıtlar | Tamamlandı |
| 2 | Müşteri geçmişi, zaman pencereleri, geciken ve yinelenen ödemeler | Tamamlandı |
| 3 | Kural sürümleri, geri alma, karar deposu | Tamamlandı |
| 4 | Gölge modu, yeniden oynatma, vakalar | Tamamlandı |
| 5 | Gözlemlenebilirlik, hata deneyleri, ölçümler | Tamamlandı |
| 6 | Konsol | Tamamlandı |

### Bilinen sınırlar

- Bir motor öldürüldüğünde müşterileri yaklaşık 10 saniye bekler. Kafka'nın emin olması bu kadar sürer.
- Kart denemeleri beşinci ödemede, ortak cihaz ise dördüncü müşterisinde fark edilir. O ana kadarki ödemeler onaylanmış olur.
- Yeniden oynatma konuları her zaman baştan okur ve bütün müşterilerin profillerini bellekte tutar.
- Kararlar ve vakalar sonsuza kadar saklanır. Eskileri silen bir şey henüz yok.
- Bütün tutarlar tek bir para birimindedir.
- Ölçümler tek bir Kafka sunucusuyla yapıldı. Kopya tutan üç sunucu daha yavaştır.
- Konsoldan bir kurala yeni sürüm eklenebilir, ama yepyeni bir kural ya da anahtar oluşturulamaz. API'den oluşturulabilir.
- Konsol yalnızca Chromium'da ve gerçek telefon yerine benzetilmiş dokunuşla denendi.

## Proje yapısı

```
domain/       çerçeveden bağımsız kurallar
schemas/      konuların içeriği
engine/       Kafka Streams, müşterilerin durumu
server/       API, vakalar, yeniden oynatma, göçler
generator/    kurgusal müşteriler, ölçümler, denetim
web/          konsol
deploy/       Grafana panosu
load/         yük testi ve hata deneyi
scripts/      örnek veri ve duman testi
docs/         mimari, ölçümler, kararlar
```

## Belgeler

| Belge | İçerik |
|---|---|
| [docs/architecture.md](docs/architecture.md) | Parçalar, konular, kurallar, geciken ödemeler, ters gidebilecekler, metrikler |
| [docs/benchmarks.md](docs/benchmarks.md) | Verim, hatalar, yeniden oynatma ve tespit: yöntem, sayılar ve sınırlar |
| [docs/adr/](docs/adr/) | Karar kayıtları |

## Katkı

Sorun bildirimlerine ve pull request'lere açığız. Önce yukarıdaki testleri çalıştırın. API değişikliği yeni bir `docs/openapi.json` ve `web` içinde `pnpm api` ister, eksikse derleme söyler. `main` dalındaki göçler asla değiştirilmez.

## Lisans

[MIT Lisansı](LICENSE) ile yayımlanır.
