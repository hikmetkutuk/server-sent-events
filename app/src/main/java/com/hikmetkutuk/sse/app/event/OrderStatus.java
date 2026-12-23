package com.hikmetkutuk.sse.app.event;

/** Steps of an order, in the order they happen. */
public enum OrderStatus {
  CREATED,
  CONFIRMED,
  PREPARING,
  SHIPPED,
  DELIVERED
}
