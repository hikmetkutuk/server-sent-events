package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import com.hikmetkutuk.sse.app.event.PublishedEvent;
import java.time.Clock;
import java.util.Map;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Mono;

/** Keeps events in this process. Subscribers of another instance do not see them. */
@Component
public class MemoryEventStore implements EventStore {

  private final SseProperties properties;
  private final EventSerializer serializer;
  private final Clock clock;
  private final Map<StreamKey, MemoryStream> streams = new ConcurrentHashMap<>();

  public MemoryEventStore(SseProperties properties, EventSerializer serializer, Clock clock) {
    this.properties = properties;
    this.serializer = serializer;
    this.clock = clock;
  }

  @Override
  public Mono<StoredEvent> append(StreamKey stream, PublishedEvent event) {
    return Mono.fromSupplier(
        () -> stream(stream).append(event.eventName(), serializer.serialize(event)));
  }

  @Override
  public Mono<Replay> replayAfter(StreamKey stream, EventId lastId) {
    return Mono.fromSupplier(() -> stream(stream).replayAfter(lastId));
  }

  @Override
  public Mono<EventId> latestId(StreamKey stream) {
    return Mono.defer(() -> Mono.justOrEmpty(stream(stream).latestId()));
  }

  @Override
  public Mono<Mailbox> live(StreamKey stream) {
    return Mono.fromSupplier(() -> stream(stream).openMailbox());
  }

  /** Open mailboxes of all streams. */
  int openMailboxes() {
    return streams.values().stream().mapToInt(MemoryStream::mailboxCount).sum();
  }

  private MemoryStream stream(StreamKey key) {
    return streams.computeIfAbsent(
        key,
        _ -> new MemoryStream(properties.activityRetention(), properties.mailboxCapacity(), clock));
  }
}
