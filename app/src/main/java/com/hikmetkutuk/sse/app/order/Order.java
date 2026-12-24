package com.hikmetkutuk.sse.app.order;

import com.hikmetkutuk.sse.app.event.OrderStatus;
import java.time.Instant;
import java.util.UUID;

/** Current state of an order, as returned by the API. */
record Order(
    UUID orderId,
    String item,
    int quantity,
    OrderStatus status,
    Instant createdAt,
    String publishedBy) {

  Order withStatus(OrderStatus newStatus) {
    return new Order(orderId, item, quantity, newStatus, createdAt, publishedBy);
  }
}
