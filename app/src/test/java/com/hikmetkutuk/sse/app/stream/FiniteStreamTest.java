package com.hikmetkutuk.sse.app.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventNames;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import com.hikmetkutuk.sse.app.event.OrderStatus;
import com.hikmetkutuk.sse.app.event.PublishedEvent.OrderStatusChanged;
import com.hikmetkutuk.sse.app.event.SseEvent.Metrics;
import com.hikmetkutuk.sse.app.metrics.LocalMetricsBoard;
import com.hikmetkutuk.sse.app.metrics.StreamMetrics;
import com.hikmetkutuk.sse.app.store.EventStore;
import com.hikmetkutuk.sse.app.store.MemoryEventStore;
import com.hikmetkutuk.sse.app.store.StreamKey;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.util.Objects;
import java.util.UUID;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;
import tools.jackson.databind.json.JsonMapper;

/** Streams with an end: from the beginning, to the last event, and then nothing. */
class FiniteStreamTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final Duration LONG = Duration.ofSeconds(15);
  private static final UUID ORDER_ID = new UUID(0, 1);
  private static final StreamKey ORDER = StreamKey.order(ORDER_ID);

  private final SseProperties properties =
      new SseProperties("app1", LONG, LONG, 8, 3, 100, LONG, Duration.ZERO);
  private final EventSerializer serializer = new EventSerializer(JsonMapper.builder().build());
  private final EventStore store = new MemoryEventStore(properties, serializer, Clock.systemUTC());
  private final StreamMetrics metrics = new StreamMetrics(new SimpleMeterRegistry(), properties);
  private final ConnectionRegistry connections = new ConnectionRegistry(properties, metrics);
  private final EventStreamService streams =
      new EventStreamService(
          store, serializer, connections, metrics, new LocalMetricsBoard(metrics), properties);

  private String append(OrderStatus status) {
    var event = new OrderStatusChanged(ORDER_ID, status, Instant.EPOCH, "app1");
    return Objects.requireNonNull(store.append(ORDER, event).block(TIMEOUT)).id().toString();
  }

  private Flux<ServerSentEvent<String>> open(@Nullable String lastEventId) {
    return streams.openUnlessSeen(ORDER, lastEventId).flatMapMany(events -> events);
  }

  private static void assertConnected(ServerSentEvent<String> event, int replayed) {
    assertThat(event.event()).isEqualTo(EventNames.CONNECTED);
    assertThat(event.data()).contains("\"stream\":\"order\"", "\"replayed\":" + replayed + "}");
  }

  private static void assertStatus(ServerSentEvent<String> event, OrderStatus status) {
    assertThat(event.event()).isEqualTo(EventNames.ORDER_STATUS);
    assertThat(event.data()).contains("\"status\":\"" + status + "\"");
  }

  @Test
  void startsAtTheBeginningAndEndsAfterTheLastLiveEvent() {
    append(OrderStatus.CREATED);
    append(OrderStatus.CONFIRMED);

    StepVerifier.create(open(null))
        .assertNext(event -> assertConnected(event, 2))
        .assertNext(event -> assertStatus(event, OrderStatus.CREATED))
        .assertNext(event -> assertStatus(event, OrderStatus.CONFIRMED))
        .then(() -> append(OrderStatus.DELIVERED))
        .assertNext(event -> assertStatus(event, OrderStatus.DELIVERED))
        .expectComplete()
        .verify(TIMEOUT);
    assertThat(connections.size()).isZero();
  }

  @Test
  void finishedStreamSendsWhatWasMissedAndEnds() {
    var seen = append(OrderStatus.CREATED);
    append(OrderStatus.DELIVERED);

    StepVerifier.create(open(seen))
        .assertNext(event -> assertConnected(event, 1))
        .assertNext(event -> assertStatus(event, OrderStatus.DELIVERED))
        .expectComplete()
        .verify(TIMEOUT);
  }

  /** The first visit gets the whole history, but it did not miss anything. */
  @Test
  void onlyAClientThatCameBackCountsAsReplayed() {
    var seen = append(OrderStatus.CREATED);
    append(OrderStatus.DELIVERED);

    StepVerifier.create(open(null))
        .assertNext(event -> assertConnected(event, 2))
        .expectNextCount(2)
        .expectComplete()
        .verify(TIMEOUT);
    assertThat(metrics.snapshot()).isEqualTo(new Metrics("app1", 0, 2, 0, 0));

    StepVerifier.create(open(seen))
        .assertNext(event -> assertConnected(event, 1))
        .expectNextCount(1)
        .expectComplete()
        .verify(TIMEOUT);
    assertThat(metrics.snapshot()).isEqualTo(new Metrics("app1", 0, 3, 1, 0));
  }

  /** The id of the reset is the end of the stream, so the next reconnect finds nothing to send. */
  @ParameterizedTest
  @CsvSource({"garbage, malformed-event-id", "9999999999999-0, unknown-event-id"})
  void resetOnAFinishedStreamEndsItToo(String lastEventId, String reason) {
    append(OrderStatus.CREATED);
    var end = append(OrderStatus.DELIVERED);

    StepVerifier.create(open(lastEventId))
        .assertNext(event -> assertConnected(event, 0))
        .assertNext(event -> {
          assertThat(event.event()).isEqualTo(EventNames.RESET);
          assertThat(event.data()).isEqualTo("{\"reason\":\"" + reason + "\"}");
          assertThat(event.id()).isEqualTo(end);
        })
        .expectComplete()
        .verify(TIMEOUT);
    assertNothingToSend(end);
  }

  @Test
  void clientThatSawTheEndHasNothingToReceive() {
    var end = append(OrderStatus.DELIVERED);

    assertNothingToSend(end);
    // Another spelling of the same id must not leave a connection open that never gets an event.
    assertNothingToSend("0" + end);
  }

  @Test
  void upToDateClientOfAnUnfinishedStreamStaysConnected() {
    var seen = append(OrderStatus.SHIPPED);

    StepVerifier.create(open(seen))
        .assertNext(event -> assertConnected(event, 0))
        .then(() -> append(OrderStatus.DELIVERED))
        .assertNext(event -> assertStatus(event, OrderStatus.DELIVERED))
        .expectComplete()
        .verify(TIMEOUT);
  }

  @Test
  void missingStreamHasNothingToReceive() {
    assertNothingToSend(null);
    assertNothingToSend("1-0");
  }

  private void assertNothingToSend(@Nullable String lastEventId) {
    StepVerifier.create(streams.openUnlessSeen(ORDER, lastEventId))
        .expectComplete()
        .verify(TIMEOUT);
  }
}
