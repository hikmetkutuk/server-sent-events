package com.hikmetkutuk.sse.client;

import io.netty.channel.ChannelOption;
import io.netty.resolver.DefaultAddressResolverGroup;
import org.springframework.http.client.reactive.ReactorClientHttpConnector;
import org.springframework.web.reactive.function.client.WebClient;
import reactor.core.publisher.Flux;
import reactor.netty.http.client.HttpClient;

/** Prints a stream until the server has nothing left to send or the user stops the process. */
final class SseClientApplication {

  private static final int CONNECT_TIMEOUT_MS = 5000;
  private static final int USAGE_ERROR = 2;

  private SseClientApplication() {}

  // The terminal is the user interface here, not a log. Its streams belong to the JVM and stay
  // open.
  @SuppressWarnings({"java:S106", "PMD.CloseResource"})
  static void main(String[] args) {
    var out = System.out;
    var err = System.err;
    try {
      var formatter = new SignalFormatter();
      signals(Arguments.parse(args))
          .mapNotNull(formatter::format)
          .doOnNext(out::println)
          .blockLast();
    } catch (IllegalArgumentException e) {
      err.println(e.getMessage());
      err.println("Usage: client [--slow] <URL of an event stream>");
      System.exit(USAGE_ERROR);
    } catch (StreamRejectedException e) {
      err.println(e.getMessage());
      System.exit(1);
    }
  }

  private static Flux<StreamSignal> signals(Arguments arguments) {
    var http =
        HttpClient.create()
            // The resolver of the JDK. Netty's own one needs a native library on macOS.
            .resolver(DefaultAddressResolverGroup.INSTANCE)
            .option(ChannelOption.CONNECT_TIMEOUT_MILLIS, CONNECT_TIMEOUT_MS);
    return arguments.slow()
        ? SlowReader.slowDown(open(SlowReader.shrinkBuffer(http), arguments))
        : open(http, arguments);
  }

  private static Flux<StreamSignal> open(HttpClient http, Arguments arguments) {
    var webClient =
        WebClient.builder().clientConnector(new ReactorClientHttpConnector(http)).build();
    return new SseClient(webClient, arguments.url(), Timing.DEFAULT).open();
  }
}
