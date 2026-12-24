package com.hikmetkutuk.sse.app;

import java.io.Serial;
import org.springframework.http.HttpStatus;
import org.springframework.web.server.ResponseStatusException;

/** A request body breaks a rule of the API: {@code 400}. The detail is shown to the client. */
public final class InvalidRequestException extends ResponseStatusException {

  @Serial private static final long serialVersionUID = 1L;

  public InvalidRequestException(String detail) {
    super(HttpStatus.BAD_REQUEST, detail);
  }
}
