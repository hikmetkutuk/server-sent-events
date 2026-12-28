package com.hikmetkutuk.sse.app.store;

import static org.assertj.core.api.Assertions.assertThat;

import com.hikmetkutuk.sse.app.SseProperties;
import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.EventNames;
import com.hikmetkutuk.sse.app.event.EventSerializer;
import com.hikmetkutuk.sse.app.event.OrderStatus;
import com.hikmetkutuk.sse.app.event.PublishedEvent;
import com.hikmetkutuk.sse.app.event.PublishedEvent.Announcement;
import com.hikmetkutuk.sse.app.event.PublishedEvent.OrderStatusChanged;
import com.hikmetkutuk.sse.app.event.ResetReason;
import com.hikmetkutuk.sse.app.metrics.LocalMetricsBoard;
import com.hikmetkutuk.sse.app.metrics.StreamMetrics;
import com.hikmetkutuk.sse.app.stream.ConnectionRegistry;
import com.hikmetkutuk.sse.app.stream.EventStreamService;
import io.lettuce.core.ClientOptions.DisconnectedBehavior;
import io.micrometer.core.instrument.simple.SimpleMeterRegistry;
import java.time.Duration;
import java.time.Instant;
import java.util.List;
import java.util.Objects;
import java.util.UUID;
import java.util.concurrent.TimeUnit;
import java.util.stream.IntStream;
import java.util.stream.Stream;
import org.junit.jupiter.api.AfterEach;
import org.junit.jupiter.api.BeforeEach;
import org.junit.jupiter.api.Test;
import org.springframework.beans.factory.annotation.Autowired;
import org.springframework.boot.test.context.SpringBootTest;
import org.springframework.boot.test.context.SpringBootTest.WebEnvironment;
import org.springframework.boot.testcontainers.service.connection.ServiceConnection;
import org.springframework.data.redis.connection.lettuce.LettuceConnectionFactory;
import org.springframework.data.redis.core.ReactiveStringRedisTemplate;
import org.springframework.http.codec.ServerSentEvent;
import org.testcontainers.containers.GenericContainer;
import org.testcontainers.junit.jupiter.Container;
import org.testcontainers.junit.jupiter.Testcontainers;
import reactor.test.StepVerifier;
import reactor.util.retry.Retry;

/** Two stores on one Redis stand for two instances of the application. */
@Testcontainers
@SpringBootTest(
    webEnvironment = WebEnvironment.RANDOM_PORT,
    properties = {"sse.store=redis", "sse.activity-retention=3", "management.server.port=0"})
class RedisEventStoreTest {

  private static final int REDIS_PORT = 6379;

  @SuppressWarnings("resource") // The Testcontainers extension stops the container.
  @Container
  @ServiceConnection(name = "redis")
  private static final GenericContainer<?> REDIS =
      new GenericContainer<>("redis:8.12.2-alpine").withExposedPorts(REDIS_PORT);

  private static final Duration TIMEOUT = Duration.ofSeconds(15);
  private static final String ACTIVITY_KEY = "sse:activity";

  private final ReactiveStringRedisTemplate redis;
  private final EventSerializer serializer;
  private final SseProperties properties;
  private final EventStore configured;
  private final LettuceConnectionFactory connections;
  private final RedisStreamReaders readers1;
  private final RedisStreamReaders readers2;
  private final RedisEventStore app1;
  private final RedisEventStore app2;

  @Autowired
  RedisEventStoreTest(
      ReactiveStringRedisTemplate redis,
      LettuceConnectionFactory connections,
      EventSerializer serializer,
      SseProperties properties,
      EventStore configured) {
    this.redis = redis;
    this.serializer = serializer;
    this.properties = properties;
    this.configured = configured;
    this.connections = connections;
    this.readers1 = new RedisStreamReaders(connections, properties.mailboxCapacity());
    this.readers2 = new RedisStreamReaders(connections, properties.mailboxCapacity());
    this.app1 = new RedisEventStore(redis, readers1, serializer, properties);
    this.app2 = new RedisEventStore(redis, readers2, serializer, properties);
  }

  @BeforeEach
  void removeAllStreams() {
    redis.execute(connection -> connection.serverCommands().flushAll()).blockLast(TIMEOUT);
  }

  @AfterEach
  void stopReaders() {
    readers1.stop();
    readers2.stop();
  }

  private static StoredEvent append(EventStore store, StreamKey stream, PublishedEvent event) {
    return Objects.requireNonNull(store.append(stream, event).block(TIMEOUT));
  }

  private static StoredEvent announce(EventStore store, String text) {
    return append(store, StreamKey.ACTIVITY, new Announcement(text));
  }

  private static List<StoredEvent> announceMany(EventStore store, int count) {
    return IntStream.range(0, count)
        .mapToObj(number -> announce(store, "event " + number))
        .toList();
  }

  private static PublishedEvent status(OrderStatus status) {
    return new OrderStatusChanged(new UUID(0, 1), status, Instant.EPOCH, "test");
  }

  private static StreamKey newOrder() {
    return StreamKey.order(UUID.randomUUID());
  }

  private static Mailbox openMailbox(EventStore store, StreamKey stream) {
    return Objects.requireNonNull(store.live(stream).block(TIMEOUT));
  }

  private static List<StoredEvent> receive(Mailbox mailbox, int count) {
    return Objects.requireNonNull(mailbox.events().take(count).collectList().block(TIMEOUT));
  }

  private Duration lifetime(StreamKey stream) {
    return Objects.requireNonNull(redis.getExpire(RedisStreamEntry.key(stream)).block(TIMEOUT));
  }

  private void trimActivityToTwoEvents() {
    redis.opsForStream().trim(ACTIVITY_KEY, 2).block(TIMEOUT);
  }

  @Test
  void isSelectedByTheStoreProperty() {
    assertThat(configured).isInstanceOf(RedisEventStore.class);
  }

  /** Without these options, commands would queue up and every quiet period would be a failure. */
  @Test
  void connectionsFailFastButLetReadersWait() {
    var options = connections.getClientConfiguration().getClientOptions().orElseThrow();

    assertThat(options.getDisconnectedBehavior()).isEqualTo(DisconnectedBehavior.REJECT_COMMANDS);
    assertThat(options.getTimeoutOptions().getSource()).isInstanceOf(RedisCommandTimeouts.class);
  }

  @Test
  void redisThatDoesNotAnswerIsUnavailable() {
    var docker = REDIS.getDockerClient();
    announce(app1, "connected");
    docker.pauseContainerCmd(REDIS.getContainerId()).exec();
    try {
      StepVerifier.create(app1.append(StreamKey.ACTIVITY, new Announcement("lost")))
          .expectError(StoreUnavailableException.class)
          .verify(TIMEOUT);
    } finally {
      docker.unpauseContainerCmd(REDIS.getContainerId()).exec();
    }
  }

  /** Waiting does not help here, so clients must not be told to try again. */
  @Test
  void rejectedCommandIsNotAnOutage() {
    redis.opsForValue().set(ACTIVITY_KEY, "not a stream").block(TIMEOUT);

    StepVerifier.create(app1.append(StreamKey.ACTIVITY, new Announcement("text")))
        .expectErrorSatisfies(
            error -> assertThat(error).isNotInstanceOf(StoreUnavailableException.class))
        .verify(TIMEOUT);
  }

  @Test
  void activityReaderStaysOpenWithoutClients() {
    openMailbox(app1, StreamKey.ACTIVITY).close();

    assertThat(readers1.size()).isOne();
  }

  @Test
  void eventReachesTheSubscribersOfEveryInstance() {
    var mailbox1 = openMailbox(app1, StreamKey.ACTIVITY);
    var mailbox2 = openMailbox(app2, StreamKey.ACTIVITY);

    var first = announce(app1, "two\nlines");
    var second = announce(app2, "Türkçe");

    assertThat(receive(mailbox1, 2)).containsExactly(first, second);
    assertThat(receive(mailbox2, 2)).containsExactly(first, second);
  }

  /** The caller reads the history after this, so an event in between must be in the mailbox. */
  @Test
  void mailboxBuffersFromTheMomentItIsOpen() {
    announce(app1, "before");
    var mailbox = openMailbox(app1, StreamKey.ACTIVITY);
    var after = announce(app2, "after");

    assertThat(receive(mailbox, 1)).containsExactly(after);
  }

  @Test
  void replaysOnlyEventsAfterTheGivenId() {
    var events = announceMany(app1, 3);

    assertThat(app2.replayAfter(StreamKey.ACTIVITY, events.getFirst().id()).block(TIMEOUT))
        .isEqualTo(new Replay.Resumed(events.subList(1, 3)));
    assertThat(app2.replayAfter(StreamKey.ACTIVITY, events.getLast().id()).block(TIMEOUT))
        .isEqualTo(new Replay.Resumed(List.of()));
  }

  @Test
  void trimmedIdIsLost() {
    var events = announceMany(app1, 4);
    trimActivityToTwoEvents();

    assertThat(app1.replayAfter(StreamKey.ACTIVITY, events.getFirst().id()).block(TIMEOUT))
        .isEqualTo(new Replay.Lost(ResetReason.REPLAY_WINDOW_EXCEEDED, events.getLast()));
  }

  /** Accepted limit: this client missed nothing, but its id is gone. */
  @Test
  void lastTrimmedIdIsLost() {
    var events = announceMany(app1, 4);
    trimActivityToTwoEvents();

    assertThat(app1.replayAfter(StreamKey.ACTIVITY, events.get(1).id()).block(TIMEOUT))
        .isEqualTo(new Replay.Lost(ResetReason.REPLAY_WINDOW_EXCEEDED, events.getLast()));
  }

  @Test
  void idAheadOfTheStreamIsUnknown() {
    var newest = announce(app1, "newest");
    var ahead = new EventId(newest.id().millis() + 1, 0);

    assertThat(app1.replayAfter(StreamKey.ACTIVITY, ahead).block(TIMEOUT))
        .isEqualTo(new Replay.Lost(ResetReason.UNKNOWN_EVENT_ID, newest));
  }

  /** Redis only removes whole blocks of 100 entries here. */
  @Test
  void activityStreamIsTrimmedWhileAppending() {
    announceMany(app1, 250);

    assertThat(app1.history(StreamKey.ACTIVITY).block(TIMEOUT)).hasSizeLessThan(150);
  }

  @Test
  void readingAMissingOrderLeavesNothingBehind() {
    var missing = newOrder();

    assertThat(app1.live(missing).blockOptional(TIMEOUT)).isEmpty();
    assertThat(app1.latest(missing).blockOptional(TIMEOUT)).isEmpty();
    assertThat(app1.history(missing).block(TIMEOUT)).isEmpty();
    assertThat(app1.replayAfter(missing, new EventId(1, 0)).block(TIMEOUT))
        .isEqualTo(new Replay.Lost(ResetReason.UNKNOWN_EVENT_ID, null));

    assertThat(readers1.size()).isZero();
    assertThat(redis.hasKey(RedisStreamEntry.key(missing)).block(TIMEOUT)).isFalse();
  }

  @Test
  void orderStreamIsNotTrimmedAndKnowsItsEnd() {
    var order = newOrder();
    var events =
        Stream.of(OrderStatus.values()).map(status -> append(app1, order, status(status))).toList();

    assertThat(app2.history(order).block(TIMEOUT)).isEqualTo(events);
    assertThat(events).filteredOn(StoredEvent::last).containsExactly(events.getLast());
    assertThat(append(app1, StreamKey.ACTIVITY, status(OrderStatus.DELIVERED)).last()).isFalse();
  }

  @Test
  void lifetimeOfAnOrderCountsFromItsFirstEventUntilItIsDelivered() {
    var order = newOrder();
    append(app1, order, status(OrderStatus.CREATED));
    assertThat(lifetime(order))
        .isBetween(FiniteStreamLifetime.UNFINISHED.minus(TIMEOUT), FiniteStreamLifetime.UNFINISHED);

    var shortened = Duration.ofHours(2);
    redis.expire(RedisStreamEntry.key(order), shortened).block(TIMEOUT);
    append(app1, order, status(OrderStatus.CONFIRMED));
    assertThat(lifetime(order)).isLessThanOrEqualTo(shortened);

    append(app1, order, status(OrderStatus.DELIVERED));
    assertThat(lifetime(order))
        .isBetween(FiniteStreamLifetime.FINISHED.minus(TIMEOUT), FiniteStreamLifetime.FINISHED);
  }

  @Test
  void clientsOfAnOrderShareOneReaderUntilTheLastOneLeaves() {
    var order = newOrder();
    append(app1, order, status(OrderStatus.CREATED));
    var mailbox1 = openMailbox(app1, order);
    var mailbox2 = openMailbox(app1, order);
    assertThat(readers1.size()).isOne();

    mailbox1.close();
    mailbox1.close();
    var confirmed = append(app2, order, status(OrderStatus.CONFIRMED));
    assertThat(receive(mailbox2, 1)).containsExactly(confirmed);

    mailbox2.close();
    assertThat(readers1.size()).isZero();

    var reopened = openMailbox(app1, order);
    var preparing = append(app2, order, status(OrderStatus.PREPARING));
    assertThat(receive(reopened, 1)).containsExactly(preparing);
  }

  /** Events that arrive while the reader is disconnected must not be lost or repeated. */
  @Test
  void readerContinuesAfterItsConnectionIsKilled() throws Exception {
    var mailbox = openMailbox(app1, StreamKey.ACTIVITY);
    var received = mailbox.events().take(3).collectList().toFuture();
    var before = announce(app2, "before");

    var killed = REDIS.execInContainer("redis-cli", "CLIENT", "KILL", "TYPE", "normal");
    assertThat(killed.getExitCode()).isZero();
    var during = announceWithRetry("during");
    var after = announceWithRetry("after");

    assertThat(received.get(TIMEOUT.toSeconds(), TimeUnit.SECONDS))
        .containsExactly(before, during, after);
  }

  /** The commands of the test itself are rejected until its connection is back. */
  private StoredEvent announceWithRetry(String text) {
    return Objects.requireNonNull(
        app2.append(StreamKey.ACTIVITY, new Announcement(text))
            .retryWhen(Retry.fixedDelay(50, Duration.ofMillis(100)))
            .block(TIMEOUT));
  }

  @Test
  void clientResumesOnAnotherInstance() {
    var events = announceMany(app1, 2);
    var metrics = new StreamMetrics(new SimpleMeterRegistry(), properties);
    var streams =
        new EventStreamService(
            app2,
            serializer,
            new ConnectionRegistry(properties, metrics),
            metrics,
            new LocalMetricsBoard(metrics),
            properties);

    StepVerifier.create(
            streams
                .open(StreamKey.ACTIVITY, events.getFirst().id().toString())
                .mapNotNull(ServerSentEvent::event)
                .take(3))
        .expectNext(EventNames.CONNECTED, EventNames.ANNOUNCEMENT)
        .then(() -> append(app1, StreamKey.ACTIVITY, status(OrderStatus.SHIPPED)))
        .expectNext(EventNames.ORDER_STATUS)
        .expectComplete()
        .verify(TIMEOUT);
  }
}
