import { EVENT, type Metrics, type StreamEvent } from "./protocol";

/** The server reports every 2 seconds, so an instance is gone after it missed two rounds. */
const GONE_AFTER_MS = 5000;

/** The latest counters of every running instance. */
export class MetricsBoard {
  readonly #rows = new Map<string, { readonly metrics: Metrics; readonly at: number }>();

  /** Sorted by name, so that rows never change places. */
  rows(): Metrics[] {
    return [...this.#rows.values()]
      .map(({ metrics }) => metrics)
      .sort((a, b) => a.instance.localeCompare(b.instance));
  }

  /**
   * Only the counters of other instances show that one is missing. While nothing arrives at all,
   * the connection is the problem and the last known rows stay.
   */
  receive(event: StreamEvent, now: number): void {
    if (event.name === EVENT.connected) {
      // The silence before this was ours. Every instance gets a new chance to report.
      for (const [instance, row] of this.#rows) this.#rows.set(instance, { ...row, at: now });
    }
    if (event.name !== EVENT.metrics) return;
    this.#rows.set(event.body.instance, { metrics: event.body, at: now });
    for (const [instance, { at }] of this.#rows) {
      if (now - at > GONE_AFTER_MS) this.#rows.delete(instance);
    }
  }
}
