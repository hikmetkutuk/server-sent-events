package com.hikmetkutuk.sse.app.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.event.OrderStatus;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import org.junit.jupiter.api.Test;

/** What clients can rely on, whichever store is selected. */
abstract class RecentOrdersContract {

  static final Duration TIMEOUT = Duration.ofSeconds(15);

  /** An empty list. Returns the same one during a test. */
  abstract RecentOrders orders();

  static Order order(int number) {
    return new Order(
        new UUID(0, number),
        "Keyboard",
        1,
        OrderStatus.CREATED,
        Instant.parse("2026-12-28T10:00:00.123456Z"),
        "app1");
  }

  List<Order> listed() {
    return Objects.requireNonNull(orders().newestFirst().block(TIMEOUT));
  }

  /** Later orders get lower ids, so that sorting by id would not pass for sorting by age. */
  List<Order> addMany(int count) {
    var added = new ArrayList<Order>();
    for (int i = 0; i < count; i++) {
      var order = order(count - i);
      orders().add(order).block(TIMEOUT);
      added.add(order);
    }
    return added;
  }

  @Test
  void startsEmpty() {
    assertThat(listed()).isEmpty();
  }

  @Test
  void keepsTheNewestOrdersFirst() {
    var added = addMany(RecentOrders.LIMIT + 1);

    assertThat(listed())
        .isEqualTo(added.subList(1, added.size()).reversed())
        .hasSize(RecentOrders.LIMIT);
  }

  @Test
  void repeatedAddKeepsThePosition() {
    var added = addMany(2);

    orders().add(added.getFirst()).block(TIMEOUT);

    assertThat(listed()).isEqualTo(added.reversed());
  }

  @Test
  void statusChangeKeepsThePosition() {
    var added = addMany(2);
    var older = added.getFirst();

    orders().updateStatus(older.orderId(), OrderStatus.SHIPPED).block(TIMEOUT);

    assertThat(listed()).containsExactly(added.getLast(), older.withStatus(OrderStatus.SHIPPED));
  }

  @Test
  void statusOfADroppedOrderDoesNotBringItBack() {
    var dropped = addMany(RecentOrders.LIMIT + 1).getFirst();

    orders().updateStatus(dropped.orderId(), OrderStatus.SHIPPED).block(TIMEOUT);

    assertThat(listed())
        .extracting(Order::orderId)
        .hasSize(RecentOrders.LIMIT)
        .doesNotContain(dropped.orderId());
  }
}
