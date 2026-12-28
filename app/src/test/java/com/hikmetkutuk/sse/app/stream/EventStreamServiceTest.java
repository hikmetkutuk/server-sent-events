package com.hikmetkutuk.sse.app.stream;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.EventNames;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import com.hikmetkutuk.sse.app.event.PublishedEvent;
import com.hikmetkutuk.sse.app.event.PublishedEvent.Announcement;
import com.hikmetkutuk.sse.app.event.SseEvent.Metrics;
import com.hikmetkutuk.sse.app.metrics.LocalMetricsBoard;
import com.hikmetkutuk.sse.app.metrics.MetricsBoard;
import com.hikmetkutuk.sse.app.metrics.StreamMetrics;
import com.hikmetkutuk.sse.app.store.EventStore;
import com.hikmetkutuk.sse.app.store.Mailbox;
import com.hikmetkutuk.sse.app.store.MemoryEventStore;
import com.hikmetkutuk.sse.app.store.Replay;
import com.hikmetkutuk.sse.app.store.SlowClientException;
import com.hikmetkutuk.sse.app.store.StoredEvent;
import com.hikmetkutuk.sse.app.store.StreamKey;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Clock;
import java.time.Duration;
import java.util.List;
import java.util.Objects;
import java.util.concurrent.atomic.AtomicReference;
import java.util.function.Consumer;
import org.jspecify.annotations.Nullable;
import org.junit.jupiter.api.Test;
import org.springframework.http.codec.ServerSentEvent;
import reactor.core.publisher.Mono;
import reactor.test.StepVerifier;
import tools.jackson.databind.json.JsonMapper;

class EventStreamServiceTest {

  private static final Duration TIMEOUT = Duration.ofSeconds(5);
  private static final Duration RETRY = Duration.ofSeconds(3);
  private static final int RETENTION = 3;
  private static final int CAPACITY = 8;
  private static final String MISSED = "missed";

  private final SseProperties properties =
      new SseProperties(
          "app1", RETRY, Duration.ofSeconds(15), CAPACITY, RETENTION, 100, RETRY, Duration.ZERO);
  private final EventSerializer serializer = new EventSerializer(JsonMapper.builder().build());
  private final EventStore store = new MemoryEventStore(properties, serializer, Clock.systemUTC());
  private final StreamMetrics metrics = new StreamMetrics(new SimpleMeterRegistry(), properties);
  private final ConnectionRegistry connections = new ConnectionRegistry(properties, metrics);

  private EventStreamService newService(EventStore eventStore) {
    return newService(eventStore, new LocalMetricsBoard(metrics));
  }

  private EventStreamService newService(EventStore eventStore, MetricsBoard board) {
    return new EventStreamService(eventStore, serializer, connections, metrics, board, properties);
  }

  private String append(String text) {
    var stored = store.append(StreamKey.ACTIVITY, new Announcement(text)).block(TIMEOUT);
    return Objects.requireNonNull(stored).id().toString();
  }

  /** Verifies that {@code connected} comes first and announces the given number of replays. */
  private StepVerifier.Step<ServerSentEvent<String>> connect(
      EventStore eventStore, @Nullable String lastEventId, int replayed) {
    return connect(eventStore, lastEventId, replayed, event -> assertThat(event.id()).isNull());
  }

  private StepVerifier.Step<ServerSentEvent<String>> connect(
      EventStore eventStore,
      @Nullable String lastEventId,
      int replayed,
      Consumer<ServerSentEvent<String>> connectedCheck) {
    var streams = newService(eventStore);
    return StepVerifier.create(streams.open(StreamKey.ACTIVITY, lastEventId))
        .assertNext(event -> {
          assertThat(event.event()).isEqualTo(EventNames.CONNECTED);
          connectedCheck.accept(event);
          assertThat(event.retry()).isEqualTo(RETRY);
          assertThat(event.data())
              .startsWith("{\"instance\":\"app1\",\"stream\":\"activity\",\"connectionId\":")
              .endsWith("\"replayed\":" + replayed + "}");
        });
  }

  private StepVerifier.Step<ServerSentEvent<String>> connect(
      @Nullable String lastEventId, int replayed) {
    return connect(store, lastEventId, replayed);
  }

  private static void assertReset(ServerSentEvent<String> event, String reason, String id) {
    assertThat(event.event()).isEqualTo(EventNames.RESET);
    assertThat(event.data()).isEqualTo("{\"reason\":\"" + reason + "\"}");
    assertThat(event.id()).isEqualTo(id);
  }

  private static void assertText(ServerSentEvent<String> event, String text) {
    assertThat(event.event()).isEqualTo(EventNames.ANNOUNCEMENT);
    assertThat(event.data()).isEqualTo(text);
    assertThat(event.id()).isNotBlank();
  }

  @Test
  void withoutAnIdOnlyLiveEventsArrive() {
    var newest = append("before");

    connect(store, null, 0, event -> assertThat(event.id()).isEqualTo(newest))
        .then(() -> append("after"))
        .assertNext(event -> assertText(event, "after"))
        .thenCancel()
        .verify(TIMEOUT);
  }

  /** Its id comes from {@code connected}, as it left before the first event with one. */
  @Test
  void newClientThatDropsBeforeTheFirstEventResumes() {
    append("before");
    var connectedId = new AtomicReference<@Nullable String>();

    connect(store, null, 0, event -> connectedId.set(event.id())).thenCancel().verify(TIMEOUT);
    append("while away");

    connect(connectedId.get(), 1)
        .assertNext(event -> assertText(event, "while away"))
        .thenCancel()
        .verify(TIMEOUT);
  }

  /** The mailbox already holds the event that {@code connected} announces as covered. */
  @Test
  void newClientOnlyGetsEventsAfterTheConnectedId() {
    var racing = new AppendBeforeReplay(store, new Announcement("covered"));

    connect(racing, null, 0, event -> assertThat(event.id()).isNotBlank())
        .then(() -> append("live"))
        .assertNext(event -> assertText(event, "live"))
        .thenCancel()
        .verify(TIMEOUT);
  }

  @Test
  void upToDateClientKeepsItsId() {
    var seen = append("seen");

    connect(store, seen, 0, event -> assertThat(event.id()).isEqualTo(seen))
        .thenCancel()
        .verify(TIMEOUT);
  }

  @Test
  void connectedHasNoIdOnAnEmptyStream() {
    connect(null, 0)
        .then(() -> append("first"))
        .assertNext(event -> assertText(event, "first"))
        .thenCancel()
        .verify(TIMEOUT);
  }

  @Test
  void resumesWithMissedEventsThenLive() {
    var seen = append("seen");
    append(MISSED);

    connect(seen, 1)
        .assertNext(event -> assertText(event, MISSED))
        .then(() -> append("live"))
        .assertNext(event -> assertText(event, "live"))
        .thenCancel()
        .verify(TIMEOUT);
  }

  @Test
  void eventInBothHistoryAndMailboxIsSentOnce() {
    var seen = append("seen");
    var racing = new AppendBeforeReplay(store, new Announcement("both"));

    connect(racing, seen, 1)
        .assertNext(event -> assertText(event, "both"))
        .then(() -> append("next"))
        .assertNext(event -> assertText(event, "next"))
        .thenCancel()
        .verify(TIMEOUT);
  }

  @Test
  void trimmedIdGetsAResetAndTheResetIdResumesNormally() {
    var tooOld = append("old");
    var newest = "";
    for (int i = 0; i <= RETENTION; i++) {
      newest = append("filler " + i);
    }
    var resetId = newest;

    connect(tooOld, 0)
        .assertNext(event -> assertReset(event, "replay-window-exceeded", resetId))
        .then(() -> append("live"))
        .assertNext(event -> assertText(event, "live"))
        .thenCancel()
        .verify(TIMEOUT);
    connect(resetId, 1).assertNext(event -> assertText(event, "live")).thenCancel().verify(TIMEOUT);
  }

  @Test
  void malformedIdGetsAResetWithTheNewestId() {
    var newest = append("newest");

    connect("not-an-id", 0)
        .assertNext(event -> assertReset(event, "malformed-event-id", newest))
        .thenCancel()
        .verify(TIMEOUT);
  }

  @Test
  void resetOnAnEmptyStreamClearsTheClientId() {
    connect("not-an-id", 0)
        .assertNext(event -> assertReset(event, "malformed-event-id", ""))
        .then(() -> append("live"))
        .assertNext(event -> assertText(event, "live"))
        .thenCancel()
        .verify(TIMEOUT);
    assertThat(connections.size()).isZero();
  }

  /** Events up to the reset id are covered by the reset, also when they wait in the mailbox. */
  @Test
  void eventCoveredByTheResetIsNotSent() {
    var tooOld = append("old");
    for (int i = 0; i <= RETENTION; i++) {
      append("filler " + i);
    }
    var racing = new AppendBeforeReplay(store, new Announcement("covered"));

    connect(racing, tooOld, 0)
        .assertNext(event -> assertThat(event.event()).isEqualTo(EventNames.RESET))
        .then(() -> append("live"))
        .assertNext(event -> assertText(event, "live"))
        .thenCancel()
        .verify(TIMEOUT);
  }

  /**
   * The client only takes {@code connected}. The heartbeat merge reads one event ahead, so the
   * second missed event keeps the replay unfinished and nobody reads the mailbox yet.
   */
  @Test
  void clientThatStallsDuringTheReplayIsCut() {
    var seen = append("seen");
    append("missed 1");
    append("missed 2");
    var streams = newService(store);

    StepVerifier.create(streams.open(StreamKey.ACTIVITY, seen), 1)
        .expectNextCount(1)
        .then(() -> {
          for (int i = 0; i <= CAPACITY; i++) {
            append("live " + i);
          }
        })
        .expectError(SlowClientException.class)
        .verify(TIMEOUT);

    assertThat(connections.size()).isZero();
    var counted = metrics.snapshot();
    assertThat(counted.dropped()).isOne();
    assertThat(counted.connections()).isZero();
  }

  @Test
  void countsStoredEventsAndTellsReplayedOnesApart() {
    var seen = append("seen");
    append(MISSED);

    connect(seen, 1)
        .expectNextCount(1)
        .then(() -> append("live"))
        .expectNextCount(1)
        .then(() -> assertThat(metrics.snapshot()).isEqualTo(new Metrics("app1", 1, 2, 1, 0)))
        .thenCancel()
        .verify(TIMEOUT);

    assertThat(metrics.snapshot()).isEqualTo(new Metrics("app1", 0, 2, 1, 0));
  }

  @Test
  void dashboardStartsWithASnapshotAndRepeatsIt() {
    var streams = newService(store);
    var almost = EventStreamService.METRICS_INTERVAL.minusMillis(1);

    StepVerifier.withVirtualTime(streams::openDashboard)
        .assertNext(event -> {
          assertThat(event.event()).isEqualTo(EventNames.CONNECTED);
          assertThat(event.id()).isNull();
          assertThat(event.data()).contains("\"stream\":\"dashboard\"", "\"replayed\":0");
        })
        .assertNext(event -> assertMetrics(event, 0))
        .then(metrics::eventSent)
        .expectNoEvent(almost)
        .thenAwait(Duration.ofMillis(1))
        .assertNext(event -> assertMetrics(event, 1))
        .thenCancel()
        .verify(TIMEOUT);
    assertThat(connections.size()).isZero();
  }

  @Test
  void dashboardSendsTheCountersOfEachInstance() {
    var other = new Metrics("app2", 7, 0, 0, 0);
    var streams = newService(store, () -> List.of(metrics.snapshot(), other));

    StepVerifier.create(streams.openDashboard().skip(1).take(2))
        .assertNext(event -> assertMetrics(event, 0))
        .assertNext(event -> assertThat(event.data()).isEqualTo(serializer.serialize(other)))
        .expectComplete()
        .verify(TIMEOUT);
  }

  private static void assertMetrics(ServerSentEvent<String> event, int sent) {
    assertThat(event.event()).isEqualTo(EventNames.METRICS);
    assertThat(event.id()).isNull();
    assertThat(event.data())
        .isEqualTo(
            "{\"instance\":\"app1\",\"connections\":1,\"sent\":"
                + sent
                + ",\"replayed\":0,\"dropped\":0}");
  }

  /** The delay sits behind the mailbox, so the cut must not wait for it either. */
  @Test
  void slowedDownClientIsCutAtOnce() {
    var streams = newService(store);
    var slow = SseExchange.slowDown(streams.open(StreamKey.ACTIVITY, null), Duration.ofMillis(200));

    StepVerifier.create(slow)
        .expectNextCount(1)
        .then(() -> {
          for (int i = 0; i < CAPACITY * 2; i++) {
            append("live " + i);
          }
        })
        .expectError(SlowClientException.class)
        .verify(Duration.ofSeconds(1));

    assertThat(metrics.snapshot().dropped()).isOne();
  }

  /** An event lands between opening the mailbox and reading history, as can happen with Redis. */
  private record AppendBeforeReplay(EventStore delegate, PublishedEvent event)
      implements EventStore {

    @Override
    public Mono<StoredEvent> append(StreamKey stream, PublishedEvent published) {
      return delegate.append(stream, published);
    }

    @Override
    public Mono<Replay> replayAfter(StreamKey stream, EventId lastId) {
      return delegate.append(stream, event).then(delegate.replayAfter(stream, lastId));
    }

    @Override
    public Mono<StoredEvent> latest(StreamKey stream) {
      return delegate.append(stream, event).then(delegate.latest(stream));
    }

    @Override
    public Mono<List<StoredEvent>> history(StreamKey stream) {
      return delegate.append(stream, event).then(delegate.history(stream));
    }

    @Override
    public Mono<Mailbox> live(StreamKey stream) {
      return delegate.live(stream);
    }
  }
}
