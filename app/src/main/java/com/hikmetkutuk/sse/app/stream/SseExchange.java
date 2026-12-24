package com.hikmetkutuk.sse.app.stream;

import com.hikmetkutuk.sse.app.SseProperties;
import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.http.server.reactive.ServerHttpRequest;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.stereotype.Component;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** What all SSE endpoints share: the request parameters and the response headers. */
@Component
public class SseExchange {

  private static final String HEADER = "Last-Event-ID";
  private static final String PARAMETER = "lastEventId";
  private static final String SLOW_PARAMETER = "slow";

  private final Duration slowClientDelay;

  public SseExchange(SseProperties properties) {
    this.slowClientDelay = properties.slowClientDelay();
  }

  /**
   * Browsers send the header on their own reconnects. The query parameter is for clients that open
   * a new {@code EventSource}, which cannot set headers. The header wins.
   */
  public static @Nullable String lastEventId(ServerHttpRequest request) {
    var header = request.getHeaders().getFirst(HEADER);
    return StringUtils.hasText(header) ? header : request.getQueryParams().getFirst(PARAMETER);
  }

  public ResponseEntity<Flux<ServerSentEvent<String>>> respond(
      ServerHttpRequest request,
      ServerHttpResponse response,
      Flux<ServerSentEvent<String>> events) {
    var paced = isSlow(request) ? slowDown(events, slowClientDelay) : events;
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noCache())
        // Nginx would otherwise buffer the events.
        .header("X-Accel-Buffering", "no")
        .body(StalledClient.disconnect(response, paced));
  }

  private boolean isSlow(ServerHttpRequest request) {
    return slowClientDelay.isPositive()
        && Boolean.parseBoolean(request.getQueryParams().getFirst(SLOW_PARAMETER));
  }

  /**
   * Emulates a client that needs time for every event. Browsers read too fast to be slow for real.
   * Nothing is prefetched, because that would be a second buffer behind the mailbox.
   */
  static <T> Flux<T> slowDown(Flux<T> events, Duration delay) {
    return events.concatMap(event -> Mono.delay(delay).thenReturn(event), 0);
  }
}
