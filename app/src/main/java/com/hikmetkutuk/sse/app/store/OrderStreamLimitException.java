package com.hikmetkutuk.sse.app.store;

import java.io.Serial;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.web.ErrorResponseException;

/** The store holds as many order streams as it may: {@code 503} + {@code Retry-After}. */
final class OrderStreamLimitException extends ErrorResponseException {

  @Serial private static final long serialVersionUID = 1L;

  OrderStreamLimitException(Duration retryAfter) {
    super(HttpStatus.SERVICE_UNAVAILABLE);
    setDetail("Too many orders are being tracked. Try again later.");
    getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(retryAfter.toSeconds()));
  }
}
