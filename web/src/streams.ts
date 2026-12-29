import { shortId } from "./describe";
import { orderEventsPath } from "./orders-api";
import { instanceQuery, withQuery, type Query } from "./request";

/** The streams a page can show. */
export const STREAM = {
  activity: "activity",
  order: "order",
  dashboard: "dashboard",
} as const;

export type StreamName = (typeof STREAM)[keyof typeof STREAM];

/** How the page shows a stream: as events, or as the lines that the server sends. */
export const VIEW = { events: "events", raw: "raw" } as const;

export type ViewName = (typeof VIEW)[keyof typeof VIEW];

/** Every stream has a log of its events, and all of them share the log of the raw lines. */
export type LogName = StreamName | typeof VIEW.raw;

/** What the user chose for the connections of this page. */
export interface ListenChoice {
  /** Undefined leaves the choice to Nginx. */
  readonly instance: string | undefined;
  readonly slow: boolean;
}

export const ACTIVITY_PATH = "/api/stream/activity";
export const DASHBOARD_PATH = "/api/stream/dashboard";

const pathOf = (stream: StreamName, orderId: string): string => {
  switch (stream) {
    case STREAM.activity:
      return ACTIVITY_PATH;
    case STREAM.dashboard:
      return DASHBOARD_PATH;
    case STREAM.order:
      return orderEventsPath(orderId);
  }
};

/** The dashboard covers all instances. Only the activity events are worth slowing down. */
export const queryOf = (
  stream: StreamName,
  view: ViewName,
  { instance, slow }: ListenChoice,
): Query => {
  if (stream === STREAM.dashboard) return {};
  const query = instanceQuery(instance);
  const slowed = slow && stream === STREAM.activity && view === VIEW.events;
  return slowed ? { ...query, slow: "true" } : query;
};

/** The request behind a stream, with a shortened order id because it is only for reading. */
export const endpointOf = (
  stream: StreamName,
  orderId: string | undefined,
  query: Query,
): string => {
  const id = orderId === undefined ? "{id}" : shortId(orderId);
  return `GET ${withQuery(pathOf(stream, id), query)}`;
};

/** Undefined while the stream needs an order and none is selected. */
export const rawUrlOf = (
  stream: StreamName,
  orderId: string | undefined,
  choice: ListenChoice,
): string | undefined => {
  if (stream === STREAM.order && orderId === undefined) return undefined;
  return withQuery(pathOf(stream, orderId ?? ""), queryOf(stream, VIEW.raw, choice));
};
