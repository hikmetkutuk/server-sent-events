import type { Order } from "./order-book";

const ORDERS_PATH = "/api/orders";
const TIMEOUT_MS = 10_000;
const NO_CONTENT = 204;

export const orderEventsPath = (orderId: string): string => `${ORDERS_PATH}/${orderId}/events`;

export const fetchOrders = async (): Promise<Order[]> => {
  const response = await fetch(ORDERS_PATH, { signal: AbortSignal.timeout(TIMEOUT_MS) });
  if (!response.ok) throw new Error(`GET ${ORDERS_PATH} answered ${response.status}`);
  return (await response.json()) as Order[];
};

export const placeOrder = async (item: string, quantity: number): Promise<Order> => {
  const response = await fetch(ORDERS_PATH, {
    method: "POST",
    headers: { "Content-Type": "application/json" },
    body: JSON.stringify({ item, quantity }),
    signal: AbortSignal.timeout(TIMEOUT_MS),
  });
  if (!response.ok) throw new Error(`POST ${ORDERS_PATH} answered ${response.status}`);
  return (await response.json()) as Order;
};

/**
 * Whether the server has nothing left to send on this stream. EventSource closes on 204 and on 503
 * alike and never says which it was, so this asks again with fetch.
 */
export const isFinished = async (url: string): Promise<boolean> => {
  const request = new AbortController();
  const signal = AbortSignal.any([request.signal, AbortSignal.timeout(TIMEOUT_MS)]);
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
