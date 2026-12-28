package com.hikmetkutuk.sse.app.stream;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import com.hikmetkutuk.sse.app.event.ResetReason;
import com.hikmetkutuk.sse.app.event.SseEvent;
import com.hikmetkutuk.sse.app.metrics.MetricsBoard;
import com.hikmetkutuk.sse.app.metrics.StreamMetrics;
import com.hikmetkutuk.sse.app.store.EventStore;
import com.hikmetkutuk.sse.app.store.Mailbox;
import com.hikmetkutuk.sse.app.store.Replay;
import com.hikmetkutuk.sse.app.store.SlowClientException;
import com.hikmetkutuk.sse.app.store.StoredEvent;
import com.hikmetkutuk.sse.app.store.StreamKey;
import java.time.Duration;
import java.util.List;
import java.util.function.Function;
import org.jspecify.annotations.Nullable;
import org.springframework.http.codec.ServerSentEvent;
import org.springframework.stereotype.Service;
import org.springframework.util.StringUtils;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/** Opens SSE connections: resumable ones on the {@link EventStore}, and the dashboard. */
@Service
public class EventStreamService {

  static final Duration METRICS_INTERVAL = Duration.ofSeconds(2);

  private static final String DASHBOARD = "dashboard";

  private final EventStore store;
  private final EventSerializer serializer;
  private final ConnectionRegistry connections;
  private final StreamMetrics metrics;
  private final MetricsBoard board;
  private final SseProperties properties;

  public EventStreamService(
      EventStore store,
      EventSerializer serializer,
      ConnectionRegistry connections,
      StreamMetrics metrics,
      MetricsBoard board,
      SseProperties properties) {
    this.store = store;
    this.serializer = serializer;
    this.connections = connections;
    this.metrics = metrics;
    this.board = board;
    this.properties = properties;
  }

  /**
   * {@code connected}, then the missed events or a {@code reset}, then live events.
   *
   * <p>Without a last id, a broadcast stream starts with live events and a finite one at its
   * beginning. The response ends after the last event of a finite stream.
   */
  public Flux<ServerSentEvent<String>> open(StreamKey stream, @Nullable String lastEventId) {
    return connect(connection -> events(stream, lastEventId, connection));
  }

  /** {@code connected}, then the counters of each instance at every interval, starting at once. */
  public Flux<ServerSentEvent<String>> openDashboard() {
    return connect(connection -> {
      // At most one round waits for a client without demand. The next one is fresh again.
      var snapshots =
          Flux.interval(Duration.ZERO, METRICS_INTERVAL)
              .onBackpressureLatest()
              .concatMapIterable(_ -> board.current(), 1)
              .map(counters -> sse(counters).build());
      return Flux.just(connected(DASHBOARD, connection, 0).build()).concatWith(snapshots);
    });
  }

  /**
   * Like {@link #open}, but empty when the stream does not exist or the client has already seen its
   * end. Browsers reconnect after every end of a response, so they have to be told to stop.
   */
  public Mono<Flux<ServerSentEvent<String>>> openUnlessSeen(
      StreamKey stream, @Nullable String lastEventId) {
    return store
        .latest(stream)
        .filter(latest -> !(latest.last() && isId(lastEventId, latest.id())))
        .map(_ -> open(stream, lastEventId));
  }

  /** What every connection has: registration, heartbeat and an end from the server. */
  private Flux<ServerSentEvent<String>> connect(
      Function<Connection, Flux<ServerSentEvent<String>>> events) {
    return Flux.using(
        connections::open,
        connection ->
            Heartbeat.during(events.apply(connection), properties.heartbeat())
                .takeUntilOther(connection.completion()),
        connections::close);
  }

  private static boolean isId(@Nullable String text, EventId id) {
    return text != null && EventId.parse(text).filter(id::equals).isPresent();
  }

  /**
   * Opens the mailbox before reading history, so no event falls in between. One that shows up in
   * both is filtered out of the live part by its id. An overflow ends the replay as well.
   */
  private Flux<ServerSentEvent<String>> events(
      StreamKey stream, @Nullable String lastEventId, Connection connection) {
    return Flux.usingWhen(
            store.live(stream),
            mailbox ->
                startAfter(stream, lastEventId)
                    .flatMapMany(start -> render(stream, connection, start, mailbox))
                    .takeUntilOther(mailbox.overflow()),
            mailbox -> Mono.fromRunnable(mailbox::close))
        .doOnError(SlowClientException.class, _ -> metrics.connectionDropped());
  }

  private Mono<Start> startAfter(StreamKey stream, @Nullable String lastEventId) {
    if (!StringUtils.hasText(lastEventId)) {
      return stream.isFinite()
          ? store.history(stream).map(Start::fromBeginning)
          : store.latest(stream).map(Start::live).defaultIfEmpty(Start.live(null));
    }
    return EventId.parse(lastEventId)
        .map(id -> store.replayAfter(stream, id).map(replay -> Start.of(id, replay)))
        .orElseGet(() -> startAfterMalformedId(stream));
  }

  private Mono<Start> startAfterMalformedId(StreamKey stream) {
    return store
        .latest(stream)
        .map(latest -> Start.reset(ResetReason.MALFORMED_EVENT_ID, latest))
        .defaultIfEmpty(Start.reset(ResetReason.MALFORMED_EVENT_ID, null));
  }

  private Flux<ServerSentEvent<String>> render(
      StreamKey stream, Connection connection, Start start, Mailbox mailbox) {
    var first = connected(stream.type(), connection, start.missed().size());
    var connectedId = start.connectedId();
    if (connectedId != null) {
      first.id(connectedId.toString());
    }
    var preamble = Flux.just(first.build());
    var reset = start.reset();
    if (reset != null) {
      preamble = preamble.concatWithValues(sse(reset).id(start.resetId()).build());
    }
    if (start.ended()) {
      return preamble;
    }
    return preamble.concatWith(
        Flux.fromIterable(start.missed())
            .doOnNext(_ -> countReplayed(start))
            .concatWith(mailbox.events().filter(start::isNew))
            .takeUntil(StoredEvent::last)
            .doOnNext(_ -> metrics.eventSent())
            .map(EventStreamService::sse));
  }

  /** A first visit to a finite stream gets its history as well, but has not missed anything. */
  private void countReplayed(Start start) {
    if (start.resumed()) {
      metrics.eventReplayed();
    }
  }

  private ServerSentEvent.Builder<String> connected(
      String streamType, Connection connection, int replayed) {
    return sse(new SseEvent.Connected(properties.instance(), streamType, connection.id(), replayed))
        .retry(properties.retry());
  }

  private ServerSentEvent.Builder<String> sse(SseEvent event) {
    return ServerSentEvent.builder(serializer.serialize(event)).event(event.eventName());
  }

  private static ServerSentEvent<String> sse(StoredEvent event) {
    return ServerSentEvent.builder(event.payload())
        .id(event.id().toString())
        .event(event.eventName())
        .build();
  }

  /**
   * Where a connection starts.
   *
   * @param missed stored events to send before the live ones
   * @param resumed whether the client came back with an id that the stream still knows
   * @param position live events up to this id are already covered, null if there is no such id
   * @param ended whether the position is the end of the stream, so that nothing can follow
   */
  private record Start(
      SseEvent.@Nullable Reset reset,
      List<StoredEvent> missed,
      boolean resumed,
      @Nullable EventId position,
      boolean ended) {

    /** Only events after the newest one, for a client without an id. */
    static Start live(@Nullable StoredEvent latest) {
      return at(null, latest);
    }

    /** The whole stream, for a client without an id. */
    static Start fromBeginning(List<StoredEvent> history) {
      return new Start(
          null, history, false, history.isEmpty() ? null : history.getLast().id(), false);
    }

    static Start of(EventId lastId, Replay replay) {
      return switch (replay) {
        case Replay.Resumed(var missed) ->
            new Start(null, missed, true, missed.isEmpty() ? lastId : missed.getLast().id(), false);
        case Replay.Lost(var reason, var latest) -> reset(reason, latest);
      };
    }

    static Start reset(ResetReason reason, @Nullable StoredEvent latest) {
      return at(new SseEvent.Reset(reason), latest);
    }

    private static Start at(SseEvent.@Nullable Reset reset, @Nullable StoredEvent latest) {
      return latest == null
          ? new Start(reset, List.of(), false, null, false)
          : new Start(reset, List.of(), false, latest.id(), latest.last());
    }

    /**
     * Lets a client that drops before its first event resume. Null while missed events or a reset
     * follow: a client that drops before those must come back with its old id.
     */
    @Nullable EventId connectedId() {
      return reset == null && missed.isEmpty() ? position : null;
    }

    /**
     * A reset without an id would leave the stale one in the browser, which would then get a reset
     * on every reconnect. An empty id clears it.
     */
    String resetId() {
      return position == null ? "" : position.toString();
    }

    boolean isNew(StoredEvent event) {
      return position == null || event.id().isAfter(position);
    }
  }
}
