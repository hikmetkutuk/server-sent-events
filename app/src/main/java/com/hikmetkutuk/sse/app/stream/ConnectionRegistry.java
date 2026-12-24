package com.hikmetkutuk.sse.app.stream;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.metrics.StreamMetrics;
import java.time.Duration;
import java.util.Map;
import java.util.Optional;
import java.util.UUID;
import java.util.concurrent.ConcurrentHashMap;
import org.springframework.context.SmartLifecycle;
import org.springframework.stereotype.Component;

/**
 * Open connections of this instance. Streams never end on their own, so a graceful shutdown would
 * wait for them until it times out. This bean stays in the default phase, which stops before the
 * web server's graceful shutdown, and ends them first.
 */
@Component
public class ConnectionRegistry implements SmartLifecycle {

  private final Duration retry;
  private final StreamMetrics metrics;
  private final Map<UUID, Connection> connections = new ConcurrentHashMap<>();
  private volatile boolean running;
  private volatile boolean stopping;

  public ConnectionRegistry(SseProperties properties, StreamMetrics metrics) {
    this.retry = properties.retry();
    this.metrics = metrics;
  }

  /** Fails with {@link ServerStoppingException} during shutdown. */
  Connection open() {
    if (stopping) {
      throw new ServerStoppingException(retry);
    }
    var connection = new Connection();
    connections.put(connection.id(), connection);
    metrics.connectionOpened();
    // stop() may have walked the map just before the put.
    if (stopping) {
      connection.complete();
    }
    return connection;
  }

  void close(Connection connection) {
    if (connections.remove(connection.id()) != null) {
      metrics.connectionClosed();
    }
  }

  /**
   * Ends the response of one connection, as a failing server or proxy would. The client reconnects
   * and resumes. False when this instance has no such connection.
   */
  public boolean drop(UUID connectionId) {
    var found = Optional.ofNullable(connections.get(connectionId));
    found.ifPresent(Connection::complete);
    return found.isPresent();
  }

  int size() {
    return connections.size();
  }

  @Override
  public void start() {
    stopping = false;
    running = true;
  }

  @Override
  public void stop() {
    stopping = true;
    connections.values().forEach(Connection::complete);
    running = false;
  }

  @Override
  public boolean isRunning() {
    return running;
  }
}
