package com.hikmetkutuk.sse.app.event;

import java.util.UUID;

/** Everything a client can receive as a named event. */
public sealed interface SseEvent
    permits PublishedEvent, SseEvent.Connected, SseEvent.Reset, SseEvent.Metrics {

  /** Value of the SSE {@code event} field. */
  String eventName();

  /** First event of every connection. {@code replayed} is the number of missed events to come. */
  record Connected(String instance, String stream, UUID connectionId, int replayed)
      implements SseEvent {

    @Override
    public String eventName() {
      return EventNames.CONNECTED;
    }
  }

  /** The client cannot be caught up and has to reload its state. */
  record Reset(ResetReason reason) implements SseEvent {

    @Override
    public String eventName() {
      return EventNames.RESET;
    }
  }

  /** Counters of one instance. A snapshot, so it is never stored or replayed. */
  record Metrics(String instance, long connections, long sent, long replayed, long dropped)
      implements SseEvent {

    @Override
    public String eventName() {
      return EventNames.METRICS;
    }
  }
}
