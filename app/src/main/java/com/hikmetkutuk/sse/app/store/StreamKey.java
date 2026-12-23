package com.hikmetkutuk.sse.app.store;

/** Names one stream. Ids are only comparable within the same stream. */
public record StreamKey(String name) {

  public static final StreamKey ACTIVITY = new StreamKey("activity");
}
