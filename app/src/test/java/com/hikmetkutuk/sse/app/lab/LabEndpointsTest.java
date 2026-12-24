package com.hikmetkutuk.sse.app.lab;

import static org.assertj.core.api.Assertions.assertThat;

import java.io.IOException;
import java.io.UncheckedIOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.ArrayList;
import java.util.Iterator;
import java.util.List;
import java.util.UUID;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.test.context.ActiveProfiles;
import tools.jackson.databind.json.JsonMapper;

/**
 * The experiments of the lab panel, as a client sees them on a real connection. The tests share the
 * activity stream, so an order of the automatic traffic must not progress during a later test.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "sse.order-step=1h")
@ActiveProfiles(LabController.PROFILE)
@Timeout(60)
class LabEndpointsTest {

  private static final String ACTIVITY = "/api/stream/activity";
  private static final String SLOW = ACTIVITY + "?slow=true";
  private static final String BURST_PATH = LabController.PATH + "/burst";
  private static final String DATA = "data:";
  private static final String ID = "id:";

  private final HttpClient http = HttpClient.newHttpClient();
  private final JsonMapper json;
  private final int port;

  LabEndpointsTest(@Autowired JsonMapper json, @LocalServerPort int port) {
    this.json = json;
    this.port = port;
  }

  @AfterEach
  void disconnect() {
    http.shutdownNow();
  }

  private HttpResponse<String> post(String path, String body)
      throws IOException, InterruptedException {
    var request =
        HttpRequest.newBuilder(URI.create("http://localhost:" + port + path))
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(body))
            .build();
    return http.send(request, HttpResponse.BodyHandlers.ofString());
  }

  private void burst(int count) throws IOException, InterruptedException {
    var response = post(BURST_PATH, "{\"count\":" + count + "}");
    assertThat(response.statusCode()).isEqualTo(204);
  }

  /** Makes sure that {@code connected} carries an id, which it does not on an empty stream. */
  private void announce() throws IOException, InterruptedException {
    var response = post("/api/announcements", "{\"text\":\"hello\"}");
    assertThat(response.statusCode()).isEqualTo(204);
  }

  private Iterator<String> connect(String path, String... headers)
      throws IOException, InterruptedException {
    var request = HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
    if (headers.length > 0) {
      request.headers(headers);
    }
    return http.send(request.build(), HttpResponse.BodyHandlers.ofLines()).body().iterator();
  }

  private Iterator<String> resume(String lastId) throws IOException, InterruptedException {
    return connect(ACTIVITY, "Last-Event-ID", lastId);
  }

  private static List<String> nextEvent(Iterator<String> lines) {
    var event = new ArrayList<String>();
    for (var line = lines.next(); !line.isEmpty(); line = lines.next()) {
      event.add(line);
    }
    return event;
  }

  private static String value(List<String> event, String field) {
    return event.stream()
        .filter(line -> line.startsWith(field))
        .map(line -> line.substring(field.length()).strip())
        .findFirst()
        .orElseThrow();
  }

  /** Reads until the server cuts the connection. Returns the ids of the events that arrived. */
  private static List<String> idsUntilCut(Iterator<String> lines) {
    var ids = new ArrayList<String>();
    try {
      while (lines.hasNext()) {
        var line = lines.next();
        if (line.startsWith(ID)) {
          ids.add(line.substring(ID.length()));
        }
      }
    } catch (UncheckedIOException _) {
      return ids;
    }
    throw new AssertionError("The response ended cleanly, so the client was not cut");
  }

  @Test
  void droppedClientResumesWhereItWas() throws Exception {
    announce();
    var lines = connect(ACTIVITY);
    var connected = nextEvent(lines);
    var connectionId = json.readTree(value(connected, DATA)).get("connectionId").asString();
    var path = LabController.PATH + "/connections/" + connectionId + "/drop";

    assertThat(post(path, "").statusCode()).isEqualTo(204);
    assertThat(lines.hasNext()).isFalse();
    assertThat(post(path, "").statusCode()).isEqualTo(404);

    burst(2);
    var resumed = resume(value(connected, ID));

    assertThat(value(nextEvent(resumed), DATA)).contains("\"replayed\":2");
    assertThat(value(nextEvent(resumed), DATA)).isEqualTo("Burst event 1 of 2");
    assertThat(value(nextEvent(resumed), DATA)).isEqualTo("Burst event 2 of 2");
  }

  @Test
  void fastClientKeepsUpWithTheLargestBurst() throws Exception {
    var lines = connect(ACTIVITY);
    nextEvent(lines);

    burst(BurstRequest.MAX_COUNT);

    for (int i = 1; i <= BurstRequest.MAX_COUNT; i++) {
      assertThat(value(nextEvent(lines), DATA)).isEqualTo("Burst event " + i + " of 1000");
    }
  }

  @Test
  void slowClientIsCutByAMediumBurstAndCatchesUp() throws Exception {
    int count = 300;
    announce();
    var lines = connect(SLOW);
    var connectedId = value(nextEvent(lines), ID);

    burst(count);
    var received = idsUntilCut(lines);

    var lastId = received.isEmpty() ? connectedId : received.getLast();
    var resumed = resume(lastId);
    assertThat(value(nextEvent(resumed), DATA))
        .contains("\"replayed\":" + (count - received.size()));
    assertThat(value(nextEvent(resumed), DATA))
        .isEqualTo("Burst event " + (received.size() + 1) + " of 300");
  }

  @Test
  void slowClientIsCutByALargeBurstAndGetsAReset() throws Exception {
    announce();
    var lines = connect(SLOW);
    var connectedId = value(nextEvent(lines), ID);

    burst(BurstRequest.MAX_COUNT);
    var received = idsUntilCut(lines);

    var resumed = resume(received.isEmpty() ? connectedId : received.getLast());
    assertThat(value(nextEvent(resumed), DATA)).contains("\"replayed\":0");
    assertThat(value(nextEvent(resumed), DATA))
        .isEqualTo("{\"reason\":\"replay-window-exceeded\"}");
  }

  @Test
  void autoTrafficPlacesOrdersUntilItIsSwitchedOff() throws Exception {
    var path = LabController.PATH + "/auto-traffic";
    var lines = connect(ACTIVITY);
    nextEvent(lines);

    assertThat(post(path, "{\"enabled\":true}").statusCode()).isEqualTo(204);
    try {
      assertThat(value(nextEvent(lines), "event:")).isEqualTo("order-created");
    } finally {
      assertThat(post(path, "{\"enabled\":false}").statusCode()).isEqualTo(204);
    }
  }

  @ParameterizedTest
  @CsvSource(
      delimiter = '|',
      value = {
        "/burst | {\"count\":0}",
        "/burst | {\"count\":1001}",
        "/burst | {\"count\":1.5}",
        "/burst | {}",
        "/auto-traffic | {}",
        "/connections/not-a-uuid/drop | {}"
      })
  void invalidRequestIsRejected(String path, String body) throws Exception {
    assertProblem(post(LabController.PATH + path, body), 400);
  }

  @Test
  void unknownConnectionIsNotFound() throws Exception {
    var path = LabController.PATH + "/connections/" + UUID.randomUUID() + "/drop";

    assertProblem(post(path, ""), 404);
  }

  private static void assertProblem(HttpResponse<String> response, int status) {
    assertThat(response.statusCode()).isEqualTo(status);
    assertThat(response.headers().firstValue("Content-Type")).contains("application/problem+json");
  }
}
