package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.event.OrderStatus;
import com.hikmetkutuk.sse.app.event.PublishedEvent;
import com.hikmetkutuk.sse.app.event.PublishedEvent.OrderStatusChanged;
import java.util.UUID;
import org.jspecify.annotations.Nullable;

/**
 * Names one stream. Ids are only comparable within the same stream.
 *
 * @param type kind of stream, shown to clients in {@code connected}
 * @param orderId the order of an order stream, null for a broadcast stream
 */
public record StreamKey(String type, @Nullable UUID orderId) {

  public static final StreamKey ACTIVITY = new StreamKey("activity", null);

  public static StreamKey order(UUID orderId) {
    return new StreamKey("order", orderId);
  }

  /**
   * A finite stream exists from its first event until it expires, and ends with a last event. The
   * others always exist and never end.
   */
  public boolean isFinite() {
    return orderId != null;
  }

  /** The same event ends the stream of its order, but not the activity stream. */
  boolean isEndedBy(PublishedEvent event) {
    return isFinite()
        && event instanceof OrderStatusChanged changed
        && changed.status() == OrderStatus.DELIVERED;
  }
}
