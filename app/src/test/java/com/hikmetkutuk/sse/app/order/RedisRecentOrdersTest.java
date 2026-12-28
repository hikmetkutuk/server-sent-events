package com.hikmetkutuk.sse.app.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.event.OrderStatus;
import com.hikmetkutuk.sse.app.store.FiniteStreamLifetime;
import com.hikmetkutuk.sse.app.store.StoreUnavailableException;
import java.time.Duration;
import java.util.Objects;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.test.StepVerifier;

/** Two lists on one Redis stand for two instances of the application. */
@Testcontainers
@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {"sse.store=redis", "management.server.port=0"})
class RedisRecentOrdersTest extends RecentOrdersContract {

  private static final int REDIS_PORT = 6379;

  @SuppressWarnings("resource") // The Testcontainers extension stops the container.
  @Container
  @ServiceConnection(name = "redis")
  private static final GenericContainer<?> CONTAINER =
      new GenericContainer<>("redis:8.12.2-alpine").withExposedPorts(REDIS_PORT);

  private final ReactiveStringRedisTemplate redis;
  private final RecentOrders app1;
  private final RecentOrders app2;

  @Autowired
  RedisRecentOrdersTest(ReactiveStringRedisTemplate redis, RecentOrders configured) {
    this.redis = redis;
    this.app1 = configured;
    this.app2 = new RedisRecentOrders(redis);
  }

  @BeforeEach
  void removeAllKeys() {
    redis.execute(connection -> connection.serverCommands().flushAll()).blockLast(TIMEOUT);
  }

  @Override
  RecentOrders orders() {
    return app1;
  }

  private Duration summaryLifetime(Order order) {
    var key = RedisRecentOrders.summaryKey(order.orderId());
    return Objects.requireNonNull(redis.getExpire(key).block(TIMEOUT));
  }

  @Test
  void isSelectedByTheStoreProperty() {
    assertThat(app1).isInstanceOf(RedisRecentOrders.class);
  }

  @Test
  void everyInstanceSeesTheSameOrders() {
    var first = order(1);
    var second = order(2);
    app1.add(first).block(TIMEOUT);
    app2.add(second).block(TIMEOUT);
    app1.updateStatus(second.orderId(), OrderStatus.CONFIRMED).block(TIMEOUT);

    assertThat(app2.newestFirst().block(TIMEOUT))
        .containsExactly(second.withStatus(OrderStatus.CONFIRMED), first)
        .isEqualTo(listed());
  }

  @Test
  void summaryLivesAsLongAsTheEventsOfTheOrder() {
    var order = addMany(1).getFirst();
    app1.updateStatus(order.orderId(), OrderStatus.SHIPPED).block(TIMEOUT);
    assertThat(summaryLifetime(order))
        .isBetween(FiniteStreamLifetime.UNFINISHED.minus(TIMEOUT), FiniteStreamLifetime.UNFINISHED);

    app1.updateStatus(order.orderId(), OrderStatus.DELIVERED).block(TIMEOUT);
    assertThat(summaryLifetime(order))
        .isBetween(FiniteStreamLifetime.FINISHED.minus(TIMEOUT), FiniteStreamLifetime.FINISHED);
  }

  @Test
  void expiredOrderIsNotListedAndNotCreatedAgain() {
    var added = addMany(2);
    var expired = added.getFirst();
    var key = RedisRecentOrders.summaryKey(expired.orderId());
    redis.delete(key).block(TIMEOUT);

    app1.updateStatus(expired.orderId(), OrderStatus.SHIPPED).block(TIMEOUT);

    assertThat(redis.hasKey(key).block(TIMEOUT)).isFalse();
    assertThat(listed()).containsExactly(added.getLast());
  }

  @Test
  void redisThatDoesNotAnswerIsUnavailable() {
    var order = addMany(1).getFirst();
    var docker = CONTAINER.getDockerClient();
    docker.pauseContainerCmd(CONTAINER.getContainerId()).exec();
    try {
      StepVerifier.create(app1.newestFirst())
          .expectError(StoreUnavailableException.class)
          .verify(TIMEOUT);
      StepVerifier.create(app1.add(order))
          .expectError(StoreUnavailableException.class)
          .verify(TIMEOUT);
      StepVerifier.create(app1.updateStatus(order.orderId(), OrderStatus.SHIPPED))
          .expectError(StoreUnavailableException.class)
          .verify(TIMEOUT);
    } finally {
      docker.unpauseContainerCmd(CONTAINER.getContainerId()).exec();
    }
  }
}
