package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.event.EventId;
import java.util.LinkedHashMap;
import java.util.Map;
import java.util.Objects;
import org.springframework.data.redis.connection.stream.MapRecord;

/** Layout of an event in a Redis stream. The id of the entry is the id of the event. */
final class RedisStreamEntry {

  private static final String TYPE = "type";
  private static final String PAYLOAD = "payload";
  private static final String PUBLISHED_BY = "publishedBy";

  /** Only present on the last event of a stream. */
  private static final String LAST = "last";

  private RedisStreamEntry() {}

  static String key(StreamKey stream) {
    return stream.orderId() == null
        ? "sse:" + stream.type()
        : "sse:%s:%s".formatted(stream.type(), stream.orderId());
  }

  /** {@code publishedBy} is never read back. It is there for people who look into Redis. */
  static Map<String, String> fields(
      String eventName, String payload, String publishedBy, boolean last) {
    var fields = new LinkedHashMap<String, String>();
    fields.put(TYPE, eventName);
    fields.put(PAYLOAD, payload);
    fields.put(PUBLISHED_BY, publishedBy);
    if (last) {
      fields.put(LAST, Boolean.toString(true));
    }
    return fields;
  }

  static StoredEvent toEvent(MapRecord<String, String, String> entry) {
    var fields = entry.getValue();
    return new StoredEvent(
        toId(entry.getId().getValue()),
        requireField(fields, TYPE),
        requireField(fields, PAYLOAD),
        fields.containsKey(LAST));
  }

  static EventId toId(String entryId) {
    return EventId.parse(entryId)
        .orElseThrow(() -> new IllegalStateException("Not a Redis stream id: " + entryId));
  }

  private static String requireField(Map<String, String> fields, String name) {
    return Objects.requireNonNull(fields.get(name), () -> "Stream entry without " + name);
  }
}
