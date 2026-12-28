package com.hikmetkutuk.sse.app.order;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.OrderStatus;
import com.hikmetkutuk.sse.app.event.PublishedEvent;
import com.hikmetkutuk.sse.app.event.PublishedEvent.OrderCreated;
import com.hikmetkutuk.sse.app.event.PublishedEvent.OrderStatusChanged;
import com.hikmetkutuk.sse.app.store.EventStore;
import com.hikmetkutuk.sse.app.store.StoreUnavailableException;
import com.hikmetkutuk.sse.app.store.StreamKey;
import java.time.Clock;
import java.time.Duration;
import java.util.EnumSet;
import java.util.List;
import java.util.UUID;
import java.util.concurrent.ThreadLocalRandom;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.context.event.ContextClosedEvent;
import org.springframework.context.event.EventListener;
import org.springframework.stereotype.Service;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.util.retry.Retry;

/**
 * Places orders and moves them to {@code DELIVERED} step by step. The progress lives in this
 * process: when the instance stops, its open orders stay where they are.
 */
@Service
public class OrderService {

  private static final Logger LOG = LoggerFactory.getLogger(OrderService.class);

  /** Together with the delays, an order survives an outage of a few minutes. */
  private static final int MAX_RETRIES = 30;

  private static final Duration MIN_RETRY_DELAY = Duration.ofMillis(500);
  private static final Duration MAX_RETRY_DELAY = Duration.ofSeconds(10);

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
   * order-created}. Once it exists, the order is placed: listing and announcing it are part of the
   * progress, which is retried, so an outage in between cannot leave a listed order behind that
   * never moves.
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
          .then(Mono.defer(() -> startProgress(order)))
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

  Mono<List<Order>> recent() {
    return recentOrders.newestFirst();
  }

  /**
   * Comes before the Redis connection factory stops. Destroying this bean would be too late: orders
   * that move in between would fail and be logged as errors.
   */
  @EventListener(ContextClosedEvent.class)
  void stopProgress() {
    stopped.tryEmitEmpty();
  }

  /**
   * Runs on its own, also when the client that placed the order is gone. Completes after the first
   * attempt to list the order, so that the client normally finds it in the list.
   */
  private Mono<Void> startProgress(Order order) {
    var listingAttempted = Sinks.<Void>empty();
    var listing = recentOrders.add(order).doOnTerminate(listingAttempted::tryEmitEmpty);
    var steps =
        Flux.fromIterable(EnumSet.complementOf(EnumSet.of(OrderStatus.CREATED)))
            .delayElements(properties.orderStep())
            .concatMap(status -> advance(order.withStatus(status)));
    retryWhileUnavailable(listing)
        .then(publish(StreamKey.ACTIVITY, created(order)))
        .thenMany(steps)
        .takeUntilOther(stopped.asMono())
        .doOnError(error -> LOG.error("Order {} stopped progressing", order.orderId(), error))
        .onErrorComplete()
        // An instance that is stopping may never attempt it.
        .doFinally(_ -> listingAttempted.tryEmitEmpty())
        .subscribe();
    return listingAttempted.asMono();
  }

  /**
   * The list changes before the events go out. A client that reloads it after a reset would
   * otherwise miss a change whose event the reset already covers.
   */
  private Mono<Void> advance(Order order) {
    return Mono.defer(() -> {
      var event = statusChanged(order);
      return retryWhileUnavailable(recentOrders.updateStatus(order.orderId(), order.status()))
          .then(publish(StreamKey.order(order.orderId()), event))
          .then(publish(StreamKey.ACTIVITY, event));
    });
  }

  /**
   * An append that timed out may be stored twice by the retry. That is accepted: events carry the
   * whole status, so a repeated one changes nothing for clients.
   */
  private Mono<Void> publish(StreamKey stream, PublishedEvent event) {
    return retryWhileUnavailable(store.append(stream, event)).then();
  }

  private static <T> Mono<T> retryWhileUnavailable(Mono<T> action) {
    return action.retryWhen(
        Retry.backoff(MAX_RETRIES, MIN_RETRY_DELAY)
            .maxBackoff(MAX_RETRY_DELAY)
            .filter(StoreUnavailableException.class::isInstance));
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
