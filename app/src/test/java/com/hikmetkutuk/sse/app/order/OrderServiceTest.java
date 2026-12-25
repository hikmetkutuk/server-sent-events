package com.hikmetkutuk.sse.app.order;

import static org.assertj.core.api.Assertions.assertThat;
import static org.assertj.core.api.Assertions.assertThatThrownBy;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.EventNames;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import com.hikmetkutuk.sse.app.event.OrderStatus;
import com.hikmetkutuk.sse.app.event.PublishedEvent;
import com.hikmetkutuk.sse.app.store.EventStore;
import com.hikmetkutuk.sse.app.store.Mailbox;
import com.hikmetkutuk.sse.app.store.MemoryEventStore;
import com.hikmetkutuk.sse.app.store.Replay;
import com.hikmetkutuk.sse.app.store.StoreUnavailableException;
import com.hikmetkutuk.sse.app.store.StoredEvent;
import com.hikmetkutuk.sse.app.store.StreamKey;
import java.io.IOException;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.function.Predicate;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.core.publisher.Mono;
import reactor.test.scheduler.VirtualTimeScheduler;
import tools.jackson.databind.json.JsonMapper;

class OrderServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");
  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final Duration STEP = Duration.ofMillis(2_500);
  private static final int RETENTION = 500;
  private static final String ITEM = "Notebook";

  private final SseProperties properties =
      new SseProperties("app1", STEP, STEP, 8, RETENTION, 1_000, STEP, Duration.ZERO);
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final UnreliableStore store =
      new UnreliableStore(
          new MemoryEventStore(
              properties, new EventSerializer(JsonMapper.builder().build()), clock));
  private final OrderService orders =
      new OrderService(store, new RecentOrders(), properties, clock);

  private final VirtualTimeScheduler time = VirtualTimeScheduler.create();

  @BeforeEach
  void useVirtualTime() {
    VirtualTimeScheduler.set(time);
  }

  @AfterEach
  void useRealTime() {
    VirtualTimeScheduler.reset();
  }

  private Order place() {
    return Objects.requireNonNull(orders.place(ITEM, 2).block(TIMEOUT));
  }

  private List<StoredEvent> history(StreamKey stream) {
    return Objects.requireNonNull(store.history(stream).block(TIMEOUT));
  }

  /** Enough for every step and for the retries of a short outage. */
  private void finishOrder() {
    time.advanceTimeBy(STEP.multipliedBy(OrderStatus.values().length).plusMinutes(1));
  }

  private void assertCompleteHistory(Order order) {
    assertThat(history(StreamKey.order(order.orderId())))
        .hasSize(OrderStatus.values().length)
        .last()
        .satisfies(event -> assertThat(event.last()).isTrue());
    assertThat(history(StreamKey.ACTIVITY))
        .hasSize(OrderStatus.values().length)
        .first()
        .satisfies(event -> assertThat(event.eventName()).isEqualTo(EventNames.ORDER_CREATED));
  }

  private OrderStatus listedStatus() {
    return orders.recent().getFirst().status();
  }

  @Test
  void newOrderIsListedAndPublished() {
    var order = place();

    assertThat(order)
        .isEqualTo(new Order(order.orderId(), ITEM, 2, OrderStatus.CREATED, NOW, "app1"));
    assertThat(orders.recent()).containsExactly(order);
    assertThat(history(StreamKey.order(order.orderId())))
        .singleElement()
        .satisfies(event -> {
          assertThat(event.eventName()).isEqualTo(EventNames.ORDER_STATUS);
          assertThat(event.payload()).contains("\"status\":\"CREATED\"");
        });
    assertThat(history(StreamKey.ACTIVITY))
        .extracting(StoredEvent::eventName)
        .containsExactly(EventNames.ORDER_CREATED);
  }

  @Test
  void eachStatusLastsOneStep() {
    var order = place();

    for (var status : List.of(OrderStatus.values())) {
      assertThat(listedStatus()).isEqualTo(status);
      time.advanceTimeBy(STEP.minusMillis(1));
      assertThat(listedStatus()).isEqualTo(status);
      time.advanceTimeBy(Duration.ofMillis(1));
    }

    var orderEvents = history(StreamKey.order(order.orderId()));
    assertThat(orderEvents).hasSize(OrderStatus.values().length);
    assertThat(orderEvents.getLast().last()).isTrue();
    // CREATED is announced by order-created on the activity stream.
    assertThat(history(StreamKey.ACTIVITY))
        .extracting(StoredEvent::eventName)
        .containsExactly(
            EventNames.ORDER_CREATED,
            EventNames.ORDER_STATUS,
            EventNames.ORDER_STATUS,
            EventNames.ORDER_STATUS,
            EventNames.ORDER_STATUS);
  }

  /** A client that reloads the list because of an event must find the new status there. */
  @Test
  void listIsUpdatedBeforeTheEventsGoOut() {
    var order = place();
    var listedAtDelivery = new ArrayList<OrderStatus>();
    for (var stream : List.of(StreamKey.order(order.orderId()), StreamKey.ACTIVITY)) {
      var mailbox = Objects.requireNonNull(store.live(stream).block(TIMEOUT));
      mailbox.events().subscribe(_ -> listedAtDelivery.add(listedStatus()));
    }

    time.advanceTimeBy(STEP);

    assertThat(listedAtDelivery).containsExactly(OrderStatus.CONFIRMED, OrderStatus.CONFIRMED);
  }

  @Test
  void sampleOrdersAreValid() {
    for (int i = 0; i < 200; i++) {
      orders.placeSample().block(TIMEOUT);

      var placed = orders.recent().getFirst();
      var request = new OrderRequest(placed.item(), placed.quantity());
      assertThat(request.validItem()).isEqualTo(placed.item());
      assertThat(request.validQuantity()).isEqualTo(placed.quantity());
    }
  }

  @Test
  void stoppedInstanceLeavesItsOrdersWhereTheyAre() {
    place();
    time.advanceTimeBy(STEP);

    orders.destroy();
    time.advanceTimeBy(STEP.multipliedBy(OrderStatus.values().length));

    assertThat(listedStatus()).isEqualTo(OrderStatus.CONFIRMED);
  }

  @Test
  void shortOutageOfTheOrderStreamDoesNotStopTheOrder() {
    var order = place();
    store.failNextAppends(StreamKey::isFinite, 3);

    finishOrder();

    assertThat(listedStatus()).isEqualTo(OrderStatus.DELIVERED);
    assertCompleteHistory(order);
  }

  /** Only the append that failed is repeated, not the one to the order stream before it. */
  @Test
  void shortOutageOfTheActivityStreamDoesNotRepeatOrderEvents() {
    var order = place();
    store.failNextAppends(StreamKey.ACTIVITY::equals, 3);

    finishOrder();

    assertCompleteHistory(order);
  }

  /** The order already exists for the client, so it is announced as soon as that works. */
  @Test
  void orderIsPlacedAlthoughItCannotBeAnnouncedYet() {
    store.failNextAppends(StreamKey.ACTIVITY::equals, 1);

    var order = place();

    assertThat(orders.recent()).containsExactly(order);
    finishOrder();
    assertCompleteHistory(order);
  }

  @Test
  void orderThatWasNotStoredIsNotListed() {
    store.failNextAppends(StreamKey::isFinite, 1);
    var placing = orders.place(ITEM, 2);

    assertThatThrownBy(() -> placing.block(TIMEOUT)).isInstanceOf(StoreUnavailableException.class);

    assertThat(orders.recent()).isEmpty();
    finishOrder();
    assertThat(history(StreamKey.ACTIVITY)).isEmpty();
  }

  @Test
  void retriesEndInALongOutage() {
    place();
    store.failNextAppends(StreamKey::isFinite, Integer.MAX_VALUE);

    time.advanceTimeBy(Duration.ofHours(1));
    int attempts = store.failedAppends();
    time.advanceTimeBy(Duration.ofHours(1));

    assertThat(attempts).isGreaterThan(1);
    assertThat(store.failedAppends()).isEqualTo(attempts);
  }

  @Test
  void stoppedInstanceDoesNotRetry() {
    place();
    store.failNextAppends(StreamKey::isFinite, Integer.MAX_VALUE);
    time.advanceTimeBy(STEP);

    orders.destroy();
    finishOrder();

    assertThat(store.failedAppends()).isOne();
  }

  /** A memory store whose appends can fail as if Redis were down. */
  private static final class UnreliableStore implements EventStore {

    private final EventStore delegate;
    private Predicate<StreamKey> affected = _ -> false;
    private int failuresLeft;
    private int failureCount;

    UnreliableStore(EventStore delegate) {
      this.delegate = delegate;
    }

    void failNextAppends(Predicate<StreamKey> streams, int count) {
      affected = streams;
      failuresLeft = count;
    }

    int failedAppends() {
      return failureCount;
    }

    @Override
    public Mono<StoredEvent> append(StreamKey stream, PublishedEvent event) {
      return Mono.defer(() -> {
        if (failuresLeft > 0 && affected.test(stream)) {
          failuresLeft--;
          failureCount++;
          return Mono.error(new StoreUnavailableException(new IOException("Redis is down")));
        }
        return delegate.append(stream, event);
      });
    }

    @Override
    public Mono<Replay> replayAfter(StreamKey stream, EventId lastId) {
      return delegate.replayAfter(stream, lastId);
    }

    @Override
    public Mono<List<StoredEvent>> history(StreamKey stream) {
      return delegate.history(stream);
    }

    @Override
    public Mono<StoredEvent> latest(StreamKey stream) {
      return delegate.latest(stream);
    }

    @Override
    public Mono<Mailbox> live(StreamKey stream) {
      return delegate.live(stream);
    }
  }
}
