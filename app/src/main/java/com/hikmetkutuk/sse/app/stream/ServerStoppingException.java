package com.hikmetkutuk.sse.app.stream;

import java.io.Serial;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.web.ErrorResponseException;

/** The instance is shutting down and accepts no new streams: {@code 503} + {@code Retry-After}. */
final class ServerStoppingException extends ErrorResponseException {

  @Serial private static final long serialVersionUID = 1L;

  ServerStoppingException(Duration retryAfter) {
    super(HttpStatus.SERVICE_UNAVAILABLE);
    setDetail("This instance is shutting down.");
    // SSE clients only accept text/event-stream, and the problem would be written as an event.
    getHeaders().setContentType(MediaType.APPLICATION_PROBLEM_JSON);
    long seconds = Math.max(1, retryAfter.toSeconds());
    getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(seconds));
  }
}
