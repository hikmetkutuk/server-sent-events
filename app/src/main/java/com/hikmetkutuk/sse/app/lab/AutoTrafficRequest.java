package com.hikmetkutuk.sse.app.lab;

import com.hikmetkutuk.sse.app.InvalidRequestException;
import org.jspecify.annotations.Nullable;

/** Body of the traffic switch. The flag is null when the client leaves it out. */
record AutoTrafficRequest(@Nullable Boolean enabled) {

  /** Fails with {@code 400} when the flag is missing. */
  boolean validEnabled() {
    if (enabled == null) {
      throw new InvalidRequestException("enabled must be true or false");
    }
    return enabled;
  }
}
