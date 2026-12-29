package com.hikmetkutuk.sse.client;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.client.FakeServer.Answer;
import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.concurrent.atomic.AtomicInteger;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.netty.http.client.HttpClient;
import reactor.test.StepVerifier;

class SseClientTest {

  private static final Duration FIRST_DELAY = Duration.ofMillis(20);
  private static final Duration RETRY = Duration.ofMillis(50);
  private static final Duration IDLE_TIMEOUT = Duration.ofSeconds(2);
  private static final Duration LIMIT = Duration.ofSeconds(20);
  private static final Timing TIMING = new Timing(FIRST_DELAY, Duration.ofMillis(40), IDLE_TIMEOUT);

  private static final String RETRY_FIELD = "retry:50\n";
  private static final String SERVER_ENDED = "the server ended the stream";
  private static final StreamSignal ENDED = new StreamSignal.Reconnecting(SERVER_ENDED, RETRY);
  private static final StreamSignal FINISHED = new StreamSignal.Finished();

  @Test
  void parsesTheFieldsOfAnEvent() {
    var answer =
        FakeServer.ending(
            RETRY_FIELD + "id:1-0\nevent:announcement\ndata:one\ndata: two\n\n:ping\n\n");

    assertThat(signalsOf(answer))
        .containsExactly(
            received(
                ServerSentEvent.builder("one\ntwo").id("1-0").event("announcement").retry(RETRY)),
            received(ServerSentEvent.<String>builder().comment("ping")),
            ENDED,
            FINISHED);
  }

  @Test
  void sendsTheLastIdWhenItReconnects() {
    try (var server =
        new FakeServer(
            FakeServer.ending(RETRY_FIELD + "id:1-0\ndata:a\n\nid:2-0\ndata:b\n\n"),
            // Like `connected` while missed events follow: no id, so the old one stays.
            FakeServer.ending("data:c\n\n:ping\n\n"),
            // Like a reset of an empty stream: the empty id clears the old one.
            FakeServer.ending("id:\ndata:d\n\n"))) {
      run(server);

      assertThat(server.lastEventIds()).containsExactly("", "2-0", "2-0", "");
    }
  }

  @Test
  void continuesAfterABrokenConnection() {
    try (var server = new FakeServer(FakeServer.breaking())) {
      assertThat(run(server))
          .hasSize(3)
          .contains(new StreamSignal.Reconnecting("the connection broke", RETRY));
      assertThat(server.lastEventIds()).containsExactly("", "1-0");
    }
  }

  @Test
  void waitsLongerAfterEveryServerErrorUntilAConnectionWorks() {
    var working = FakeServer.ending(RETRY_FIELD + "data:a\n\n");

    var signals =
        signalsOf(
            FakeServer.status(503),
            FakeServer.status(504),
            FakeServer.status(502),
            working,
            FakeServer.status(503));

    assertThat(signals)
        .filteredOn(StreamSignal.Reconnecting.class::isInstance)
        .containsExactly(
            refused(503, FIRST_DELAY),
            refused(504, Duration.ofMillis(40)),
            refused(502, Duration.ofMillis(40)),
            ENDED,
            refused(503, FIRST_DELAY));
  }

  @Test
  void retriesWhileTheServerCannotBeReached() {
    URI url;
    try (var stopped = new FakeServer()) {
      url = stopped.url();
    }

    StepVerifier.create(client(url).open().take(2))
        .expectNext(new StreamSignal.Reconnecting("the server cannot be reached", FIRST_DELAY))
        .expectNextCount(1)
        .expectComplete()
        .verify(LIMIT);
  }

  @Test
  void leavesASilentConnection() {
    var silent = FakeServer.open(Flux.just(RETRY_FIELD + "data:a\n\n"));

    assertThat(signalsOf(silent))
        .contains(new StreamSignal.Reconnecting("nothing arrived for 2 s", RETRY));
  }

  @Test
  void keepsAQuietConnectionWithHeartbeats() {
    // Together the pauses are longer than the idle timeout. Each one is far shorter, so that a
    // delay on a busy machine does not look like silence.
    int count = 10;
    var pings = Flux.interval(Duration.ofMillis(250)).take(count).map(_ -> ":ping\n\n");

    var signals = signalsOf(response -> response.sse().sendString(pings));

    assertThat(signals)
        .hasSize(count + 2)
        .contains(new StreamSignal.Reconnecting(SERVER_ENDED, Duration.ofSeconds(3)));
  }

  @ParameterizedTest
  @ValueSource(ints = {400, 404, 302})
  void givesUpOnAnswersThatWillNotChange(int status) {
    try (var server = new FakeServer(FakeServer.status(status))) {
      StepVerifier.create(client(server.url()).open())
          .expectErrorSatisfies(error ->
              assertThat(error)
                  .isInstanceOf(StreamRejectedException.class)
                  .hasMessageContaining(String.valueOf(status)))
          .verify(LIMIT);
    }
  }

  @Test
  void givesUpOnAPageThatIsNotAStream() {
    Answer page =
        response -> response.header("Content-Type", "text/html").sendString(Flux.just("x"));
    try (var server = new FakeServer(page)) {
      StepVerifier.create(client(server.url()).open())
          .expectError(StreamRejectedException.class)
          .verify(LIMIT);
    }
  }

  @Test
  void slowReaderHoldsTheServerBack() {
    int total = 100_000;
    var sent = new AtomicInteger();
    // About 100 MB, far more than all buffers on the way can hold.
    var event = "data:" + "x".repeat(1000) + "\n\n";
    var events = Flux.range(0, total).map(_ -> event).doOnNext(_ -> sent.incrementAndGet());
    try (var server = new FakeServer(FakeServer.open(events))) {
      var http = SlowReader.shrinkBuffer(HttpClient.create());
      var reader = SlowReader.slowDown(client(http, server.url()).open()).subscribe();
      try {
        var stalledAt =
            Flux.interval(Duration.ofMillis(300))
                .map(_ -> sent.get())
                .buffer(2, 1)
                .filter(
                    counts -> counts.getFirst() > 0 && counts.getFirst().equals(counts.getLast()))
                .blockFirst(LIMIT);

        assertThat(stalledAt).isNotEmpty().allSatisfy(count -> assertThat(count).isLessThan(total));
      } finally {
        reader.dispose();
      }
    }
  }

  private static List<StreamSignal> signalsOf(Answer... script) {
    try (var server = new FakeServer(script)) {
      return run(server);
    }
  }

  private static List<StreamSignal> run(FakeServer server) {
    return client(server.url()).open().collectList().blockOptional(LIMIT).orElseThrow();
  }

  private static SseClient client(URI url) {
    return client(HttpClient.create(), url);
  }

  private static SseClient client(HttpClient http, URI url) {
    var webClient =
        WebClient.builder().clientConnector(new ReactorClientHttpConnector(http)).build();
    return new SseClient(webClient, url, TIMING);
  }

  private static StreamSignal received(ServerSentEvent.Builder<String> event) {
    return new StreamSignal.Received(event.build());
  }

  private static StreamSignal refused(int status, Duration delay) {
    return new StreamSignal.Reconnecting("the server answered " + status, delay);
  }
}
