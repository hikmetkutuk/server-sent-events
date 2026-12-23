package com.hikmetkutuk.sse.app.stream;

import com.hikmetkutuk.sse.app.store.SlowClientException;
import java.time.Duration;
import org.springframework.http.server.reactive.ServerHttpResponse;
import org.springframework.http.server.reactive.ServerHttpResponseDecorator;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.channel.ChannelOperations;

/**
 * Closes the TCP connection of a client that stopped reading. Ending the response is not enough:
 * Netty closes the socket only after the pending writes, and those wait for the client.
 */
final class StalledClient {

  /** Time for a client that still reads to receive the end of the response. */
  private static final Duration FLUSH_TIMEOUT = Duration.ofSeconds(2);

  private StalledClient() {}

  /**
   * A slow client is disconnected at once. A stream completed by the server gets a clean end, and
   * its client is disconnected only if that end cannot be written in time.
   */
  static <T> Flux<T> disconnect(ServerHttpResponse response, Flux<T> events) {
    ChannelOperations<?, ?> exchange = ServerHttpResponseDecorator.getNativeResponse(response);
    // Taken now, because Reactor Netty replaces the channel of an exchange that has ended.
    var channel = exchange.channel();
    return events
        .doOnError(SlowClientException.class, _ -> channel.close())
        .doOnComplete(() ->
            exchange
                .onTerminate()
                .timeout(FLUSH_TIMEOUT, Mono.fromRunnable(channel::close))
                .subscribe());
  }
}
