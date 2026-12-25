package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import com.hikmetkutuk.sse.app.event.PublishedEvent;
import com.hikmetkutuk.sse.app.event.ResetReason;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Map;
import java.util.Optional;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Keeps events in this process. Subscribers of another instance do not see them. */
@Component
@ConditionalOnProperty(name = "sse.store", havingValue = "memory")
public class MemoryEventStore implements EventStore {

  /** A finite stream only holds a few events, so it is never trimmed. */
  private static final int UNTRIMMED = Integer.MAX_VALUE;

  /** Checking every stream for each new order would make orders slower the more there are. */
  static final Duration SWEEP_INTERVAL = Duration.ofMinutes(1);

  private final SseProperties properties;
  private final EventSerializer serializer;
  private final Clock clock;
  private final Map<StreamKey, MemoryStream> streams = new ConcurrentHashMap<>();

  /** Guarded by {@code this}. */
  private long lastSweepMillis;

  public MemoryEventStore(SseProperties properties, EventSerializer serializer, Clock clock) {
    this.properties = properties;
    this.serializer = serializer;
    this.clock = clock;
    this.lastSweepMillis = clock.millis();
    streams.put(StreamKey.ACTIVITY, newStream(properties.activityRetention()));
  }

  @Override
  public Mono<StoredEvent> append(StreamKey stream, PublishedEvent event) {
    return Mono.fromSupplier(() ->
        findOrCreate(stream)
            .append(event.eventName(), serializer.serialize(event), stream.isEndedBy(event)));
  }

  @Override
  public Mono<Replay> replayAfter(StreamKey stream, EventId lastId) {
    return Mono.fromSupplier(() ->
        find(stream)
            .map(found -> found.replayAfter(lastId))
            .orElseGet(() -> new Replay.Lost(ResetReason.UNKNOWN_EVENT_ID, null)));
  }

  @Override
  public Mono<List<StoredEvent>> history(StreamKey stream) {
    return Mono.fromSupplier(() -> find(stream).map(MemoryStream::history).orElseGet(List::of));
  }

  @Override
  public Mono<StoredEvent> latest(StreamKey stream) {
    return Mono.defer(() -> Mono.justOrEmpty(find(stream).flatMap(MemoryStream::latest)));
  }

  @Override
  public Mono<Mailbox> live(StreamKey stream) {
    return Mono.defer(() -> Mono.justOrEmpty(find(stream).map(MemoryStream::openMailbox)));
  }

  /** Open mailboxes of all streams. */
  int openMailboxes() {
    return streams.values().stream().mapToInt(MemoryStream::mailboxCount).sum();
  }

  int streamCount() {
    return streams.size();
  }

  private Optional<MemoryStream> find(StreamKey key) {
    return Optional.ofNullable(streams.get(key)).filter(stream -> !isExpired(key, stream));
  }

  private MemoryStream findOrCreate(StreamKey key) {
    var existing = streams.get(key);
    if (existing != null) {
      return existing;
    }
    return createFinite(key);
  }

  /**
   * Holds the lock, so that concurrent orders cannot exceed the limit together. Expired streams
   * count until the next sweep.
   */
  private synchronized MemoryStream createFinite(StreamKey key) {
    removeExpiredIfDue();
    // The activity stream does not count.
    int finiteStreams = streams.size() - 1;
    if (finiteStreams >= properties.maxOrderStreams() && !streams.containsKey(key)) {
      throw new OrderStreamLimitException(SWEEP_INTERVAL);
    }
    return streams.computeIfAbsent(key, _ -> newStream(UNTRIMMED));
  }

  /** Streams only pile up when new ones are created, so no timer is needed. */
  private void removeExpiredIfDue() {
    long now = clock.millis();
    if (now - lastSweepMillis < SWEEP_INTERVAL.toMillis()) {
      return;
    }
    lastSweepMillis = now;
    streams.entrySet().removeIf(entry -> isExpired(entry.getKey(), entry.getValue()));
  }

  private static boolean isExpired(StreamKey key, MemoryStream stream) {
    return key.isFinite() && stream.isExpired();
  }

  private MemoryStream newStream(int retention) {
    return new MemoryStream(retention, properties.mailboxCapacity(), clock);
  }
}
