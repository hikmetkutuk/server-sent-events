package com.hikmetkutuk.sse.client;

import java.io.IOException;
import java.net.URI;
import java.time.Duration;
import java.util.concurrent.TimeoutException;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.web.reactive.function.client.ClientResponse;
import org.springframework.web.reactive.function.client.WebClient;
import org.springframework.web.reactive.function.client.WebClientRequestException;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Reads one stream and does what {@code EventSource} does in a browser: it remembers the last event
 * id, reconnects and stops at {@code 204}. {@code WebClient} only parses the events.
 *
 * <p>Unlike {@code EventSource} it also retries after {@code 5xx}, and it sees the heartbeat
 * comments, so it notices a connection that died silently.
 */
final class SseClient {

  private static final String LAST_EVENT_ID = "Last-Event-ID";

  /** Until the server sends a {@code retry} field. */
  private static final Duration DEFAULT_RETRY = Duration.ofSeconds(3);

  private static final ParameterizedTypeReference<ServerSentEvent<String>> EVENT =
      new ParameterizedTypeReference<>() {};

  private final WebClient http;
  private final URI url;
  private final Timing timing;

  SseClient(WebClient http, URI url, Timing timing) {
    this.http = http;
    this.url = url;
    this.timing = timing;
  }

  /**
   * Ends after {@code 204}, or with a {@link StreamRejectedException}. Nothing is prefetched here,
   * so a slow subscriber slows down the reading from the network.
   */
  Flux<StreamSignal> open() {
    return Flux.defer(() -> new Session().signals());
  }

  /**
   * The state that outlives a single connection. Its signals are sequential, so it needs no lock.
   */
  private final class Session {

    private final Backoff backoff = new Backoff(timing.firstDelay(), timing.maxDelay());
    private String lastEventId = "";
    private Duration retry = DEFAULT_RETRY;
    private Duration pause = Duration.ZERO;
    private boolean connected;
    private boolean finished;

    Flux<StreamSignal> signals() {
      return Flux.defer(this::connect)
          .onErrorResume(SseClient::isConnectionFailure, error -> reconnect(describe(error)))
          .repeatWhen(ends -> ends.takeWhile(_ -> !finished).concatMap(_ -> Mono.delay(pause)));
    }

    private Flux<StreamSignal> connect() {
      connected = false;
      return http.get()
          .uri(url)
          .accept(MediaType.TEXT_EVENT_STREAM)
          .headers(headers -> {
            if (!lastEventId.isEmpty()) {
              headers.set(LAST_EVENT_ID, lastEventId);
            }
          })
          .exchangeToFlux(this::read)
          .timeout(timing.idleTimeout());
    }

    private Flux<StreamSignal> read(ClientResponse response) {
      var status = response.statusCode();
      if (status.isSameCodeAs(HttpStatus.NO_CONTENT)) {
        finished = true;
        return Flux.just(new StreamSignal.Finished());
      }
      if (status.is5xxServerError()) {
        return reconnect("the server answered " + status.value());
      }
      if (!status.isSameCodeAs(HttpStatus.OK) || !isEventStream(response)) {
        return Flux.error(
            new StreamRejectedException(
                "expected an event stream, but the server answered " + status.value()));
      }
      connected = true;
      backoff.reset();
      return response
          .bodyToFlux(EVENT)
          .doOnNext(this::remember)
          .<StreamSignal>map(StreamSignal.Received::new)
          .concatWith(Flux.defer(() -> reconnect("the server ended the stream")));
    }

    /** An empty id clears the last one. An event without an id leaves it as it is. */
    private void remember(ServerSentEvent<String> event) {
      var id = event.id();
      if (id != null) {
        lastEventId = id;
      }
      var newRetry = event.retry();
      if (newRetry != null) {
        retry = newRetry;
      }
    }

    /** The server chooses the delay after a working connection, the backoff after a failed one. */
    private Flux<StreamSignal> reconnect(String reason) {
      pause = connected ? retry : backoff.next();
      return Flux.just(new StreamSignal.Reconnecting(reason, pause));
    }

    private String describe(Throwable error) {
      if (error instanceof TimeoutException) {
        return "nothing arrived for " + timing.idleTimeout().toSeconds() + " s";
      }
      return connected ? "the connection broke" : "the server cannot be reached";
    }
  }

  private static boolean isEventStream(ClientResponse response) {
    return response
        .headers()
        .contentType()
        .filter(MediaType.TEXT_EVENT_STREAM::isCompatibleWith)
        .isPresent();
  }

  // Used as a method reference, which PMD does not see.
  @SuppressWarnings("PMD.UnusedPrivateMethod")
  private static boolean isConnectionFailure(Throwable error) {
    return error instanceof WebClientRequestException
        || error instanceof IOException
        || error instanceof TimeoutException;
  }
}
