package com.hikmetkutuk.sse.client;

import java.net.URI;
import java.time.Duration;
import java.util.List;
import java.util.Queue;
import java.util.concurrent.ConcurrentLinkedQueue;
import java.util.concurrent.CopyOnWriteArrayList;
import java.util.function.Function;
import org.reactivestreams.Publisher;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;
import reactor.netty.DisposableServer;
import reactor.netty.http.server.HttpServer;
import reactor.netty.http.server.HttpServerResponse;

/** Gives every connection the next answer of a script, and {@code 204} after the last one. */
final class FakeServer implements AutoCloseable {

  /** Writes the whole response. The SSE lines are written by hand, without help from Spring. */
  interface Answer extends Function<HttpServerResponse, Publisher<Void>> {}

  /** Enough for a short text to reach the client before the socket closes. */
  private static final Duration FLUSH_TIME = Duration.ofMillis(200);

  /** One event with the id {@code 1-0} and a retry time of 50 ms. */
  private static final String FIRST_EVENT = "retry:50\nid:1-0\ndata:a\n\n";

  private final List<String> receivedIds = new CopyOnWriteArrayList<>();
  private final Queue<Answer> script;
  private final DisposableServer server;

  FakeServer(Answer... script) {
    this.script = new ConcurrentLinkedQueue<>(List.of(script));
    this.server =
        HttpServer.create()
            .host("127.0.0.1")
            .port(0)
            .handle((request, response) -> {
              receivedIds.add(request.requestHeaders().get("Last-Event-ID", ""));
              var answer = this.script.poll();
              return answer == null ? response.status(204).send() : answer.apply(response);
            })
            .bindNow();
  }

  /** Sends the text and ends the response. */
  static Answer ending(String text) {
    return response -> response.sse().sendString(Mono.just(text));
  }

  /** Sends the texts and keeps the response open. */
  static Answer open(Flux<String> texts) {
    return response -> response.sse().sendString(texts.concatWith(Mono.never()));
  }

  /** Sends the first event and closes the socket in the middle of the response. */
  static Answer breaking() {
    return response -> {
      response.withConnection(
          connection -> Mono.delay(FLUSH_TIME).subscribe(_ -> connection.channel().close()));
      return open(Flux.just(FIRST_EVENT)).apply(response);
    };
  }

  static Answer status(int status) {
    return response -> response.status(status).send();
  }

  URI url() {
    return URI.create("http://127.0.0.1:" + server.port() + "/events");
  }

  /** The header of every request so far, empty where it was missing. */
  List<String> lastEventIds() {
    return List.copyOf(receivedIds);
  }

  @Override
  public void close() {
    server.disposeNow();
  }
}
