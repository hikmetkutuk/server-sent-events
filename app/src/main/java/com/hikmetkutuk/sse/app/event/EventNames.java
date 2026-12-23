package com.hikmetkutuk.sse.app.event;

/** Values of the SSE {@code event} field, in one place because clients depend on them. */
public final class EventNames {

  public static final String CONNECTED = "connected";
  public static final String ORDER_CREATED = "order-created";
  public static final String ORDER_STATUS = "order-status";
  public static final String ANNOUNCEMENT = "announcement";
  public static final String RESET = "reset";
  public static final String METRICS = "metrics";

  private EventNames() {}
}
