package com.hikmetkutuk.sse.app.stream;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Duration;
import java.util.concurrent.atomic.AtomicLong;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;
import reactor.test.StepVerifier;

class HeartbeatTest {

  private static final Duration INTERVAL = Duration.ofSeconds(15);
  private static final Duration ALMOST = INTERVAL.minusMillis(1);

  private static void assertPing(ServerSentEvent<String> event) {
    assertThat(event.comment()).isEqualTo(Heartbeat.PING);
    assertThat(event.data()).isNull();
  }

  @Test
  void pingsAtEveryInterval() {
    StepVerifier.withVirtualTime(() -> Heartbeat.during(Flux.never(), INTERVAL))
        .expectSubscription()
        .expectNoEvent(ALMOST)
        .thenAwait(Duration.ofMillis(1))
        .assertNext(HeartbeatTest::assertPing)
        .thenAwait(INTERVAL)
        .assertNext(HeartbeatTest::assertPing)
        .thenCancel()
        .verify(INTERVAL);
  }

  /** Without dropping, the interval fails with an overflow and takes the connection down. */
  @Test
  void survivesAClientWithoutDemand() {
    StepVerifier.withVirtualTime(() -> Heartbeat.during(Flux.never(), INTERVAL), 0)
        .expectSubscription()
        .thenAwait(INTERVAL.multipliedBy(20))
        .thenRequest(1)
        .assertNext(HeartbeatTest::assertPing)
        .thenCancel()
        .verify(INTERVAL);
  }

  @Test
  void endsWithTheEvents() {
    var events = Sinks.<ServerSentEvent<String>>empty();

    StepVerifier.withVirtualTime(() -> Heartbeat.during(events.asMono().flux(), INTERVAL))
        .expectSubscription()
        .thenAwait(INTERVAL)
        .assertNext(HeartbeatTest::assertPing)
        .then(events::tryEmitEmpty)
        .expectComplete()
        .verify(INTERVAL);
  }

  /** Reading ahead would hide a slow client from its mailbox. */
  @Test
  void doesNotReadAheadOfTheClient() {
    var requested = new AtomicLong();
    var events =
        Flux.range(0, 1_000)
            .doOnRequest(requested::addAndGet)
            .map(number -> ServerSentEvent.builder(number.toString()).build());

    StepVerifier.create(Heartbeat.during(events, INTERVAL), 0)
        .expectSubscription()
        .then(() -> assertThat(requested).hasValue(1))
        .thenCancel()
        .verify(INTERVAL);
  }
}
