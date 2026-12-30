# server-sent-events

[![CI](https://img.shields.io/github/actions/workflow/status/hikmetkutuk/server-sent-events/ci.yaml?branch=main&label=CI&logo=githubactions&logoColor=white&style=for-the-badge)](https://github.com/hikmetkutuk/server-sent-events/actions/workflows/ci.yaml)
[![License: MIT](https://img.shields.io/static/v1?label=License&message=MIT&color=blue&style=for-the-badge)](LICENSE)
![GitHub repo size](https://img.shields.io/github/repo-size/hikmetkutuk/server-sent-events?color=inactive&logo=github&style=for-the-badge)

![Java 25](https://img.shields.io/static/v1?logo=openjdk&logoColor=white&label=Java&message=25&color=E76F00&style=for-the-badge)
![Spring Boot 4.2](https://img.shields.io/static/v1?logo=springboot&logoColor=white&label=Spring%20Boot&message=4.2&color=6DB33F&style=for-the-badge)
![Redis 8.12](https://img.shields.io/static/v1?logo=redis&logoColor=white&label=Redis&message=8.12&color=DC382D&style=for-the-badge)
![Nginx 1.30](https://img.shields.io/static/v1?logo=nginx&logoColor=white&label=Nginx&message=1.30&color=009639&style=for-the-badge)
![TypeScript 7.1](https://img.shields.io/static/v1?logo=typescript&logoColor=white&label=TypeScript&message=7.1&color=3178C6&style=for-the-badge)
![Vite 8.4](https://img.shields.io/static/v1?logo=vite&logoColor=white&label=Vite&message=8.4&color=646CFF&style=for-the-badge)
![Docker Compose](https://img.shields.io/static/v1?logo=docker&logoColor=white&label=Docker&message=Compose&color=2496ED&style=for-the-badge)

> **In English:** a working guide to Server-Sent Events with Spring WebFlux. It covers `Last-Event-ID` replay,
> heartbeats, slow clients, and two instances behind Nginx that share events through Redis Streams. Run
> `docker compose up --build --wait` and open http://localhost:8080. The code and the UI are in English, the guide is
> in Turkish. The story behind it is in the blog post
> [Server-Sent Events: What Happens When the Connection Drops?](https://hikmetkutuk.com/en/blog/server-sent-events-spring-webflux-guide)

![Sayfa, kopan bağlantıdan sonra kaçan üç olayı alıyor](docs/images/ui.png)

Spring WebFlux ile Server-Sent Events'in (SSE) çalışan bir rehberi. Senaryo canlı sipariş takibi. Sayfadaki deney
panelinden bağlantıyı koparabilir, istemciyi yavaşlatabilir, instance seçebilir ve akışın nasıl toparlandığını
izleyebilirsiniz.

Projede denediklerimi ve ölçtüklerimi blog yazısında anlattım:
[Server-Sent Events: Bağlantı Kopunca Ne Olur?](https://hikmetkutuk.com/blog/server-sent-events-spring-webflux)

## Çalıştırma

Docker yeterlidir:

```bash
docker compose up --build --wait
```

Sayfa http://localhost:8080 adresinde açılır. 8080 doluysa `HTTP_PORT=18080 docker compose up --build --wait` kullanın.
Kapatmak için `docker compose down`, Redis'teki veriyi de silmek için `docker compose down --volumes` çalıştırın.

Aynı akışlar terminalden de izlenebilir:

```bash
scripts/demo.sh listen                 # ham satırlar
scripts/demo.sh order "Desk lamp" 2    # sipariş ver
scripts/demo.sh client                 # yeniden bağlanan Java istemcisi (JDK 25 ister)
scripts/demo.sh stop app1              # instance'ı durdur, istemciler app2'ye geçsin
scripts/demo.sh start app1
scripts/demo.sh help                   # bütün komutlar
```

## Okuma yolu

Her satırda önce rehber sayfasını okuyun, sonra koda ve teste bakın, en son komutu ya da sayfadaki deneyi çalıştırın.

| Konu | Rehber | Kod | Test | Deneyin |
|---|---|---|---|---|
| Protokol, `Sinks`, sonu olan akış | [1. Protokol ve akışlar](docs/guide/01-protocol-and-streams.md) | [`stream/`](app/src/main/java/com/hikmetkutuk/sse/app/stream) | `ActivityStreamTest`, `FiniteStreamTest` | `demo.sh listen` |
| Yeniden oynatma, `reset`, heartbeat, yavaş istemci | [2. Dayanıklılık](docs/guide/02-resilience.md) | [`EventStreamService`](app/src/main/java/com/hikmetkutuk/sse/app/stream/EventStreamService.java), [`Mailbox`](app/src/main/java/com/hikmetkutuk/sse/app/store/Mailbox.java) | `EventStreamServiceTest`, `LabEndpointsTest` | Sayfada **Drop from the server**, **Slow client** |
| Redis Streams, Nginx, geçiş | [3. Çok instance ve proxy](docs/guide/03-multi-instance-and-proxy.md) | [`store/`](app/src/main/java/com/hikmetkutuk/sse/app/store), [`nginx.conf`](docker/nginx.conf) | `RedisEventStoreTest`, `RedisOutageTest` | `demo.sh stop app1` |
| `EventSource`, `WebClient`, testler | [4. İstemciler ve test](docs/guide/04-clients-and-testing.md) | [`web/src/`](web/src), [`client/`](client/src/main/java/com/hikmetkutuk/sse/client) | `SseClientTest`, [`web/e2e/`](web/e2e) | `demo.sh client` |
| Kimlik doğrulama, sınırlar, sayaçlar | [5. Production notları](docs/guide/05-production.md) | [`metrics/`](app/src/main/java/com/hikmetkutuk/sse/app/metrics) | `StreamMetricsTest` | Sayfanın altındaki tablo |

Teknoloji seçimlerinin ve elenen seçeneklerin gerekçesi [ADR-0001](docs/adr/0001-tech-stack-and-modules.md)'dedir.

## Yapı

```text
app/      Spring Boot WebFlux: akışlar, siparişler, deney paneli, olay deposu, sayaçlar
client/   WebClient ile SSE okuyan komut satırı istemcisi
web/      Vite ve TypeScript arayüzü, derlenince app'in içine girer
docker/   Nginx ayarı
scripts/  demo.sh
docs/     rehber ve ADR
```

Java 25, Spring Boot 4.2.1, Redis 8.12.2 ve Nginx 1.30.9 kullanılıyor.

## Geliştirme

JDK 25 ve Docker gerekir. Node'u Gradle indirir.

```bash
# derleme, bütün birim ve Redis testleri, biçim denetimi
./gradlew build
# tek instance, olaylar bellekte, deney paneli kapalı
./gradlew :app:bootRun --args='--server.address=127.0.0.1'
```

`--server.address` olmadan uygulama bütün ağ arayüzlerinde dinler ve aynı ağdaki herkes ona erişebilir.

Uçtan uca testlerin nasıl çalıştığı [rehberin 4. sayfasında](docs/guide/04-clients-and-testing.md#testler).

## Güvenlik ve sınırlar

Kimlik doğrulama yoktur ve deney paneli başka istemcilerin bağlantısını kesebilir. Compose bu yüzden portu yalnızca
`127.0.0.1` üzerinde açar. Bu haliyle internete açmayın. Eksiklerin listesi
[production notlarında](docs/guide/05-production.md#projenin-sınırları).

Redis yerine BSD lisanslı Valkey de kullanılabilir. Proje onun da desteklediği Streams komutlarını kullanır, ama
Valkey ile denenmedi.

## Lisans

[MIT](LICENSE)
