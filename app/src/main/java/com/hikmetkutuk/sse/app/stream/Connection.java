package com.hikmetkutuk.sse.app.stream;

import java.util.UUID;
import reactor.core.publisher.Mono;
import reactor.core.publisher.Sinks;

/** One open SSE connection, as seen by the server. */
final class Connection {

  private final UUID connectionId = UUID.randomUUID();
  private final Sinks.Empty<Void> endSignal = Sinks.empty();

  UUID id() {
    return connectionId;
  }

  /** Completes when the server wants the response to end cleanly. */
  Mono<Void> completion() {
    return endSignal.asMono();
  }

  void complete() {
    endSignal.tryEmitEmpty();
  }
}
