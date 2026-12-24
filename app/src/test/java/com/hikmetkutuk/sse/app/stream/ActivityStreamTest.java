package com.hikmetkutuk.sse.app.stream;

import static org.assertj.core.api.Assertions.assertThat;
import static org.awaitility.Awaitility.await;

import com.hikmetkutuk.sse.app.ServerSentEventsApplication;
import com.hikmetkutuk.sse.app.event.PublishedEvent.Announcement;
import com.hikmetkutuk.sse.app.store.EventStore;
import com.hikmetkutuk.sse.app.store.StreamKey;
import java.io.IOException;
import java.net.Socket;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.time.Duration;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.Objects;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.builder.SpringApplicationBuilder;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;

/** What goes over the wire on a real Netty connection, read as plain lines. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
@Timeout(60)
class ActivityStreamTest {

  private static final String PATH = "/api/stream/activity";
  private static final String LAST_EVENT_ID = "Last-Event-ID";
  private static final String LAST_EVENT_ID_QUERY = "?lastEventId=";
  private static final Duration TIMEOUT = Duration.ofSeconds(10);
  private static final String[] RANDOM_PORTS = {"--server.port=0", "--management.server.port=0"};
  private static final String LARGE = "x".repeat(64 * 1024);

  private final HttpClient http = HttpClient.newHttpClient();
  private final EventStore store;
  private final ConnectionRegistry connections;
  private final int port;

  ActivityStreamTest(
      @Autowired EventStore store,
      @Autowired ConnectionRegistry connections,
      @LocalServerPort int port) {
    this.store = store;
    this.connections = connections;
    this.port = port;
  }

  @BeforeEach
  void startWithoutConnections() {
    awaitNoConnections();
  }

  @AfterEach
  void disconnect() {
    http.shutdownNow();
  }

  private void awaitNoConnections() {
    await().atMost(TIMEOUT).until(() -> connections.size() == 0);
  }

  private String append(String text) {
    var stored = store.append(StreamKey.ACTIVITY, new Announcement(text)).block(TIMEOUT);
    return Objects.requireNonNull(stored).id().toString();
  }

  private HttpResponse<Stream<String>> get(int serverPort, String query, String... headers)
      throws IOException, InterruptedException {
    var request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + serverPort + PATH + query))
            .header("Accept", "text/event-stream");
    if (headers.length > 0) {
      request.headers(headers);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofLines());
  }

  /** Reads one event, up to its blank line. */
  private static List<String> nextEvent(Iterator<String> lines) {
    var event = new ArrayList<String>();
    for (var line = lines.next(); !line.isEmpty(); line = lines.next()) {
      event.add(line);
    }
    return event;
  }

  @Test
  void writesHeadersAndEveryField() throws Exception {
    var newest = append("before");
    var response = get(port, "");
    var lines = response.body().iterator();

    assertThat(response.statusCode()).isEqualTo(200);
    assertThat(response.headers().firstValue("Content-Type"))
        .hasValueSatisfying(type -> assertThat(type).startsWith("text/event-stream"));
    assertThat(response.headers().firstValue("Cache-Control")).contains("no-cache");
    assertThat(response.headers().firstValue("X-Accel-Buffering")).contains("no");
    assertThat(nextEvent(lines))
        .hasSize(4)
        .startsWith("id:" + newest, "event:connected", "retry:3000")
        .last()
        .asString()
        .startsWith("data:")
        .contains("\"instance\":\"local\"", "\"stream\":\"activity\"", "\"replayed\":0");

    var id = append("line one\nline two");

    assertThat(nextEvent(lines))
        .containsExactly("id:" + id, "event:announcement", "data: line one", "data: line two");
  }

  @Test
  void headerResumesAndWinsOverTheParameter() throws Exception {
    var first = append("first");
    var second = append("second");
    append("third");

    var fromHeader =
        get(port, LAST_EVENT_ID_QUERY + first, LAST_EVENT_ID, second).body().iterator();
    var fromParameter = get(port, LAST_EVENT_ID_QUERY + second).body().iterator();

    for (var lines : List.of(fromHeader, fromParameter)) {
      assertThat(nextEvent(lines)).last().asString().contains("\"replayed\":1");
      assertThat(nextEvent(lines)).contains("data: third");
    }
  }

  @Test
  void emptyHeaderDoesNotHideTheParameter() throws Exception {
    var first = append("first");
    append("second");

    var lines = get(port, LAST_EVENT_ID_QUERY + first, LAST_EVENT_ID, "").body().iterator();

    assertThat(nextEvent(lines)).last().asString().contains("\"replayed\":1");
    assertThat(nextEvent(lines)).contains("data: second");
  }

  @Test
  void malformedIdGetsAReset() throws Exception {
    var newest = append("newest");
    var lines = get(port, "", LAST_EVENT_ID, "garbage").body().iterator();

    nextEvent(lines);

    assertThat(nextEvent(lines))
        .containsExactly(
            "id:" + newest, "event:reset", "data: {\"reason\":\"malformed-event-id\"}");
  }

  /** The client stops reading: TCP buffers fill up, then the mailbox, then the server cuts it. */
  @Test
  void clientThatStopsReadingIsCut() throws Exception {
    try (var socket = connectWithoutReading(port)) {
      await().atMost(TIMEOUT).until(() -> connections.size() == 1);

      for (int i = 0; i < 2_000 && connections.size() > 0; i++) {
        append(LARGE);
      }

      awaitNoConnections();
      await().atMost(TIMEOUT).untilAsserted(() -> assertThat(isClosedByServer(socket)).isTrue());
    }
  }

  private static Socket connectWithoutReading(int serverPort) throws IOException {
    var socket = new Socket("localhost", serverPort);
    var request = "GET " + PATH + " HTTP/1.1\r\nHost: localhost\r\n\r\n";
    socket.getOutputStream().write(request.getBytes(StandardCharsets.US_ASCII));
    return socket;
  }

  /** Writing is the only probe that does not read: a closed peer answers it with a reset. */
  private static boolean isClosedByServer(Socket socket) {
    try {
      socket.getOutputStream().write('\n');
      return false;
    } catch (IOException _) {
      return true;
    }
  }

  @Test
  void stoppingServerEndsStreamsAndRejectsNewOnes() throws Exception {
    var lines = get(port, "").body().iterator();
    nextEvent(lines);

    connections.stop();
    try {
      assertThat(lines.hasNext()).isFalse();
      var rejected = get(port, "");
      assertThat(rejected.statusCode()).isEqualTo(503);
      assertThat(rejected.headers().firstValue("Retry-After")).contains("3");
      assertThat(rejected.headers().firstValue("Content-Type"))
          .contains("application/problem+json");
      assertThat(String.join("", rejected.body().toList())).contains("\"status\":503");
    } finally {
      connections.start();
    }
  }

  /** Without ending the streams first, graceful shutdown would wait for them for 30 seconds. */
  @Test
  void openStreamDoesNotDelayTheShutdown() throws Exception {
    var context = new SpringApplicationBuilder(ServerSentEventsApplication.class).run(RANDOM_PORTS);
    var otherPort = context.getEnvironment().getRequiredProperty("local.server.port", int.class);
    var lines = get(otherPort, "").body().iterator();
    nextEvent(lines);

    var started = System.nanoTime();
    context.close();

    assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(TIMEOUT);
    assertThat(lines.hasNext()).isFalse();
  }

  /**
   * The TCP buffers are full in both cases. The first count still fits into the mailbox, the second
   * one overflows it, so the client is already cut when the shutdown begins.
   */
  @ParameterizedTest
  @CsvSource({"200, 1", "2000, 0"})
  void clientThatStopsReadingDoesNotDelayTheShutdown(int events, int openConnections)
      throws Exception {
    var context = new SpringApplicationBuilder(ServerSentEventsApplication.class).run(RANDOM_PORTS);
    var otherPort = context.getEnvironment().getRequiredProperty("local.server.port", int.class);
    var otherStore = context.getBean(EventStore.class);
    var otherConnections = context.getBean(ConnectionRegistry.class);
    try (var _ = connectWithoutReading(otherPort)) {
      await().atMost(TIMEOUT).until(() -> otherConnections.size() == 1);
      for (int i = 0; i < events; i++) {
        otherStore.append(StreamKey.ACTIVITY, new Announcement(LARGE)).block(TIMEOUT);
      }
      await().atMost(TIMEOUT).until(() -> otherConnections.size() == openConnections);

      var started = System.nanoTime();
      context.close();

      assertThat(Duration.ofNanos(System.nanoTime() - started)).isLessThan(TIMEOUT);
    }
  }
}
