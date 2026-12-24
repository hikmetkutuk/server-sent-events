package com.hikmetkutuk.sse.app.stream;

import com.hikmetkutuk.sse.app.store.StreamKey;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/** Broadcast stream: every client sees every event. */
@RestController
class ActivityStreamController {

  private final EventStreamService streams;
  private final SseExchange exchange;

  ActivityStreamController(EventStreamService streams, SseExchange exchange) {
    this.streams = streams;
    this.exchange = exchange;
  }

  @GetMapping(path = "/api/stream/activity", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  ResponseEntity<Flux<ServerSentEvent<String>>> activity(
      ServerHttpRequest request, ServerHttpResponse response) {
    var events = streams.open(StreamKey.ACTIVITY, SseExchange.lastEventId(request));
    return exchange.respond(request, response, events);
  }
}
