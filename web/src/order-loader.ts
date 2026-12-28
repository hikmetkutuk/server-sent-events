import { Backoff } from "./backoff";
import type { Order, OrderBook } from "./order-book";
import { EVENT, type StreamEvent } from "./protocol";

const ORDERS_PATH = "/api/orders";
const TIMEOUT_MS = 10_000;

export const fetchOrders = async (): Promise<Order[]> => {
  const response = await fetch(ORDERS_PATH, { signal: AbortSignal.timeout(TIMEOUT_MS) });
  if (!response.ok) throw new Error(`GET ${ORDERS_PATH} answered ${response.status}`);
  return (await response.json()) as Order[];
};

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

/** Loads the order list into the book and keeps trying until it succeeds. */
export class OrderLoader {
  readonly #book: OrderBook;
  readonly #listener: LoadListener;
  readonly #fetch: () => Promise<Order[]>;
  readonly #backoff = new Backoff();
  #retry: ReturnType<typeof setTimeout> | undefined;
  #latest = 0;

  constructor(
    book: OrderBook,
    listener: LoadListener,
    fetchList: () => Promise<Order[]> = fetchOrders,
  ) {
    this.#book = book;
    this.#listener = listener;
    this.#fetch = fetchList;
  }

  /** Loading starts first, so that the book keeps the event for the new list as well. */
  receive(event: StreamEvent): void {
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
      const orders = await this.#fetch();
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
