package com.hikmetkutuk.sse.app.stream;

import com.hikmetkutuk.sse.app.SseProperties;
import java.time.Duration;
import java.util.Set;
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
  private final Set<Connection> connections = ConcurrentHashMap.newKeySet();
  private volatile boolean running;
  private volatile boolean stopping;

  public ConnectionRegistry(SseProperties properties) {
    this.retry = properties.retry();
  }

  /** Fails with {@link ServerStoppingException} during shutdown. */
  Connection open() {
    if (stopping) {
      throw new ServerStoppingException(retry);
    }
    var connection = new Connection();
    connections.add(connection);
    // stop() may have walked the set just before the add.
    if (stopping) {
      connection.complete();
    }
    return connection;
  }

  void close(Connection connection) {
    connections.remove(connection);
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
    connections.forEach(Connection::complete);
    running = false;
  }

  @Override
  public boolean isRunning() {
    return running;
  }
}
