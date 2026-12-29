package com.hikmetkutuk.sse.client;

import java.time.Duration;

/**
 * How long the client waits.
 *
 * @param firstDelay before the second attempt when the server cannot be reached or answers 5xx
 * @param maxDelay limit of the growing delays after that
 * @param idleTimeout silence after which the connection counts as lost
 */
record Timing(Duration firstDelay, Duration maxDelay, Duration idleTimeout) {

  /** The delays are those of the web page. The timeout is three times the server's heartbeat. */
  static final Timing DEFAULT =
      new Timing(Duration.ofSeconds(1), Duration.ofSeconds(10), Duration.ofSeconds(45));
}
