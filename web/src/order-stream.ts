import { isFinished, orderEventsPath } from "./orders-api";
import { EVENT, LAST_STATUS, type StreamEvent } from "./protocol";
import type { Query } from "./request";
import {
  PHASE,
  ResilientStream,
  type ConnectionState,
  type Source,
  type StreamListener,
} from "./resilient-stream";

/**
 * - `delivered`: the last event arrived.
 * - `nothing-left`: the server has no more events, for example because the stream has expired.
 */
export type OrderStreamEnd = "delivered" | "nothing-left";

export interface OrderStreamListener extends StreamListener {
  onEnd(end: OrderStreamEnd): void;
}

/**
 * The stream of one order, which has an end. The browser takes the end of a response for a broken
 * connection and reconnects, so the page has to close the stream itself.
 */
export class OrderStream {
  readonly #listener: OrderStreamListener;
  readonly #isFinished: (url: string) => Promise<boolean>;
  readonly #stream: ResilientStream;
  #closed = false;
  #nothingLeft = false;
  #paused = false;

  constructor(
    orderId: string,
    query: Query,
    listener: OrderStreamListener,
    connect?: (url: string) => Source,
    finished: (url: string) => Promise<boolean> = isFinished,
  ) {
    this.#listener = listener;
    this.#isFinished = finished;
    this.#stream = new ResilientStream(
      orderEventsPath(orderId),
      query,
      {
        onEvent: (event, id) => this.#receive(event, id),
        onPhase: (state) => void this.#moveTo(state),
      },
      connect,
    );
  }

  /** Returns false when the stream was already over, so there was nothing to pause. */
  pause(): boolean {
    this.#paused = true;
    if (this.#closed || this.#nothingLeft) return false;
    this.#stream.pause();
    return true;
  }

  resume(): void {
    this.#paused = false;
    if (!this.#closed && !this.#nothingLeft) this.#stream.resume();
  }

  /**
   * Moves the stream to another connection, for example on another instance. That one may know an
   * order of which the previous one had nothing left, because the memory store is not shared.
   */
  use(query: Query): void {
    if (this.#closed) return;
    const { url } = this.#stream;
    this.#stream.use(query);
    if (!this.#nothingLeft || this.#stream.url === url) return;
    this.#nothingLeft = false;
    if (!this.#paused) this.#stream.resume();
  }

  close(): void {
    this.#closed = true;
    this.#stream.pause();
  }

  #receive(event: StreamEvent, id: string): void {
    this.#listener.onEvent(event, id);
    if (event.name === EVENT.orderStatus && event.body.status === LAST_STATUS) {
      this.close();
      this.#listener.onEnd("delivered");
    }
  }

  async #moveTo(state: ConnectionState): Promise<void> {
    if (state.phase === PHASE.refused) {
      const { url } = this.#stream;
      const finished = await this.#isFinished(url);
      // Another instance may have been chosen meanwhile, and the answer says nothing about it.
      if (this.#closed || this.#nothingLeft || this.#stream.url !== url) return;
      if (finished) {
        this.#nothingLeft = true;
        this.#stream.pause();
        this.#listener.onEnd("nothing-left");
        return;
      }
      // Meanwhile the next attempt may have started, and the news would be old.
      if (this.#stream.state.phase !== PHASE.refused) return;
    }
    this.#listener.onPhase(state);
  }
}
