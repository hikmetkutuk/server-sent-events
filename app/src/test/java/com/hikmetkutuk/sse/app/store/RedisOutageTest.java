package com.hikmetkutuk.sse.app.store;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.BufferedReader;
import java.io.IOException;
import java.io.InputStreamReader;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.nio.charset.StandardCharsets;
import java.util.List;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;

/** Stops Redis for good, so it has a container of its own and only one test. */
@Testcontainers
@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {"sse.store=redis", "sse.heartbeat=200ms", "management.server.port=0"})
@Timeout(90)
class RedisOutageTest {

  private static final int REDIS_PORT = 6379;
  private static final String ACTIVITY_PATH = "/api/stream/activity";
  private static final String ORDERS_PATH = "/api/orders";
  private static final String PING = ": ping";
  private static final String PING_WITHOUT_SPACE = ":ping";

  @SuppressWarnings("resource") // The Testcontainers extension stops the container.
  @Container
  @ServiceConnection(name = "redis")
  private static final GenericContainer<?> REDIS =
      new GenericContainer<>("redis:8.12.2-alpine").withExposedPorts(REDIS_PORT);

  private final HttpClient http = HttpClient.newHttpClient();
  private final int port;

  RedisOutageTest(@LocalServerPort int port) {
    this.port = port;
  }

  @AfterEach
  void disconnect() {
    http.shutdownNow();
  }

  private URI uri(String path) {
    return URI.create("http://localhost:" + port + path);
  }

  private HttpRequest get(String path) {
    return HttpRequest.newBuilder(uri(path)).header("Accept", "text/event-stream").build();
  }

  private HttpRequest getOrders() {
    return HttpRequest.newBuilder(uri(ORDERS_PATH)).build();
  }

  private HttpRequest post(String path, String json) {
    return HttpRequest.newBuilder(uri(path))
        .header("Content-Type", "application/json")
        .POST(HttpRequest.BodyPublishers.ofString(json))
        .build();
  }

  private HttpResponse<String> send(HttpRequest request) throws IOException, InterruptedException {
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private static void awaitPing(BufferedReader lines) throws IOException {
    var line = lines.readLine();
    while (line != null && !line.equals(PING) && !line.equals(PING_WITHOUT_SPACE)) {
      line = lines.readLine();
    }
    assertThat(line).as("the stream is still open").isNotNull();
  }

  /** It needs nothing from Redis to show the counters of its own instance. */
  private void assertDashboardStillWorks() throws IOException, InterruptedException {
    var dashboard =
        http.send(get("/api/stream/dashboard"), HttpResponse.BodyHandlers.ofInputStream());
    assertThat(dashboard.statusCode()).isEqualTo(200);
    try (var lines =
        new BufferedReader(new InputStreamReader(dashboard.body(), StandardCharsets.UTF_8))) {
      assertThat(lines.lines().anyMatch("event:metrics"::equals)).isTrue();
    }
  }

  @Test
  void newRequestsGet503WhileOpenStreamsStayOpen() throws Exception {
    var order = post(ORDERS_PATH, "{\"item\":\"Desk lamp\",\"quantity\":1}");
    var announcement = post("/api/announcements", "{\"text\":\"hello\"}");
    var orderEvents = send(order).headers().firstValue("Location").orElseThrow();
    var open = http.send(get(ACTIVITY_PATH), HttpResponse.BodyHandlers.ofInputStream());
    try (var lines =
        new BufferedReader(new InputStreamReader(open.body(), StandardCharsets.UTF_8))) {
      awaitPing(lines);

      REDIS.stop();

      var rejectedRequests =
          List.of(
              announcement,
              order,
              getOrders(),
              get(ACTIVITY_PATH),
              get(ACTIVITY_PATH + "?lastEventId=1-0"),
              get(ACTIVITY_PATH + "?lastEventId=malformed"),
              get(orderEvents));
      for (var request : rejectedRequests) {
        var rejected = send(request);
        assertThat(rejected.statusCode()).as(request.uri().toString()).isEqualTo(503);
        assertThat(rejected.headers().firstValue("Content-Type"))
            .contains("application/problem+json");
        assertThat(rejected.headers().firstValue("Retry-After")).contains("5");
        assertThat(rejected.body()).contains("\"status\":503");
      }
      // More than the pings that may have been buffered before the outage.
      for (int i = 0; i < 20; i++) {
        awaitPing(lines);
      }
      assertDashboardStillWorks();
    }
  }
}
