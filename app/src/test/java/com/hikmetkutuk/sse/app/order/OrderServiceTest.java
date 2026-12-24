package com.hikmetkutuk.sse.app.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventNames;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import com.hikmetkutuk.sse.app.event.OrderStatus;
import com.hikmetkutuk.sse.app.store.EventStore;
import com.hikmetkutuk.sse.app.store.MemoryEventStore;
import com.hikmetkutuk.sse.app.store.StoredEvent;
import com.hikmetkutuk.sse.app.store.StreamKey;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import reactor.test.scheduler.VirtualTimeScheduler;
import tools.jackson.databind.json.JsonMapper;

class OrderServiceTest {

  private static final Instant NOW = Instant.parse("2026-12-24T10:00:00Z");
  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final Duration STEP = Duration.ofMillis(2_500);
  private static final int RETENTION = 500;

  private final SseProperties properties =
      new SseProperties("app1", STEP, STEP, 8, RETENTION, 1_000, STEP, Duration.ZERO);
  private final Clock clock = Clock.fixed(NOW, ZoneOffset.UTC);
  private final EventStore store =
      new MemoryEventStore(properties, new EventSerializer(JsonMapper.builder().build()), clock);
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
    return Objects.requireNonNull(orders.place("Notebook", 2).block(TIMEOUT));
  }

  private List<StoredEvent> history(StreamKey stream) {
    return Objects.requireNonNull(store.history(stream).block(TIMEOUT));
  }

  private OrderStatus listedStatus() {
    return orders.recent().getFirst().status();
  }

  @Test
  void newOrderIsListedAndPublished() {
    var order = place();

    assertThat(order)
        .isEqualTo(new Order(order.orderId(), "Notebook", 2, OrderStatus.CREATED, NOW, "app1"));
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
}
