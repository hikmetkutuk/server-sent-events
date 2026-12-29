package com.hikmetkutuk.sse.client;

import java.time.Duration;
import org.springframework.http.codec.ServerSentEvent;

/** What a caller of {@link SseClient} sees: the events, and what happens to the connection. */
sealed interface StreamSignal {

  /** An event, or a comment such as the heartbeat, which has no data. */
  record Received(ServerSentEvent<String> event) implements StreamSignal {}

  /** There is no connection. The next attempt starts after the delay. */
  record Reconnecting(String reason, Duration delay) implements StreamSignal {}

  /** The server has nothing left to send. Always the last signal. */
  record Finished() implements StreamSignal {}
}
