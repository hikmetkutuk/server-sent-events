package com.hikmetkutuk.sse.app.metrics;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.SseEvent;
import io.micrometer.core.instrument.FunctionCounter;
import io.micrometer.core.instrument.Gauge;
import io.micrometer.core.instrument.MeterRegistry;
import java.util.concurrent.atomic.LongAdder;
import org.springframework.stereotype.Component;

/**
 * Counts connections and events. Micrometer reads the same numbers as the dashboard. The meters
 * have no tags: ids of orders or connections would create a new time series for each one.
 */
@Component
public class StreamMetrics {

  static final String CONNECTIONS = "sse.connections.open";
  static final String SENT = "sse.events.sent";
  static final String REPLAYED = "sse.events.replayed";
  static final String DROPPED = "sse.connections.dropped";

  private final String instance;
  private final LongAdder openConnections = new LongAdder();
  private final LongAdder sentEvents = new LongAdder();
  private final LongAdder replayedEvents = new LongAdder();
  private final LongAdder droppedConnections = new LongAdder();

  public StreamMetrics(MeterRegistry registry, SseProperties properties) {
    this.instance = properties.instance();
    Gauge.builder(CONNECTIONS, openConnections, LongAdder::doubleValue)
        .description("Open SSE connections")
        .register(registry);
    counter(registry, SENT, sentEvents, "Stored events sent to clients, including replayed ones");
    counter(registry, REPLAYED, replayedEvents, "Missed events sent to clients that came back");
    counter(
        registry, DROPPED, droppedConnections, "Connections cut because the client was too slow");
  }

  private static void counter(
      MeterRegistry registry, String name, LongAdder value, String description) {
    FunctionCounter.builder(name, value, LongAdder::doubleValue)
        .description(description)
        .register(registry);
  }

  public void connectionOpened() {
    openConnections.increment();
  }

  public void connectionClosed() {
    openConnections.decrement();
  }

  /** The client was too slow. A connection dropped from the lab panel does not count. */
  public void connectionDropped() {
    droppedConnections.increment();
  }

  public void eventSent() {
    sentEvents.increment();
  }

  public void eventReplayed() {
    replayedEvents.increment();
  }

  public SseEvent.Metrics snapshot() {
    return new SseEvent.Metrics(
        instance,
        openConnections.sum(),
        sentEvents.sum(),
        replayedEvents.sum(),
        droppedConnections.sum());
  }
}
