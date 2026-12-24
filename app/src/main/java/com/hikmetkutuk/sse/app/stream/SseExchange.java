package com.hikmetkutuk.sse.app.stream;

import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;

/** What all SSE endpoints share: reading the last event id and the response headers. */
public final class SseExchange {

  private static final String HEADER = "Last-Event-ID";
  private static final String PARAMETER = "lastEventId";

  private SseExchange() {}

  /**
   * Browsers send the header on their own reconnects. The query parameter is for clients that open
   * a new {@code EventSource}, which cannot set headers. The header wins.
   */
  public static @Nullable String lastEventId(ServerHttpRequest request) {
    var header = request.getHeaders().getFirst(HEADER);
    return StringUtils.hasText(header) ? header : request.getQueryParams().getFirst(PARAMETER);
  }

  public static ResponseEntity<Flux<ServerSentEvent<String>>> respond(
      ServerHttpResponse response, Flux<ServerSentEvent<String>> events) {
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noCache())
        // Nginx would otherwise buffer the events.
        .header("X-Accel-Buffering", "no")
        .body(StalledClient.disconnect(response, events));
  }
}
