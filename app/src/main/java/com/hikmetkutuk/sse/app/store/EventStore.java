package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.PublishedEvent;
import reactor.core.publisher.Mono;

/** Ordered events per stream, with bounded history and live delivery. */
public interface EventStore {

  /** Assigns the next id, stores the event and delivers it to live subscribers. */
  Mono<StoredEvent> append(StreamKey stream, PublishedEvent event);

  /**
   * Events after {@code lastId}. Continuity is proven by {@code lastId} itself still being stored;
   * otherwise the result is {@link Replay.Lost}.
   */
  Mono<Replay> replayAfter(StreamKey stream, EventId lastId);

  /** Newest id of the stream, empty when nothing was stored. */
  Mono<EventId> latestId(StreamKey stream);

  /**
   * Opens a mailbox that buffers events from the moment this completes. Open it before reading
   * history, otherwise events in between are lost. The caller closes it.
   */
  Mono<Mailbox> live(StreamKey stream);
}
