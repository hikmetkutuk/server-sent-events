package com.hikmetkutuk.sse.app.event;

import java.time.Instant;
import java.util.UUID;
import java.util.regex.Pattern;

/** Events that go to the event store, get an id and can be replayed. */
public sealed interface PublishedEvent extends SseEvent {

  record OrderCreated(UUID orderId, String item, int quantity, Instant at, String publishedBy)
      implements PublishedEvent {

    @Override
    public String eventName() {
      return EventNames.ORDER_CREATED;
    }
  }

  record OrderStatusChanged(UUID orderId, OrderStatus status, Instant at, String publishedBy)
      implements PublishedEvent {

    @Override
    public String eventName() {
      return EventNames.ORDER_STATUS;
    }
  }

  /**
   * Plain text, possibly multi-line. SSE also ends a line at a lone carriage return, but Spring
   * only splits data at line feeds. Without normalizing, text after a carriage return could forge
   * fields such as {@code id}.
   */
  record Announcement(String text) implements PublishedEvent {

    private static final Pattern CARRIAGE_RETURN = Pattern.compile("\r\n?");

    public Announcement {
      text = CARRIAGE_RETURN.matcher(text).replaceAll("\n");
    }

    @Override
    public String eventName() {
      return EventNames.ANNOUNCEMENT;
    }
  }
}
