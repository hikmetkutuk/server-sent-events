# ADR-0001: Teknik yığın ve modül yapısı

## Durum
Kabul edildi (2026-12-17). 2026-12-22'de `reset` ölçütü değişti ve sürümler doğrulandı.
2026-12-24'te akış testlerinin istemcisi değişti, `memory` moduna sipariş akışı sınırı eklendi ve duyuru ucunun açık kalması yazıldı.
2026-12-25'te Redis deposu yazıldı; `last` alanı, sipariş yazma betiği ve komut zaman aşımları eklendi.
Aynı gün Redis kesintisinde dönen yanıt ve siparişin yeniden denemesi yazıldı.
2026-12-28'de sipariş listesi ve sayaçlar Redis'e taşındı. Aynı gün imaj, compose ve Nginx kararları ile
arayüzün yeniden bağlanma kuralları eklendi.
2026-12-29'da sipariş akışının bitişi, gizli sekmenin kapattığı akışlar, deney paneli, ham görünüm ve `client`'ın kuralları eklendi.
Aynı gün CI, rehber ve README ekran görüntüsü kararları ile yayın öncesi güvenlik düzeltmeleri yazıldı.

## Bağlam
`server-sent-events`, Spring WebFlux ile Server-Sent Events'i (SSE) uçtan uca gösteren bir rehber projesidir.
Okur protokolün her alanını, yeniden bağlanmayı ve çok instance'lı dağıtımı hem kodda hem tarayıcıda görebilmelidir.
Senaryo canlı sipariş takibidir. Yanında bir deney paneli var: bağlantıyı koparma, olay patlaması, istemciyi
yavaşlatma ve yayımlayan instance'ı seçme.

Yığını belirleyen gereksinimler:
- `Flux<ServerSentEvent<T>>`, `Sinks.Many` ile yayın ve aboneye özel akış, kopuşta `doOnCancel` ile temizlik.
- `Last-Event-ID` ile sınırlı yeniden oynatma. Pencere dışına düşen istemciye `event: reset` gider.
- Olay `id`'si akış başına artar, istemci için opaktır ve `<milisaniye>-<sıra>` biçimindedir.
- Nginx arkasında `app1`/`app2` + Redis. `memory` modunda olayın yalnızca kendi instance'ına gittiği görülür.
- Ham akış görünümü: arayüzde `: ping` yorumu ve çok satırlı `data` satır satır görünür.
- Java `WebClient` ile SSE tüketen istemci (`--slow`).
- Testler: `WebTestClient`, `StepVerifier`, `VirtualTimeScheduler`, Testcontainers Redis, Playwright.

Kısıtlar: okur projeyi yalnızca JDK 25 ve Docker ile çalıştırabilmelidir. Çalışma ortamında Sonar benzeri
hook'lar TypeScript'i `tsconfig` ile tip denetiminden geçiriyor.

## Karar

### Dil ve derleme
- Java 25, Gradle toolchain ile sabit. Gradle Kotlin DSL, wrapper 9.9.4. Ortak ayarlar (toolchain, test, Spotless)
  kök build dosyasında, `buildSrc` yok.
- Spring Boot 4.2.1. Bağımlılık sürümleri Boot BOM'undan gelir.

### Sunucu
- Spring WebFlux (Reactor Netty). Spring MVC ve `SseEmitter` kullanılmıyor.
- Uç noktalar `@RestController` ile yazılır. `@RequestHeader("Last-Event-ID")` SSE'nin sözleşmesini metot imzasında
  gösterir. Fonksiyonel router karşılığı rehberde tek bir kod parçasıyla anlatılır.
- `POST /api/announcements` her profilde açıktır ve kimlik doğrulaması istemez, çünkü duyuru senaryonun sıradan bir
  parçasıdır ve çok satırlı `data` örneğini o verir. Metin en çok 500 karakterdir. `/api/lab/**` ise yalnızca `demo`
  profilinde vardır.
- Bu yüzden uygulamaya erişen herkes bütün aktivite istemcilerine istediği metni gönderebilir ve son 500 olaylık
  yeniden oynatma penceresini doldurabilir. Pencere dolunca geride kalan istemci `reset` alır. Duyuruyu kapatmak
  pencereyi korumaya yetmez, sipariş olayları da aynı akışa yazılır. Uygulama güvenilmeyen kullanıcılara
  açılacaksa önce duyuruya yetki, iki uca da istemci başına istek sınırı eklenmelidir.

### Modüller

```
server-sent-events/
├─ app/      Spring Boot WebFlux: akışlar, sipariş, deney paneli, olay deposu, metrikler
├─ client/   düz main: WebClient ile SSE tüketen komut satırı istemcisi
├─ web/      Vite + TypeScript arayüz; derlenince app'in static/ klasörüne girer
├─ docker/   nginx.conf
├─ scripts/  demo.sh
├─ Dockerfile
└─ compose.yaml
```

```mermaid
graph TD
    Browser["Tarayıcı<br/>(EventSource + ham görünüm)"] --> Nginx["Nginx"]
    Client["client<br/>(WebClient, --slow)"] --> Nginx
    Nginx --> App1["app1"]
    Nginx --> App2["app2"]
    App1 -->|"XADD / XRANGE / XREAD BLOCK"| Redis[("Redis Streams")]
    App2 -->|"XADD / XRANGE / XREAD BLOCK"| Redis
```

- `app` paketleri özelliğe göre ayrılır: `stream`, `order`, `lab`, `event`, `store`, `metrics`. Olay modeli
  `sealed interface` + `record` olarak `event` paketindedir, olay adları tek yerde sabittir.
- `client` bir Spring Boot uygulaması değildir. Yalnızca `spring-webflux`, `reactor-netty` ve Jackson'a bağlıdır.
  Çalışırken `spring-context` de gerekir, çünkü `WebClient`'ın Reactor Netty bağlayıcısı oradaki bir arayüzü uygular.
  Olayları kendi küçük `record`'larıyla okur ve sunucu koduna bağımlı değildir. Böylece okur istemcinin yalnızca
  protokolü bildiğini görür.
- `WebClient` olayları ayrıştırır ama yeniden bağlanmaz. Son kimliği saklamak, `Last-Event-ID` göndermek, `retry`
  süresini beklemek ve `204`'te durmak `client`'ın işidir. `5xx` yanıtında ve sunucuya ulaşılamayınca arayüzle aynı
  sürelerle dener (1 sn'den 10 sn'ye). `4xx` yanıtında vazgeçer. `: ping` yorumlarını gördüğü için 45 sn sessiz kalan
  bağlantıyı da kopmuş sayar, `EventSource` bunu yapamaz.
- `--slow` gerçekten yavaş okur, `?slow=true` ise yavaşlığı sunucuda canlandırır. Gerçek yavaş istemci hemen kesilmez,
  çünkü okunmayan olaylar önce uygulama, Nginx ve Docker'ın TCP tamponlarını doldurur. macOS'ta Docker Desktop ile
  tek denemede kesilme yaklaşık 100.000 olaydan sonra geldi. Kesilmeyi görmek için `?slow=true` kullanılır.
- `core` modülü yok. Mantık Reactor'a gömülü, saf Java'ya çekmek yapay bir katman olurdu.

### Olay deposu ve dağıtım
- Redis Streams, Spring Data Redis'in reaktif API'si (`ReactiveRedisTemplate`, `opsForStream()`) ve Lettuce ile.
- Anahtarlar: `sse:activity` ve her sipariş için `sse:order:{orderId}`. Saklama `XADD ... MAXLEN ~ N` ile sınırlıdır.
  Teslim edilen siparişin akışı `EXPIRE` ile silinir, ardından yeniden bağlanan istemci `204 No Content` alır.
- Redis girdi kimliği doğrudan SSE `id`'si olur. Kimliği Redis ürettiği için instance saatlerinin kayması sırayı
  bozmaz.
- Girdi alanları: `type`, `payload` (Jackson 3 ile tek satır JSON), `publishedBy`. Duyurunun
  `payload`'u düz metindir. Akışı bitiren olay ayrıca `last` alanını taşır. `metrics` anlık görüntü olduğu için
  depoya yazılmaz.
- Sipariş olayı kısa bir Lua betiğiyle yazılır. Betik `XADD` ile `EXPIRE`'ı birlikte çalıştırır. İki ayrı komutun
  arasında oluşan hata, ömrü olmayan bir akış bırakabilirdi. Ömür ilk olaydan başlayarak 24 saattir, `DELIVERED`
  gelince 1 saate iner.
- Son 20 siparişin kimliği `sse:orders:recent` sorted set'inde, özeti `sse:order:{orderId}:summary` hash'inde durur.
  Özet, sipariş akışıyla aynı ömrü taşır. Süresi dolan sipariş listede görünmez. Sırayı Redis'in saati belirler,
  çünkü instance saatleri farklı olabilir.
- Her instance sayaçlarını 2 sn'de bir `sse:metrics:{instance}` anahtarına 6 sn ömürle yazar ve diğerlerininkini
  okur. Dashboard bağlantıları bu sonucu paylaşır, Redis yükü onların sayısıyla büyümez. Diğer instance'ın
  sayaçları bu yüzden birkaç saniye geriden gelebilir. Duran instance yaklaşık 10 sn içinde dashboard'dan düşer.
- Aynı Redis'e bağlı her instance'a ayrı bir `sse.instance` adı verilmelidir (ör. `SSE_INSTANCE=app1` ve `app2`).
  Varsayılan ad `local`'dir. Aynı adı taşıyan instance'lar birbirinin sayaç anahtarını ezer ve her dashboard yalnızca
  kendi instance'ını gösterir. Uygulama bu durumu fark etmez, log'a uyarı da yazmaz.
- Instance'lar `SCAN` ile bulunur. `SCAN` sipariş anahtarları dahil bütün anahtarları gezer, yani maliyeti anahtar
  sayısıyla artar. Çok siparişli bir kurulumda instance adları ayrı bir anahtarda tutulmalıdır.
- `memory` modunda liste ve sayaçlar yalnızca o instance'ı gösterir.
- Her instance her akış için tek bir canlı okuyucu (`XREAD BLOCK`) çalıştırır ve olayları yerel `Sinks.Many` ile
  abonelerine dağıtır. Sipariş okuyucusu yalnızca o instance'ta o siparişe abone varken açıktır (`refCount`).
  Redis bağlantı sayısı abone sayısıyla değil, instance ve izlenen akış sayısıyla büyür.
- Okuyucu, kalıcı tek bir Lettuce bağlantısı üzerinde kendi döngümüzdür. Son okunan kimliği tutar ve hatadan sonra
  oradan devam eder. Aktivite okuyucusu ilk aboneyle açılır ve instance durana kadar açık kalır.
- `XREAD` 5 sn bekler ve zaman aşımı 10 sn'dir. Diğer komutlar `spring.data.redis.timeout` (2 sn) ile sınırlıdır.
  Lettuce, bağlantı kopukken gelen komutları kuyruğa almaz, reddeder.
- Okuyucu uzun süre kopuk kalır ve kaçırdığı olaylar bu sırada kırpılırsa açık istemciler bunu fark etmez, çünkü
  `reset` yalnızca yeniden bağlanan istemciye gider.
- Yeniden oynatma üç adımda yapılır. Önce canlı akışa abone olunur ve gelenler tamponlanır. Sonra
  `XRANGE lastId +` ile, sınır dahil okunup kaçırılanlar gönderilir. En son canlı akışa geçilir ve yeniden oynatmada gönderilen
  kimlikler süzülür. Bu sırayla ne boşluk kalır ne de bir olay iki kez gider.
- `reset`, `lastId`'nin biçimi bozuksa ya da `XRANGE lastId +` ilk girdi olarak `lastId`'yi döndürmüyorsa gider.
  Döndürüyorsa kayıp yoktur, o girdi atlanır. Kontrol ve okuma tek atomik komuttur. `reset` nedeni akışın ilk ve
  son kimliğiyle belirlenir.
- `lastId` tam son kırpılan girdiyse istemci hiçbir olay kaçırmadığı halde `reset` alır. Bu durum kabul edildi,
  çünkü istemci durumu REST'ten yeniden çeker ve kayıp olmaz.
- `memory` modu aynı `EventStore` arayüzünü (`append`, `replayAfter`, `live`) akış başına sınırlı bir halka
  tamponla uygular. `<ms>-<seq>` kimliği uygulamada üretilir: aynı milisaniyede `seq` artar, saat geri giderse son
  `ms` korunur. Mod `sse.store=memory|redis` ayarıyla seçilir (`@ConditionalOnProperty`).
- `memory` modunda aynı anda en çok `sse.max-order-streams` (10000) sipariş akışı tutulur. Sınır dolunca yeni sipariş
  `503` ve `Retry-After` alır. Süresi dolan akışlar yeni sipariş gelirken, en sık dakikada bir silinir. Sınır bütün
  istemciler için ortaktır. İstemci başına istek sınırı henüz yok. `redis` modunda sipariş akışı
  sayısı sınırlanmaz, akışlar yalnızca ömürleri dolunca silinir.
- Redis erişilemezse yayın uçları, sipariş listesi ve olay akışlarına yeni bağlantılar `503`, `ProblemDetail` ve
  `Retry-After: 5` alır. Açık akışlar kopmaz. Dashboard yeni bağlantı kabul eder, ama yalnızca kendi instance'ının
  sayaçlarını gösterir. Redis'in reddettiği bir komut (ör. yanlış anahtar tipi) kesinti sayılmaz ve `500` döner.
- Sipariş, kendi akışına ilk olay yazılınca verilmiş sayılır. Bu yazım başarısız olursa istemci `503` alır ve sipariş
  listeye girmez. Listeye ekleme, `order-created` duyurusu ve sonraki adımlar depo erişilemezse artan
  beklemeyle (0,5 sn'den 10 sn'ye) en çok 30 kez yeniden denenir. Birkaç dakikadan uzun kesintide sipariş olduğu yerde kalır ve hata loglanır.
- Zaman aşımına uğrayan `XADD` yazılmış olabilir, bu yüzden yeniden deneme bir olayı ikileyebilir. Bu kabul edildi:
  her olay siparişin bütün durumunu taşır, aynı durumun ikinci kez gelmesi istemcide bir şey değiştirmez.
- İmaj compose'da ve Testcontainers'ta sabittir: `redis:8.12.2-alpine`. BSD lisanslı Valkey aynı komutları
  destekler, README'de not olarak geçer.

### İmaj, compose ve Nginx
- İmaj iki aşamalıdır. Derleme `eclipse-temurin:25.0.5.1_2-jdk-noble`, çalışma `25.0.5.1_2-jre-alpine` üzerindedir.
  Gradle'ın indirdiği resmî Node glibc ister, bu yüzden derleme aşaması Alpine değildir. Node 26 ayrıca `libatomic1`
  ister.
- Çalışma aşaması `apk upgrade` ile temel imajdan yeni güvenlik düzeltmelerini alır. Bedeli, aynı Dockerfile'ın farklı
  günlerde farklı paket sürümleri üretebilmesidir. Redis ve Nginx imajları olduğu gibi kullanılır.
- Uygulama root olmayan kullanıcıyla ve salt okunur dosya sistemiyle çalışır. `stop_grace_period` 35 sn'dir, çünkü
  Spring Boot düzgün kapanışa 30 sn tanır.
- Dışarıya yalnızca Nginx açılır, o da `127.0.0.1` üzerinde. Port `HTTP_PORT` ile değişir. `SSE_STORE=memory` iki
  instance'ın olay paylaşmadığı durumu gösterir.
- Nginx yalnızca `localhost` ve `127.0.0.1` adlarına yanıt verir, diğerleri `403` alır (DNS rebinding). Yanıtlara
  `X-Frame-Options: DENY` ve `X-Content-Type-Options: nosniff` ekler.
- Instance `?instance=app1|app2` ile seçilir, çünkü `EventSource` başlık gönderemez. Diğer instance yedektir. Seçilen
  durmuşsa istemci `502` yerine diğerine bağlanır ve hangisine bağlandığını `connected` olayından öğrenir.
- `/api/lab/auto-traffic` bunun istisnasıdır, yedeği yoktur. Otomatik sipariş ayarı tek bir instance'ın belleğindedir.
  Yedek, isteği kendi ayarına uygulayıp `204` dönerdi. Seçilen instance durmuşsa istek `502` ya da `504` alır ve sayfa
  hata gösterir.
- Yeniden başlayan container başka bir IP alabilir. Nginx adları bu yüzden Docker'ın DNS'inden 5 sn'de bir yeniden
  çözer (`resolve`).
- Durdurulan container bağlantıyı reddetmez, adresi yanıt vermez. Bağlantı zaman aşımı bu nedenle 250 ms'dir. 1 sn iken
  6 durdurmanın 1'inde bir istek `504` aldı, 250 ms ile 12 durdurmada 600 isteğin hepsi `200` döndü. Sonraki
  bir ölçümde 250 ms ile de 6 durdurmanın 2'sinde ilk istekler `502` aldı: bağlantı beklenirken DNS kaydı silinince
  Nginx yedeğe geçmez. İstemci bu yüzden `502` ve `504`'te yeniden bağlanmalıdır. `scripts/demo.sh smoke` da
  akışı açarken en fazla 3 kez yeniden dener.

### Ön yüz
- Vite + TypeScript, framework yok. Düz DOM ve ES modülleri kullanılır, okur `EventSource` kodunu soyutlama
  olmadan görür. CSS düz dosyadır, açık/koyu tema custom property ile yapılır.
- Dış CDN, font ya da script yok. Her şey aynı origin'den gelir, bu yüzden `script-src 'self'` CSP'si uygulanabilir.
- Kaynaklar `web/` altındadır. `web` Gradle projesi `com.github.node-gradle.node` eklentisiyle sabit bir Node
  sürümünü kendisi indirir (`download = true`), okurun Node kurması gerekmez. `app` `processResources` sırasında
  `web/dist`'i `static/` altına kopyalar. `./gradlew bootRun` ve jar arayüzü içerir, Dockerfile'da Node aşaması
  gerekmez.
- Geliştirmede `npm run dev` Vite sunucusunu açar ve `/api` isteklerini `localhost:8080`'e yönlendirir.
- `EventSource` kopan bağlantıyı kendisi yeniler, ama `200` dışındaki yanıtlarda (`503`, `504`) kalıcı olarak kapanır.
  Sayfa o durumda 1 sn'den 10 sn'ye artan beklemeyle yenisini açar ve son kimliği `?lastEventId=` ile taşır.
- Kimliği olmayan olayda `lastEventId` önceki kimliği taşır. Henüz kimlik almamış yeni bir `EventSource`'ta ise boştur
  ve boş `id:` satırından ayırt edilemez. Sayfa bu yüzden son kimliği yalnızca `reset` olayında siler, diğer olaylarda
  boş değeri yok sayar. Günlükte kimlik "last id" diye yazılır, çünkü o olayın kendi kimliği olmayabilir.
- Boş akışın `reset`'i tarayıcıdaki kimliği siler, ama `EventSource`'un URL'si değişmez. URL'de `?lastEventId=` varsa
  sayfa bağlantıyı kapatıp parametresiz yeniden açar, yoksa her kopuşta yine `reset` alırdı.
- Sipariş listesi her `reset`'te ve kaçan olay göndermeyen (`replayed` 0) her `connected` olayında yüklenir. Kimlik
  almadan kopan istemci `reset` almaz, aradaki siparişleri ancak böyle görür. Kaçan olaylar geliyorsa liste yüklenmez:
  eksik yoktur ve eski `order-created` olayları, yeni listeden düşmüş siparişleri geri getirirdi.
- Yükleme sürerken gelen olaylar saklanır ve listenin üzerine yeniden uygulanır, yoksa arada değişen siparişler eski
  durumda kalırdı.
- Sayfa `DELIVERED` olayından sonra sipariş akışını kendisi kapatır, yoksa tarayıcı biten yanıtı kopma sayıp yeniden
  bağlanırdı. `EventSource` `204` ile `503`'ü ayırt ettirmez. Sipariş akışı reddedilince sayfa aynı adresi `fetch` ile
  bir kez sorar: `204` gelirse akış bitmiştir, başka bir yanıtta yeniden denemeyi sürdürür.
- `memory` modunda `204`, siparişi yalnızca o instance'ın tanımadığı anlamına da gelebilir. Bu yüzden dinlenen instance
  değişince sayfa `204` ile biten sipariş akışını yeniden açar. `DELIVERED` ile biten akış kapalı kalır.
- Sipariş listesi aktivite akışının bağlı olduğu instance'tan istenir. `memory` modunda her instance yalnızca kendi
  siparişlerini listeler ve liste, onu değiştiren olaylarla aynı yerden gelmelidir.
  Bağlantı koptuğunda yeniden denenen istek de son bağlanılan instance'a gider.
- HTTP/1.1'de tarayıcı origin başına altı bağlantı açar. Bu yüzden yalnızca seçili siparişin akışı açıktır ve gizli
  sekme aktivite dışındaki akışları kapatır. Sekme görünür olunca sipariş akışı son kimlikten devam eder. Görünür bir
  sekme üç bağlantı kullanır, ham görünüm açıkken dört. Aynı anda görünen iki pencere sınırı doldurur ve sonraki
  istekler bekler.
- Tema renkleri CSS `light-dark()` ile tek yerde tanımlıdır. CSP `index.html` içindeki `<meta>` etiketiyle verilir.
- `EventSource` ham satırları ve yorumları dışarı vermez. Ham görünüm bu yüzden `fetch` + `ReadableStream` ile ayrı
  bir bağlantı açar ve satırları küçük bir ayrıştırıcıdan (`sse-parser.ts`) geçirir. Bu bağlantının kendi
  `connectionId`'si olur. Görüntüleyici yalnızca okur: kimlik doğrulama ve yeniden bağlanma içermez.
  Bağlantı yalnızca ham görünüm seçiliyken açıktır ve gizli sekmede kapanır. `slow` bu bağlantıya uygulanmaz.
  Sekme görünür olunca istek son kimlik olmadan yinelenir. Sipariş akışı bu durumda baştan geldiği için ham günlük
  temizlenir, diğer akışlarda eski satırlar kalır.
- Dinlenen instance ya da yavaşlatma değişince sayfa açık akışı kapatır ve son kimlikle yenisini açar. Dashboard
  bundan etkilenmez. İstenen instance durmuşsa sayfa hem isteneni hem bağlanılanı gösterir.
- Koparma isteği `connected` olayındaki instance'a gider, çünkü bağlantıyı yalnızca o tanır.
- Otomatik sipariş için açık/kapalı anahtarı yerine başlat ve durdur düğmeleri vardır. Sunucu bu ayarın durumunu
  bildirmez; anahtar, sayfa yenilenince ya da başka bir sekme ayarı değiştirince yanlış durumu gösterirdi.

### Test ve kod biçimi
- Kök build dosyasında Boot BOM'undan JUnit Jupiter, AssertJ ve `junit-platform-launcher`. `app`'te
  `spring-boot-starter-webflux-test` (`WebTestClient`, `reactor-test`).
- Birim testleri: olay modeli, kimlik üretimi, `memory` deposu, yeniden oynatma birleştirmesi ve `reset` koşulları
  `StepVerifier` ile; heartbeat ve sipariş ilerleyişi `VirtualTimeScheduler` ile beklemeden.
- Akış testleri `@SpringBootTest(webEnvironment = RANDOM_PORT)` ve JDK'nın `HttpClient`'ı ile yazılır.
  Netty üzerinden gerçek `text/event-stream` akar ve test ham satırları okur. `WebTestClient` olayları ayrıştırdığı
  için `id:` ve `retry:` satırlarının yazılışını göstermez.
- Hatalı istekler (doğrulama, `ProblemDetail`, akış uçlarının akış açılmadan dönen hataları dahil) `@WebFluxTest` ve
  `WebTestClient` ile test edilir. Bir akışa bağlı uçlar (sipariş verme, liste) akış testinin içinde de sınanabilir.
- Redis testleri Testcontainers ve `@ServiceConnection` ile gerçek Redis'e karşı koşar. Aynı Redis'e bağlı iki
  `EventStore` ile instance'lar arası dağıtım sınanır.
- `client` testlerinde sahte sunucu Reactor Netty `HttpServer`'dır, SSE satırları elle yazılır.
- Arayüz birim testleri Vitest ile, tip denetimi `tsc --noEmit` ile yapılır. `tsconfig.json` `src/`, `test/`,
  `e2e/` ve `scripts/` klasörlerini kapsar. `tsconfig.src.json` yalnızca `src/`'yi yeniden denetler.
  `web:check` tip denetimini, Vitest'i ve Prettier kontrolünü çalıştırır.
- Uçtan uca testler `@playwright/test` ile `web/e2e/` altındadır ve `docker compose up` ile kalkan yığına karşı
  koşar. Tarayıcı Playwright'ın indirdiği Chromium'dur. `npm run e2e` ile çalışır, `./gradlew build`'e girmez.
  Adres varsayılan olarak `http://127.0.0.1:8080`'dir, `BASE_URL` ile değişir. Testler sırayla çalışır, çünkü bütün
  sayfalar aynı aktivite akışını görür ve bir testin olay patlaması diğerlerini etkilerdi.
- Başsız Chromium sekmeyi gizlemez. Gizli sekme testi bu yüzden `document.hidden` değerini değiştirir. Durdurulan
  instance'lar tarayıcı testinde taklit edilir, gerçeğini `scripts/demo.sh smoke` sınar.
- `@types/node` yalnızca Playwright yapılandırması, testleri ve `scripts/` içindir. Vite'ın tipleri onu
  `tsconfig.json` kapsamındaki bütün dosyalara taşır. `src/` içinde `process` ya da `Buffer` kullanımını `tsconfig.src.json` yakalar.
- GitHub Actions üç iş çalıştırır. `build` `./gradlew build`'i, `gitleaks` bütün geçmişin gizli bilgi taramasını,
  `compose-e2e` gerçek yığında `demo.sh smoke` ile Playwright testlerini koşar. Action'lar SHA ile, gitleaks imajı
  digest ile sabittir. Sürümler elle güncellenir, Dependabot yoktur.
- Playwright CI'da başarısız testi bir kez yeniden dener. İkincide geçen test raporda "flaky" görünür.
- README'deki ekran görüntüsünü `npm run screenshot` (`web/scripts/screenshot.ts`) çalışan yığından alır. Depodaki tek
  görsel odur, mimari çizimler Mermaid'dir.
- Java için Spotless + google-java-format, TypeScript ve CSS için Prettier. PMD, Checkstyle ve ESLint yok.

## Sonuçlar

### Olumlu
- SSE `id`'si ile Redis girdi kimliği aynı şeydir. Yeniden oynatma ek bir eşleme tablosu olmadan `XRANGE` ile yapılır.
- `memory` ve `redis` modları aynı kimlik biçimini ürettiği için istemci ve testler iki modda değişmez.
- Okur için kurulum JDK 25 ve Docker'dan ibarettir. Node'u Gradle eklentisi indirir.
- Arayüz framework'süz olduğu için `EventSource` kullanımı rehberdeki kod parçalarıyla birebir eşleşir.
- Akış testleri gerçek sunucu üzerinden geçer, başlık ve tamponlama davranışı test ortamında da gerçektir.

### Olumsuz
- Yeniden oynatma ile canlı akışı birleştirmek dikkat ister. Tampon, süzme ve sıralama hatalarını ancak testler
  yakalar.
- Instance başına tek okuyucu, okuyucunun Redis hatasından sonra yeniden başlamasını gerektirir. Okuyucu 0,5 sn'den
  5 sn'ye artan beklemeyle sınırsız dener ve son okuduğu kimlikten devam eder.
- `web` projesi build'e Node, npm bağımlılıkları ve bir kilit dosyası ekler. İlk derleme Node indirdiği için yavaştır.
- Ham görünüm ikinci bir bağlantı açar. Rehberde bunun neden gerektiği anlatılmalı.
- Testcontainers ve uçtan uca testler Docker gerektirir. Playwright ayrıca Chromium indirir.

### Nötr
- Fonksiyonel router, `SseEmitter`, WebSocket ve `fetch` tabanlı istemci rehberde karşılaştırma olarak geçer.

## Değerlendirilen seçenekler
- **Spring MVC + `SseEmitter`:** servlet yığını Reactor'ın `Sinks`, geri basınç ve sanal zaman testlerini
  göstermez. `v1.0.0` sonrasına bırakıldı.
- **Fonksiyonel router:** okurların çoğuna daha az tanıdık. Test açısından iki stil arasında fark yok.
- **`core` modülü ya da ortak olay modülü:** paylaşılacak saf mantık yok. Ortak modül istemciyi sunucu koduna bağlar.
- **Redis pub/sub:** mesajları saklamaz. Yeniden oynatma için ikinci bir depo ve kimlik eşlemesi gerekir, iki kaynak
  arasında tutarlılık sorunu çıkar. Pub/sub ile Streams'i birlikte kullanmak aynı işi iki yoldan yapmak olur.
- **`reset` için `max-deleted-entry-id`:** `redis:8.12.2-alpine` ile ölçüldü, alan `XDEL` ile değişiyor ama `MAXLEN`
  ve `MINID` kırpmasında değişmiyor. Olay kaçıran istemci `reset` almazdı.
- **Spring Data `StreamReceiver`:** havuz yoksa her okumada yeni bağlantı açar. `retryWhen` ile yeniden abone olunca
  son okunan kimlikten değil ilk konumdan başlar, `$` konumuyla iki okuma arasındaki olay kaçabilir.
- **Son kırpılan kimliği Lua ile saklamak:** kesin sonuç verir ama betik ve ek bir anahtar gerektirir.
- **Abone başına `XREAD BLOCK`:** her abone bir Redis bağlantısı tutar.
- **Consumer group (`XREADGROUP`):** her olayı gruptaki tek bir tüketiciye verir. Yayında her instance'ın her olayı
  alması gerekir.
- **Derlemesiz JavaScript + `checkJs`:** tip denetimi zayıf kalır ve yine Node gerekir.
- **React, Vue, Svelte, Tailwind:** küçük tek sayfa için fazla bağımlılık. SSE kodu framework soyutlamasının
  arkasında kalır.
- **Ön yüzü ayrı konteynerde sunmak:** iki origin ve CORS getirir, `app` jar'ı tek başına çalışmaz.
- **Playwright Java, Selenium, Cypress:** arayüz kodu TypeScript olduğu için testlerin onun yanında durması
  tercih edildi. Cypress çok sekmeli senaryolarda zayıf.
- **`@WebFluxTest` ile akış testi:** sunucu katmanını atlar, başlık ve tamponlama davranışı gerçek olmaz.
- **Yük testi (k6):** ilk sürümde yok, production notları rehberde.

## Kaynaklar
- rate-limiter-lab ADR-0001: dil, derleme ve test kararlarının kaynağı.
