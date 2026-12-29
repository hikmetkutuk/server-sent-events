package com.hikmetkutuk.sse.client;

import java.io.Serial;

/** The server gave an answer that another attempt would not change. */
final class StreamRejectedException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  StreamRejectedException(String message) {
    super(message);
  }
}
