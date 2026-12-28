package com.hikmetkutuk.sse.app.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.SseEvent;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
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
import reactor.core.publisher.Flux;
import tools.jackson.databind.json.JsonMapper;

/**
 * Two boards on one Redis stand for two instances of the application. The board of the application
 * itself exchanges its counters in the background, as the instance {@code local}.
 */
@Testcontainers
@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {"sse.store=redis", "management.server.port=0"})
class RedisMetricsBoardTest {

  private static final int REDIS_PORT = 6379;
  private static final Duration TIMEOUT = Duration.ofSeconds(15);
  private static final Duration SECOND = Duration.ofSeconds(1);
  private static final String APP1 = "app1";
  private static final String APP2 = "app2";
  private static final String LOCAL = "local";

  @SuppressWarnings("resource") // The Testcontainers extension stops the container.
  @Container
  @ServiceConnection(name = "redis")
  private static final GenericContainer<?> CONTAINER =
      new GenericContainer<>("redis:8.12.2-alpine").withExposedPorts(REDIS_PORT);

  private final ReactiveStringRedisTemplate redis;
  private final MetricsBoard configured;
  private final StreamMetrics metrics1 = metrics(APP1);
  private final StreamMetrics metrics2 = metrics(APP2);
  private final RedisMetricsBoard board1;
  private final RedisMetricsBoard board2;

  @Autowired
  RedisMetricsBoardTest(
      ReactiveStringRedisTemplate redis, JsonMapper json, MetricsBoard configured) {
    this.redis = redis;
    this.configured = configured;
    this.board1 = new RedisMetricsBoard(redis, metrics1, json);
    this.board2 = new RedisMetricsBoard(redis, metrics2, json);
  }

  @BeforeEach
  void removeAllKeys() {
    redis.execute(connection -> connection.serverCommands().flushAll()).blockLast(TIMEOUT);
  }

  private static StreamMetrics metrics(String instance) {
    return new StreamMetrics(
        new SimpleMeterRegistry(),
        new SseProperties(instance, SECOND, SECOND, 8, 1, 1, SECOND, Duration.ZERO));
  }

  private void exchange() {
    board2.exchange().then(board1.exchange()).block(TIMEOUT);
  }

  /** Without the board of the application, whose rounds the tests do not control. */
  private Flux<SseEvent.Metrics> currentOnBoard1() {
    return Flux.fromIterable(board1.current()).filter(entry -> !entry.instance().equals(LOCAL));
  }

  @Test
  void instancesSeeTheCountersOfEachOther() {
    metrics2.connectionOpened();
    metrics2.eventSent();
    metrics2.eventReplayed();
    metrics2.connectionDropped();
    exchange();
    metrics1.eventSent();

    // Its own counters come first and do not wait for a round.
    assertThat(currentOnBoard1().collectList().block(TIMEOUT))
        .containsExactly(
            new SseEvent.Metrics(APP1, 0, 1, 0, 0), new SseEvent.Metrics(APP2, 1, 1, 1, 1));
  }

  @Test
  void countersExpireSoonAfterTheInstanceStops() {
    exchange();
    var key = RedisMetricsBoard.KEY_PREFIX + APP2;
    assertThat(Objects.requireNonNull(redis.getExpire(key).block(TIMEOUT)))
        .isPositive()
        .isLessThanOrEqualTo(RedisMetricsBoard.LIFETIME);

    redis.delete(key).block(TIMEOUT);
    board1.exchange().block(TIMEOUT);

    assertThat(currentOnBoard1().map(SseEvent.Metrics::instance).collectList().block(TIMEOUT))
        .containsExactly(APP1);
  }

  @Test
  void onlyTheOwnCountersAreLeftWhileRedisDoesNotAnswer() {
    exchange();
    var docker = CONTAINER.getDockerClient();
    docker.pauseContainerCmd(CONTAINER.getContainerId()).exec();
    try {
      board1.exchange().block(TIMEOUT);
      assertThat(board1.current()).extracting(SseEvent.Metrics::instance).containsExactly(APP1);
    } finally {
      docker.unpauseContainerCmd(CONTAINER.getContainerId()).exec();
    }

    exchange();
    assertThat(board1.current()).extracting(SseEvent.Metrics::instance).contains(APP1, APP2);
  }

  /** Nothing in this test starts a round, so this one can only come from the lifecycle. */
  @Test
  void applicationExchangesItsCountersInTheBackground() {
    assertThat(configured).isInstanceOf(RedisMetricsBoard.class);

    var published =
        redis
            .opsForValue()
            .get(RedisMetricsBoard.KEY_PREFIX + LOCAL)
            .repeatWhenEmpty(attempts -> attempts.delayElements(Duration.ofMillis(100)))
            .block(TIMEOUT);

    assertThat(published).contains("\"instance\":\"local\"");
  }
}
