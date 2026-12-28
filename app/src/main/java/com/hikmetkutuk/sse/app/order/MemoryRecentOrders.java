package com.hikmetkutuk.sse.app.order;

import com.hikmetkutuk.sse.app.event.OrderStatus;
import java.util.LinkedHashMap;
import java.util.List;
import java.util.SequencedMap;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Lists the orders of this instance only. */
@Component
@ConditionalOnProperty(name = "sse.store", havingValue = "memory")
class MemoryRecentOrders implements RecentOrders {

  /** Guarded by itself. */
  private final SequencedMap<UUID, Order> orders = new LinkedHashMap<>();

  @Override
  public Mono<Void> add(Order order) {
    return Mono.fromRunnable(() -> {
      synchronized (orders) {
        orders.putIfAbsent(order.orderId(), order);
        if (orders.size() > LIMIT) {
          orders.pollFirstEntry();
        }
      }
    });
  }

  @Override
  public Mono<Void> updateStatus(UUID orderId, OrderStatus status) {
    return Mono.fromRunnable(() -> {
      synchronized (orders) {
        orders.computeIfPresent(orderId, (_, order) -> order.withStatus(status));
      }
    });
  }

  @Override
  public Mono<List<Order>> newestFirst() {
    return Mono.fromSupplier(() -> {
      synchronized (orders) {
        return List.copyOf(orders.reversed().values());
      }
    });
  }
}
