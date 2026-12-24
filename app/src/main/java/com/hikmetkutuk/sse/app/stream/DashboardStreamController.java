package com.hikmetkutuk.sse.app.stream;

import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/** Periodic counters. Its events have no id, so a reconnecting client just gets the next ones. */
@RestController
class DashboardStreamController {

  private final EventStreamService streams;
  private final SseExchange exchange;

  DashboardStreamController(EventStreamService streams, SseExchange exchange) {
    this.streams = streams;
    this.exchange = exchange;
  }

  @GetMapping(path = "/api/stream/dashboard", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  ResponseEntity<Flux<ServerSentEvent<String>>> dashboard(
      ServerHttpRequest request, ServerHttpResponse response) {
    return exchange.respond(request, response, streams.openDashboard());
  }
}
