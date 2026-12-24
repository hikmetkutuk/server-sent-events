package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.ResetReason;
import java.time.Clock;
import java.time.Duration;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.List;
import java.util.Optional;

/** One in-memory stream: a ring buffer of the newest events plus its live mailboxes. */
final class MemoryStream {

  /** An order whose instance stopped is never delivered, so its stream needs a limit as well. */
  private static final Duration UNFINISHED_LIFETIME = Duration.ofHours(24);

  /** Time for clients to fetch the end of a finished stream. */
  private static final Duration FINISHED_LIFETIME = Duration.ofHours(1);

  private final int retention;
  private final Clock clock;
  private final MailboxGroup mailboxes;
  private final IdGenerator ids = new IdGenerator();
  private final Deque<StoredEvent> events = new ArrayDeque<>();

  MemoryStream(int retention, int mailboxCapacity, Clock clock) {
    this.retention = retention;
    this.clock = clock;
    this.mailboxes = new MailboxGroup(mailboxCapacity);
  }

  /** Stores and delivers under one lock, so every mailbox sees events in id order. */
  synchronized StoredEvent append(String eventName, String payload, boolean last) {
    var event = new StoredEvent(ids.next(clock.millis()), eventName, payload, last);
    events.addLast(event);
    if (events.size() > retention) {
      events.removeFirst();
    }
    mailboxes.deliver(event);
    return event;
  }

  synchronized Replay replayAfter(EventId lastId) {
    var fromLastId = events.stream().filter(event -> !lastId.isAfter(event.id())).toList();
    if (!fromLastId.isEmpty() && fromLastId.getFirst().id().equals(lastId)) {
      return new Replay.Resumed(fromLastId.subList(1, fromLastId.size()));
    }
    var oldest = events.peekFirst();
    var reason =
        oldest != null && oldest.id().isAfter(lastId)
            ? ResetReason.REPLAY_WINDOW_EXCEEDED
            : ResetReason.UNKNOWN_EVENT_ID;
    return new Replay.Lost(reason, events.peekLast());
  }

  synchronized List<StoredEvent> history() {
    return List.copyOf(events);
  }

  synchronized Optional<StoredEvent> latest() {
    return Optional.ofNullable(events.peekLast());
  }

  /** Counts from the first event, or from the last one once the stream is finished. */
  synchronized boolean isExpired() {
    var newest = events.peekLast();
    if (newest == null) {
      return false;
    }
    var start = newest.last() ? newest : events.getFirst();
    var lifetime = newest.last() ? FINISHED_LIFETIME : UNFINISHED_LIFETIME;
    return clock.millis() - start.id().millis() >= lifetime.toMillis();
  }

  Mailbox openMailbox() {
    return mailboxes.open();
  }

  int mailboxCount() {
    return mailboxes.size();
  }
}
