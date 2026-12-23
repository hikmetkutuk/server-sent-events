package com.hikmetkutuk.sse.app.event;

import org.springframework.stereotype.Component;
import tools.jackson.databind.json.JsonMapper;

/** Renders the SSE {@code data} of an event: plain text for announcements, else one JSON line. */
@Component
public class EventSerializer {

  private final JsonMapper json;

  public EventSerializer(JsonMapper json) {
    this.json = json;
  }

  public String serialize(SseEvent event) {
    return event instanceof PublishedEvent.Announcement(var text)
        ? text
        : json.writeValueAsString(event);
  }
}
