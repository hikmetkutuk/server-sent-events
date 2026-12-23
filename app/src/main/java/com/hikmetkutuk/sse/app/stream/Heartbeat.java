package com.hikmetkutuk.sse.app.stream;

import java.time.Duration;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Sinks;

/** Adds {@code : ping} comments, so that proxies do not close a quiet connection. */
final class Heartbeat {

  static final String PING = "ping";

  private Heartbeat() {}

  /**
   * The ticks end together with the events, otherwise a finished stream would stay open. They are
   * dropped while the client has no demand, because {@code Flux.interval} fails without demand.
   *
   * <p>The prefetch is 1: a larger one would be a second buffer behind the mailbox and delay the
   * moment a slow client is noticed.
   */
  static Flux<ServerSentEvent<String>> during(
      Flux<ServerSentEvent<String>> events, Duration interval) {
    return Flux.defer(() -> {
      var ended = Sinks.<Void>empty();
      var pings =
          Flux.interval(interval)
              .onBackpressureDrop()
              .map(_ -> ServerSentEvent.<String>builder().comment(PING).build())
              .takeUntilOther(ended.asMono());
      return Flux.merge(1, events.doOnTerminate(ended::tryEmitEmpty), pings);
    });
  }
}
