package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.event.EventId;

/**
 * Generates ids the way Redis does: the sequence grows within a millisecond, and a clock that goes
 * backwards does not break the order. Not thread-safe.
 */
final class IdGenerator {

  private EventId last = new EventId(0, 0);

  EventId next(long nowMillis) {
    last =
        nowMillis > last.millis()
            ? new EventId(nowMillis, 0)
            : new EventId(last.millis(), last.seq() + 1);
    return last;
  }
}
