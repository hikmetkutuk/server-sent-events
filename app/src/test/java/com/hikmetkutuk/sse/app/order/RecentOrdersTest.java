package com.hikmetkutuk.sse.app.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.event.OrderStatus;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.Test;

class RecentOrdersTest {

  private final RecentOrders orders = new RecentOrders();

  private List<Order> addMany(int count) {
    var added = new ArrayList<Order>();
    for (int i = 0; i < count; i++) {
      var order =
          new Order(new UUID(0, i), "Keyboard", 1, OrderStatus.CREATED, Instant.EPOCH, "app1");
      orders.add(order);
      added.add(order);
    }
    return added;
  }

  @Test
  void keepsTheNewestOrdersFirst() {
    var added = addMany(RecentOrders.LIMIT + 1);

    assertThat(orders.newestFirst())
        .isEqualTo(added.subList(1, added.size()).reversed())
        .hasSize(RecentOrders.LIMIT);
  }

  @Test
  void statusChangeKeepsThePosition() {
    var added = addMany(2);
    var older = added.getFirst();

    orders.updateStatus(older.orderId(), OrderStatus.SHIPPED);

    assertThat(orders.newestFirst())
        .containsExactly(added.getLast(), older.withStatus(OrderStatus.SHIPPED));
  }

  @Test
  void statusOfADroppedOrderDoesNotBringItBack() {
    var dropped = addMany(RecentOrders.LIMIT + 1).getFirst();

    orders.updateStatus(dropped.orderId(), OrderStatus.SHIPPED);

    assertThat(orders.newestFirst())
        .extracting(Order::orderId)
        .hasSize(RecentOrders.LIMIT)
        .doesNotContain(dropped.orderId());
  }
}
