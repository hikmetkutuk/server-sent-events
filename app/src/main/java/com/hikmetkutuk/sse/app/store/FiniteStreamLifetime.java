package com.hikmetkutuk.sse.app.store;

import java.time.Duration;

/** How long both stores keep a finite stream. */
final class FiniteStreamLifetime {

  /**
   * Counts from the first event. An order whose instance stopped is never delivered, so its stream
   * needs a limit as well.
   */
  static final Duration UNFINISHED = Duration.ofHours(24);

  /** Counts from the last event: time for clients to fetch the end of the stream. */
  static final Duration FINISHED = Duration.ofHours(1);

  private FiniteStreamLifetime() {}
}
