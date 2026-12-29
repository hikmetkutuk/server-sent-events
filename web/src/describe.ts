import { PHASE, type ConnectionState, type Phase } from "./resilient-stream";
import type { OrderStreamEnd } from "./order-stream";
import { EVENT, type StreamEvent } from "./protocol";
import type { RawEnd } from "./raw-stream";
import { HttpError } from "./request";

const SHORT_ID_LENGTH = 8;
const MS_PER_SECOND = 1000;
const NOT_FOUND = 404;
const BAD_GATEWAY = 502;
const UNAVAILABLE = 503;
const GATEWAY_TIMEOUT = 504;

export type Tone = "ok" | "wait" | "bad" | "info";

export interface Note {
  readonly text: string;
  readonly tone: Tone;
}

export const HIDDEN: Note = {
  text: "The tab was hidden, so the page closed this stream. It opens again with the tab.",
  tone: "info",
};

export const NO_ORDER: Note = { text: "Select an order to see its own stream.", tone: "info" };

export const shortId = (id: string): string => id.slice(0, SHORT_ID_LENGTH);

/** Never says "0 s": the wait is not over yet. */
export const secondsLeft = (ms: number): number => Math.max(1, Math.ceil(ms / MS_PER_SECOND));

const catchingUp = (count: number, kind: string): Note => ({
  text: `Catching up on ${count} ${kind} ${count === 1 ? "event" : "events"}.`,
  tone: "ok",
});

/** One line for the log, and the instance the event came from. */
export const describeEvent = (event: StreamEvent): { text: string; via?: string } => {
  switch (event.name) {
    case EVENT.connected:
      return {
        text: `Connected, connection ${shortId(event.body.connectionId)}`,
        via: event.body.instance,
      };
    case EVENT.orderCreated:
      return {
        text: `${event.body.quantity} × ${event.body.item}, order ${shortId(event.body.orderId)}`,
        via: event.body.publishedBy,
      };
    case EVENT.orderStatus:
      return {
        text: `Order ${shortId(event.body.orderId)} is ${event.body.status}`,
        via: event.body.publishedBy,
      };
    case EVENT.announcement:
      return { text: event.body };
    case EVENT.reset:
      return { text: event.body.reason };
    case EVENT.metrics:
      return {
        text: `${event.body.connections} open, ${event.body.sent} sent`,
        via: event.body.instance,
      };
  }
};

/** What the activity log says about an event besides showing it. */
export const noteForEvent = (event: StreamEvent): Note | undefined => {
  if (event.name === EVENT.reset) {
    return {
      text: "Missed events cannot be replayed. Reloading the orders, then continuing live.",
      tone: "bad",
    };
  }
  if (event.name === EVENT.connected && event.body.replayed > 0) {
    return catchingUp(event.body.replayed, "missed");
  }
  return undefined;
};

/** An order stream starts from the beginning, so earlier events are not always missed ones. */
export const noteForOrderEvent = (event: StreamEvent): Note | undefined => {
  if (event.name === EVENT.reset) {
    return { text: "Missed events cannot be replayed. Continuing live.", tone: "bad" };
  }
  if (event.name === EVENT.connected && event.body.replayed > 0) {
    return catchingUp(event.body.replayed, "earlier");
  }
  return undefined;
};

export const noteForOrderEnd = (end: OrderStreamEnd): Note =>
  end === "delivered"
    ? {
        text: "Delivered. The page closed the stream, otherwise the browser would reconnect.",
        tone: "ok",
      }
    : { text: "The server answered 204: this stream has nothing left to send.", tone: "info" };

export const noteForPhase = (
  { phase, retryAt }: ConnectionState,
  now: number,
): Note | undefined => {
  if (phase === PHASE.lost) {
    return { text: "Connection lost. The browser reconnects by itself.", tone: "wait" };
  }
  if (phase === PHASE.refused) {
    const wait = secondsLeft(retryAt - now);
    return {
      text: `Connection refused. The browser gave up, so the page tries again in ${wait} s.`,
      tone: "bad",
    };
  }
  return undefined;
};

const describeRawEnd = (end: RawEnd): string => {
  switch (end.kind) {
    case "ended":
      return "The response ended.";
    case "refused":
      return `The server answered ${end.status} without a stream.`;
    case "unreachable":
      return "The server cannot be reached.";
  }
};

export const noteForRawEnd = (end: RawEnd): Note => ({
  text: `${describeRawEnd(end)} This view does not reconnect, switch to Events and back to read again.`,
  tone: "wait",
});

/** Why an experiment did not work. `notFound` says what a 404 means for this one. */
export const describeFailure = (
  error: unknown,
  notFound = "The server has no experiments. Start it with the demo profile.",
): string => {
  if (!(error instanceof HttpError)) return "No answer from the server.";
  if (error.status === NOT_FOUND) return notFound;
  if (error.status === UNAVAILABLE) return "The server cannot publish now. Is Redis running?";
  if (error.status === BAD_GATEWAY || error.status === GATEWAY_TIMEOUT) {
    return "Nginx cannot reach the instance. Is it running?";
  }
  return `The server answered ${error.status}.`;
};

export const describeAutoOrders = (enabled: boolean, instance: string): string =>
  `Automatic orders on ${instance} are ${enabled ? "on" : "off"}.`;

/** How an instance takes part in the connection: it serves it, was asked for, or neither. */
export const LINK = { live: "live", wanted: "wanted", idle: "idle" } as const;

export type Link = (typeof LINK)[keyof typeof LINK];

export const linkOf = (
  name: string | undefined,
  { instance, wanted }: Pick<ConnectionState, "instance" | "wanted">,
): Link => {
  if (name === instance) return LINK.live;
  return name === wanted ? LINK.wanted : LINK.idle;
};

export const describeBurst = (slow: boolean): string =>
  slow
    ? "300: the server cuts this client, then replays the rest. 1000: more than the server keeps, so the client gets a reset."
    : "A fast client keeps up. Turn on the slow client to see it being cut.";

/**
 * Old counters look like current ones, so the table has to say when they stopped. A new attempt
 * changes nothing yet, so the shown text stays until the stream is live.
 */
export const describeMetricsState = (phase: Phase, shown: string): string => {
  if (phase === PHASE.connecting) return shown;
  return phase === PHASE.live ? "" : "Not updating, the connection is lost.";
};

/** The countdown is separate, because screen readers would announce every change of the headline. */
export const describeConnection = (
  { phase, instance, wanted, retryAt }: ConnectionState,
  now: number,
): { headline: string; countdown: string } => {
  if (phase === PHASE.live) {
    const other =
      wanted === undefined || wanted === instance ? "" : `, although ${wanted} was requested`;
    return { headline: `Live on ${instance}${other}`, countdown: "" };
  }
  if (phase === PHASE.connecting) return { headline: "Connecting", countdown: "" };
  return {
    headline: phase === PHASE.lost ? "Connection lost" : "Connection refused",
    countdown: retryAt > now ? `Next attempt in ${secondsLeft(retryAt - now)} s` : "Reconnecting",
  };
};
