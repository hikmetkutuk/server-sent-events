package com.hikmetkutuk.sse.app;

import static org.assertj.core.api.Assertions.assertThat;

import java.util.Map;
import org.junit.jupiter.api.Test;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.CsvSource;
import org.junit.jupiter.params.provider.ValueSource;
import org.springframework.boot.context.properties.EnableConfigurationProperties;
import org.springframework.boot.test.context.runner.ApplicationContextRunner;

class SsePropertiesTest {

  private static final Map<String, String> VALID =
      Map.of(
          "sse.slow-client-delay", "0s",
          "sse.instance", "app1",
          "sse.retry", "3s",
          "sse.heartbeat", "15s",
          "sse.mailbox-capacity", "8",
          "sse.activity-retention", "1",
          "sse.max-order-streams", "1",
          "sse.order-step", "1s");

  @EnableConfigurationProperties(SseProperties.class)
  static class Config {}

  private static ApplicationContextRunner runner() {
    return new ApplicationContextRunner()
        .withUserConfiguration(Config.class)
        .withPropertyValues(VALID.entrySet().stream().map(Object::toString).toArray(String[]::new));
  }

  @Test
  void bindsValidValues() {
    runner().run(context -> assertThat(context).hasSingleBean(SseProperties.class));
  }

  @ParameterizedTest
  @ValueSource(strings = {"8", "65536"})
  void mailboxCapacityLimitsAreValid(String value) {
    runner()
        .withPropertyValues("sse.mailbox-capacity=" + value)
        .run(context -> assertThat(context).hasNotFailed());
  }

  @ParameterizedTest
  @CsvSource({
    "sse.instance, ' '",
    "sse.retry, 0s",
    "sse.heartbeat, -1s",
    "sse.mailbox-capacity, 4",
    "sse.mailbox-capacity, 100",
    "sse.mailbox-capacity, 131072",
    "sse.activity-retention, 0",
    "sse.max-order-streams, 0",
    "sse.order-step, 0s",
    "sse.slow-client-delay, -1ms"
  })
  void invalidValueFailsTheStartup(String name, String value) {
    runner()
        .withPropertyValues(name + "=" + value)
        .run(context -> assertThat(context).getFailure().rootCause().hasMessageContaining(name));
  }

  @Test
  void missingValuesFailTheStartup() {
    new ApplicationContextRunner()
        .withUserConfiguration(Config.class)
        .withPropertyValues("sse.instance=app1")
        .run(context -> assertThat(context).hasFailed());
  }
}
