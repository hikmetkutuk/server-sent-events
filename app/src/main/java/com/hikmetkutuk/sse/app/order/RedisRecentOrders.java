package com.hikmetkutuk.sse.app.order;

import com.hikmetkutuk.sse.app.event.OrderStatus;
import com.hikmetkutuk.sse.app.store.FiniteStreamLifetime;
import com.hikmetkutuk.sse.app.store.RedisOutage;
import com.hikmetkutuk.sse.app.store.StoreUnavailableException;
import java.time.Duration;
import java.time.Instant;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import java.util.Objects;
import java.util.UUID;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/**
 * Lists the orders of all instances. A sorted set holds the ids of the newest orders, and a hash
 * per order holds its summary, which expires together with the event stream of the order.
 */
@Component
@ConditionalOnProperty(name = "sse.store", havingValue = "redis")
class RedisRecentOrders implements RecentOrders {

  static final String RECENT_KEY = "sse:orders:recent";

  private static final RedisScript<Long> ADD_SCRIPT = script("redis/add-recent-order.lua");
  private static final RedisScript<Long> UPDATE_STATUS_SCRIPT =
      script("redis/update-order-status.lua");

  private static final String ITEM = "item";
  private static final String QUANTITY = "quantity";
  private static final String STATUS = "status";
  private static final String CREATED_AT = "createdAt";
  private static final String PUBLISHED_BY = "publishedBy";

  private final ReactiveStringRedisTemplate redis;

  RedisRecentOrders(ReactiveStringRedisTemplate redis) {
    this.redis = redis;
  }

  static String summaryKey(UUID orderId) {
    return "sse:order:%s:summary".formatted(orderId);
  }

  /** A script, because a failure in between could leave a summary that never expires. */
  @Override
  public Mono<Void> add(Order order) {
    var arguments =
        List.of(
            order.orderId().toString(),
            Integer.toString(LIMIT),
            seconds(FiniteStreamLifetime.UNFINISHED),
            ITEM,
            order.item(),
            QUANTITY,
            Integer.toString(order.quantity()),
            STATUS,
            order.status().name(),
            CREATED_AT,
            order.createdAt().toString(),
            PUBLISHED_BY,
            order.publishedBy());
    return run(ADD_SCRIPT, List.of(summaryKey(order.orderId()), RECENT_KEY), arguments);
  }

  @Override
  public Mono<Void> updateStatus(UUID orderId, OrderStatus status) {
    var arguments = new ArrayList<>(List.of(STATUS, status.name()));
    if (status == OrderStatus.DELIVERED) {
      arguments.add(seconds(FiniteStreamLifetime.FINISHED));
    }
    return run(UPDATE_STATUS_SCRIPT, List.of(summaryKey(orderId)), arguments);
  }

  /** Skips orders whose summary has expired. Their ids stay until newer orders push them out. */
  @Override
  public Mono<List<Order>> newestFirst() {
    return redis
        .opsForZSet()
        .reverseRange(RECENT_KEY, Range.unbounded())
        .map(UUID::fromString)
        .flatMapSequential(this::find)
        .collectList()
        .onErrorMap(RedisOutage::isCauseOf, StoreUnavailableException::new);
  }

  private Mono<Order> find(UUID orderId) {
    return redis
        .<String, String>opsForHash()
        .entries(summaryKey(orderId))
        .collectMap(Map.Entry::getKey, Map.Entry::getValue)
        .filter(fields -> !fields.isEmpty())
        .map(fields -> toOrder(orderId, fields));
  }

  private Mono<Void> run(RedisScript<Long> script, List<String> keys, List<String> arguments) {
    return redis
        .execute(script, keys, arguments)
        .onErrorMap(RedisOutage::isCauseOf, StoreUnavailableException::new)
        .then();
  }

  private static Order toOrder(UUID orderId, Map<String, String> fields) {
    return new Order(
        orderId,
        requireField(fields, ITEM),
        Integer.parseInt(requireField(fields, QUANTITY)),
        OrderStatus.valueOf(requireField(fields, STATUS)),
        Instant.parse(requireField(fields, CREATED_AT)),
        requireField(fields, PUBLISHED_BY));
  }

  private static String requireField(Map<String, String> fields, String name) {
    return Objects.requireNonNull(fields.get(name), () -> "Order summary without " + name);
  }

  private static String seconds(Duration lifetime) {
    return Long.toString(lifetime.toSeconds());
  }

  private static RedisScript<Long> script(String path) {
    return RedisScript.of(new ClassPathResource(path), Long.class);
  }
}
