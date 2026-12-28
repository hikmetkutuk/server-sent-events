package com.hikmetkutuk.sse.app.store;

import java.time.Duration;

/** How long both stores keep a finite stream, and Redis the summary of its order. */
public final class FiniteStreamLifetime {

  /**
   * Counts from the first event. An order whose instance stopped is never delivered, so its stream
   * needs a limit as well.
   */
  public static final Duration UNFINISHED = Duration.ofHours(24);

  /** Counts from the last event: time for clients to fetch the end of the stream. */
  public static final Duration FINISHED = Duration.ofHours(1);

  private FiniteStreamLifetime() {}
}
