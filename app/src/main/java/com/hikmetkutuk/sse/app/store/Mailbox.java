package com.hikmetkutuk.sse.app.store;

import java.util.function.Consumer;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;
import reactor.util.concurrent.Queues;

/** Bounded buffer of live events for a single connection. */
public final class Mailbox {

  private final int capacity;
  private final Consumer<Mailbox> onClose;
  private final Sinks.Many<StoredEvent> buffer;

  /**
   * Cuts a slow client at once. An error emitted into {@link #buffer} would queue behind the
   * waiting events, so the client would have to drain them all before being disconnected.
   */
  private final Sinks.Empty<Void> cut = Sinks.empty();

  Mailbox(int capacity, Consumer<Mailbox> onClose) {
    this.capacity = capacity;
    this.onClose = onClose;
    this.buffer =
        Sinks.many().unicast().onBackpressureBuffer(Queues.<StoredEvent>get(capacity).get());
  }

  /** Live events, for one subscriber. Fails with {@link SlowClientException} on overflow. */
  public Flux<StoredEvent> events() {
    return buffer.asFlux().takeUntilOther(cut.asMono());
  }

  /**
   * Never completes, fails with {@link SlowClientException} on overflow. Unlike {@link #events()},
   * it also reports a client that stalls before anyone reads the mailbox.
   */
  public Mono<Void> overflow() {
    return cut.asMono();
  }

  /** Stops the delivery. Safe to call more than once. */
  public void close() {
    onClose.accept(this);
  }

  /** Must not be called concurrently. */
  void offer(StoredEvent event) {
    if (buffer.tryEmitNext(event).isFailure()) {
      close();
      cut.tryEmitError(new SlowClientException(capacity));
    }
  }
}
