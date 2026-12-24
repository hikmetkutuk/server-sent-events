package com.hikmetkutuk.sse.app.store;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatExceptionOfType;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import com.hikmetkutuk.sse.app.event.OrderStatus;
import com.hikmetkutuk.sse.app.event.PublishedEvent.Announcement;
import com.hikmetkutuk.sse.app.event.PublishedEvent.OrderStatusChanged;
import com.hikmetkutuk.sse.app.event.ResetReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.InstantSource;
import java.time.ZoneOffset;
import java.util.Collections;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.Callable;
import java.util.concurrent.CyclicBarrier;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import java.util.concurrent.atomic.AtomicReference;
import java.util.stream.Stream;
import org.junit.jupiter.api.Test;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import tools.jackson.databind.json.JsonMapper;

/** Life of the finite streams. Their ids come from clients, so they must not pile up. */
class MemoryEventStoreTest {

  private static final Instant START = Instant.parse("2026-12-24T10:00:00Z");
  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final Duration SECOND = Duration.ofSeconds(1);
  private static final Duration UNFINISHED_LIFETIME = Duration.ofHours(24);
  private static final Duration FINISHED_LIFETIME = Duration.ofHours(1);

  private static final int MAX_ORDERS = 5;

  private final AtomicReference<Instant> now = new AtomicReference<>(START);
  private final Clock clock = ((InstantSource) now::get).withZone(ZoneOffset.UTC);
  private final MemoryEventStore store = newStore();

  private MemoryEventStore newStore() {
    return new MemoryEventStore(
        new SseProperties("test", SECOND, SECOND, 8, 3, MAX_ORDERS, SECOND, Duration.ZERO),
        new EventSerializer(JsonMapper.builder().build()),
        clock);
  }

  private StoredEvent append(StreamKey stream, OrderStatus status) {
    return append(store, stream, status);
  }

  private StoredEvent append(MemoryEventStore target, StreamKey stream, OrderStatus status) {
    var event = new OrderStatusChanged(new UUID(0, 1), status, now.get(), "test");
    return Objects.requireNonNull(target.append(stream, event).block(TIMEOUT));
  }

  private static StreamKey newOrder() {
    return StreamKey.order(UUID.randomUUID());
  }

  private boolean exists(StreamKey stream) {
    return store.latest(stream).blockOptional(TIMEOUT).isPresent();
  }

  @Test
  void readingAMissingStreamLeavesNothingBehind() {
    var missing = newOrder();
    int before = store.streamCount();

    assertThat(store.live(missing).blockOptional(TIMEOUT)).isEmpty();
    assertThat(store.latest(missing).blockOptional(TIMEOUT)).isEmpty();
    assertThat(store.history(missing).block(TIMEOUT)).isEmpty();
    assertThat(store.replayAfter(missing, new EventId(1, 0)).block(TIMEOUT))
        .isEqualTo(new Replay.Lost(ResetReason.UNKNOWN_EVENT_ID, null));

    assertThat(store.streamCount()).isEqualTo(before);
  }

  @Test
  void broadcastStreamExistsBeforeItsFirstEvent() {
    assertThat(store.live(StreamKey.ACTIVITY).blockOptional(TIMEOUT)).isPresent();
  }

  @Test
  void deliveredEndsTheOrderStreamButNotTheActivityStream() {
    var order = newOrder();

    assertThat(append(order, OrderStatus.SHIPPED).last()).isFalse();
    assertThat(append(order, OrderStatus.DELIVERED).last()).isTrue();
    assertThat(append(StreamKey.ACTIVITY, OrderStatus.DELIVERED).last()).isFalse();
  }

  /** The activity stream is limited to three events here. */
  @Test
  void orderStreamIsNotTrimmed() {
    var order = newOrder();
    var events = Stream.of(OrderStatus.values()).map(status -> append(order, status)).toList();

    assertThat(store.history(order).block(TIMEOUT)).isEqualTo(events);
  }

  @Test
  void unfinishedStreamExpiresOneDayAfterItsFirstEvent() {
    var order = newOrder();
    append(order, OrderStatus.CREATED);
    now.set(START.plus(FINISHED_LIFETIME));
    append(order, OrderStatus.CONFIRMED);

    now.set(START.plus(UNFINISHED_LIFETIME).minusMillis(1));
    assertThat(exists(order)).isTrue();
    now.set(START.plus(UNFINISHED_LIFETIME));
    assertThat(exists(order)).isFalse();
  }

  @Test
  void finishedStreamExpiresOneHourAfterItsLastEvent() {
    var order = newOrder();
    append(order, OrderStatus.CREATED);
    var end = START.plus(FINISHED_LIFETIME);
    now.set(end);
    append(order, OrderStatus.DELIVERED);

    now.set(end.plus(FINISHED_LIFETIME).minusMillis(1));
    assertThat(exists(order)).isTrue();
    now.set(end.plus(FINISHED_LIFETIME));
    assertThat(exists(order)).isFalse();
  }

  @Test
  void newStreamRemovesExpiredOnesButNeverTheActivityStream() {
    store.append(StreamKey.ACTIVITY, new Announcement("kept")).block(TIMEOUT);
    append(newOrder(), OrderStatus.CREATED);
    append(newOrder(), OrderStatus.CREATED);
    int before = store.streamCount();

    now.set(START.plus(UNFINISHED_LIFETIME));
    append(newOrder(), OrderStatus.CREATED);

    assertThat(store.streamCount()).isEqualTo(before - 1);
    assertThat(exists(StreamKey.ACTIVITY)).isTrue();
  }

  private void fillWithOrders() {
    for (int i = 0; i < MAX_ORDERS; i++) {
      append(newOrder(), OrderStatus.CREATED);
    }
  }

  private void assertRejected(StreamKey order) {
    assertThatExceptionOfType(OrderStreamLimitException.class)
        .isThrownBy(() -> append(order, OrderStatus.CREATED))
        .satisfies(rejection -> {
          assertThat(rejection.getStatusCode()).isEqualTo(HttpStatus.SERVICE_UNAVAILABLE);
          assertThat(rejection.getHeaders().getFirst(HttpHeaders.RETRY_AFTER)).isEqualTo("60");
        });
  }

  @Test
  void orderAboveTheLimitIsRejectedAndLeavesNothingBehind() {
    fillWithOrders();
    int full = store.streamCount();

    assertRejected(newOrder());

    assertThat(store.streamCount()).isEqualTo(full);
  }

  @Test
  void fullStoreStillAcceptsEventsOfItsOrdersAndTheActivityStream() {
    var order = newOrder();
    append(order, OrderStatus.CREATED);
    for (int i = 1; i < MAX_ORDERS; i++) {
      append(newOrder(), OrderStatus.CREATED);
    }

    assertThat(append(order, OrderStatus.CONFIRMED).last()).isFalse();
    assertThat(append(StreamKey.ACTIVITY, OrderStatus.CONFIRMED).last()).isFalse();
  }

  @Test
  void expiredOrdersMakeRoomForNewOnes() {
    fillWithOrders();
    now.set(START.plus(UNFINISHED_LIFETIME));

    var order = newOrder();
    append(order, OrderStatus.CREATED);

    assertThat(exists(order)).isTrue();
  }

  @Test
  void expiredStreamsAreOnlyRemovedOncePerInterval() {
    append(newOrder(), OrderStatus.CREATED);
    var sweep = START.plus(UNFINISHED_LIFETIME).minusMillis(1);
    now.set(sweep);
    append(newOrder(), OrderStatus.CREATED);
    int before = store.streamCount();

    now.set(sweep.plus(MemoryEventStore.SWEEP_INTERVAL).minusMillis(1));
    append(newOrder(), OrderStatus.CREATED);
    assertThat(store.streamCount()).isEqualTo(before + 1);

    now.set(sweep.plus(MemoryEventStore.SWEEP_INTERVAL));
    append(newOrder(), OrderStatus.CREATED);
    assertThat(store.streamCount()).isEqualTo(before + 1);
  }

  /** All threads start together, in many rounds, because the race only shows at the limit. */
  @Test
  void concurrentOrdersCannotExceedTheLimitTogether() throws Exception {
    int threads = MAX_ORDERS * 2;
    var start = new CyclicBarrier(threads);
    try (var executor = Executors.newFixedThreadPool(threads)) {
      for (int round = 0; round < 500; round++) {
        var shared = newStore();
        int empty = shared.streamCount();
        Callable<StoredEvent> order =
            () -> {
              start.await();
              return append(shared, newOrder(), OrderStatus.CREATED);
            };

        var placed = executor.invokeAll(Collections.nCopies(threads, order));

        assertThat(placed)
            .filteredOn(result -> result.state() == Future.State.SUCCESS)
            .hasSize(MAX_ORDERS);
        assertThat(shared.streamCount()).isEqualTo(empty + MAX_ORDERS);
      }
    }
  }
}
