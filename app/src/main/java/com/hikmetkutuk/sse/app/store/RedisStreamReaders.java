package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.event.EventId;
import java.util.HashMap;
import java.util.Map;
import org.springframework.context.SmartLifecycle;
import org.springframework.data.redis.connection.ReactiveRedisConnectionFactory;
import reactor.core.Disposable;

/**
 * One reader per stream, shared by all connections of this instance. The number of Redis
 * connections therefore depends on the streams being watched, not on the clients.
 *
 * <p>Stays in the default lifecycle phase, which stops before the Redis connection factory.
 */
final class RedisStreamReaders implements SmartLifecycle {

  private final ReactiveRedisConnectionFactory connections;
  private final int mailboxCapacity;

  /** Guarded by {@code this}. */
  private final Map<StreamKey, RunningReader> readers = new HashMap<>();

  private volatile boolean running;

  RedisStreamReaders(ReactiveRedisConnectionFactory connections, int mailboxCapacity) {
    this.connections = connections;
    this.mailboxCapacity = mailboxCapacity;
  }

  /**
   * Starts a reader after {@code start} unless one is running. A running one may already be past
   * {@code start}. The history, which the caller reads next, covers those events.
   */
  synchronized Mailbox openMailbox(StreamKey stream, EventId start) {
    return readers.computeIfAbsent(stream, _ -> startReader(stream, start)).mailboxes().open();
  }

  synchronized int size() {
    return readers.size();
  }

  @Override
  public void start() {
    running = true;
  }

  @Override
  public synchronized void stop() {
    readers.values().forEach(reader -> reader.subscription().dispose());
    readers.clear();
    running = false;
  }

  @Override
  public boolean isRunning() {
    return running;
  }

  private RunningReader startReader(StreamKey stream, EventId start) {
    var mailboxes = new MailboxGroup(mailboxCapacity, () -> stopIfUnused(stream));
    var reader = new RedisStreamReader(connections, RedisStreamEntry.key(stream), start, mailboxes);
    return new RunningReader(mailboxes, reader.start());
  }

  /** The activity stream is kept: nearly every client needs it. */
  private synchronized void stopIfUnused(StreamKey stream) {
    var unused = readers.get(stream);
    // A new mailbox may have been opened since the last one closed.
    if (unused != null && stream.isFinite() && unused.mailboxes().size() == 0) {
      readers.remove(stream);
      unused.subscription().dispose();
    }
  }

  private record RunningReader(MailboxGroup mailboxes, Disposable subscription) {}
}
