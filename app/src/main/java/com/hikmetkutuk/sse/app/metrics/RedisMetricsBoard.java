package com.hikmetkutuk.sse.app.metrics;

import com.hikmetkutuk.sse.app.event.SseEvent;
import java.time.Duration;
import java.util.Comparator;
import java.util.List;
import java.util.stream.Stream;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.ScanOptions;
import org.springframework.stereotype.Component;
import reactor.core.Disposable;
import reactor.core.Disposables;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.scheduler.Schedulers;
import tools.jackson.databind.json.JsonMapper;

/**
 * Exchanges counters with the other instances through Redis keys that expire soon after their
 * instance stops. All dashboards share the result, so the load on Redis does not depend on them.
 *
 * <p>While Redis is down, only the counters of this instance are known.
 *
 * <p>Stays in the default lifecycle phase, which stops before the Redis connection factory.
 */
@Component
@ConditionalOnProperty(name = "sse.store", havingValue = "redis")
class RedisMetricsBoard implements MetricsBoard, SmartLifecycle {

  static final String KEY_PREFIX = "sse:metrics:";

  /** Survives two missed rounds. */
  static final Duration LIFETIME = Duration.ofSeconds(6);

  private static final Logger LOG = LoggerFactory.getLogger(RedisMetricsBoard.class);

  private static final Duration INTERVAL = Duration.ofSeconds(2);

  /** A scan visits every key, also those of the orders. Large steps save round trips. */
  private static final ScanOptions ALL_INSTANCES =
      ScanOptions.scanOptions().match(KEY_PREFIX + "*").count(1_000).build();

  private final ReactiveStringRedisTemplate redis;
  private final StreamMetrics metrics;
  private final JsonMapper json;

  private final Disposable.Swap rounds = Disposables.swap();

  @SuppressWarnings("java:S3077") // The list is immutable and only one round writes at a time.
  private volatile List<SseEvent.Metrics> others = List.of();

  private volatile boolean failing;
  private volatile boolean running;

  RedisMetricsBoard(ReactiveStringRedisTemplate redis, StreamMetrics metrics, JsonMapper json) {
    this.redis = redis;
    this.metrics = metrics;
    this.json = json;
  }

  @Override
  public List<SseEvent.Metrics> current() {
    return Stream.concat(Stream.of(metrics.snapshot()), others.stream()).toList();
  }

  /** The first command connects and blocks its thread meanwhile, so it needs an elastic one. */
  @Override
  public void start() {
    running = true;
    rounds.update(
        Flux.interval(Duration.ZERO, INTERVAL)
            .onBackpressureDrop()
            .concatMap(_ -> exchange().subscribeOn(Schedulers.boundedElastic()), 1)
            .subscribe());
  }

  @Override
  public void stop() {
    rounds.update(Disposables.disposed());
    running = false;
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  /** One round. A failure is logged once per outage, and the next round tries again. */
  Mono<Void> exchange() {
    return Mono.defer(this::publish)
        .then(Mono.defer(this::readOthers))
        .doOnNext(this::recovered)
        .onErrorResume(error -> {
          failed(error);
          return Mono.empty();
        })
        .then();
  }

  private Mono<Boolean> publish() {
    var own = metrics.snapshot();
    return redis.opsForValue().set(key(own), json.writeValueAsString(own), LIFETIME);
  }

  /** A key may expire between the scan and the read. */
  private Mono<List<SseEvent.Metrics>> readOthers() {
    var ownKey = key(metrics.snapshot());
    return redis
        .scan(ALL_INSTANCES)
        .distinct()
        .filter(key -> !key.equals(ownKey))
        .flatMap(redis.opsForValue()::get)
        .map(value -> json.readValue(value, SseEvent.Metrics.class))
        .collectSortedList(Comparator.comparing(SseEvent.Metrics::instance))
        .map(List::copyOf);
  }

  private void recovered(List<SseEvent.Metrics> found) {
    others = found;
    if (failing) {
      failing = false;
      LOG.info("Exchanging metrics with other instances works again");
    }
  }

  private void failed(Throwable error) {
    others = List.of();
    if (!failing) {
      failing = true;
      LOG.warn("Exchanging metrics failed, dashboards only show this instance", error);
    }
  }

  private static String key(SseEvent.Metrics counters) {
    return KEY_PREFIX + counters.instance();
  }
}
