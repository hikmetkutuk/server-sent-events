package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.event.EventId;
import java.nio.ByteBuffer;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import org.slf4j.Logger;
import org.slf4j.LoggerFactory;
import org.springframework.data.redis.connection.ReactiveRedisConnection;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import org.springframework.data.redis.connection.stream.ByteBufferRecord;
import org.springframework.data.redis.connection.stream.ReadOffset;
import org.springframework.data.redis.connection.stream.StreamOffset;
import org.springframework.data.redis.connection.stream.StreamReadOptions;
import org.springframework.data.redis.serializer.RedisSerializer;
import reactor.core.Disposable;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.util.retry.Retry;

/**
 * Reads one Redis stream with {@code XREAD BLOCK} and delivers it to the mailboxes of this
 * instance. It remembers the last id it delivered and continues there after a failure.
 */
final class RedisStreamReader {

  /** Lower than any id that Redis assigns. */
  static final EventId BEGINNING = new EventId(0, 0);

  static final Duration BLOCK = Duration.ofSeconds(5);

  private static final Logger LOG = LoggerFactory.getLogger(RedisStreamReader.class);

  private static final int BATCH_SIZE = 100;
  private static final Duration MIN_BACKOFF = Duration.ofMillis(500);
  private static final Duration MAX_BACKOFF = Duration.ofSeconds(5);
  private static final RedisSerializer<String> TEXT = RedisSerializer.string();

  private final ReactiveRedisConnectionFactory connections;
  private final String key;
  private final MailboxGroup mailboxes;

  /** Written by one read at a time, but not always on the same thread. */
  @SuppressWarnings("java:S3077") // EventId is immutable and only one read writes at a time.
  private volatile EventId position;

  RedisStreamReader(
      ReactiveRedisConnectionFactory connections,
      String key,
      EventId start,
      MailboxGroup mailboxes) {
    this.connections = connections;
    this.key = key;
    this.position = start;
    this.mailboxes = mailboxes;
  }

  /**
   * Reads until disposed. A blocking read gets a connection of its own, which lives as long as the
   * {@link ReactiveRedisConnection} around it, so that one is kept open for all reads.
   */
  Disposable start() {
    return Flux.usingWhen(
            Mono.fromSupplier(connections::getReactiveConnection),
            connection -> Flux.defer(() -> readNext(connection)).repeat(),
            ReactiveRedisConnection::closeLater)
        .doOnNext(this::deliver)
        .retryWhen(
            Retry.backoff(Long.MAX_VALUE, MIN_BACKOFF)
                .maxBackoff(MAX_BACKOFF)
                .transientErrors(true)
                .doBeforeRetry(retry ->
                    LOG.warn(
                        "Reading {} failed, continuing after {}", key, position, retry.failure())))
        .subscribe();
  }

  /** Completes empty when nothing arrives in time. */
  @SuppressWarnings("unchecked") // Generic varargs of Spring Data; the array holds one offset.
  private Flux<StoredEvent> readNext(ReactiveRedisConnection connection) {
    var options = StreamReadOptions.empty().block(BLOCK).count(BATCH_SIZE);
    // An explicit id. With "$", events between two reads would be lost.
    var offset =
        StreamOffset.create(
            ByteBuffer.wrap(key.getBytes(StandardCharsets.UTF_8)),
            ReadOffset.from(position.toString()));
    return connection.streamCommands().xRead(options, offset).map(RedisStreamReader::toEvent);
  }

  private static StoredEvent toEvent(ByteBufferRecord entry) {
    return RedisStreamEntry.toEvent(entry.deserialize(TEXT, TEXT, TEXT));
  }

  private void deliver(StoredEvent event) {
    mailboxes.deliver(event);
    position = event.id();
  }
}
