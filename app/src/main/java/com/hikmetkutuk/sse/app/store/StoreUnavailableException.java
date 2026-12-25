package com.hikmetkutuk.sse.app.store;

import java.io.Serial;
import java.time.Duration;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.ProblemDetail;
import org.springframework.web.ErrorResponseException;

/**
 * The store cannot be reached for now: {@code 503} + {@code Retry-After}. A failed append may still
 * have been stored, because a timeout does not tell whether the command arrived.
 */
public final class StoreUnavailableException extends ErrorResponseException {

  @Serial private static final long serialVersionUID = 1L;

  private static final Duration RETRY_AFTER = Duration.ofSeconds(5);

  public StoreUnavailableException(Throwable cause) {
    super(
        HttpStatus.SERVICE_UNAVAILABLE,
        ProblemDetail.forStatusAndDetail(
            HttpStatus.SERVICE_UNAVAILABLE, "The event store is unavailable. Try again later."),
        cause);
    getHeaders().set(HttpHeaders.RETRY_AFTER, Long.toString(RETRY_AFTER.toSeconds()));
  }
}
