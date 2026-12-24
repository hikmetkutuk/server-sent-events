package com.hikmetkutuk.sse.app.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.EventNames;
import com.hikmetkutuk.sse.app.event.ResetReason;
import java.time.Clock;
import java.time.Duration;
import java.time.Instant;
import java.time.ZoneOffset;
import java.util.ArrayList;
import java.util.List;
import java.util.concurrent.Callable;
import java.util.concurrent.CountDownLatch;
import java.util.concurrent.Executors;
import java.util.concurrent.Future;
import org.junit.jupiter.api.Test;
import reactor.test.StepVerifier;

class MemoryStreamTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final int RETENTION = 3;
  private static final int CAPACITY = 8;

  private final MemoryStream stream = newStream(CAPACITY);

  private static MemoryStream newStream(int capacity) {
    return new MemoryStream(
        RETENTION, capacity, Clock.fixed(Instant.ofEpochMilli(1_000), ZoneOffset.UTC));
  }

  private StoredEvent append(int number) {
    return stream.append(EventNames.ANNOUNCEMENT, Integer.toString(number), false);
  }

  private List<StoredEvent> appendMany(int count) {
    var events = new ArrayList<StoredEvent>();
    for (int i = 0; i < count; i++) {
      events.add(append(i));
    }
    return events;
  }

  @Test
  void replaysOnlyEventsAfterTheGivenId() {
    var events = appendMany(RETENTION);

    assertThat(stream.replayAfter(events.getFirst().id()))
        .isEqualTo(new Replay.Resumed(events.subList(1, RETENTION)));
    assertThat(stream.replayAfter(events.getLast().id())).isEqualTo(new Replay.Resumed(List.of()));
  }

  /**
   * Accepted limit: this client missed nothing, but its id is gone, so continuity cannot be proven.
   */
  @Test
  void lastTrimmedIdIsLost() {
    var events = appendMany(RETENTION + 1);

    assertThat(stream.replayAfter(events.getFirst().id()))
        .isEqualTo(new Replay.Lost(ResetReason.REPLAY_WINDOW_EXCEEDED, events.getLast()));
  }

  @Test
  void idAheadOfTheStreamIsUnknown() {
    var newest = append(1);

    assertThat(stream.replayAfter(new EventId(9_999, 0)))
        .isEqualTo(new Replay.Lost(ResetReason.UNKNOWN_EVENT_ID, newest));
  }

  @Test
  void anyIdIsUnknownOnAnEmptyStream() {
    assertThat(stream.replayAfter(new EventId(1, 0)))
        .isEqualTo(new Replay.Lost(ResetReason.UNKNOWN_EVENT_ID, null));
  }

  @Test
  void slowClientIsCutWithoutDrainingItsMailbox() {
    var mailbox = stream.openMailbox();

    StepVerifier.create(mailbox.events(), 0)
        .then(() -> appendMany(CAPACITY + 1))
        .expectError(SlowClientException.class)
        .verify(TIMEOUT);

    assertThat(stream.mailboxCount()).isZero();
  }

  @Test
  void fullMailboxIsNotCutYet() {
    var mailbox = stream.openMailbox();

    StepVerifier.create(mailbox.events(), 0)
        .then(() -> appendMany(CAPACITY))
        .thenRequest(CAPACITY)
        .expectNextCount(CAPACITY)
        .thenCancel()
        .verify(TIMEOUT);
  }

  @Test
  void slowClientDoesNotAffectOthers() {
    stream.openMailbox();
    var received = new ArrayList<StoredEvent>();
    var subscription = stream.openMailbox().events().subscribe(received::add);

    var sent = appendMany(CAPACITY + 1);

    assertThat(received).isEqualTo(sent);
    assertThat(stream.mailboxCount()).isOne();
    subscription.dispose();
  }

  @Test
  void concurrentAppendsReachTheMailboxInIdOrder() throws Exception {
    int threads = 8;
    int perThread = 200;
    var busy = newStream(2_048);
    var mailbox = busy.openMailbox();
    var start = new CountDownLatch(1);
    Callable<Void> writer =
        () -> {
          start.await();
          for (int i = 0; i < perThread; i++) {
            busy.append(EventNames.ANNOUNCEMENT, "x", false);
          }
          return null;
        };
    try (var executor = Executors.newFixedThreadPool(threads)) {
      var writers = new ArrayList<Future<Void>>();
      for (int i = 0; i < threads; i++) {
        writers.add(executor.submit(writer));
      }
      start.countDown();
      for (var pending : writers) {
        pending.get();
      }
    }

    var ids = mailbox.events().take(threads * (long) perThread).map(StoredEvent::id).collectList();

    assertThat(ids.block(TIMEOUT)).hasSize(threads * perThread).isSorted().doesNotHaveDuplicates();
  }
}
