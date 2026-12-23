package com.hikmetkutuk.sse.app.event;

import java.util.Optional;
import java.util.regex.Pattern;

/** Event id in Redis Streams form, {@code <millis>-<seq>}. Increases per stream. */
public record EventId(long millis, long seq) implements Comparable<EventId> {

  private static final Pattern FORMAT = Pattern.compile("(\\d{1,19})-(\\d{1,19})");

  /** Empty when the text is not an id; it comes from the client, so that is not exceptional. */
  public static Optional<EventId> parse(String text) {
    var matcher = FORMAT.matcher(text.strip());
    if (!matcher.matches()) {
      return Optional.empty();
    }
    try {
      return Optional.of(
          new EventId(Long.parseLong(matcher.group(1)), Long.parseLong(matcher.group(2))));
    } catch (NumberFormatException _) {
      // 19 digits can still exceed Long.MAX_VALUE.
      return Optional.empty();
    }
  }

  public boolean isAfter(EventId other) {
    return compareTo(other) > 0;
  }

  @Override
  public int compareTo(EventId other) {
    int byMillis = Long.compare(millis, other.millis);
    return byMillis == 0 ? Long.compare(seq, other.seq) : byMillis;
  }

  @Override
  public String toString() {
    return millis + "-" + seq;
  }
}
