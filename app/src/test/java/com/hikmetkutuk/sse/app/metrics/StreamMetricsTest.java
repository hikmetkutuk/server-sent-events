package com.hikmetkutuk.sse.app.metrics;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.SseEvent;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import org.junit.jupiter.api.Test;

class StreamMetricsTest {

  private static final Duration SECOND = Duration.ofSeconds(1);

  private final SimpleMeterRegistry registry = new SimpleMeterRegistry();
  private final StreamMetrics metrics =
      new StreamMetrics(
          registry, new SseProperties("app1", SECOND, SECOND, 8, 1, 1, SECOND, Duration.ZERO));

  @Test
  void micrometerAndTheSnapshotAgree() {
    for (int i = 0; i < 4; i++) {
      metrics.connectionOpened();
      metrics.eventSent();
    }
    metrics.connectionClosed();
    metrics.eventReplayed();
    metrics.eventReplayed();
    metrics.connectionDropped();

    assertThat(metrics.snapshot()).isEqualTo(new SseEvent.Metrics("app1", 3, 4, 2, 1));
    assertThat(registry.get(StreamMetrics.CONNECTIONS).gauge().value()).isEqualTo(3);
    assertThat(registry.get(StreamMetrics.SENT).functionCounter().count()).isEqualTo(4);
    assertThat(registry.get(StreamMetrics.REPLAYED).functionCounter().count()).isEqualTo(2);
    assertThat(registry.get(StreamMetrics.DROPPED).functionCounter().count()).isEqualTo(1);
  }

  /** An id in a tag would create a new time series per order or connection. */
  @Test
  void metersHaveNoTags() {
    assertThat(registry.getMeters())
        .hasSize(4)
        .allSatisfy(meter -> assertThat(meter.getId().getTags()).isEmpty());
  }
}
