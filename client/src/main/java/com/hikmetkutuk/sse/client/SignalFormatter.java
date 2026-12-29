package com.hikmetkutuk.sse.client;

import java.util.regex.Pattern;
import org.jspecify.annotations.Nullable;
import org.springframework.http.codec.ServerSentEvent;
import tools.jackson.core.JacksonException;
import tools.jackson.databind.json.JsonMapper;

/** Renders signals for the terminal. Its records name only the fields it prints. */
final class SignalFormatter {

  /** Anyone can publish an announcement, and control characters could take over the terminal. */
  private static final Pattern CONTROL_CHARACTERS = Pattern.compile("[\\p{Cc}&&[^\n]]");

  private static final String CONTINUATION = "\n    ";

  private final JsonMapper json = new JsonMapper();

  /** Returns null for a block that only sets the id or the retry delay: nothing to print. */
  @Nullable String format(StreamSignal signal) {
    var text =
        switch (signal) {
          case StreamSignal.Received(var event) -> format(event);
          case StreamSignal.Reconnecting(var reason, var delay) ->
              "-- " + reason + ", next attempt in " + delay.toMillis() + " ms";
          case StreamSignal.Finished() -> "-- the server has nothing left to send";
        };
    if (text == null) {
      return null;
    }
    return CONTROL_CHARACTERS.matcher(text).replaceAll("?").replace("\n", CONTINUATION);
  }

  private @Nullable String format(ServerSentEvent<String> event) {
    var data = event.data();
    if (data == null) {
      var comment = event.comment();
      return comment == null ? null : ": " + comment;
    }
    var name = event.event() == null ? "message" : event.event();
    var id = event.id();
    var line = name + "  " + describe(name, data);
    return id == null || id.isEmpty() ? line : id + "  " + line;
  }

  /** Falls back to the data as it came, so a newer server does not break the client. */
  private String describe(String name, String data) {
    try {
      return switch (name) {
        case "connected" -> json.readValue(data, Connected.class).describe();
        case "order-created" -> json.readValue(data, OrderCreated.class).describe();
        case "order-status" -> json.readValue(data, OrderStatus.class).describe();
        case "reset" -> json.readValue(data, Reset.class).describe();
        case "metrics" -> json.readValue(data, Metrics.class).describe();
        default -> data;
      };
    } catch (JacksonException _) {
      return data;
    }
  }

  private record Connected(String instance, int replayed) {
    String describe() {
      return "to " + instance + ", missed events that follow: " + replayed;
    }
  }

  private record OrderCreated(String orderId, String item, int quantity, String publishedBy) {
    String describe() {
      return orderId + "  " + quantity + " x " + item + " (via " + publishedBy + ")";
    }
  }

  private record OrderStatus(String orderId, String status, String publishedBy) {
    String describe() {
      return orderId + "  " + status + " (via " + publishedBy + ")";
    }
  }

  private record Reset(String reason) {
    String describe() {
      return reason + ", missed events are lost";
    }
  }

  private record Metrics(
      String instance, long connections, long sent, long replayed, long dropped) {
    String describe() {
      return instance
          + ": connections "
          + connections
          + ", sent "
          + sent
          + ", replayed "
          + replayed
          + ", dropped "
          + dropped;
    }
  }
}
