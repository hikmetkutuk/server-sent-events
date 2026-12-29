# 3. Çok instance ve proxy

Olayı bir instance üretir, istemci başka bir instance'a bağlıdır. Bu sayfa olayın istemciye nasıl ulaştığını ve
araya giren Nginx'in akışı nasıl bozabileceğini anlatır.

```mermaid
graph LR
    B[Tarayıcı] --> N[Nginx]
    C[Java istemcisi] --> N
    N --> A1[app1]
    N --> A2[app2]
    A1 <-->|XADD / XREAD| R[(Redis Streams)]
    A2 <-->|XADD / XREAD| R
```

## Olay paylaşılmazsa ne olur

```bash
SSE_STORE=memory docker compose up --build --wait
INSTANCE=app1 scripts/demo.sh listen
# başka bir terminalde
INSTANCE=app2 scripts/demo.sh announce "app1 bunu görmez"
```

`memory` modunda olay yalnızca yayımlandığı instance'ın istemcilerine gider. Olay kimliklerini de her instance kendisi
üretir. Diğer instance'a geçen istemcinin son kimliği orada bir şey ifade etmez ve yeniden oynatmaya güvenilemez.

Varsayılan moda dönmek için `docker compose up --build --wait` yeterlidir. Aynı deneyde duyuru bu kez app1'deki istemciye de
ulaşır.

Mod değişince container'lar yenilenir. Nginx yeni adresleri en geç 5 sn içinde öğrenir, hemen gönderilen istek `502`
alabilir.

## Redis Streams

[`RedisEventStore`](../../app/src/main/java/com/hikmetkutuk/sse/app/store/RedisEventStore.java) her olayı `XADD` ile
yazar. Redis'in verdiği girdi kimliği doğrudan SSE `id`'si olur. Kimliği tek bir yer ürettiği için instance
saatlerinin farkı sırayı bozmaz, istemci de hangi instance'a bağlanırsa bağlansın kaldığı yerden sürdürür.

Pub/sub mesajları saklamaz, yeniden oynatma için ikinci bir depo gerekirdi. Consumer group ise her olayı gruptaki tek
bir tüketiciye verir, burada her instance her olayı almalıdır.

Her instance, okunan her akış için tek bir okuyucu çalıştırır ve olayları kendi istemcilerine dağıtır. Redis
bağlantılarının sayısı böylece instance ve izlenen akış sayısıyla büyür. Aktivite akışını kaç istemci izlerse izlesin
instance başına bir okuma bağlantısı yeter. İzlenen her sipariş akışı ise kendi bağlantısını açar ve son izleyicisi
gidince kapatır. Herkes kendi siparişini izliyorsa bağlantı sayısı istemci sayısıyla birlikte artar.

[`RedisStreamReader`](../../app/src/main/java/com/hikmetkutuk/sse/app/store/RedisStreamReader.java) döngüsünde dikkat
edilecek noktalar:

- `XREAD BLOCK` bağlantıyı 5 sn meşgul eder, bu yüzden okuyucunun kendi bağlantısı vardır.
- Okuma `$` ile değil, son okunan kimlikle yinelenir. `$` "şu andan sonrası" demektir ve iki okuma arasına düşen
  olayı kaçırır.
- Hatadan sonra 0,5 sn'den 5 sn'ye artan beklemeyle yeniden dener ve kaldığı kimlikten devam eder.

Spring Data'nın hazır `StreamReceiver`'ını kullanmadık. Kaynak koduna göre bağlantı havuzu yoksa her okuma için yeni
bağlantı açar ve `retryWhen` ile yeniden abone olunca son okuduğu yerden değil, ilk konumdan başlar.

Akışın kırpıldığını `XINFO STREAM`'deki `max-deleted-entry-id` ile anlamak da çekici görünür. `redis:8.12.2-alpine` ile
ölçtük: alan `XDEL` ile değişiyor, `MAXLEN` ve `MINID` kırpmasında değişmiyor.

Testler: `RedisEventStoreTest.eventReachesTheSubscribersOfEveryInstance`,
`RedisEventStoreTest.clientResumesOnAnotherInstance`, `RedisEventStoreTest.readerContinuesAfterItsConnectionIsKilled`.

## Redis durursa

Lettuce bağlantı kopukken komutları varsayılan olarak kuyruğa alır. Prototipte yayın isteği hata vermeden 8 sn asılı
kaldı. [`RedisStoreConfiguration`](../../app/src/main/java/com/hikmetkutuk/sse/app/store/RedisStoreConfiguration.java)
bunu `REJECT_COMMANDS` ile kapatır ve komutlara 2 sn'lik zaman aşımı verir.

- Yayın istekleri, sipariş listesi ve yeni olay akışları (aktivite, sipariş) `503` ile `Retry-After` alır.
- Açık akışlar kopmaz, ping almayı sürdürür. Redis dönünce okuyucu kaldığı yerden devam eder.
- Dashboard yeni bağlantıları kabul eder, ama yalnızca kendi instance'ının sayaçlarını gösterir.

Bir sınır var: kesinti sırasında kaçan olaylar Redis'ten silinirse açık istemciler bunu öğrenmez, çünkü `reset`
yalnızca yeniden bağlanan istemciye gider.

Test: `RedisOutageTest.newRequestsGet503WhileOpenStreamsStayOpen`.

## Nginx ayarları

[`docker/nginx.conf`](../../docker/nginx.conf) akış yollarında şunları ayarlar:

| Ayar | Neden |
|---|---|
| `proxy_buffering off` | Olaylar biriktirilmeden iletilir |
| `gzip off` | Aşağıdaki tuzak |
| `proxy_read_timeout 60s` | Heartbeat'in (15 sn) dört katı |
| `proxy_http_version 1.1`, `Connection ""` | 1.29.7'den eski Nginx sürümleri için gerekli |

Uygulama da her akışta `X-Accel-Buffering: no` başlığını gönderir. Nginx bu başlığı görünce, ayar unutulmuş olsa bile
o yanıtı biriktirmez.

Aynı dosya yalnızca `localhost` ve `127.0.0.1` adlarına yanıt verir, diğer adlar `403` alır. Aksi halde bir site kendi
adını `127.0.0.1`'e yönlendirip (DNS rebinding) ziyaretçinin tarayıcısından bu uygulamaya istek gönderebilirdi. Demoyu
başka bir adla açacaksanız o adı `server_name` satırına ekleyin.

Asıl tuzak gzip ile buffering'in birleşmesidir. `nginx:1.30.9-alpine` ile, saniyede bir olay gönderip 7 sn ölçtük.
gzip'in açık olduğu satırlarda `gzip_types text/event-stream` de ayarlıydı. Nginx varsayılan olarak yalnızca `text/html`
sıkıştırır, bu yüzden tek başına `gzip on` akışı etkilemez.

| Buffering | gzip | `X-Accel-Buffering: no` | Sonuç |
|---|---|---|---|
| açık | kapalı | yok | Olaylar gecikmeden geldi |
| açık | açık | yok | 7 sn içinde yanıt başlıkları bile gelmedi |
| açık | açık | var | Olaylar anında geldi |
| kapalı | açık | yok | Olaylar anında geldi |

Okuma zaman aşımı heartbeat'ten kısaysa sessiz akış sürekli kopar. `proxy_read_timeout 5s` ile akış 5. saniyede
kesildi ve istemci 3 sn sonra yeniden bağlandı, yani her 8 sn'de bir.

Akışın bir proxy'de birikip birikmediğini `curl -N` ile görebilirsiniz. Olaylar tek tek değil de topluca geliyorsa
aradaki bir katman biriktiriyordur.

## Instance seçimi ve geçiş

`EventSource` başlık gönderemez, bu yüzden instance `?instance=app1` parametresiyle seçilir. Seçilen instance'ın
upstream'inde diğeri `backup` olarak durur. Yedek olmasaydı durdurulan instance `502` verir ve `EventSource` kalıcı
olarak kapanırdı. İstemci gerçekte nereye bağlandığını `connected` olayından öğrenir.

```bash
INSTANCE=app1 scripts/demo.sh client
# başka bir terminalde
scripts/demo.sh stop app1
scripts/demo.sh announce "app2 üzerinden"
scripts/demo.sh start app1
```

`stop` sırasında istemci akışın bittiğini yazar, 3 sn bekler, app2'ye bağlanır ve arada yayımlananları alır.

Üç ayrıntı daha:

- `upstream` bloklarındaki `zone` olmadan her Nginx worker'ı sıralı dağıtıma ilk sunucudan başlar. Denemede altı
  isteğin altısı da app1'e gitti.
- `resolve` olmadan Nginx adresleri yalnızca açılışta çözer. Yeniden başlayan container başka bir IP alabilir.
- Durum değiştiren istekte yedek zararlı olabilir. `/api/lab/auto-traffic` tek instance'ın belleğindeki bir ayarı
  değiştirir. Yedek kendi ayarını değiştirip `204` dönerdi, bu yüzden o yolun yedeği yoktur.

Geçiş anında bir istek yine de `502` ya da `504` alabilir. İstemciler bu yanıtlarda da yeniden denemelidir. Nasıl
yaptıklarını sonraki sayfa gösterir.

`scripts/demo.sh smoke` bu sayfadaki davranışı çalışan yığında sınar: app2'de verilen sipariş app1'deki istemciye
ulaşır, durdurulan instance'ın istemcisi diğerine geçer. Bu komut iki instance'ı da birer kez durdurup başlatır.

Sonraki sayfa: [İstemciler ve test](04-clients-and-testing.md)
