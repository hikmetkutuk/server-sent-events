package com.hikmetkutuk.sse.client;

import java.time.Duration;

/** Delays between failed attempts. They double from the first one up to the limit. */
final class Backoff {

  private final Duration first;
  private final Duration max;
  private Duration delay;

  Backoff(Duration first, Duration max) {
    this.first = first;
    this.max = max;
    this.delay = first;
  }

  Duration next() {
    var current = delay;
    var doubled = delay.multipliedBy(2);
    delay = doubled.compareTo(max) < 0 ? doubled : max;
    return current;
  }

  void reset() {
    delay = first;
  }
}
