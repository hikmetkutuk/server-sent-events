/** What the server sends. Mirrors the records in the `event` package of the app. */
export const EVENT = {
  connected: "connected",
  orderCreated: "order-created",
  orderStatus: "order-status",
  announcement: "announcement",
  reset: "reset",
} as const;

/** Steps of an order, in the order they happen. */
export const ORDER_STATUSES = [
  "CREATED",
  "CONFIRMED",
  "PREPARING",
  "SHIPPED",
  "DELIVERED",
] as const;

export type EventName = (typeof EVENT)[keyof typeof EVENT];
export type OrderStatus = (typeof ORDER_STATUSES)[number];

export interface Connected {
  readonly instance: string;
  readonly connectionId: string;
  /** Number of missed events that follow. */
  readonly replayed: number;
}

export interface OrderCreated {
  readonly orderId: string;
  readonly item: string;
  readonly quantity: number;
  readonly at: string;
  readonly publishedBy: string;
}

export interface OrderStatusChanged {
  readonly orderId: string;
  readonly status: OrderStatus;
  readonly publishedBy: string;
}

export type StreamEvent =
  | { readonly name: typeof EVENT.connected; readonly body: Connected }
  | { readonly name: typeof EVENT.orderCreated; readonly body: OrderCreated }
  | { readonly name: typeof EVENT.orderStatus; readonly body: OrderStatusChanged }
  | { readonly name: typeof EVENT.announcement; readonly body: string }
  | { readonly name: typeof EVENT.reset; readonly body: { readonly reason: string } };

/** Every event carries one line of JSON, except announcements, which are plain text. */
export const parseEvent = (name: EventName, data: string): StreamEvent =>
  ({ name, body: name === EVENT.announcement ? data : JSON.parse(data) }) as StreamEvent;
