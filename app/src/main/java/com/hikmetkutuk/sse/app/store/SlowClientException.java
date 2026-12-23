package com.hikmetkutuk.sse.app.store;

import java.io.Serial;

/** The connection's mailbox overflowed. The client reconnects and catches up from its last id. */
public final class SlowClientException extends RuntimeException {

  @Serial private static final long serialVersionUID = 1L;

  SlowClientException(int capacity) {
    super("Client is too slow: more than " + capacity + " events are waiting");
  }
}
