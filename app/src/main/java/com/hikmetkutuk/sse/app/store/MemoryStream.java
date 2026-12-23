package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.ResetReason;
import java.time.Clock;
import java.util.ArrayDeque;
import java.util.Deque;
import java.util.Optional;

/** One in-memory stream: a ring buffer of the newest events plus its live mailboxes. */
final class MemoryStream {

  private final int retention;
  private final Clock clock;
  private final MailboxGroup mailboxes;
  private final IdGenerator ids = new IdGenerator();
  private final Deque<StoredEvent> history = new ArrayDeque<>();

  MemoryStream(int retention, int mailboxCapacity, Clock clock) {
    this.retention = retention;
    this.clock = clock;
    this.mailboxes = new MailboxGroup(mailboxCapacity);
  }

  /** Stores and delivers under one lock, so every mailbox sees events in id order. */
  synchronized StoredEvent append(String eventName, String payload) {
    var event = new StoredEvent(ids.next(clock.millis()), eventName, payload);
    history.addLast(event);
    if (history.size() > retention) {
      history.removeFirst();
    }
    mailboxes.deliver(event);
    return event;
  }

  synchronized Replay replayAfter(EventId lastId) {
    var fromLastId = history.stream().filter(event -> !lastId.isAfter(event.id())).toList();
    if (!fromLastId.isEmpty() && fromLastId.getFirst().id().equals(lastId)) {
      return new Replay.Resumed(fromLastId.subList(1, fromLastId.size()));
    }
    var oldest = history.peekFirst();
    var reason =
        oldest != null && oldest.id().isAfter(lastId)
            ? ResetReason.REPLAY_WINDOW_EXCEEDED
            : ResetReason.UNKNOWN_EVENT_ID;
    return new Replay.Lost(reason, latestId().orElse(null));
  }

  synchronized Optional<EventId> latestId() {
    return Optional.ofNullable(history.peekLast()).map(StoredEvent::id);
  }

  Mailbox openMailbox() {
    return mailboxes.open();
  }

  int mailboxCount() {
    return mailboxes.size();
  }
}
