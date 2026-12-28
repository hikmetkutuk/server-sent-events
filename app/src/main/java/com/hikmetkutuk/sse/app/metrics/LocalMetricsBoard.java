package com.hikmetkutuk.sse.app.metrics;

import com.hikmetkutuk.sse.app.event.SseEvent;
import java.util.List;
import org.springframework.boot.autoconfigure.condition.ConditionalOnProperty;
import org.springframework.stereotype.Component;

/** Knows only this instance. */
@Component
@ConditionalOnProperty(name = "sse.store", havingValue = "memory")
public class LocalMetricsBoard implements MetricsBoard {

  private final StreamMetrics metrics;

  public LocalMetricsBoard(StreamMetrics metrics) {
    this.metrics = metrics;
  }

  @Override
  public List<SseEvent.Metrics> current() {
    return List.of(metrics.snapshot());
  }
}
