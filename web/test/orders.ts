import type { Order } from "../src/order-book";
import { EVENT, type OrderStatus, type StreamEvent } from "../src/protocol";

const ITEM = "Keyboard";
const AT = "2026-12-28T10:00:00Z";
const INSTANCE = "app1";

export const order = (orderId: string, status: OrderStatus = "CREATED"): Order => ({
  orderId,
  item: ITEM,
  quantity: 1,
  status,
});

export const created = (orderId: string): StreamEvent => ({
  name: EVENT.orderCreated,
  body: { orderId, item: ITEM, quantity: 1, at: AT, publishedBy: INSTANCE },
});

export const connected = (replayed = 0, instance = INSTANCE): StreamEvent => ({
  name: EVENT.connected,
  body: { instance, connectionId: "c-1", replayed },
});

export const reset: StreamEvent = { name: EVENT.reset, body: { reason: "unknown-event-id" } };

export const changed = (orderId: string, status: OrderStatus): StreamEvent => ({
  name: EVENT.orderStatus,
  body: { orderId, status, publishedBy: INSTANCE },
});
