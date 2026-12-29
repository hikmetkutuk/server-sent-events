# 2. Dayanıklılık

Bir SSE bağlantısı er ya da geç kopar. Sunucu yeniden başlar, proxy sessiz bağlantıyı kapatır ya da istemci
olayların hızına yetişemez. Bu sayfa, her durumda istemcinin eksiksiz devam etmesini ya da eksiği olduğunu açıkça
öğrenmesini sağlayan kodu gösterir.

## Kopan istemci nereden devam eder

Tarayıcı son aldığı `id`'yi saklar ve yeniden bağlanırken `Last-Event-ID` başlığında gönderir. Kaçan olayları bulup
göndermek sunucunun işidir.

```mermaid
sequenceDiagram
    participant B as Tarayıcı
    participant S as Sunucu
    participant D as Olay deposu
    B->>S: GET /api/stream/activity
    S-->>B: connected (retry 3000), olaylar ... id 7-0
    Note over B,S: Bağlantı kopar, 8-0 ve 9-0 yayımlanır
    B->>S: 3 sn sonra GET, Last-Event-ID: 7-0
    S->>D: Canlı posta kutusunu aç
    S->>D: 7-0'dan sonrasını oku (7-0 dahil)
    D-->>S: 7-0, 8-0, 9-0
    S-->>B: connected (replayed 2), 8-0, 9-0
    S-->>B: Canlı olaylar (id > 9-0)
```

Sıra önemlidir. [`EventStreamService`](../../app/src/main/java/com/hikmetkutuk/sse/app/stream/EventStreamService.java)
önce canlı olayları biriktiren posta kutusunu açar, geçmişi ondan sonra okur. Ters sırada, iki adımın arasında
yayımlanan olay kaybolurdu. Bu sırada ise aynı olay hem geçmişte hem posta kutusunda görünebilir. `Start.isNew`
kimliği son gönderilenden büyük olmayanları süzer, böylece her olay bir kez gider.

`connected` olayı da bir ayrıntı taşır. Kaçan olay yoksa akışın en yeni kimliğini `id` olarak gönderir. İstemci ilk
olayını almadan koparsa bu sayede kaldığı yerden devam eder. Ardından kaçan olaylar ya da `reset` gelecekse `id`
gönderilmez, çünkü onları almadan kopan istemci eski kimliğiyle dönmelidir.

Testler: `EventStreamServiceTest.eventInBothHistoryAndMailboxIsSentOnce`,
`EventStreamServiceTest.newClientThatDropsBeforeTheFirstEventResumes`,
`ActivityStreamTest.headerResumesAndWinsOverTheParameter`.

## Saklama penceresi ve `reset`

Aktivite akışı son 500 olayı saklar (`sse.activity-retention`). Daha eskide kalan istemciye kayıp olaylar
gönderilemez. Sunucu bunu gizlemez, `reset` olayı gönderir ve istemci durumu `GET /api/orders` ile baştan yükler.

Sunucunun sorduğu soru şudur: istemcinin son kimliği akışta hâlâ duruyor mu? Okuma o kimlikten, sınır dahil başlar.
İlk dönen olay o kimliğin kendisiyse arada eksik yoktur. Değilse süreklilik kanıtlanamaz.

| `reason` | Durum |
|---|---|
| `replay-window-exceeded` | Kimlik, saklanan ilk olaydan eski |
| `unknown-event-id` | Akış boş ya da kimlik akışta yok |
| `malformed-event-id` | Kimlik `<ms>-<sıra>` biçiminde değil |

Bu ölçütün bir bedeli var. İstemcinin son kimliği tam olarak son silinen olaysa, istemci bir şey kaçırmadığı halde
`reset` alır. Sonucu fazladan bir liste isteğidir.

`reset`'in kendisi de `id` taşır. Taşımasaydı tarayıcı eski kimliği saklamayı sürdürür ve yeni bir olay gelmeden her
kopuşta yine `reset` alırdı. Akış boşsa `id:` satırı boş gider ve tarayıcının sakladığı kimliği siler.

Testler: `EventStreamServiceTest.trimmedIdGetsAResetAndTheResetIdResumesNormally`,
`EventStreamServiceTest.resetOnAnEmptyStreamClearsTheClientId`, `RedisEventStoreTest.lastTrimmedIdIsLost`.

## `retry` ve heartbeat

`connected` olayı `retry:3000` taşır, tarayıcı kopan bağlantıyı 3 sn sonra yeniler.

Olay olmayan bir akışta aradaki proxy bağlantıyı ölü sanıp kapatabilir. Sunucu bu yüzden 15 sn'de bir `: ping`
yorumu yazar. [`Heartbeat`](../../app/src/main/java/com/hikmetkutuk/sse/app/stream/Heartbeat.java) iki tuzağı çözer:

- `Flux.interval`, istemci okumuyorken tetiklenirse akışı hatayla bitirir. `onBackpressureDrop()` o ping'i atlar.
- Ping'ler olay akışıyla birlikte bitmelidir. Yoksa son olayı gönderilen sipariş akışı hiç kapanmazdı.

`EventSource` yorumları sayfaya iletmez. Ping'leri görmek için arayüzde **Raw** görünümünü seçin ya da
`scripts/demo.sh listen` çalıştırın.

Testler: `HeartbeatTest`. Sanal zaman kullandıkları için 15 sn beklemezler.

## Yavaş istemci

İstemci yavaş okursa sunucuda olay birikir. Seçenekler:

| Seçenek | Sonuç |
|---|---|
| Sınırsız tampon | Tek yavaş istemci belleği doldurur |
| Olay düşürmek | İstemci eksiği olduğunu bilmez |
| Ortak tampon | Yavaş istemci diğerlerini bekletir |
| Bağlantı başına sınırlı tampon, dolunca kesmek | İstemci yeniden bağlanır ve kaçanları alır |

Proje sonuncusunu kullanır. Her bağlantının 256 olaylık bir
[`Mailbox`](../../app/src/main/java/com/hikmetkutuk/sse/app/store/Mailbox.java)'ı vardır, taşınca bağlantı kesilir.
Yeniden oynatma zaten var olduğu için kesilen istemci hiçbir şey kaybetmez, yeter ki 500 olaylık pencerenin içinde
kalsın.

Bu kodu yazarken üç tuzakla karşılaştık:

- **Hata, tamponun arkasında sıraya girer.** Dolu bir unicast sink'e gönderilen hata, istemci bekleyen bütün olayları
  tükettikten sonra ulaşır. `Mailbox` bu yüzden ayrı bir `cut` sinyali kullanır.
- **Reactor kuyruk boyutunu yuvarlar.** `Queues.get(300)` 512'lik kuyruk verir, en küçük boyut 8'dir. `SseProperties`
  bu nedenle yalnızca ikinin kuvvetlerini kabul eder.
- **Yanıtı bitirmek soketi kapatmaz.** Netty soketi bekleyen yazmalardan sonra kapatır, onlar da okumayan istemciyi
  bekler. [`StalledClient`](../../app/src/main/java/com/hikmetkutuk/sse/app/stream/StalledClient.java) kanalı doğrudan
  kapatır.

### Kendiniz deneyin

Arayüzde **Slow client** kutusunu işaretleyin. Bu seçenek `?slow=true` gönderir ve sunucu her olaydan sonra 100 ms
bekler.

1. **Send 300:** posta kutusu taşar ve bağlantı kesilir. İstemci döner, 300 olay pencerenin içinde olduğu için
   hepsini alır.
2. **Send 1000:** bağlantı yine kesilir, ama bu kez kaçan olayların bir kısmı silinmiştir. İstemci `reset` alır.

Gerçekten yavaş bir istemci bu kadar çabuk kesilmez. Okunmayan olaylar önce uygulamanın, Nginx'in ve Docker'ın TCP
tamponlarını doldurur. `scripts/demo.sh client --slow` ile macOS'ta, Docker Desktop üzerinde yaptığımız tek denemede
kesilme yaklaşık 100.000 olaydan sonra geldi.

Testler: `LabEndpointsTest.slowClientIsCutByAMediumBurstAndCatchesUp`,
`LabEndpointsTest.slowClientIsCutByALargeBurstAndGetsAReset`, `MemoryStreamTest.slowClientIsCutWithoutDrainingItsMailbox`.

## Düzgün kapanış

SSE yanıtı kendiliğinden bitmez, bu yüzden Spring Boot'un düzgün kapanışı açık akışları zaman aşımına kadar beklerdi.
[`ConnectionRegistry`](../../app/src/main/java/com/hikmetkutuk/sse/app/stream/ConnectionRegistry.java) bir
`SmartLifecycle`'dır ve web sunucusundan önce durur. Açık akışları bitirir, sonradan gelenlere `503` döner.
Kapanan yanıtı gören istemciler yeniden bağlanır ve Nginx onları çalışan instance'a gönderir.

Testler: `ActivityStreamTest.openStreamDoesNotDelayTheShutdown`,
`ActivityStreamTest.stoppingServerEndsStreamsAndRejectsNewOnes`.

Sonraki sayfa: [Çok instance ve proxy](03-multi-instance-and-proxy.md)
