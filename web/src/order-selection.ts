import type { OrderStream } from "./order-stream";
import type { Query } from "./request";

/** The part of an order stream used here, so that tests can replace it. */
export type SelectedStream = Pick<OrderStream, "close" | "pause" | "resume" | "use">;

/**
 * The selected order. Only this one has an open stream: over HTTP/1.1 a browser allows six
 * connections per origin.
 */
export class OrderSelection {
  readonly #open: (orderId: string) => SelectedStream;
  #selected: { readonly orderId: string; readonly stream: SelectedStream } | undefined;
  #paused = false;

  constructor(open: (orderId: string) => SelectedStream) {
    this.#open = open;
  }

  get orderId(): string | undefined {
    return this.#selected?.orderId;
  }

  /**
   * Selecting the same order again keeps its stream. While paused, a new stream waits for `resume`:
   * the answer to a placed order may arrive after the tab was hidden.
   */
  select(orderId: string): void {
    if (this.#selected?.orderId === orderId) return;
    this.#selected?.stream.close();
    const stream = this.#open(orderId);
    if (this.#paused) stream.pause();
    this.#selected = { orderId, stream };
  }

  use(query: Query): void {
    this.#selected?.stream.use(query);
  }

  /** Returns false when there was no open stream to pause. */
  pause(): boolean {
    this.#paused = true;
    return this.#selected?.stream.pause() ?? false;
  }

  resume(): void {
    this.#paused = false;
    this.#selected?.stream.resume();
  }
}
