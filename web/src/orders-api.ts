import type { Order } from "./order-book";
import { HttpError, instanceQuery, post, timeLimit, withQuery } from "./request";

const ORDERS_PATH = "/api/orders";
const NO_CONTENT = 204;

export const orderEventsPath = (orderId: string): string => `${ORDERS_PATH}/${orderId}/events`;

/** With the memory store, every instance lists only its own orders. */
export const fetchOrders = async (instance?: string): Promise<Order[]> => {
  const url = withQuery(ORDERS_PATH, instanceQuery(instance));
  const response = await fetch(url, { signal: timeLimit() });
  if (!response.ok) throw new HttpError(`GET ${url}`, response.status);
  return (await response.json()) as Order[];
};

export const placeOrder = async (
  item: string,
  quantity: number,
  instance?: string,
): Promise<Order> => {
  const url = withQuery(ORDERS_PATH, instanceQuery(instance));
  const response = await post(url, { item, quantity });
  return (await response.json()) as Order;
};

/**
 * Whether the server has nothing left to send on this stream. EventSource closes on 204 and on 503
 * alike and never says which it was, so this asks again with fetch.
 */
export const isFinished = async (url: string): Promise<boolean> => {
  const request = new AbortController();
  const signal = AbortSignal.any([request.signal, timeLimit()]);
  try {
    return (await fetch(url, { signal })).status === NO_CONTENT;
  } catch {
    // Not reachable, so not known to be finished: the stream keeps trying.
    return false;
  } finally {
    // The status is enough. Without this, a stream that is back would stay open.
    request.abort();
  }
};
