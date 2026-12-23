package com.hikmetkutuk.sse.app.event;

import com.fasterxml.jackson.annotation.JsonProperty;

/** Why a client could not be caught up from its last event id. */
public enum ResetReason {
  @JsonProperty("replay-window-exceeded")
  REPLAY_WINDOW_EXCEEDED,
  @JsonProperty("unknown-event-id")
  UNKNOWN_EVENT_ID,
  @JsonProperty("malformed-event-id")
  MALFORMED_EVENT_ID
}
