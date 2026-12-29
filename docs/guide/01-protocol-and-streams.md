# 1. Protokol ve akışlar

SSE, sunucunun bitmeyen bir HTTP yanıtına satır satır metin yazmasıdır. İstemci normal bir `GET` atar, sunucu
`Content-Type: text/event-stream` ile yanıt verir ve bağlantıyı açık tutar.

## Telde ne var

Yığını başlatıp akışı dinleyin, sonra ikinci bir terminalden iki satırlık bir duyuru gönderin:

```bash
docker compose up --build --wait
scripts/demo.sh listen
# başka bir terminalde
scripts/demo.sh announce $'Free shipping today\nEnds at midnight'
```

Gelen satırlar:

```text
id:1798550359599-0
event:connected
retry:3000
data: {"instance":"app1","stream":"activity","connectionId":"09457253-45ef-4ee3-a378-214813502e81","replayed":0}

id:1798550361624-0
event:announcement
data: Free shipping today
data: Ends at midnight

:ping

```

| Satır | Anlamı |
|---|---|
| `data` | Olayın içeriği. Her satır sonu yeni bir `data` satırı açar, istemci onları birleştirir |
| `event` | Olayın adı. Tarayıcıda `addEventListener("announcement", …)` ile dinlenir |
| `id` | İstemcinin sakladığı ve yeniden bağlanırken geri gönderdiği kimlik |
| `retry` | Kopan bağlantının kaç milisaniye sonra yenileneceği |
| `:` | Yorum. İstemci yok sayar, burada bağlantıyı canlı tutar |
| Boş satır | Olayın bittiğini bildirir |

SSE'de tek başına `\r` de satır sonudur, ama Spring `data`'yı yalnızca `\n`'de böler. Kullanıcı metnindeki bir `\r`,
arkasından gelen yazıyı `id:` gibi sahte bir alana çevirebilirdi.
[`Announcement`](../../app/src/main/java/com/hikmetkutuk/sse/app/event/PublishedEvent.java) bu yüzden metni
normalleştirir.

## Üç akış

| Uç | Kime gider | Biter mi | `id` |
|---|---|---|---|
| `GET /api/stream/activity` | Herkese aynı olaylar | Hayır | Var |
| `GET /api/orders/{id}/events` | Bir siparişi izleyene | `DELIVERED` sonrası | Var |
| `GET /api/stream/dashboard` | Herkese 2 sn'de bir sayaçlar | Hayır | Yok |

Dashboard olayları anlık görüntüdür. Eskisini yeniden göndermenin anlamı yoktur, bu yüzden kimlik taşımazlar.

Olay türleri [`SseEvent`](../../app/src/main/java/com/hikmetkutuk/sse/app/event/SseEvent.java) `sealed` arayüzünde,
adları [`EventNames`](../../app/src/main/java/com/hikmetkutuk/sse/app/event/EventNames.java) içinde durur.

## Sunucu tarafı

WebFlux'ta uç nokta bir `Flux<ServerSentEvent<T>>` döner, çerçeveyi yazmak Spring'in işidir:

```java
@GetMapping(path = "/api/stream/activity", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
ResponseEntity<Flux<ServerSentEvent<String>>> activity(
    ServerHttpRequest request, ServerHttpResponse response) {
  var events = streams.open(StreamKey.ACTIVITY, SseExchange.lastEventId(request));
  return exchange.respond(request, response, events);
}
```

Fonksiyonel router ile aynı uç şöyle yazılırdı (projede yok, karşılaştırma için):

```java
RouterFunctions.route()
    .GET("/api/stream/activity", request ->
        ServerResponse.ok().contentType(MediaType.TEXT_EVENT_STREAM).body(
            BodyInserters.fromServerSentEvents(streams.open(StreamKey.ACTIVITY, null))))
    .build();
```

Yayınla abone arasında Reactor'ın `Sinks`'i durur. Her bağlantının kendi unicast sink'i vardır ve yeni olay hepsine
tek tek konur ([`MailboxGroup`](../../app/src/main/java/com/hikmetkutuk/sse/app/store/MailboxGroup.java)). Ortak bir
multicast sink daha kısa olurdu, ama yavaş bir abone diğerlerini bekletirdi.

İstemci gittiğinde kaynaklar da bırakılmalıdır. `EventStreamService.connect` bağlantıyı `Flux.using`, posta kutusunu
`Flux.usingWhen` ile açar. İkisi de akış bittiğinde, hata verdiğinde ve istemci koptuğunda kapanır. Test:
`MailboxLifecycleTest.isClosedWhenTheClientDisconnects`.

## Sonu olan akış

Sipariş akışı `DELIVERED` ile biter, ama tarayıcı biten yanıtı kopma sayar ve 3 sn sonra geri gelir. İki önlem var:

- Sayfa `DELIVERED` olayını alınca `EventSource.close()` çağırır.
- Son olayı görmüş bir istemci yine de gelirse sunucu `204 No Content` döner. `EventSource` bunu görünce yeniden
  bağlanmayı bırakır.

Testler: `FiniteStreamTest.clientThatSawTheEndHasNothingToReceive`,
`OrderEndpointsTest.orderCanBeFollowedToItsEndAndThenThereIsNothingLeft`.

## SSE, WebSocket, long polling

| | SSE | WebSocket | Long polling |
|---|---|---|---|
| Yön | Sunucudan istemciye | İki yönlü | Sunucudan istemciye |
| Taşıma | Sıradan HTTP yanıtı | HTTP ile başlar, ayrı protokole geçer | Her olay grubu için yeni istek |
| Veri | Metin | Metin ve ikili | Ne isterseniz |
| Yeniden bağlanma | Tarayıcı yapar | Siz yazarsınız | Siz yazarsınız |
| Kaldığı yerden devam | `Last-Event-ID` protokolde | Siz tasarlarsınız | Siz tasarlarsınız |

Sunucudan istemciye bildirim, ilerleme ve canlı liste için SSE yeterlidir. İstemci de sık mesaj gönderiyorsa (sohbette
yazıyor bilgisi, oyun, ortak düzenleme) WebSocket daha uygundur. Bu projede istemci seyrek yazdığı için siparişler
sıradan bir `POST` ile gider.

HTTP/1.1'de her açık akış, tarayıcının origin başına altı bağlantısından birini tutar. Ayrıntısı
[production notlarında](05-production.md#bağlantı-sınırları).

Sonraki sayfa: [Dayanıklılık](02-resilience.md)
