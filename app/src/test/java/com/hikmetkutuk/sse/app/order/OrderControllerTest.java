package com.hikmetkutuk.sse.app.order;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import com.hikmetkutuk.sse.app.metrics.LocalMetricsBoard;
import com.hikmetkutuk.sse.app.metrics.StreamMetrics;
import com.hikmetkutuk.sse.app.store.MemoryEventStore;
import com.hikmetkutuk.sse.app.stream.ConnectionRegistry;
import com.hikmetkutuk.sse.app.stream.EventStreamService;
import com.hikmetkutuk.sse.app.stream.SseExchange;
import io.micrometer.core.instrument.MeterRegistry;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.TestConfiguration;
import org.springframework.boot.webflux.test.autoconfigure.WebFluxTest;
import org.springframework.context.annotation.Bean;
import org.springframework.context.annotation.Import;
import org.springframework.http.HttpHeaders;
import org.springframework.http.HttpStatus;
import org.springframework.http.MediaType;
import org.springframework.test.web.reactive.server.WebTestClient;

/** Rejected requests, without a server. The store has room for a single order. */
@WebFluxTest(controllers = OrderController.class, properties = "sse.max-order-streams=1")
@Import({
  OrderService.class,
  MemoryRecentOrders.class,
  MemoryEventStore.class,
  EventSerializer.class,
  EventStreamService.class,
  ConnectionRegistry.class,
  SseExchange.class,
  StreamMetrics.class,
  LocalMetricsBoard.class
})
class OrderControllerTest {

  private static final String VALID = "{\"item\":\"Notebook\",\"quantity\":9}";

  private final WebTestClient client;

  OrderControllerTest(@Autowired WebTestClient client) {
    this.client = client;
  }

  /** The slice leaves out the configuration of the application. */
  @TestConfiguration(proxyBeanMethods = false)
  @EnableConfigurationProperties(SseProperties.class)
  static class SliceConfig {

    @Bean
    Clock clock() {
      return Clock.systemUTC();
    }

    @Bean
    MeterRegistry meterRegistry() {
      return new SimpleMeterRegistry();
    }
  }

  private WebTestClient.ResponseSpec place(String body) {
    return client
        .post()
        .uri(OrderController.PATH)
        .contentType(MediaType.APPLICATION_JSON)
        .bodyValue(body)
        .exchange();
  }

  private static WebTestClient.ResponseSpec assertProblem(
      WebTestClient.ResponseSpec response, HttpStatus status) {
    response
        .expectStatus()
        .isEqualTo(status)
        .expectHeader()
        .contentType(MediaType.APPLICATION_PROBLEM_JSON)
        .expectBody()
        .jsonPath("$.status")
        .isEqualTo(status.value());
    return response;
  }

  @ParameterizedTest
  @ValueSource(
      strings = {
        "{\"item\":\"Yacht\",\"quantity\":1}",
        "{\"quantity\":1}",
        "{\"item\":\"Notebook\",\"quantity\":0}",
        "{\"item\":\"Notebook\",\"quantity\":10}",
        "{\"item\":\"Notebook\",\"quantity\":9.9}",
        "{\"item\":\"Notebook\"}",
        "{\"item\":\"Notebook\",\"quantity\":\"many\"}",
        "{",
        ""
      })
  void invalidOrderIsRejected(String body) {
    assertProblem(place(body), HttpStatus.BAD_REQUEST);
  }

  /** The client only accepts events, but the error must not be written as one. */
  @Test
  void malformedOrderIdIsRejected() {
    var response =
        client
            .get()
            .uri(OrderController.PATH + "/not-a-uuid/events")
            .accept(MediaType.TEXT_EVENT_STREAM)
            .exchange();

    assertProblem(response, HttpStatus.BAD_REQUEST);
  }

  @Test
  void orderAboveTheLimitIsRejectedAndNotListed() {
    place(VALID).expectStatus().isCreated();

    assertProblem(place(VALID), HttpStatus.SERVICE_UNAVAILABLE)
        .expectHeader()
        .valueEquals(HttpHeaders.RETRY_AFTER, "60");

    client
        .get()
        .uri(OrderController.PATH)
        .exchange()
        .expectBodyList(Order.class)
        .value(listed -> assertThat(listed).hasSize(1));
  }
}
