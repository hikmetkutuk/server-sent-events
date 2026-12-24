package com.hikmetkutuk.sse.app.lab;

import com.hikmetkutuk.sse.app.InvalidRequestException;
import org.jspecify.annotations.Nullable;

/** Body of a burst. The count is null when the client leaves it out. */
record BurstRequest(@Nullable Integer count) {

  static final int MAX_COUNT = 1_000;

  /** Fails with {@code 400} when the count is out of range. */
  int validCount() {
    if (count == null || count < 1 || count > MAX_COUNT) {
      throw new InvalidRequestException("count must be between 1 and " + MAX_COUNT);
    }
    return count;
  }
}
