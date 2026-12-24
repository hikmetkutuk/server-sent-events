package com.hikmetkutuk.sse.app.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.metrics.StreamMetrics;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.util.UUID;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class ConnectionRegistryTest {

  private static final Duration SECOND = Duration.ofSeconds(1);

  private final SseProperties properties =
      new SseProperties("app1", SECOND, SECOND, 8, 1, 1, SECOND, Duration.ZERO);
  private final StreamMetrics metrics = new StreamMetrics(new SimpleMeterRegistry(), properties);
  private final ConnectionRegistry connections = new ConnectionRegistry(properties, metrics);

  @Test
  void dropEndsOnlyTheGivenConnection() {
    var dropped = connections.open();
    var other = connections.open();

    assertThat(connections.drop(dropped.id())).isTrue();

    StepVerifier.create(dropped.completion()).expectComplete().verify(SECOND);
    StepVerifier.create(other.completion())
        .expectSubscription()
        .expectNoEvent(Duration.ofMillis(50))
        .thenCancel()
        .verify(SECOND);
  }

  @Test
  void unknownOrClosedConnectionCannotBeDropped() {
    var closed = connections.open();
    connections.close(closed);

    assertThat(connections.drop(closed.id())).isFalse();
    assertThat(connections.drop(UUID.randomUUID())).isFalse();
  }

  @Test
  void closingTwiceIsCountedOnce() {
    var connection = connections.open();
    connections.open();

    connections.close(connection);
    connections.close(connection);

    assertThat(metrics.snapshot().connections()).isOne();
  }
}
