package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import com.hikmetkutuk.sse.app.event.PublishedEvent;
import com.hikmetkutuk.sse.app.event.ResetReason;
import java.util.ArrayList;
import java.util.List;
import java.util.Map;
import org.springframework.core.io.ClassPathResource;
import org.springframework.data.domain.Range;
import org.springframework.data.redis.connection.Limit;
import org.springframework.data.redis.connection.RedisStreamCommands.TrimOptions;
import org.springframework.data.redis.connection.RedisStreamCommands.XAddOptions;
import org.springframework.data.redis.connection.stream.RecordId;
import org.springframework.data.redis.core.ReactiveStreamOperations;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.data.redis.core.script.RedisScript;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Keeps events in Redis Streams, shared by all instances. Redis assigns the ids, so clocks that
 * differ between instances do not break the order. While Redis is down, every method fails with
 * {@link StoreUnavailableException}.
 */
final class RedisEventStore implements EventStore {

  private static final RedisScript<String> APPEND_FINITE =
      RedisScript.of(new ClassPathResource("redis/append-finite.lua"), String.class);

  private static final Range<String> ALL = Range.unbounded();
  private static final Limit ONE = Limit.limit().count(1);

  private final ReactiveStringRedisTemplate redis;
  private final ReactiveStreamOperations<String, String, String> streams;
  private final RedisStreamReaders readers;
  private final EventSerializer serializer;
  private final SseProperties properties;

  RedisEventStore(
      ReactiveStringRedisTemplate redis,
      RedisStreamReaders readers,
      EventSerializer serializer,
      SseProperties properties) {
    this.redis = redis;
    this.streams = redis.opsForStream();
    this.readers = readers;
    this.serializer = serializer;
    this.properties = properties;
  }

  /** Live subscribers get the event from Redis, also those of this instance. */
  @Override
  public Mono<StoredEvent> append(StreamKey stream, PublishedEvent event) {
    return Mono.defer(() -> {
      var payload = serializer.serialize(event);
      boolean last = stream.isEndedBy(event);
      var key = RedisStreamEntry.key(stream);
      var fields = RedisStreamEntry.fields(event.eventName(), payload, properties.instance(), last);
      var id = stream.isFinite() ? appendFinite(key, fields, last) : appendTrimmed(key, fields);
      return id.onErrorMap(RedisOutage::isCauseOf, StoreUnavailableException::new)
          .map(RedisStreamEntry::toId)
          .map(eventId -> new StoredEvent(eventId, event.eventName(), payload, last));
    });
  }

  /**
   * Reads and checks in one command, so a concurrent trim cannot hide a loss. The ids that explain
   * a reset are read afterwards; whatever arrives in between is covered by the reset.
   */
  @Override
  public Mono<Replay> replayAfter(StreamKey stream, EventId lastId) {
    var fromLastId = Range.rightUnbounded(Range.Bound.inclusive(lastId.toString()));
    return range(stream, fromLastId, Limit.unlimited())
        .collectList()
        .flatMap(events ->
            !events.isEmpty() && events.getFirst().id().equals(lastId)
                ? Mono.just(new Replay.Resumed(events.subList(1, events.size())))
                : lost(stream, lastId));
  }

  @Override
  public Mono<List<StoredEvent>> history(StreamKey stream) {
    return range(stream, ALL, Limit.unlimited()).collectList();
  }

  @Override
  public Mono<StoredEvent> latest(StreamKey stream) {
    return streams
        .reverseRange(RedisStreamEntry.key(stream), ALL, ONE)
        .next()
        .onErrorMap(RedisOutage::isCauseOf, StoreUnavailableException::new)
        .map(RedisStreamEntry::toEvent);
  }

  /**
   * The start position is read before the mailbox opens, and the caller reads the history after
   * that. Events in between show up in both, but never in neither.
   */
  @Override
  public Mono<Mailbox> live(StreamKey stream) {
    var newest = latest(stream).map(StoredEvent::id);
    var start = stream.isFinite() ? newest : newest.defaultIfEmpty(RedisStreamReader.BEGINNING);
    return start.map(id -> readers.openMailbox(stream, id));
  }

  /** Trimming whole blocks only is much cheaper for Redis, so a few more events may remain. */
  private Mono<String> appendTrimmed(String key, Map<String, String> fields) {
    var options =
        XAddOptions.trim(TrimOptions.maxLen(properties.activityRetention()).approximate());
    return streams.add(key, fields, options).map(RecordId::getValue);
  }

  /** A script, because a failure between two commands could leave a stream that never expires. */
  private Mono<String> appendFinite(String key, Map<String, String> fields, boolean last) {
    var lifetime = last ? FiniteStreamLifetime.FINISHED : FiniteStreamLifetime.UNFINISHED;
    var arguments = new ArrayList<String>();
    arguments.add(Long.toString(lifetime.toSeconds()));
    arguments.add(Boolean.toString(last));
    fields.forEach((name, value) -> {
      arguments.add(name);
      arguments.add(value);
    });
    return redis.execute(APPEND_FINITE, List.of(key), arguments).next();
  }

  private Mono<Replay> lost(StreamKey stream, EventId lastId) {
    var oldest = range(stream, ALL, ONE).next();
    return Mono.zip(oldest, latest(stream))
        .<Replay>map(ends -> {
          var reason =
              ends.getT1().id().isAfter(lastId)
                  ? ResetReason.REPLAY_WINDOW_EXCEEDED
                  : ResetReason.UNKNOWN_EVENT_ID;
          return new Replay.Lost(reason, ends.getT2());
        })
        .defaultIfEmpty(new Replay.Lost(ResetReason.UNKNOWN_EVENT_ID, null));
  }

  private Flux<StoredEvent> range(StreamKey stream, Range<String> ids, Limit limit) {
    return streams
        .range(RedisStreamEntry.key(stream), ids, limit)
        .onErrorMap(RedisOutage::isCauseOf, StoreUnavailableException::new)
        .map(RedisStreamEntry::toEvent);
  }
}
