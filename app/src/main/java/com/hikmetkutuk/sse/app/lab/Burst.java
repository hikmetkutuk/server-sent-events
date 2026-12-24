package com.hikmetkutuk.sse.app.lab;

import com.hikmetkutuk.sse.app.event.PublishedEvent.Announcement;
import com.hikmetkutuk.sse.app.store.EventStore;
import com.hikmetkutuk.sse.app.store.StreamKey;
import java.time.Duration;
import java.util.function.Function;
import org.springframework.context.annotation.Profile;
import org.springframework.stereotype.Component;
import reactor.core.publisher.Flux;
import reactor.core.publisher.Mono;

/**
 * Many announcements in a short time. They go out in batches: all at once, they would overflow the
 * mailboxes of fast clients too, before the network layer gets to read them.
 */
@Component
@Profile(LabController.PROFILE)
class Burst {

  private static final int BATCH_SIZE = 50;
  private static final Duration BATCH_INTERVAL = Duration.ofMillis(20);

  private final EventStore store;

  Burst(EventStore store) {
    this.store = store;
  }

  /** Completes when every event is published. */
  Mono<Void> publish(int count) {
    return Flux.range(1, count)
        .buffer(BATCH_SIZE)
        .delayElements(BATCH_INTERVAL)
        .concatMapIterable(Function.identity())
        .concatMap(number ->
            store.append(
                StreamKey.ACTIVITY, new Announcement("Burst event " + number + " of " + count)))
        .then();
  }
}
