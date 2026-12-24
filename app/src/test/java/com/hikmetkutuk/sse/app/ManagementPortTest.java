package com.hikmetkutuk.sse.app;

import static org.assertj.core.api.Assertions.assertThat;

import org.junit.jupiter.api.Test;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.test.web.server.LocalManagementPort;
import org.springframework.boot.test.web.server.LocalServerPort;
import org.springframework.http.HttpStatus;
import org.springframework.http.HttpStatusCode;
import org.springframework.test.web.reactive.server.WebTestClient;

/**
 * Actuator is not reachable on the public port.
 *
 * <p>The instance name gives this test a context of its own. A shared one can lose its management
 * server: it runs on Reactor Netty's global resources, which other tests dispose when they close an
 * application.
 */
@SpringBootTest(webEnvironment = WebEnvironment.RANDOM_PORT, properties = "sse.instance=management")
class ManagementPortTest {

  private static final String METRIC = "/actuator/metrics/sse.connections.open";

  private final WebTestClient application;
  private final WebTestClient management;

  ManagementPortTest(@LocalServerPort int port, @LocalManagementPort int managementPort) {
    this.application = clientFor("localhost", port);
    // Only listens on IPv4 loopback, while localhost may resolve to IPv6.
    this.management = clientFor("127.0.0.1", managementPort);
  }

  private static WebTestClient clientFor(String host, int port) {
    return WebTestClient.bindToServer().baseUrl("http://" + host + ":" + port).build();
  }

  private static HttpStatusCode status(WebTestClient client, String path) {
    return client.get().uri(path).exchange().returnResult(Void.class).getStatus();
  }

  @Test
  void metricsAreOnlyOnTheManagementPort() {
    assertThat(status(management, METRIC)).isEqualTo(HttpStatus.OK);
    assertThat(status(application, METRIC)).isEqualTo(HttpStatus.NOT_FOUND);
  }

  @Test
  void otherEndpointsAreNotExposed() {
    assertThat(status(management, "/actuator/env")).isEqualTo(HttpStatus.NOT_FOUND);
  }
}
