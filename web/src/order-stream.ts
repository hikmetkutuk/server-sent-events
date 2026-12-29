import { isFinished, orderEventsPath } from "./orders-api";
import { EVENT, LAST_STATUS, type StreamEvent } from "./protocol";
import {
  PHASE,
  ResilientStream,
  withLastEventId,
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
  readonly #path: string;
  readonly #listener: OrderStreamListener;
  readonly #isFinished: (url: string) => Promise<boolean>;
  readonly #stream: ResilientStream;
  #closed = false;

  constructor(
    orderId: string,
    listener: OrderStreamListener,
    connect?: (url: string) => Source,
    finished: (url: string) => Promise<boolean> = isFinished,
  ) {
    this.#path = orderEventsPath(orderId);
    this.#listener = listener;
    this.#isFinished = finished;
    this.#stream = new ResilientStream(
      this.#path,
      {
        onEvent: (event, id) => this.#receive(event, id),
        onPhase: (state) => void this.#moveTo(state),
      },
      connect,
    );
  }

  /** Returns false when the stream was already over, so there was nothing to pause. */
  pause(): boolean {
    if (this.#closed) return false;
    this.#stream.pause();
    return true;
  }

  resume(): void {
    if (!this.#closed) this.#stream.resume();
  }

  close(): void {
    this.#closed = true;
    this.#stream.pause();
  }

  #receive(event: StreamEvent, id: string): void {
    this.#listener.onEvent(event, id);
    if (event.name === EVENT.orderStatus && event.body.status === LAST_STATUS) {
      this.#end("delivered");
    }
  }

  async #moveTo(state: ConnectionState): Promise<void> {
    if (state.phase === PHASE.refused) {
      const finished = await this.#isFinished(withLastEventId(this.#path, state.lastEventId));
      if (this.#closed) return;
      if (finished) {
        this.#end("nothing-left");
        return;
      }
      // Meanwhile the next attempt may have started, and the news would be old.
      if (this.#stream.state.phase !== PHASE.refused) return;
    }
    this.#listener.onPhase(state);
  }

  #end(end: OrderStreamEnd): void {
    this.close();
    this.#listener.onEnd(end);
  }
}
