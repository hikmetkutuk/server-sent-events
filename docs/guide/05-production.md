# 5. Production notları

Bu proje bir gösterimdir ve güvenilmeyen kullanıcılara açılmaya hazır değildir. Bu sayfa eksikleri ve gerçek bir
kurulumda verilecek kararları sıralar.

## Projenin sınırları

- **Kimlik doğrulama yok.** Uygulamaya erişen herkes duyuru yayımlayabilir ve bütün siparişleri görebilir. Compose bu
  yüzden Nginx'i yalnızca `127.0.0.1` üzerinde açar.
- **İstemci başına istek sınırı yok.** Tek bir istemci 500 olaylık yeniden oynatma penceresini doldurabilir, geride
  kalan herkes `reset` alır.
- **`demo` profili açık.** `/api/lab/**` başka istemcilerin bağlantısını kesebilir. Compose profili açar, uygulamanın
  varsayılanında kapalıdır.
- **Sipariş ilerleyişi bellektedir.** Instance durursa yarım kalan siparişleri `DELIVERED` olmaz. Olayları Redis'te
  kalır ve ilk olaydan 24 saat sonra silinir.
- **Instance'lar `SCAN` ile bulunur.** Dashboard için bütün Redis anahtarları gezilir, çok siparişte pahalıdır.

## Kimlik doğrulama

`EventSource` başlık ekleyemez, `Authorization: Bearer` ile çalışmaz. Üç yol var:

| Yol | Dikkat edilecek nokta |
|---|---|
| Oturum çerezi | Aynı origin'de kendiliğinden gider. Başka origin için `withCredentials` ve CORS gerekir |
| `fetch` ile okumak | Başlık eklenebilir, ama yeniden bağlanmayı ve ayrıştırmayı siz yazarsınız |
| URL'de kısa ömürlü, tek kullanımlık bilet | URL loglara yazılır. Tarayıcı aynı URL ile yeniden bağlandığı için bilet ilk kopuşta geçersiz kalır ve sayfa yenisini almalıdır |

Akış açıkken yetki değişebilir. Uzun süren bağlantıda oturum sona erince akışı kapatmak sunucunun işidir.

## Bağlantı sınırları

**Tarayıcı.** HTTP/1.1'de tarayıcı origin başına altı bağlantı açar ve her `EventSource` birini sürekli tutar. Bu
sayfa görünürken üç, ham görünüm açıkken dört bağlantı kullanır. Gizli sekmede yalnızca aktivite akışı kalır.
Aynı anda görünen iki pencere yine de sınırı doldurur. Chromium'da ölçtük: ham görünüm bir pencerede açıkken
diğerinden verilen sipariş 9,4 sn bekledi, ikisinde de açıkken 10 sn'lik zaman aşımıyla hata verdi. HTTP/2 istekleri
tek bağlantıda taşıdığı için bu sınırı kaldırır, ama tarayıcılar onu yalnızca TLS üzerinden kullanır.

**Sunucu.** Her istemci bir dosya tanıtıcı (file descriptor) tutar, Nginx'te hem istemciye hem uygulamaya olmak üzere
iki tane. `ulimit -n` ve Nginx'in `worker_connections` değeri beklenen bağlantı sayısına göre ayarlanmalıdır.

**Redis.** Her instance, aktivite akışı ve o anda izlenen her sipariş akışı için ayrı bir bağlantı tutar. `redis`
modunda sipariş akışı sayısı sınırlanmaz. Redis'in `maxclients` değeri bütün instance'larda aynı anda izlenecek
sipariş sayısına göre ayarlanmalıdır.

**Bellek.** Bağlantı başına posta kutusu 256 olayla sınırlıdır. Aynı akışın posta kutuları olay nesnelerini paylaşır,
yani bekleyen olay her bağlantı için yeniden kopyalanmaz. Yeniden oynatma listesi ise paylaşılmaz. `redis`
modunda geri dönen her istemci için kaçan olaylar Redis'ten ayrı bir listeye okunur ve bu liste bağlantı kapanana kadar
bellekte kalır. Aktivite akışında liste yaklaşık 500 olaya kadar çıkar. Bir instance kapanıp istemcileri birden
diğerine geçtiğinde bu listeler aynı anda oluşur. Payload'ı büyük olan bir sistemde `sse.activity-retention` ve
`sse.mailbox-capacity` küçültülebilir. İlkini küçültmek yeniden oynatma penceresini de daraltır. Bu projede yük testi
yapılmadı, bağlantı başına bellek ölçülmedi.

## Zaman aşımları

Aradaki her katmanın boşta kalma süresi heartbeat'ten uzun olmalıdır. Yük dengeleyici 30 sn'de kapatıyorsa 15 sn'lik
ping yeterlidir, 10 sn'de kapatıyorsa değildir. Heartbeat `sse.heartbeat` ile ayarlanır.

Kapanış süresi de iki yerde tutmalıdır. Spring Boot düzgün kapanışa 30 sn tanır, compose ise varsayılan olarak
container'ı 10 sn sonra öldürür. `compose.yaml` bu yüzden `stop_grace_period: 35s` verir.

Bir instance kapanınca bütün istemcileri aynı anda, `retry` süresi sonunda geri gelir. Çok istemcili bir sistemde
`retry` değerine bağlantı başına küçük bir rastgelelik eklemek yükü yayar. Proje bunu yapmaz.

## Sayaçlar

[`StreamMetrics`](../../app/src/main/java/com/hikmetkutuk/sse/app/metrics/StreamMetrics.java) dört değer tutar:

| Ad | Anlamı |
|---|---|
| `sse.connections.open` | Açık bağlantılar |
| `sse.events.sent` | Gönderilen depolanmış olaylar, yeniden oynatılanlar dahil |
| `sse.events.replayed` | Geri dönen istemcilere gönderilen kaçmış olaylar |
| `sse.connections.dropped` | Yavaş olduğu için kesilen bağlantılar |

Etiketlerde sipariş ya da bağlantı kimliği yoktur, her kimlik yeni bir zaman serisi açardı. Actuator ayrı portta,
yalnızca `127.0.0.1:8081` üzerinde dinler:

```bash
docker compose exec app1 wget -qO- http://127.0.0.1:8081/actuator/metrics/sse.connections.open
```

`sse.connections.dropped` artıyorsa istemciler olaylara yetişemiyordur. `sse.events.replayed` artıyorsa bağlantılar
sık kopuyordur.

Testler: `StreamMetricsTest.metersHaveNoTags`, `ManagementPortTest.metricsAreOnlyOnTheManagementPort`.

Başa dönün: [README](../../README.md)
