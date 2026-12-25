package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.PublishedEvent;
import java.util.List;
import reactor.core.publisher.Mono;

/**
 * Ordered events per stream, with bounded history and live delivery. Only {@link #append} creates a
 * finite stream: reading takes ids from clients, so it must not leave anything behind.
 *
 * <p>Every method fails with {@link StoreUnavailableException} while the store cannot be reached.
 */
public interface EventStore {

  /**
   * Assigns the next id, stores the event and delivers it to live subscribers. Fails with {@code
   * 503} when the event would create a finite stream and the store already holds the maximum.
   */
  Mono<StoredEvent> append(StreamKey stream, PublishedEvent event);

  /**
   * Events after {@code lastId}. Continuity is proven by {@code lastId} itself still being stored;
   * otherwise the result is {@link Replay.Lost}.
   */
  Mono<Replay> replayAfter(StreamKey stream, EventId lastId);

  /** Every stored event, oldest first. */
  Mono<List<StoredEvent>> history(StreamKey stream);

  /** Newest event of the stream, empty when nothing is stored. */
  Mono<StoredEvent> latest(StreamKey stream);

  /**
   * Opens a mailbox that buffers events from the moment this completes. Open it before reading
   * history, otherwise events in between are lost. The caller closes it. Empty when a finite stream
   * does not exist.
   */
  Mono<Mailbox> live(StreamKey stream);
}
