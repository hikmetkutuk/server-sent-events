package com.hikmetkutuk.sse.client;

import io.netty.channel.ChannelOption;
import java.time.Duration;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.http.client.HttpClient;

/**
 * Makes the client slow for real. It asks for the next event only after a delay, so the unread ones
 * fill the TCP buffers until the server can no longer write.
 *
 * <p>The buffers of the server and of every proxy in between hold several megabytes. The server
 * notices a slow client only after that, and one burst of small events is not enough.
 */
final class SlowReader {

  private static final Duration DELAY = Duration.ofMillis(100);

  /** Keeps the part of the backlog small that waits on this side of the connection. */
  private static final int RECEIVE_BUFFER_BYTES = 4096;

  private SlowReader() {}

  static HttpClient shrinkBuffer(HttpClient http) {
    return http.option(ChannelOption.SO_RCVBUF, RECEIVE_BUFFER_BYTES);
  }

  /** Without prefetch, because that would hide the delay from the network. */
  static <T> Flux<T> slowDown(Flux<T> signals) {
    return signals.concatMap(signal -> Mono.delay(DELAY).thenReturn(signal), 0);
  }
}
