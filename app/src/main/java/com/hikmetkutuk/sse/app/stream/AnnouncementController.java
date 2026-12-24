package com.hikmetkutuk.sse.app.stream;

import com.hikmetkutuk.sse.app.store.EventStore;
import com.hikmetkutuk.sse.app.store.StreamKey;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import reactor.core.publisher.Mono;

/**
 * Broadcasts a text to every client of the activity stream. Open to anyone on purpose, see ADR-0001
 * for what has to change before untrusted users can reach the application.
 */
@RestController
class AnnouncementController {

  static final String PATH = "/api/announcements";

  private final EventStore store;

  AnnouncementController(EventStore store) {
    this.store = store;
  }

  @PostMapping(PATH)
  @ResponseStatus(HttpStatus.NO_CONTENT)
  Mono<Void> announce(@RequestBody AnnouncementRequest request) {
    return store.append(StreamKey.ACTIVITY, request.validAnnouncement()).then();
  }
}
