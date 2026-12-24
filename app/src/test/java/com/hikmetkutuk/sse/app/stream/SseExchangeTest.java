package com.hikmetkutuk.sse.app.stream;

import java.time.Duration;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

class SseExchangeTest {

  private static final Duration DELAY = Duration.ofMillis(100);

  @Test
  void slowClientGetsOneEventPerDelay() {
    StepVerifier.withVirtualTime(() -> SseExchange.slowDown(Flux.just("a", "b"), DELAY))
        .expectSubscription()
        .expectNoEvent(DELAY)
        .expectNext("a")
        .expectNoEvent(DELAY)
        .expectNext("b")
        .verifyComplete();
  }
}
