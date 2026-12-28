import { EVENT, ORDER_STATUSES, type OrderStatus, type StreamEvent } from "./protocol";

/** As returned by `GET /api/orders`. */
export interface Order {
  readonly orderId: string;
  readonly item: string;
  readonly quantity: number;
  readonly status: OrderStatus;
}

/** As many as the server lists. */
export const MAX_ORDERS = 20;

const FIRST_STATUS = ORDER_STATUSES[0];

const later = (a: OrderStatus, b: OrderStatus): OrderStatus =>
  ORDER_STATUSES.indexOf(a) > ORDER_STATUSES.indexOf(b) ? a : b;

/** The newest orders, from a loaded list and the events that change it. */
export class OrderBook {
  /** Oldest first. */
  #orders = new Map<string, Order>();
  #whileLoading: StreamEvent[] | undefined;

  newestFirst(): Order[] {
    return [...this.#orders.values()].reverse();
  }

  /** Call before requesting the list: events from now on may be missing in it. */
  startLoading(): void {
    this.#whileLoading = [];
  }

  /** Replaces the orders with the list, then repeats the events that arrived in the meantime. */
  finishLoading(newestFirst: readonly Order[]): void {
    const known = this.#orders;
    this.#orders = new Map(
      newestFirst.toReversed().map((order) => {
        const status = later(order.status, known.get(order.orderId)?.status ?? FIRST_STATUS);
        return [order.orderId, { ...order, status }];
      }),
    );
    const missed = this.#whileLoading ?? [];
    this.#whileLoading = undefined;
    for (const event of missed) this.apply(event);
  }

  /** Repeated and outdated events change nothing. */
  apply(event: StreamEvent): void {
    this.#whileLoading?.push(event);
    if (event.name === EVENT.orderCreated) {
      const { orderId, item, quantity } = event.body;
      if (!this.#orders.has(orderId)) this.#add({ orderId, item, quantity, status: FIRST_STATUS });
    } else if (event.name === EVENT.orderStatus) {
      const { orderId, status } = event.body;
      const order = this.#orders.get(orderId);
      if (order) this.#orders.set(orderId, { ...order, status: later(order.status, status) });
    }
  }

  #add(order: Order): void {
    this.#orders.set(order.orderId, order);
    if (this.#orders.size <= MAX_ORDERS) return;
    const [oldest] = this.#orders.keys();
    if (oldest !== undefined) this.#orders.delete(oldest);
  }
}
