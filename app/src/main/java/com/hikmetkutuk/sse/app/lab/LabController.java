package com.hikmetkutuk.sse.app.lab;

import com.hikmetkutuk.sse.app.stream.ConnectionRegistry;
import java.util.UUID;
import org.springframework.context.annotation.Profile;
import org.springframework.http.HttpStatus;
import org.springframework.web.bind.annotation.PathVariable;
import org.springframework.web.bind.annotation.PostMapping;
import org.springframework.web.bind.annotation.RequestBody;
import org.springframework.web.bind.annotation.RequestMapping;
import org.springframework.web.bind.annotation.ResponseStatus;
import org.springframework.web.bind.annotation.RestController;
import org.springframework.web.server.ResponseStatusException;
import reactor.core.publisher.Mono;

/** The lab panel. It lets anyone disturb other clients, so it only exists in the demo profile. */
@RestController
@Profile(LabController.PROFILE)
@RequestMapping(LabController.PATH)
@ResponseStatus(HttpStatus.NO_CONTENT)
class LabController {

  static final String PROFILE = "demo";
  static final String PATH = "/api/lab";

  private final Burst burst;
  private final AutoTraffic autoTraffic;
  private final ConnectionRegistry connections;

  LabController(Burst burst, AutoTraffic autoTraffic, ConnectionRegistry connections) {
    this.burst = burst;
    this.autoTraffic = autoTraffic;
    this.connections = connections;
  }

  /** Responds when every event is published. */
  @PostMapping("/burst")
  Mono<Void> publishBurst(@RequestBody BurstRequest request) {
    return burst.publish(request.validCount());
  }

  /** {@code 404} when the connection is gone or belongs to another instance. */
  @PostMapping("/connections/{connectionId}/drop")
  void drop(@PathVariable UUID connectionId) {
    if (!connections.drop(connectionId)) {
      throw new ResponseStatusException(
          HttpStatus.NOT_FOUND, "This instance has no such connection.");
    }
  }

  @PostMapping("/auto-traffic")
  void switchAutoTraffic(@RequestBody AutoTrafficRequest request) {
    autoTraffic.setEnabled(request.validEnabled());
  }
}
