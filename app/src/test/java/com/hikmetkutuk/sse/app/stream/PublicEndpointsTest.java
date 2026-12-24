package com.hikmetkutuk.sse.app.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.event.EventNames;
import com.hikmetkutuk.sse.app.store.EventStore;
import com.hikmetkutuk.sse.app.store.StreamKey;
import java.time.Duration;
import java.util.Map;
import java.util.Objects;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.NullSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.core.ParameterizedTypeReference;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.test.web.reactive.server.WebTestClient;
import reactor.core.publisher.Flux;
import reactor.test.StepVerifier;

/** Announcements and dashboard without the demo profile, where the lab is missing. */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT)
class PublicEndpointsTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(10);
  private static final ParameterizedTypeReference<ServerSentEvent<String>> EVENT =
      new ParameterizedTypeReference<>() {};

  private final EventStore store;
  private final WebTestClient client;

  PublicEndpointsTest(@Autowired EventStore store, @LocalServerPort int port) {
    this.store = store;
    this.client =
        WebTestClient.bindToServer()
            .baseUrl("http://localhost:" + port)
            .responseTimeout(TIMEOUT)
            .build();
  }

  private WebTestClient.ResponseSpec post(String path, Object body) {
    return client
        .post()
        .uri(path)
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(body)
        .exchange();
  }

  private WebTestClient.ResponseSpec announce(@Nullable String text) {
    return post(AnnouncementController.PATH, text == null ? Map.of() : Map.of("text", text));
  }

  private Flux<ServerSentEvent<String>> openDashboard() {
    return client
        .get()
        .uri("/api/stream/dashboard")
        .accept(MediaType.TEXT_EVENT_STREAM)
        .exchange()
        .expectStatus()
        .isOk()
        .returnResult(EVENT)
        .getResponseBody();
  }

  @ParameterizedTest
  @ValueSource(ints = {1, AnnouncementRequest.MAX_LENGTH})
  void announcementIsPublished(int length) {
    var text = "x".repeat(length);

    announce(text).expectStatus().isNoContent();

    var latest = Objects.requireNonNull(store.latest(StreamKey.ACTIVITY).block(TIMEOUT));
    assertThat(latest.eventName()).isEqualTo(EventNames.ANNOUNCEMENT);
    assertThat(latest.payload()).isEqualTo(text);
  }

  @ParameterizedTest
  @NullSource
  @ValueSource(strings = {"", " \n "})
  void blankAnnouncementIsRejected(@Nullable String text) {
    assertRejected(text);
  }

  @Test
  void tooLongAnnouncementIsRejected() {
    assertRejected("x".repeat(AnnouncementRequest.MAX_LENGTH + 1));
  }

  private void assertRejected(@Nullable String text) {
    announce(text)
        .expectStatus()
        .isBadRequest()
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON);
  }

  @Test
  void dashboardSendsCounters() {
    StepVerifier.create(openDashboard())
        .assertNext(event -> assertThat(event.event()).isEqualTo(EventNames.CONNECTED))
        .assertNext(event -> {
          assertThat(event.event()).isEqualTo(EventNames.METRICS);
          assertThat(event.data()).contains("\"instance\":\"local\"", "\"connections\":");
        })
        .thenCancel()
        .verify(TIMEOUT);
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "/api/lab/burst",
        "/api/lab/auto-traffic",
        "/api/lab/connections/00000000-0000-0000-0000-000000000001/drop"
      })
  void labIsMissing(String path) {
    var response = post(path, Map.of("count", 1, "enabled", true)).returnResult(Void.class);

    assertThat(response.getStatus()).isEqualTo(HttpStatus.NOT_FOUND);
  }
}
