package com.hikmetkutuk.sse.app.event;

import static org.assertj.core.api.Assertions.assertThat;

import java.time.Instant;
import java.util.UUID;
import java.util.stream.Stream;
import org.junit.jupiter.params.ParameterizedTest;
import org.junit.jupiter.params.provider.Arguments;
import org.junit.jupiter.params.provider.MethodSource;
import tools.jackson.databind.json.JsonMapper;

/** Event names and payloads are the contract with every client. */
class EventSerializerTest {

  private static final UUID ID = new UUID(0, 1);
  private static final Instant AT = Instant.parse("2026-12-23T10:15:30Z");
  private static final String INSTANCE = "app1";

  private final EventSerializer serializer = new EventSerializer(JsonMapper.builder().build());

  static Stream<Arguments> events() {
    return Stream.of(
        Arguments.of(
            new SseEvent.Connected(INSTANCE, "activity", ID, 2),
            "connected",
            """
            {"instance":"app1","stream":"activity",\
            "connectionId":"00000000-0000-0000-0000-000000000001","replayed":2}\
            """),
        Arguments.of(
            new PublishedEvent.OrderCreated(ID, "Keyboard", 2, AT, INSTANCE),
            "order-created",
            """
            {"orderId":"00000000-0000-0000-0000-000000000001","item":"Keyboard","quantity":2,\
            "at":"2026-12-23T10:15:30Z","publishedBy":"app1"}\
            """),
        Arguments.of(
            new PublishedEvent.OrderStatusChanged(ID, OrderStatus.SHIPPED, AT, INSTANCE),
            "order-status",
            """
            {"orderId":"00000000-0000-0000-0000-000000000001","status":"SHIPPED",\
            "at":"2026-12-23T10:15:30Z","publishedBy":"app1"}\
            """),
        Arguments.of(
            new SseEvent.Reset(ResetReason.REPLAY_WINDOW_EXCEEDED),
            "reset",
            """
            {"reason":"replay-window-exceeded"}\
            """),
        Arguments.of(
            new SseEvent.Metrics(INSTANCE, 1, 2, 3, 4),
            "metrics",
            """
            {"instance":"app1","connections":1,"sent":2,"replayed":3,"dropped":4}\
            """),
        // Every line ending becomes a line feed, so the text cannot forge SSE fields.
        Arguments.of(
            new PublishedEvent.Announcement("a\r\nb\rid: 9-9\nc"),
            "announcement",
            "a\nb\nid: 9-9\nc"));
  }

  @ParameterizedTest
  @MethodSource("events")
  void writesNameAndPayload(SseEvent event, String name, String payload) {
    assertThat(event.eventName()).isEqualTo(name);
    assertThat(serializer.serialize(event)).isEqualTo(payload);
  }
}
