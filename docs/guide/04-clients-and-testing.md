# 4. İstemciler ve test

Sunucu yeniden oynatmayı ne kadar iyi yaparsa yapsın, istemci doğru kimlikle geri gelmezse işe yaramaz. Projede iki
istemci var: tarayıcıdaki sayfa ve komut satırındaki Java istemcisi.

## `EventSource` neyi yapmaz

`EventSource` kopan bağlantıyı yeniler ve son kimliği gönderir. Kalanını sayfa yapar.

| Durum | `EventSource` | Sayfa |
|---|---|---|
| Bağlantı koptu | `retry` kadar bekler, yeniden bağlanır | Durumu gösterir |
| `200` dışında yanıt (`502`, `503`, `504`) | Kalıcı olarak kapanır | 1 sn'den 10 sn'ye artan beklemeyle yenisini açar |
| Yeni `EventSource` | `Last-Event-ID` gönderemez | Kimliği `?lastEventId=` ile taşır |
| Sipariş bitti, yanıt kapandı | Kopma sanır, yeniden bağlanır | `DELIVERED` gelince `close()` çağırır |
| `204` | Kapanır, nedenini söylemez | `fetch` ile bir kez sorar, `204` ise bırakır |

Kod: [`resilient-stream.ts`](../../web/src/resilient-stream.ts) yeniden bağlanmayı,
[`end-follower.ts`](../../web/src/end-follower.ts) `204` sorusunu,
[`order-stream.ts`](../../web/src/order-stream.ts) biten siparişi yönetir. Vitest testleri aynı adla `web/test/`
altındadır.

### Liste ile akışı birleştirmek

Sipariş listesi REST'ten, değişiklikler akıştan gelir. Liste yüklenirken gelen olaylar kaybolmasın diye
[`order-loader.ts`](../../web/src/order-loader.ts) onları saklar ve yüklenen listenin üzerine yeniden uygular. Bir
siparişin durumu yalnızca ileri gider, listedeki eski bilgi akıştan gelen yeni durumu geri alamaz.

### Ham görünüm neden ikinci bir bağlantı açar

`EventSource` ham satırları, yorumları ve `retry` değerini sayfaya vermez. Ham görünüm aynı adresi `fetch` ile ayrıca
okur ve satırları [`sse-parser.ts`](../../web/src/sse-parser.ts) ile ayırır. Kendi bağlantısı olduğu için
`connectionId`'si de sayfanınkinden farklıdır. Yeniden bağlanmaz.

## Java istemcisi

```bash
scripts/demo.sh client                 # aktivite akışı
scripts/demo.sh client <sipariş kimliği>
scripts/demo.sh client --slow          # saniyede on olay okur
```

`WebClient` SSE satırlarını `ServerSentEvent` nesnelerine çevirir, ama yeniden bağlanmaz.
[`SseClient`](../../client/src/main/java/com/hikmetkutuk/sse/client/SseClient.java) kalanını ekler:

- Son kimliği saklar. Boş `id` onu siler, `id`'siz olay olduğu gibi bırakır.
- Çalışan bağlantı kopunca sunucunun `retry` süresini bekler. Bağlantı kurulamazsa ya da `5xx` gelirse 1 sn'den
  10 sn'ye artan aralıklarla dener.
- `204`'te durur, `4xx`'te hatayla biter. Aynı isteği yinelemek o yanıtı değiştirmez.
- 45 sn boyunca hiçbir şey gelmezse bağlantıyı ölü sayar. Bunu ping'leri gördüğü için yapabilir. `EventSource` ile
  sayfa, sessiz bir akışla ölü bir bağlantıyı ayırt edemez.

`client` sunucu modülüne bağımlı değildir, olayları kendi küçük `record`'larıyla okur.

## Testler

| Ne sınanıyor | Araç | Örnek |
|---|---|---|
| Birleştirme ve `reset` kuralları | `StepVerifier` | `EventStreamServiceTest` |
| Heartbeat ve sipariş adımları | Sanal zaman | `HeartbeatTest`, `OrderServiceTest` |
| Ham satırlar, başlıklar, kapanış | Gerçek sunucu ve JDK `HttpClient` | `ActivityStreamTest` |
| Hatalı istekler | `@WebFluxTest`, `WebTestClient` | `OrderControllerTest` |
| Dağıtım, kırpma, kesinti | Testcontainers ile Redis | `RedisEventStoreTest`, `RedisOutageTest` |
| Java istemcisi | Reactor Netty ile sahte sunucu | `SseClientTest` |
| Sayfanın mantığı | Vitest | `web/test/` |
| Bütün yığın | Playwright ve `demo.sh smoke` | `web/e2e/` |

`@WebFluxTest` gerçek sunucuyu başlatmaz. Başlıkların ve satırların tele nasıl yazıldığını, istemci okumayı bırakınca ne
olduğunu göstermez. Akış testleri bu yüzden `RANDOM_PORT` ile gerçek Netty'ye bağlanır. `WebTestClient` de olayları
ayrıştırdığı için `id:` ve `retry:` satırlarını okumak JDK'nın `HttpClient`'ına düştü.

Testleri çalıştırmak için:

```bash
./gradlew build                        # Java ve arayüz birim testleri, Docker gerekir (Redis)

docker compose up --build --wait       # uçtan uca testler çalışan yığın ister
scripts/demo.sh smoke
cd web && npm ci && npx playwright install chromium && npm run e2e
```

Uçtan uca testler Node ister, diğer her şey için JDK 25 ve Docker yeterlidir. [CI](../../.github/workflows/ci.yaml)
aynı komutları çalıştırır.

Sonraki sayfa: [Production notları](05-production.md)
