import { Backoff } from "./backoff";
import type { Order, OrderBook } from "./order-book";
import { EVENT, type StreamEvent } from "./protocol";

export interface LoadListener {
  onLoaded(): void;
  onFailed(retryMs: number): void;
}

/**
 * Whether the events alone cannot keep the list right. A client that comes back without an id gets
 * no reset for what it missed, so every connection counts. When missed events follow, nothing is
 * lost, and repeating them on a newer list would bring back orders that have left it.
 */
const needsList = (event: StreamEvent): boolean =>
  event.name === EVENT.reset || (event.name === EVENT.connected && event.body.replayed === 0);

/** Undefined leaves the choice of the instance to Nginx. */
export type FetchList = (instance: string | undefined) => Promise<Order[]>;

/** Loads the order list into the book and keeps trying until it succeeds. */
export class OrderLoader {
  readonly #book: OrderBook;
  readonly #listener: LoadListener;
  readonly #fetch: FetchList;
  readonly #backoff = new Backoff();
  #retry: ReturnType<typeof setTimeout> | undefined;
  #latest = 0;
  /**
   * The instance whose events change the list, which is not always the chosen one. Kept while the
   * connection is broken, because a retry may start then.
   */
  #instance: string | undefined;

  constructor(book: OrderBook, listener: LoadListener, fetchList: FetchList) {
    this.#book = book;
    this.#listener = listener;
    this.#fetch = fetchList;
  }

  /** Loading starts first, so that the book keeps the event for the new list as well. */
  receive(event: StreamEvent): void {
    if (event.name === EVENT.connected) this.#instance = event.body.instance;
    if (needsList(event)) void this.load();
    this.#book.apply(event);
  }

  /** Starts over if a load is already running, because its answer may be outdated. */
  async load(): Promise<void> {
    clearTimeout(this.#retry);
    this.#latest += 1;
    const attempt = this.#latest;
    this.#book.startLoading();
    try {
      const orders = await this.#fetch(this.#instance);
      if (attempt !== this.#latest) return;
      this.#book.finishLoading(orders);
      this.#backoff.reset();
      this.#listener.onLoaded();
    } catch {
      if (attempt !== this.#latest) return;
      const delay = this.#backoff.next();
      this.#retry = setTimeout(() => void this.load(), delay);
      this.#listener.onFailed(delay);
    }
  }
}
