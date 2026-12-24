package com.hikmetkutuk.sse.app.order;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.OrderStatus;
import com.hikmetkutuk.sse.app.event.PublishedEvent.OrderCreated;
import com.hikmetkutuk.sse.app.event.PublishedEvent.OrderStatusChanged;
import com.hikmetkutuk.sse.app.store.EventStore;
import com.hikmetkutuk.sse.app.store.StreamKey;
import java.time.Clock;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.beans.factory.DisposableBean;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/**
 * Places orders and moves them to {@code DELIVERED} step by step. The progress lives in this
 * process: when the instance stops, its open orders stay where they are.
 */
@Service
public class OrderService implements DisposableBean {

  private static final Logger LOG = LoggerFactory.getLogger(OrderService.class);

  private final EventStore store;
  private final RecentOrders recentOrders;
  private final SseProperties properties;
  private final Clock clock;
  private final Sinks.Empty<Void> stopped = Sinks.empty();

  OrderService(EventStore store, RecentOrders recentOrders, SseProperties properties, Clock clock) {
    this.store = store;
    this.recentOrders = recentOrders;
    this.properties = properties;
    this.clock = clock;
  }

  /**
   * The stream of the order comes first, so that it exists for clients that react to {@code
   * order-created}.
   */
  Mono<Order> place(String item, int quantity) {
    return Mono.defer(() -> {
      var order =
          new Order(
              UUID.randomUUID(),
              item,
              quantity,
              OrderStatus.CREATED,
              clock.instant(),
              properties.instance());
      return store
          .append(StreamKey.order(order.orderId()), statusChanged(order))
          .then(Mono.fromRunnable(() -> recentOrders.add(order)))
          .then(store.append(StreamKey.ACTIVITY, created(order)))
          .doOnSuccess(_ -> startProgress(order))
          .thenReturn(order);
    });
  }

  /** Places an order with a random item and quantity, for generated traffic. */
  public Mono<Void> placeSample() {
    return Mono.defer(() -> {
      var random = ThreadLocalRandom.current();
      var item = OrderRequest.ITEMS.get(random.nextInt(OrderRequest.ITEMS.size()));
      return place(item, random.nextInt(1, OrderRequest.MAX_QUANTITY + 1)).then();
    });
  }

  List<Order> recent() {
    return recentOrders.newestFirst();
  }

  @Override
  public void destroy() {
    stopped.tryEmitEmpty();
  }

  private void startProgress(Order order) {
    Flux.fromIterable(EnumSet.complementOf(EnumSet.of(OrderStatus.CREATED)))
        .delayElements(properties.orderStep())
        .concatMap(status -> advance(order.withStatus(status)))
        .takeUntilOther(stopped.asMono())
        .doOnError(error -> LOG.error("Order {} stopped progressing", order.orderId(), error))
        .onErrorComplete()
        .subscribe();
  }

  /**
   * The list changes before the events go out. A client that reloads it after a reset would
   * otherwise miss a change whose event the reset already covers.
   */
  private Mono<Void> advance(Order order) {
    return Mono.defer(() -> {
      recentOrders.updateStatus(order.orderId(), order.status());
      var event = statusChanged(order);
      return store
          .append(StreamKey.order(order.orderId()), event)
          .then(store.append(StreamKey.ACTIVITY, event))
          .then();
    });
  }

  private static OrderCreated created(Order order) {
    return new OrderCreated(
        order.orderId(), order.item(), order.quantity(), order.createdAt(), order.publishedBy());
  }

  private OrderStatusChanged statusChanged(Order order) {
    return new OrderStatusChanged(
        order.orderId(), order.status(), clock.instant(), order.publishedBy());
  }
}
