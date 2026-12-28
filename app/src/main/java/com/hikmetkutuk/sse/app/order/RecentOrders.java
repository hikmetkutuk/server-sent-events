package com.hikmetkutuk.sse.app.order;

import com.hikmetkutuk.sse.app.event.OrderStatus;
import com.hikmetkutuk.sse.app.store.StoreUnavailableException;
import java.util.List;
import java.util.UUID;
import reactor.core.publisher.Mono;

/**
 * The newest orders. Clients load them at the start and after a reset.
 *
 * <p>Every method fails with {@link StoreUnavailableException} while the list cannot be reached.
 * Changes can be repeated safely.
 */
interface RecentOrders {

  int LIMIT = 20;

  /** Drops the oldest order when the list is full. */
  Mono<Void> add(Order order);

  /** Does nothing when the order is not known anymore. */
  Mono<Void> updateStatus(UUID orderId, OrderStatus status);

  Mono<List<Order>> newestFirst();
}
