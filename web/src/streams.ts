import { shortId } from "./describe";
import { orderEventsPath } from "./orders-api";

/** The streams a page can show. */
export const STREAM = {
  activity: "activity",
  order: "order",
  dashboard: "dashboard",
} as const;

export type StreamName = (typeof STREAM)[keyof typeof STREAM];

export const ACTIVITY_PATH = "/api/stream/activity";
export const DASHBOARD_PATH = "/api/stream/dashboard";

/** The request behind a stream, with a shortened order id because it is only for reading. */
export const endpointOf = (stream: StreamName, orderId: string | undefined): string => {
  switch (stream) {
    case STREAM.activity:
      return `GET ${ACTIVITY_PATH}`;
    case STREAM.dashboard:
      return `GET ${DASHBOARD_PATH}`;
    case STREAM.order:
      return `GET ${orderEventsPath(orderId === undefined ? "{id}" : shortId(orderId))}`;
  }
};
