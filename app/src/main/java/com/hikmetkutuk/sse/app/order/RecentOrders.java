package com.hikmetkutuk.sse.app.order;

import com.hikmetkutuk.sse.app.event.OrderStatus;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.SequencedMap;
import java.util.UUID;
import org.springframework.stereotype.Component;

/** The newest orders of this instance. Clients load them at the start and after a reset. */
@Component
class RecentOrders {

  static final int LIMIT = 20;

  private final SequencedMap<UUID, Order> orders = new LinkedHashMap<>();

  synchronized void add(Order order) {
    orders.putLast(order.orderId(), order);
    if (orders.size() > LIMIT) {
      orders.pollFirstEntry();
    }
  }

  /** Does nothing when newer orders have already pushed this one out. */
  synchronized void updateStatus(UUID orderId, OrderStatus status) {
    orders.computeIfPresent(orderId, (_, order) -> order.withStatus(status));
  }

  synchronized List<Order> newestFirst() {
    return List.copyOf(orders.reversed().values());
  }
}
