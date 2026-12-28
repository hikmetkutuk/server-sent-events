package com.hikmetkutuk.sse.app.metrics;

import com.hikmetkutuk.sse.app.event.SseEvent;
import java.util.List;

/** Latest counters of every instance that this one knows about. */
public interface MetricsBoard {

  /** One entry per instance, starting with this one. Never waits and never fails. */
  List<SseEvent.Metrics> current();
}
