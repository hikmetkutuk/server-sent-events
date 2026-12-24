package com.hikmetkutuk.sse.app.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.event.OrderStatus;
import java.io.IOException;
import java.net.URI;
import java.net.http.HttpClient;
import java.net.http.HttpRequest;
import java.net.http.HttpResponse;
import java.util.List;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.api.Timeout;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import tools.jackson.databind.JsonNode;
import tools.jackson.databind.json.JsonMapper;

/**
 * Orders over a real connection, with short steps. {@link OrderControllerTest} covers the errors.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "sse.order-step=100ms")
@Timeout(60)
class OrderEndpointsTest {

  private static final String ORDER_ID = "orderId";
  private static final String STATUS = "status";
  private static final String VALID = "{\"item\":\"Desk lamp\",\"quantity\":9}";

  private final HttpClient http = HttpClient.newHttpClient();
  private final JsonMapper json;
  private final int port;

  OrderEndpointsTest(@Autowired JsonMapper json, @LocalServerPort int port) {
    this.json = json;
    this.port = port;
  }

  @AfterEach
  void disconnect() {
    http.shutdownNow();
  }

  private HttpRequest.Builder request(String path) {
    return HttpRequest.newBuilder(URI.create("http://localhost:" + port + path));
  }

  private HttpResponse<String> send(HttpRequest.Builder request)
      throws IOException, InterruptedException {
    return http.send(request.build(), HttpResponse.BodyHandlers.ofString());
  }

  private HttpResponse<String> place() throws IOException, InterruptedException {
    return send(
        request(OrderController.PATH)
            .header("Content-Type", "application/json")
            .POST(HttpRequest.BodyPublishers.ofString(VALID)));
  }

  /** Returns when the server ends the response. */
  private HttpResponse<String> events(String path, String... headers)
      throws IOException, InterruptedException {
    var request = request(path).header("Accept", "text/event-stream");
    if (headers.length > 0) {
      request.headers(headers);
    }
    return send(request);
  }

  private static List<String> values(HttpResponse<String> response, String field) {
    return response
        .body()
        .lines()
        .filter(line -> line.startsWith(field))
        .map(line -> line.substring(field.length()))
        .toList();
  }

  private JsonNode read(HttpResponse<String> response) {
    return json.readTree(response.body());
  }

  @Test
  void orderCanBeFollowedToItsEndAndThenThereIsNothingLeft() throws Exception {
    var placed = place();
    var order = read(placed);
    var path = placed.headers().firstValue("Location").orElseThrow();

    assertThat(placed.statusCode()).isEqualTo(201);
    assertThat(order.propertyNames())
        .containsExactlyInAnyOrder(
            ORDER_ID, "item", "quantity", STATUS, "createdAt", "publishedBy");
    assertThat(order.get(STATUS).asString()).isEqualTo("CREATED");
    assertThat(path).isEqualTo("/api/orders/" + order.get(ORDER_ID).asString() + "/events");

    var followed = events(path);

    assertThat(followed.statusCode()).isEqualTo(200);
    assertThat(followed.headers().firstValue("X-Accel-Buffering")).contains("no");
    var statuses =
        values(followed, "data:").stream()
            .skip(1)
            .map(data -> json.readTree(data).get(STATUS).asString())
            .toList();
    assertThat(statuses)
        .containsExactlyElementsOf(Stream.of(OrderStatus.values()).map(Enum::name).toList());

    var lastId = values(followed, "id:").getLast();
    for (var reconnect :
        List.of(events(path, "Last-Event-ID", lastId), events(path + "?lastEventId=" + lastId))) {
      assertThat(reconnect.statusCode()).isEqualTo(204);
      assertThat(reconnect.body()).isEmpty();
    }
  }

  @Test
  void newestOrderIsListedFirst() throws Exception {
    place();
    var newest = read(place()).get(ORDER_ID);

    var listed = read(send(request(OrderController.PATH)));

    assertThat(listed.isArray()).isTrue();
    assertThat(listed.get(0).get(ORDER_ID)).isEqualTo(newest);
  }

  @Test
  void unknownOrderHasNoEvents() throws Exception {
    assertThat(events("/api/orders/" + UUID.randomUUID() + "/events").statusCode()).isEqualTo(204);
  }
}
