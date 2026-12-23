package com.hikmetkutuk.sse.app.store;

import com.hikmetkutuk.sse.app.event.EventId;
import com.hikmetkutuk.sse.app.event.ResetReason;
import java.util.List;
import org.jspecify.annotations.Nullable;

/** Answer to "what did a client miss after this id?". */
public sealed interface Replay {

  /** Nothing is lost; {@code missed} may be empty. */
  record Resumed(List<StoredEvent> missed) implements Replay {

    public Resumed {
      missed = List.copyOf(missed);
    }
  }

  /**
   * Continuity cannot be proven. {@code latest} is the newest id of the stream, null when the
   * stream is empty.
   */
  record Lost(ResetReason reason, @Nullable EventId latest) implements Replay {}
}
