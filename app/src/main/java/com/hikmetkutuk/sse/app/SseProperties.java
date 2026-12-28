package com.hikmetkutuk.sse.app;

import java.time.Duration;
import org.jspecify.annotations.Nullable;
import org.springframework.boot.context.properties.ConfigurationProperties;

/**
 * Settings under {@code sse}. A missing or invalid value fails the startup.
 *
 * @param instance name of this instance, shown to clients in {@code connected}. Instances that
 *     share a Redis need different names: it is part of a Redis key, and instances with the same
 *     name silently miss each other on the dashboard
 * @param retry reconnect delay suggested to clients
 * @param heartbeat interval of the {@code : ping} comment
 * @param mailboxCapacity live events buffered per connection before a slow client is cut
 * @param activityRetention events kept for replay on the activity stream
 * @param maxOrderStreams order streams kept at the same time; further orders are rejected
 * @param orderStep time an order stays in each status
 * @param slowClientDelay delay per event for clients that ask to be slow, zero to ignore them
 */
@ConfigurationProperties("sse")
public record SseProperties(
    String instance,
    Duration retry,
    Duration heartbeat,
    int mailboxCapacity,
    int activityRetention,
    int maxOrderStreams,
    Duration orderStep,
    Duration slowClientDelay) {

  private static final int MIN_MAILBOX_CAPACITY = 8;

  /** Reactor silently switches to an unbounded queue above ten million. */
  private static final int MAX_MAILBOX_CAPACITY = 65_536;

  public SseProperties {
    if (isBlank(instance)) {
      throw new IllegalArgumentException("sse.instance must not be blank");
    }
    requirePositive("sse.retry", retry);
    requirePositive("sse.heartbeat", heartbeat);
    // Reactor rounds queue sizes up to a power of two (at least 8), so other values would lie.
    if (mailboxCapacity < MIN_MAILBOX_CAPACITY
        || mailboxCapacity > MAX_MAILBOX_CAPACITY
        || Integer.bitCount(mailboxCapacity) != 1) {
      throw new IllegalArgumentException(
          "sse.mailbox-capacity must be a power of two between %d and %d"
              .formatted(MIN_MAILBOX_CAPACITY, MAX_MAILBOX_CAPACITY));
    }
    if (activityRetention < 1) {
      throw new IllegalArgumentException("sse.activity-retention must be positive");
    }
    if (maxOrderStreams < 1) {
      throw new IllegalArgumentException("sse.max-order-streams must be positive");
    }
    requirePositive("sse.order-step", orderStep);
    requireValidSlowClientDelay(slowClientDelay);
  }

  /** The binder passes null for a missing property. */
  private static boolean isBlank(@Nullable String value) {
    return value == null || value.isBlank();
  }

  private static void requirePositive(String name, @Nullable Duration value) {
    if (value == null || !value.isPositive()) {
      throw new IllegalArgumentException(name + " must be a positive duration");
    }
  }

  private static void requireValidSlowClientDelay(@Nullable Duration value) {
    if (value == null || value.isNegative()) {
      throw new IllegalArgumentException("sse.slow-client-delay must not be negative");
    }
  }
}
