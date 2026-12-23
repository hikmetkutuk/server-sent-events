package com.hikmetkutuk.sse.app.stream;

import com.hikmetkutuk.sse.app.store.StreamKey;
import org.jspecify.annotations.Nullable;
import org.springframework.http.CacheControl;
import org.springframework.http.MediaType;
import org.springframework.http.ResponseEntity;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.util.StringUtils;
import org.springframework.web.bind.annotation.GetMapping;
import org.springframework.web.bind.annotation.RequestHeader;
import org.springframework.web.bind.annotation.RequestParam;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Flux;

/** Broadcast stream: every client sees every event. */
@RestController
class ActivityStreamController {

  private final EventStreamService streams;

  ActivityStreamController(EventStreamService streams) {
    this.streams = streams;
  }

  /**
   * Browsers send the header on their own reconnects. The query parameter is for clients that open
   * a new {@code EventSource}, which cannot set headers. The header wins.
   */
  @GetMapping(path = "/api/stream/activity", produces = MediaType.TEXT_EVENT_STREAM_VALUE)
  ResponseEntity<Flux<ServerSentEvent<String>>> activity(
      @RequestHeader(name = "Last-Event-ID", required = false) @Nullable String lastEventIdHeader,
      @RequestParam(name = "lastEventId", required = false) @Nullable String lastEventIdParam,
      ServerHttpResponse response) {
    var lastEventId = StringUtils.hasText(lastEventIdHeader) ? lastEventIdHeader : lastEventIdParam;
    return ResponseEntity.ok()
        .cacheControl(CacheControl.noCache())
        // Nginx would otherwise buffer the events.
        .header("X-Accel-Buffering", "no")
        .body(StalledClient.disconnect(response, streams.open(StreamKey.ACTIVITY, lastEventId)));
  }
}
