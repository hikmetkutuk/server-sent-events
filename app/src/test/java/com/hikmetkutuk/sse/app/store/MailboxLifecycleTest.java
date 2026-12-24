package com.hikmetkutuk.sse.app.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import com.hikmetkutuk.sse.app.stream.ConnectionRegistry;
import com.hikmetkutuk.sse.app.stream.EventStreamService;
import java.time.Clock;
import java.time.Duration;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;
import tools.jackson.databind.json.JsonMapper;

/** A mailbox that outlives its connection would be a memory leak. */
class MailboxLifecycleTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);

  private final SseProperties properties =
      new SseProperties(
          "test", Duration.ofSeconds(3), Duration.ofSeconds(15), 8, 3, 100, Duration.ofSeconds(1));
  private final EventSerializer serializer = new EventSerializer(JsonMapper.builder().build());
  private final MemoryEventStore store =
      new MemoryEventStore(properties, serializer, Clock.systemUTC());
  private final ConnectionRegistry connections = new ConnectionRegistry(properties);
  private final EventStreamService streams =
      new EventStreamService(store, serializer, connections, properties);

  @Test
  void isClosedWhenTheClientDisconnects() {
    StepVerifier.create(streams.open(StreamKey.ACTIVITY, null))
        .expectNextCount(1)
        .then(() -> assertThat(store.openMailboxes()).isOne())
        .thenCancel()
        .verify(TIMEOUT);

    assertThat(store.openMailboxes()).isZero();
  }

  @Test
  void isClosedWhenTheServerStops() {
    StepVerifier.create(streams.open(StreamKey.ACTIVITY, null))
        .expectNextCount(1)
        .then(connections::stop)
        .expectComplete()
        .verify(TIMEOUT);

    assertThat(store.openMailboxes()).isZero();
  }
}
